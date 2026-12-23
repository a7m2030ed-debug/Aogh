#!/usr/bin/env python3
"""
صور اللاعبين وجنسياتهم ومراكزهم، مُعدّة مسبقاً لكل التطبيقات.

التشكيلة تطلب أربعين لاعباً دفعة واحدة، ولو سأل كل جوال مصادر الصور وحده
لظهرت نصف الصور فقط. هنا يُسأل كل مصدر مرة واحدة لكل لاعب وبالتمهّل الذي
يطلبه، ويُحفظ الجواب في ملف واحد يحمّله التطبيق بطلب واحد.

ترتيب المصادر لكل لاعب:
  ١) صورة ESPN برقم اللاعب (مفرّغة الخلفية، قليلة في كرة القدم)
  ٢) صفحته في ويكيبيديا بالاسم، خمسون عنواناً في الطلب: «الاسم»، ثم
     «الاسم (footballer, born السنة)» و«الاسم (footballer)»
  ٣) البحث في ويكيبيديا عمّن بقي من لاعبي الدوريات الكبرى، طلب في الثانية
     على الأقل، ويطول الفاصل كلما طلبت ويكيبيديا انتظاراً
  ٤) TheSportsDB لمن بقي، في خيط مستقل طوال الجولة، بتمهّل شديد: يقبل نحو اثني عشر طلباً ثم
     يوقف دقيقتين، فنسأله طلباً كل ١٢ ثانية ونحترم ما يطلبه من انتظار
ويكيبيديا تُقبل صفحتها بشرط أن يكون وصفها «لاعب كرة» وألا تذكر جنسية غير
جنسيته، فلا تظهر صورة شخص آخر بالاسم نفسه.

الملف: {"v": 1, "updated": "...", "players": {"<ESPN id>": [صورة, جنسية, مركز, مركز ESPN, يوم الفحص, ("db")]}}
الصورة: "" لا صورة، "e" صورة ESPN برقم اللاعب، "~..." صورة TheSportsDB بعد
البادئة، وغير ذلك رابط كامل. "db" في الآخر: ويكيبيديا فُحصت وTheSportsDB لم يُسأل بعد.

الاستعمال: player_photos.py <الملف الحالي> <ملف الناتج>
"""

import concurrent.futures
import datetime
import json
import os
import queue
import re
import sys
import threading
import time
import unicodedata

import arabic_names as arabic
import urllib.error
import urllib.parse
import urllib.request

ESPN = "https://site.api.espn.com/apis/site/v2/sports/soccer"
ESPN_HEADSHOT = "https://a.espncdn.com/i/headshots/soccer/players/full/{}.png"
DB_SEARCH = "https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p="
DB_PREFIX = "https://r2.thesportsdb.com/images/media/player/"
WIKI = "https://en.wikipedia.org/w/api.php?"
UA = "KoraTime/1.0 (football app)"

# الدوريات التي نملأ فرقها كاملة، بعد فرق مباريات الأيام القريبة
LEAGUES = ["ksa.1", "eng.1", "esp.1", "ita.1", "ger.1", "fra.1",
           "uefa.champions", "por.1", "ned.1", "tur.1", "eng.2", "usa.1"]
# من مباريات الأيام القريبة نترك فرق السيدات والناشئين
SKIP_SLUGS = re.compile(r"\.w\.|women|\.u\d\d|_u\d\d|youth")
WINDOW = range(-2, 4)          # من أول أمس إلى بعد ثلاثة أيام
RECHECK_DAYS = 14              # من لم نجد صورته نعيد البحث عنه بعد أسبوعين
SWEEP_DAYS = 7                 # قائمة كل فريق في كل الدوريات تُراجع أسبوعياً (لاعبون جدد وانتقالات)
CHUNK = 200                    # لاعبون يُنهَون معاً قبل الانتقال لمن بعدهم
BUDGET = float(os.environ.get("BUDGET_MINUTES", "45")) * 60
START = time.time()


def log(*args):
    print(*args, flush=True)


def elapsed():
    return time.time() - START


def fetch(url, method="GET", timeout=20):
    """(الحالة، الترويسات، المحتوى). لا يرمي استثناء."""
    request = urllib.request.Request(url, method=method, headers={"User-Agent": UA})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.status, response.headers, (response.read() if method == "GET" else b"")
    except urllib.error.HTTPError as error:
        return error.code, error.headers, b""
    except Exception:
        return 0, {}, b""


def fetch_json(url):
    status, _, body = fetch(url)
    if status != 200:
        return None
    try:
        return json.loads(body)
    except ValueError:
        return None


class Pacer:
    """فاصل أدنى بين طلبين لمصدر واحد، يطول إذا طلب المصدر انتظاراً."""

    def __init__(self, seconds, longest):
        self.seconds = seconds
        self.longest = longest
        self.last = 0.0

    def slow_down(self):
        self.seconds = min(self.seconds * 1.5, self.longest)

    def wait(self):
        gap = self.last + self.seconds - time.time()
        if gap > 0:
            time.sleep(gap)
        self.last = time.time()


db_pacer = Pacer(12.0, 30.0)
wiki_pacer = Pacer(1.0, 6.0)


class SourceDown(Exception):
    """المصدر لم يُجب (حدّ طلبات أو انقطاع): لا نسجّل اللاعب «بلا صورة»."""


def paced_fetch(url, pacer, name):
    """طلب بفاصل، وإذا ردّ «طلبات كثيرة» انتظر ما يطلبه وأعاد مرتين."""
    for _ in range(3):
        pacer.wait()
        status, headers, body = fetch(url)
        if status == 200:
            return body
        if status != 429:
            raise SourceDown(f"{name} {status}")
        try:
            pause = int((headers or {}).get("Retry-After", "30"))
        except ValueError:
            pause = 30
        pause = min(max(pause, 5), 150)
        pacer.slow_down()
        log(f"  ⏸ {name} 429 — انتظار {pause} ثانية، والفاصل الآن {pacer.seconds:.1f}")
        time.sleep(pause)
    raise SourceDown(f"{name} 429")


def tokens(text):
    """أجزاء الاسم بلا تشكيل ولا حالة أحرف ولا شَرطات: «Al-Dawsari» = {al, dawsari}."""
    folded = unicodedata.normalize("NFD", text or "")
    folded = "".join(ch for ch in folded if not unicodedata.combining(ch)).lower()
    return {part for part in re.split(r"[^a-z0-9]+", folded) if part}


# ————— ESPN —————

def espn_headshot(athlete_id):
    status, headers, _ = fetch(ESPN_HEADSHOT.format(athlete_id), method="HEAD")
    return status == 200 and (headers.get("Content-Type") or "").startswith("image")


# ————— ويكيبيديا —————

# الجنسية كما تكتبها ESPN ← الصفة كما تكتبها أوصاف ويكيبيديا
DEMONYMS = {
    "saudi arabia": "saudi", "england": "english", "scotland": "scottish", "wales": "welsh",
    "northern ireland": "northern irish", "republic of ireland": "irish", "ireland": "irish",
    "spain": "spanish", "france": "french", "germany": "german", "italy": "italian",
    "portugal": "portuguese", "brazil": "brazilian", "argentina": "argentin",
    "netherlands": "dutch", "belgium": "belgian", "morocco": "moroccan", "egypt": "egyptian",
    "algeria": "algerian", "tunisia": "tunisian", "senegal": "senegalese", "nigeria": "nigerian",
    "ghana": "ghanaian", "ivory coast": "ivorian", "cameroon": "cameroonian", "mali": "malian",
    "united states": "american", "usa": "american", "mexico": "mexican", "colombia": "colombian",
    "uruguay": "uruguayan", "chile": "chilean", "croatia": "croatian", "serbia": "serbian",
    "poland": "polish", "denmark": "danish", "sweden": "swedish", "norway": "norwegian",
    "switzerland": "swiss", "austria": "austrian", "turkey": "turkish", "greece": "greek",
    "japan": "japanese", "south korea": "south korean", "australia": "australian",
    "canada": "canadian", "jordan": "jordanian", "iraq": "iraqi", "qatar": "qatari",
    "united arab emirates": "emirati", "kuwait": "kuwaiti", "bahrain": "bahraini",
    "oman": "omani", "syria": "syrian", "lebanon": "lebanese", "palestine": "palestinian",
    "iran": "iranian", "ukraine": "ukrainian", "czech republic": "czech", "hungary": "hungarian",
    "romania": "romanian", "ecuador": "ecuadorian", "paraguay": "paraguayan", "peru": "peruvian",
    "venezuela": "venezuelan", "jamaica": "jamaican", "georgia": "georgian", "slovakia": "slovak",
    "slovenia": "slovenian", "albania": "albanian", "kosovo": "kosovar", "bosnia-herzegovina": "bosnian",
    "dr congo": "congolese", "guinea": "guinean", "burkina faso": "burkinab", "gabon": "gabonese",
    "south africa": "south african", "new zealand": "new zealand", "finland": "finnish",
    "iceland": "icelandic", "north macedonia": "macedonian", "montenegro": "montenegrin",
}
FOOTBALL_WORDS = ("footballer", "soccer", "football player", "association football")


def plausible(description, nationality):
    """وصف صفحة لاعب كرة، ولا يذكر جنسية غير جنسيته."""
    text = (description or "").lower()
    if not any(word in text for word in FOOTBALL_WORDS):
        return False
    ours = DEMONYMS.get((nationality or "").strip().lower())
    if ours is None or ours in text:
        return True
    return not any(demonym in text for demonym in set(DEMONYMS.values()))


def title_variants(athlete):
    """عناوين صفحة اللاعب المحتملة بعد اسمه المجرّد، كما تسمّيها ويكيبيديا."""
    name = athlete["name"]
    titles = [f"{name} (footballer, born {athlete['born']})"] if athlete.get("born") else []
    return titles + [f"{name} (footballer)"]


def wiki_titles(pairs):
    """صفحات بعناوينها مباشرة، حتى خمسين عنواناً في الطلب.
    pairs: [(لاعب، عنوان)]. الناتج {id: رابط الصورة}."""
    query = urllib.parse.urlencode({
        "action": "query", "format": "json", "redirects": 1,
        "prop": "pageimages|description|pageprops", "piprop": "thumbnail",
        "pithumbsize": 256, "ppprop": "disambiguation",
        "titles": "|".join(title for _, title in pairs),
    })
    try:
        data = json.loads(paced_fetch(WIKI + query, wiki_pacer, "Wikipedia"))
    except ValueError:
        raise SourceDown("Wikipedia: ردّ غير مفهوم")
    found = data.get("query") or {}
    renamed = {item["from"]: item["to"] for item in found.get("normalized", [])}
    redirected = {item["from"]: item["to"] for item in found.get("redirects", [])}
    pages = {page.get("title"): page for page in (found.get("pages") or {}).values()}
    result = {}
    for athlete, asked in pairs:
        if athlete["id"] in result:
            continue
        title = renamed.get(asked, asked)
        title = redirected.get(title, title)
        page = pages.get(title)
        if not page or "missing" in page or "pageprops" in page:
            continue
        source = (page.get("thumbnail") or {}).get("source")
        if source and plausible(page.get("description"), athlete["nat"]):
            result[athlete["id"]] = source
    return result


def wiki_batches(athletes):
    """الاسم المجرّد لكل لاعب، ثم العناوين الأخرى لمن لم يوجد، خمسون في الطلب."""
    found = {}
    for i in range(0, len(athletes), 50):
        group = athletes[i:i + 50]
        found.update(wiki_titles([(a, a["name"]) for a in group]))
    pairs = [(a, title) for a in athletes if a["id"] not in found for title in title_variants(a)]
    for i in range(0, len(pairs), 50):
        found.update(wiki_titles(pairs[i:i + 50]))
    return found


def wiki_search(athlete):
    """أول نتيجة بحث «الاسم footballer» إن كان اسمه كله في عنوانها."""
    want = tokens(athlete["name"])
    if not want:
        return ""
    query = urllib.parse.urlencode({
        "action": "query", "format": "json", "generator": "search",
        "gsrsearch": f"{athlete['name']} footballer", "gsrlimit": 1, "gsrnamespace": 0,
        "prop": "pageimages|description", "piprop": "thumbnail", "pithumbsize": 256,
    })
    try:
        data = json.loads(paced_fetch(WIKI + query, wiki_pacer, "Wikipedia"))
    except ValueError:
        raise SourceDown("Wikipedia: ردّ غير مفهوم")
    page = next(iter(((data.get("query") or {}).get("pages") or {}).values()), {})
    if not want <= tokens(page.get("title")) or not plausible(page.get("description"), athlete["nat"]):
        return ""
    return ((page.get("thumbnail") or {}).get("source") or "").strip()


# ————— ويكيداتا وويكيبيديا العربية —————
# كثير من لاعبي الدوريات العربية والصغيرة بلا صفحة إنجليزية، ولهم في ويكيداتا
# صورة (الخاصية P18) أو صفحة عربية فيها صورة. نبحث بالاسم، ونقبل فقط من
# مهنته لاعب كرة (P106) وتطابق سنة ميلاده (إن عُرفت).

WIKIDATA = "https://www.wikidata.org/w/api.php?"
ARWIKI = "https://ar.wikipedia.org/w/api.php?"
FOOTBALLER = "Q937857"
wd_pacer = Pacer(0.4, 6.0)


SPARQL = "https://query.wikidata.org/sparql"


# أخطاء الخادم التي تعني «الاستعلام أطول من حدّه»: يُقسَم ويعاد
SPARQL_TOO_BIG = (500, 502, 503, 504)


def sparql_rows(query, status_out=None):
    """صفوف استعلام ويكيداتا، بانتظار ما تطلبه Retry-After. None: لم يُجب،
    وحالته الأخيرة في status_out[0] إن أُعطي."""
    url = SPARQL + "?" + urllib.parse.urlencode({"query": query, "format": "json"})
    for _ in range(3):
        status, headers, data = fetch(url, timeout=180)
        if status_out is not None:
            status_out[:] = [status]
        if status == 200:
            try:
                return json.loads(data)["results"]["bindings"]
            except (ValueError, KeyError, TypeError):
                return None
        log(f"  ✗ ويكيداتا الجماعية {status}")
        if status != 429:
            return None
        try:
            pause = int((headers or {}).get("Retry-After", "60"))
        except ValueError:
            pause = 60
        time.sleep(min(max(pause, 10), 120))
    return None


def wikidata_people(words):
    """لاعبو كرة القدم في ويكيداتا بتاريخ ميلاد وصورة أو اسم عربي، بتاريخ الميلاد:
    {"2004-11-11": [(أسماؤه، رابط الصورة، الاسم العربي)]}. أكثر اللاعبين بلا
    رقم ESPN هناك، فيطابَق لاعب ESPN باسمه وتاريخ ميلاده معاً. ومن أسمائهم
    بالصيغتين يتعلّم القاموس words كتابة كل كلمة بالعربية. استعلام لكل أربع
    سنوات ميلاد، ويُقسَم إلى سنة سنة إن طال عن حدّ الخادم."""
    items = {}
    down = []

    def take(start, end):
        if down:
            return
        query = ('SELECT ?p ?dob ?image ?en ?mul ?ar WHERE { '
                 '?p wdt:P106 wd:Q937857 ; wdt:P569 ?dob . '
                 f'FILTER(?dob >= "{start}-01-01T00:00:00Z"^^xsd:dateTime && ?dob < "{end}-01-01T00:00:00Z"^^xsd:dateTime) '
                 'OPTIONAL { ?p wdt:P18 ?image } '
                 'OPTIONAL { ?p rdfs:label ?ar FILTER(LANG(?ar) = "ar") } '
                 'FILTER(BOUND(?image) || BOUND(?ar)) '
                 'OPTIONAL { ?p rdfs:label ?en FILTER(LANG(?en) = "en") } '
                 'OPTIONAL { ?p rdfs:label ?mul FILTER(LANG(?mul) = "mul") } }')
        status = [0]
        rows = sparql_rows(query, status)
        if rows is None:
            # لا يُجيب أصلاً (انقطاع أو رفض أو حدّ طلبات): لا مزيد من الطلبات هذه الجولة
            if status[0] not in SPARQL_TOO_BIG:
                down.append(status[0])
                return
            if end - start > 1:
                middle = (start + end) // 2
                take(start, middle)
                take(middle, end)
            return
        for row in rows:
            value = lambda key: (row.get(key) or {}).get("value", "")
            item = items.setdefault(value("p"), {"dob": set(), "names": set(), "image": "", "ar": ""})
            if value("dob")[:10]:
                item["dob"].add(value("dob")[:10])
            for key in ("en", "mul"):
                if fold(value(key)):
                    item["names"].add(fold(value(key)))
            if value("image") and not item["image"]:
                item["image"] = commons_thumb(urllib.parse.unquote(value("image").rsplit("/", 1)[-1]))
            if value("ar") and not item["ar"]:
                item["ar"] = without_note(value("ar"))

    last = datetime.date.today().year - 14
    for start in range(1972, last, 4):
        take(start, min(start + 4, last))
    people = {}
    for item in items.values():
        if not item["names"]:
            continue
        if item["ar"]:
            words.learn(item["names"], item["ar"])
        ar = " ".join(arabic.arabic_words(item["ar"]) or [])
        for day in item["dob"]:
            people.setdefault(day, []).append((item["names"], item["image"], ar))
    return people


def wikidata_clubs(words):
    """الأندية والمنتخبات بأسمائها العربية: {مفتاح الاسم الإنجليزي: الاسم العربي}،
    ومنها يتعلّم القاموس words كلمات أسماء الأندية. مفتاح لناديين باسمين
    عربيين مختلفين يُترك (لا نعرف أيهما)."""
    query = ('SELECT ?en ?ar WHERE { VALUES ?type { wd:Q476028 wd:Q6979593 } '
             '?c wdt:P31 ?type ; rdfs:label ?ar . FILTER(LANG(?ar) = "ar") '
             '{ ?c rdfs:label ?en } UNION { ?c skos:altLabel ?en } FILTER(LANG(?en) IN ("en", "mul")) }')
    found, clash = {}, set()
    for row in sparql_rows(query) or []:
        english = (row.get("en") or {}).get("value", "")
        name = arabic.clean_club((row.get("ar") or {}).get("value", ""))
        key = arabic.team_key(english)
        if not key or not arabic.arabic_words(name):
            continue
        words.learn({tuple(t for t in fold(english) if t not in arabic.TEAM_NOISE)}, name)
        if found.get(key, name) != name:
            clash.add(key)
        found.setdefault(key, name)
    for key in clash:
        found.pop(key, None)
    return found


fold = arabic.fold


def match_person(athlete, people):
    """صورة اللاعب واسمه العربي من ويكيداتا إن طابقه اسمه وتاريخ ميلاده:
    الاسم كما هو، أو اسم العائلة وحده إذا لم يشاركه فيه أحد ممن وُلدوا يومه.
    ويوم قبله أو بعده (فرق التوقيت) بالاسم كاملاً فقط. None: لا تطابق مؤكَّد."""
    dob = athlete.get("dob") or ""
    if len(dob) != 10 or not people:
        return None
    names = {fold(athlete["name"]), fold(athlete.get("full", ""))} - {()}
    last = fold(athlete.get("last", ""))
    try:
        day = datetime.date.fromisoformat(dob)
    except ValueError:
        return None
    for shift in (0, -1, 1):
        candidates = people.get((day + datetime.timedelta(days=shift)).isoformat()) or []
        exact = {(c[1], c[2]) for c in candidates if c[0] & names}
        if len(exact) == 1:
            return next(iter(exact))
        if shift == 0 and last and not exact:
            same = {(c[1], c[2]) for c in candidates
                    if any(set(last) <= set(name) for name in c[0])}
            if len(same) == 1:
                return next(iter(same))
    return None


def wikidata_bulk():
    """كل لاعب في ويكيداتا له رقم ESPN (P3681، الرقم نفسه في ESPN): صورته (P18)
    واسمه العربي، بطلب واحد. يغني عن عشرات آلاف عمليات البحث بالاسم (وكانت
    تُرفض بحدّ الطلبات فلا يُنجَز إلا مئات اللاعبين في الجولة)، ويطابق اللاعب
    نفسه برقمه لا باسمه. {رقم ESPN: [رابط الصورة، الاسم العربي]}."""
    query = ('SELECT ?espn ?image ?ar WHERE { ?p wdt:P3681 ?espn . '
             'OPTIONAL { ?p wdt:P18 ?image } '
             'OPTIONAL { ?p rdfs:label ?ar FILTER(LANG(?ar) = "ar") } }')
    rows = sparql_rows(query) or []
    found = {}
    for row in rows:
        espn = (row.get("espn") or {}).get("value", "").strip().split("/")[0]
        if not espn.isdigit():
            continue
        entry = found.setdefault(espn, ["", ""])
        image = (row.get("image") or {}).get("value", "")
        if image and not entry[0]:
            entry[0] = commons_thumb(urllib.parse.unquote(image.rsplit("/", 1)[-1]))
        arabic = without_note((row.get("ar") or {}).get("value", ""))
        if arabic and not entry[1]:
            entry[1] = arabic
    return found


def with_name(old, entry, arabic):
    """keep_name، وإن لم يكن للاعب اسم عربي محفوظ فالاسم من ويكيداتا."""
    entry = keep_name(old, entry)
    if len(entry) <= 6 and arabic:
        while len(entry) < 6:
            entry.append("")
        entry.append(arabic)
    return entry


def without_note(name):
    """«أندري سانتوس (لاعب كرة قدم مواليد 2004)» ← «أندري سانتوس»: ما بين
    القوسين تمييز صفحة ويكيبيديا لا جزء من الاسم."""
    return re.sub(r"\s*[(（][^)）]*[)）]", "", name or "").strip()


def commons_thumb(filename, width=330):
    """رابط مصغّرة ملف من ويكيميديا كومنز باسمه."""
    import hashlib
    name = filename.replace(" ", "_")
    digest = hashlib.md5(name.encode("utf-8")).hexdigest()
    quoted = urllib.parse.quote(name)
    return (f"https://upload.wikimedia.org/wikipedia/commons/thumb/{digest[0]}/{digest[:2]}/"
            f"{quoted}/{width}px-{quoted}" + (".png" if name.lower().endswith(".svg") else ""))


def wikidata_candidates(athlete):
    """عناصر ويكيداتا التي يطابق اسمها اسم اللاعب كله."""
    want = tokens(athlete["name"])
    if not want:
        return []
    query = urllib.parse.urlencode({
        "action": "wbsearchentities", "format": "json", "type": "item",
        "language": "en", "uselang": "en", "limit": 7, "search": athlete["name"],
    })
    try:
        data = json.loads(paced_fetch(WIKIDATA + query, wd_pacer, "Wikidata"))
    except ValueError:
        raise SourceDown("Wikidata: ردّ غير مفهوم")
    ids = []
    for hit in data.get("search", []):
        label = hit.get("label") or ""
        matched = (hit.get("match") or {}).get("text") or ""
        if want <= tokens(label) or want <= tokens(matched):
            ids.append(hit["id"])
    return ids


def claim_values(entity, prop):
    values = []
    for claim in (entity.get("claims") or {}).get(prop, []):
        value = ((claim.get("mainsnak") or {}).get("datavalue") or {}).get("value")
        if value is not None:
            values.append(value)
    return values


def wikidata_photos(athletes):
    """{id: رابط صورة} من ويكيداتا، ثم من ويكيبيديا العربية لمن له صفحة فيها بلا P18."""
    found, arabic = {}, {}
    wanted = {}
    for athlete in athletes:
        if elapsed() > BUDGET * 0.8:
            break
        wanted[athlete["id"]] = (athlete, wikidata_candidates(athlete))
    ids = sorted({q for _, qs in wanted.values() for q in qs})
    entities = {}
    for i in range(0, len(ids), 50):
        query = urllib.parse.urlencode({
            "action": "wbgetentities", "format": "json", "ids": "|".join(ids[i:i + 50]),
            "props": "claims|sitelinks", "sitefilter": "arwiki",
        })
        try:
            entities.update(json.loads(paced_fetch(WIKIDATA + query, wd_pacer, "Wikidata")).get("entities") or {})
        except ValueError:
            raise SourceDown("Wikidata: ردّ غير مفهوم")
    for athlete_id, (athlete, qs) in wanted.items():
        for q in qs:
            entity = entities.get(q) or {}
            jobs = {(v or {}).get("id") for v in claim_values(entity, "P106") if isinstance(v, dict)}
            if FOOTBALLER not in jobs:
                continue
            born = athlete.get("born")
            years = {str((v or {}).get("time", ""))[1:5] for v in claim_values(entity, "P569") if isinstance(v, dict)}
            if born and years and born not in years:
                continue
            images = [v for v in claim_values(entity, "P18") if isinstance(v, str)]
            if images:
                found[athlete_id] = commons_thumb(images[0])
                break
            title = ((entity.get("sitelinks") or {}).get("arwiki") or {}).get("title")
            if title:
                arabic[athlete_id] = title
                break
    titles = list(arabic.items())
    for i in range(0, len(titles), 50):
        group = titles[i:i + 50]
        query = urllib.parse.urlencode({
            "action": "query", "format": "json", "redirects": 1, "prop": "pageimages",
            "piprop": "thumbnail", "pithumbsize": 256, "titles": "|".join(t for _, t in group),
        })
        try:
            data = json.loads(paced_fetch(ARWIKI + query, wiki_pacer, "ويكيبيديا العربية"))
        except (ValueError, SourceDown):
            continue
        result = data.get("query") or {}
        renamed = {x["from"]: x["to"] for x in result.get("normalized", [])}
        redirected = {x["from"]: x["to"] for x in result.get("redirects", [])}
        pages = {page.get("title"): page for page in (result.get("pages") or {}).values()}
        for athlete_id, asked in group:
            title = redirected.get(renamed.get(asked, asked), renamed.get(asked, asked))
            source = ((pages.get(title) or {}).get("thumbnail") or {}).get("source")
            if source:
                found[athlete_id] = source
    return found


# ————— TheSportsDB —————

def sportsdb(athlete):
    """(صورة، مركز) أو None. الاسم نفسه أولاً، وإلا اسم فيه كل أجزائه، وإلا
    لاعب الفريق نفسه يشترك معه في جزء من الاسم (مثل «Gabriel» لـ«Gabriel Magalhães»)."""
    want = tokens(athlete["name"])
    if not want:
        return None
    body = paced_fetch(DB_SEARCH + urllib.parse.quote(athlete["name"]), db_pacer, "TheSportsDB")
    try:
        players = (json.loads(body) or {}).get("player") or []
    except ValueError:
        raise SourceDown("TheSportsDB: ردّ غير مفهوم")
    players = [p for p in players if (p.get("strSport") or "").lower() == "soccer"]
    team_tokens = tokens(athlete["team"])

    def same_team(player):
        theirs = tokens(player.get("strTeam"))
        return bool(theirs) and (theirs <= team_tokens or team_tokens <= theirs)

    found = next((p for p in players if tokens(p.get("strPlayer")) == want), None)
    found = found or next((p for p in players
                           if want <= tokens(p.get("strPlayer"))
                           or (len(tokens(p.get("strPlayer"))) >= 2 and tokens(p.get("strPlayer")) <= want)), None)
    found = found or next((p for p in players if same_team(p) and tokens(p.get("strPlayer")) & want), None)
    if not found:
        return None
    photo = (found.get("strCutout") or found.get("strRender") or found.get("strThumb") or "").strip()
    if photo.startswith(DB_PREFIX):
        photo = "~" + photo[len(DB_PREFIX):]
    return photo, (found.get("strPosition") or "").strip()


# ————— من نبحث عنه —————

# قرب مباراة كل فريق: اليوم ثم غداً ثم أمس ثم ما بعدهما. من ينتظرون
# TheSportsDB يُسألون بهذا الترتيب، فلا تبقى تشكيلة مباراة الليلة بلا صور
# لأن دوريها ليس من الكبار
DAY_RANK = {0: 0, 1: 1, -1: 2, 2: 3, 3: 4, -2: 5}
TEAM_DAY = {}


def window_teams():
    """فرق مباريات الأيام القريبة."""
    today = datetime.datetime.now(datetime.timezone.utc).date()
    teams = []
    for offset in WINDOW:
        day = (today + datetime.timedelta(days=offset)).strftime("%Y%m%d")
        data = fetch_json(f"{ESPN}/scorepanel?dates={day}") or {}
        for score in data.get("scores", []):
            slug = ((score.get("leagues") or [{}])[0]).get("slug")
            if not slug:
                continue
            for event in score.get("events", []):
                for competition in event.get("competitions", []):
                    for side in competition.get("competitors", []):
                        team = side.get("team") or {}
                        if team.get("id"):
                            teams.append((slug, team["id"], team.get("displayName", "")))
                            rank = DAY_RANK.get(offset, 9)
                            TEAM_DAY[team["id"]] = min(rank, TEAM_DAY.get(team["id"], 9))
    return teams


def all_leagues():
    """كل بطولات الرجال في ESPN (نحو مئتين): ليُجهَّز لاعبو كل فريق مسبقاً،
    لا فرق المباريات القريبة وحدها."""
    data = fetch_json("https://site.api.espn.com/apis/site/v2/leagues/dropdown?sport=soccer&limit=1000") or {}
    slugs = []
    for league in data.get("leagues", []):
        slug = (league.get("slug") or "").strip()
        name = (league.get("name") or "").lower()
        if slug and slug not in slugs and not SKIP_SLUGS.search(slug) and "women" not in name:
            slugs.append(slug)
    return slugs


def league_teams(slug):
    data = fetch_json(f"{ESPN}/{slug}/teams") or {}
    try:
        items = data["sports"][0]["leagues"][0]["teams"]
    except (KeyError, IndexError, TypeError):
        return []
    return [(slug, t["team"]["id"], t["team"].get("displayName", "")) for t in items if t.get("team", {}).get("id")]


def roster(slug, team_id, team_name, big):
    data = fetch_json(f"{ESPN}/{slug}/teams/{team_id}/roster") or {}
    athletes = []
    for athlete in data.get("athletes", []):
        if not athlete.get("id") or not athlete.get("displayName"):
            continue
        athletes.append({
            "id": str(athlete["id"]),
            "name": athlete["displayName"],
            "nat": (athlete.get("citizenship") or "").strip(),
            "pos": ((athlete.get("position") or {}).get("name") or "").strip(),
            "team": team_name,
            "born": (athlete.get("dateOfBirth") or "")[:4],
            "dob": (athlete.get("dateOfBirth") or "")[:10],
            "full": athlete.get("fullName") or "",
            "last": athlete.get("lastName") or "",
            "big": big,
        })
    return athletes


# ————— التشغيل —————

def collect(base, out):
    players = load(base)
    log(f"في الملف الآن: {len(players)} لاعباً")

    today = datetime.datetime.now(datetime.timezone.utc).date()
    stamp = today.strftime("%Y%m%d")
    recheck = (today - datetime.timedelta(days=RECHECK_DAYS)).strftime("%Y%m%d")

    # الترتيب: فرق الدوريات الكبرى في مباريات الأيام القريبة، ثم كل فرق
    # الدوريات الكبرى، ثم بقية فرق الأيام القريبة (بلا السيدات والناشئين)
    near = window_teams()
    # الدوري السعودي أولاً، ثم بقية الدوريات الكبرى بترتيب LEAGUES
    big = sorted((t for t in near if t[0] in LEAGUES), key=lambda t: LEAGUES.index(t[0]))
    other = [t for t in near if t[0] not in LEAGUES and not SKIP_SLUGS.search(t[0])]
    near_ids = {t[1] for t in big}
    teams, seen_teams = [], set()
    # بقية فرق مباريات اليوم وغد (أي دوري) قبل فرق الدوريات الكبرى التي لا تلعب قريباً
    soon = [t for t in other if TEAM_DAY.get(t[1], 9) <= 1]
    for entry in big + soon + [t for slug in LEAGUES for t in league_teams(slug)] + other:
        if entry[1] not in seen_teams:
            seen_teams.add(entry[1])
            teams.append(entry)
    always = len(teams)

    # ثم كل فريق في كل بطولة بلا استثناء، ما لم تُراجع قائمته هذا الأسبوع:
    # الصور جاهزة قبل أن يلعب الفريق، وكل جولة تكمل من حيث توقفت سابقتها
    checked = EXTRA.setdefault("rosters", {})
    sweep_before = (today - datetime.timedelta(days=SWEEP_DAYS)).strftime("%Y%m%d")
    # أول جولة بعد إضافة الأسماء المركّبة تمرّ على كل الفرق مرة، ليُسمّى كل لاعب
    if "arnames" not in EXTRA:
        sweep_before = "99999999"
    all_teams = list(teams)
    leagues = [slug for slug in all_leagues() if slug not in LEAGUES]
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        for found_teams in pool.map(league_teams, leagues):
            for entry in found_teams:
                if entry[1] not in seen_teams:
                    seen_teams.add(entry[1])
                    all_teams.append(entry)
                    if checked.get(entry[1], "") < sweep_before:
                        teams.append(entry)
    log(f"بطولات: {len(LEAGUES) + len(leagues)} | فرق للفحص: {len(teams)} "
        f"(دائمة {always}، ومن بقية البطولات {len(teams) - always}) | فرق رُوجعت هذا الأسبوع: "
        f"{sum(1 for v in checked.values() if v >= sweep_before)}")

    fresh, db_queue, seen_players = [], [], set()
    team_fresh = {}
    incomplete = False
    fetched = []
    # القوائم أربعاً أربعاً بالترتيب، حتى ربع الوقت
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        for begin in range(0, len(teams), 40):
            if elapsed() > BUDGET / 4:
                break
            group = teams[begin:begin + 40]
            rosters = list(pool.map(lambda t: roster(t[0], t[1], t[2], t[0] in LEAGUES), group))
            fetched.extend(zip(group, rosters))
    if len(fetched) < len(teams):
        log(f"وقت جمع القوائم انتهى عند {len(fetched)} من {len(teams)} فريقاً، والبقية في الجولة القادمة")
        incomplete = True
    # لاعبو كل فريق: منها تُبنى ملفات التطبيق المقسّمة على الفرق (shards.py)
    squads = EXTRA.setdefault("squads", {})
    for (slug, team_id, team_name), athletes in fetched:
        if athletes:
            squads[team_id] = [a["id"] for a in athletes]
        team_fresh.setdefault(team_id, [])
        for athlete in athletes:
            if athlete["id"] in seen_players:
                continue
            athlete["near"] = team_id in near_ids
            athlete["day"] = TEAM_DAY.get(team_id, 9)
            seen_players.add(athlete["id"])
            old = players.get(athlete["id"])
            if old:
                # الجنسية والمركز من ESPN تتحدّث بلا طلب إضافي
                old[1] = athlete["nat"] or old[1]
                old[3] = athlete["pos"] or old[3]
                if old[0]:
                    continue
                if len(old) > 5 and old[5] in ("db", "dw"):
                    db_queue.append(athlete)
                    continue
                if old[4] >= recheck:
                    continue
            fresh.append(athlete)
            team_fresh[team_id].append(athlete["id"])
    db_queue.sort(key=lambda a: a["day"])
    log(f"جدد: {len(fresh)} | ينتظرون TheSportsDB: {len(db_queue)} "
        f"(منهم في مباريات اليوم وغد: {sum(1 for a in db_queue if a['day'] <= 1)})")

    # ٠) ويكيداتا بطلب واحد: صورة كل لاعب واسمه العربي برقمه في ESPN، لمن في
    # الملف أصلاً (المنتظرون وبلا أسماء)؛ والجدد في المرور السريع بعده
    bulk = wikidata_bulk()
    log(f"ويكيداتا بطلب واحد: {len(bulk)} لاعباً لهم رقم ESPN، بصورة "
        f"{sum(1 for v in bulk.values() if v[0])} وباسم عربي {sum(1 for v in bulk.values() if v[1])}")
    words, club_words = arabic.Dictionary(), arabic.Dictionary()
    people = wikidata_people(words)
    everyone = [p for day in people.values() for p in day]
    log(f"ويكيداتا بالاسم وتاريخ الميلاد: {len(everyone)} لاعباً، بصورة {sum(1 for p in everyone if p[1])} "
        f"وباسم عربي {sum(1 for p in everyone if p[2])} | قاموس الكلمات: {len(words)} كلمة")
    with_dob = dated = matched = 0
    for _, athletes in fetched:
        for athlete in athletes:
            if athlete["id"] in bulk and bulk[athlete["id"]][0] and bulk[athlete["id"]][1]:
                continue
            with_dob += 1 if len(athlete.get("dob") or "") == 10 else 0
            dated += 1 if (athlete.get("dob") or "")[:10] in people else 0
            person = match_person(athlete, people)
            if person:
                matched += 1
                old = bulk.get(athlete["id"]) or ["", ""]
                bulk[athlete["id"]] = [old[0] or person[0], old[1] or person[1]]
    log(f"  مطابقة الميلاد: بتاريخ ميلاد {with_dob} | في يوم له لاعبون في ويكيداتا {dated} | طابق {matched}")
    named = pictured = 0
    for _, athletes in fetched:
        for athlete in athletes:
            hit = bulk.get(athlete["id"])
            entry = players.get(athlete["id"])
            if not hit or entry is None:
                continue
            if hit[1] and not (len(entry) > 6 and entry[6]):
                while len(entry) < 7:
                    entry.append("")
                entry[6] = hit[1]
                named += 1
            if hit[0] and not entry[0]:
                entry[0] = hit[0]
                entry[4] = stamp
                if len(entry) > 5:
                    entry[5] = ""
                pictured += 1
    db_queue = [a for a in db_queue if not players.get(a["id"], [""])[0]]
    log(f"  من ويكيداتا لمن في الملف: صور {pictured} | أسماء عربية {named}")

    # ١) مرور سريع على كل الجدد: صورة ESPN (من شبكة توزيعها، ثمانية طلبات
    # معاً) وإلا صورة ويكيداتا برقمه
    quick = 0
    for begin in range(0, len(fresh), 400):
        if elapsed() > BUDGET * 0.45:
            break
        group = fresh[begin:begin + 400]
        with concurrent.futures.ThreadPoolExecutor(8) as pool:
            heads = list(pool.map(lambda a: espn_headshot(a["id"]), group))
        for athlete, has in zip(group, heads):
            athlete["espn_checked"] = True
            hit = bulk.get(athlete["id"]) or ["", ""]
            photo = "e" if has else hit[0]
            if photo:
                players[athlete["id"]] = with_name(players.get(athlete["id"]),
                                                   [photo, athlete["nat"], "", athlete["pos"], stamp], hit[1])
                quick += 1
        save(out, players)
    # البحث بالاسم بطيء (حدود الطلبات): لفرق الدوريات الكبرى ومباريات الأيام
    # القريبة. والبقية تُسجَّل لـ TheSportsDB وتُطابَق في كل جولة مع ويكيداتا
    # من جديد، فلا يعاد فحص عشرات الآلاف كل جولة
    remaining, parked = [], 0
    for athlete in fresh:
        if athlete["id"] in players and players[athlete["id"]][4] == stamp:
            continue
        if not athlete.get("espn_checked") or athlete["big"] or athlete["near"]:
            remaining.append(athlete)
            continue
        players[athlete["id"]] = with_name(players.get(athlete["id"]),
                                           ["", athlete["nat"], "", athlete["pos"], stamp, "db"],
                                           (bulk.get(athlete["id"]) or ["", ""])[1])
        parked += 1
    save(out, players)
    log(f"  المرور السريع: بصورة {quick} من {len(fresh)} جديداً | للبحث بالاسم {len(remaining)} "
        f"| لـ TheSportsDB والجولات القادمة {parked}")

    # ٤) TheSportsDB في خيط مستقل طوال الجولة، بتمهّله هو (طلب كل ١٢ ثانية)،
    # يأخذ من ينتظرونه بالأولوية ثم من لا تجد له ويكيبيديا صورة أولاً بأول
    lock = threading.Lock()
    waiting = queue.Queue()
    for athlete in db_queue:
        waiting.put(athlete)
    wiki_done = threading.Event()
    stats = {"asked": 0, "found": 0}

    def ask_sportsdb():
        while elapsed() < BUDGET:
            try:
                athlete = waiting.get(timeout=2)
            except queue.Empty:
                if wiki_done.is_set():
                    return
                continue
            with lock:
                entry = players.get(athlete["id"])
            if not entry or entry[0] or len(entry) < 6 or entry[5] not in ("db", "dw"):
                continue
            try:
                result = sportsdb(athlete)
            except SourceDown as error:
                log(f"  ✗ {athlete['name']}: {error}")
                continue
            photo, position = result if result else ("", "")
            with lock:
                players[athlete["id"]] = keep_name(players.get(athlete["id"]),
                                                   [photo, athlete["nat"], position, athlete["pos"], stamp])
                stats["asked"] += 1
                stats["found"] += 1 if photo else 0

    worker = threading.Thread(target=ask_sportsdb, daemon=True)
    worker.start()

    # من ينتظرون TheSportsDB من جولات سابقة ولم تُسأل عنهم ويكيداتا بعد
    wd_stats = {"asked": 0, "found": 0}

    def wikidata_backlog(items, until):
        backlog = [a for a in items if (players.get(a["id"]) or [""] * 6)[5:6] == ["db"]]
        for begin in range(0, len(backlog), 50):
            if elapsed() > until:
                break
            group = backlog[begin:begin + 50]
            try:
                extra = wikidata_photos(group)
            except SourceDown as error:
                log(f"  ✗ ويكيداتا: {error}")
                break
            with lock:
                for athlete in group:
                    entry = players.get(athlete["id"])
                    if not entry or entry[0]:
                        continue
                    if athlete["id"] in extra:
                        players[athlete["id"]] = keep_name(entry, [extra[athlete["id"]], athlete["nat"], "",
                                                                   athlete["pos"], stamp])
                    elif len(entry) > 5 and entry[5] == "db":
                        entry[5] = "dw"
                save(out, players)
            wd_stats["asked"] += len(group)
            wd_stats["found"] += len(extra)
            log(f"  ويكيداتا للمنتظرين: سُئل {wd_stats['asked']} ووجد {wd_stats['found']}")

    # لاعبو مباريات اليوم وغد أولاً، قبل الجدد من بقية الفرق
    wikidata_backlog([a for a in db_queue if a["day"] <= 1], BUDGET * 0.5)

    # ١–٣) ESPN ثم ويكيبيديا، دفعة بعد دفعة بالأولوية، حتى ثلاثة أرباع الوقت
    done = found = 0
    for start in range(0, len(remaining), CHUNK):
        if elapsed() > BUDGET * 0.75:
            log("انتهى وقت ويكيبيديا لهذه الجولة")
            break
        chunk = remaining[start:start + CHUNK]
        with concurrent.futures.ThreadPoolExecutor(8) as pool:
            espn = dict(zip([a["id"] for a in chunk],
                            pool.map(lambda a: False if a.get("espn_checked") else espn_headshot(a["id"]), chunk)))
        photos = {a["id"]: "e" for a in chunk if espn[a["id"]]}
        missed = []
        try:
            photos.update(wiki_batches([a for a in chunk if a["id"] not in photos]))
            for athlete in [a for a in chunk if a["id"] not in photos]:
                if elapsed() > BUDGET * 0.75:
                    raise SourceDown("انتهى الوقت")
                # البحث طلب لكل لاعب: لمن في مباريات الأيام القريبة من الدوريات
                # الكبرى فقط، والبقية لـ TheSportsDB
                photo = wiki_search(athlete) if athlete["near"] else ""
                if photo:
                    photos[athlete["id"]] = photo
                else:
                    missed.append(athlete)
        except SourceDown as error:
            log(f"  ✗ ويكيبيديا: {error} — البقية في الجولة القادمة")
        # ثم ويكيداتا وويكيبيديا العربية لمن بقي، قبل أن يُترك لـ TheSportsDB
        # البحث بالاسم في ويكيداتا طلب لكل لاعب: لمن يلعب اليوم أو غداً فقط،
        # والبقية «db» (لم تُسأل ويكيداتا بعد) لـ TheSportsDB وللجولات القادمة
        asked_wd = set()
        urgent = [a for a in missed if a["day"] <= 1]
        if urgent:
            try:
                extra = wikidata_photos(urgent)
                asked_wd = {a["id"] for a in urgent}
                photos.update(extra)
                missed = [a for a in missed if a["id"] not in extra]
            except SourceDown as error:
                log(f"  ✗ ويكيداتا: {error}")
        with lock:
            for athlete in chunk:
                if athlete["id"] in photos:
                    players[athlete["id"]] = with_name(players.get(athlete["id"]),
                                                       [photos[athlete["id"]], athlete["nat"], "", athlete["pos"], stamp],
                                                       (bulk.get(athlete["id"]) or ["", ""])[1])
            for athlete in missed:
                marker = "dw" if athlete["id"] in asked_wd else "db"
                players[athlete["id"]] = with_name(players.get(athlete["id"]),
                                                   ["", athlete["nat"], "", athlete["pos"], stamp, marker],
                                                   (bulk.get(athlete["id"]) or ["", ""])[1])
            recorded = len([a for a in chunk if a["id"] in photos]) + len(missed)
            save(out, players)
        for athlete in missed:
            waiting.put(athlete)
        done += recorded
        found += sum(1 for a in chunk if a["id"] in photos)
        log(f"  {done}/{len(remaining)} — بصورة {found} | TheSportsDB: سُئل {stats['asked']} ووجد {stats['found']}")
        if recorded < len(chunk):
            break

    # ثم بقية المنتظرين (ليسوا في مباريات اليوم وغد) حتى نفاد وقت ويكيداتا
    wikidata_backlog([a for a in db_queue if a["day"] > 1], BUDGET * 0.8)

    # ما بقي من الوقت لـ TheSportsDB وحده
    wiki_done.set()
    worker.join(timeout=max(0, BUDGET - elapsed()) + 30)
    log(f"TheSportsDB: سُئل عن {stats['asked']}، ووجد صور {stats['found']}")

    with lock:
        save(out, players)
        snapshot = dict(players)
    players = snapshot

    # الأسماء العربية لمن ليس له اسم عربي حقيقي، وللفرق والمدربين
    # قاموس جولة أجابت فيها ويكيداتا عن بعض السنوات فقط أصغر من المعتاد:
    # لا تُستبدل به أسماء رُكّبت بقاموس أكمل
    best = EXTRA.get("wordcount") or 0
    if len(words) > 1000 and len(words) >= best * 0.8:
        EXTRA["wordcount"] = max(best, len(words))
        clubs = wikidata_clubs(club_words)
        log(f"الأندية في ويكيداتا بأسماء عربية: {len(clubs)} | كلمات الأندية: {len(club_words)}")
        name_everyone(players, fetched, all_teams, clubs, words, club_words)
    else:
        log(f"قاموس الكلمات هذه الجولة {len(words)} كلمة (الأكمل {best}): الأسماء المركّبة كما هي")

    # الفريق يُعدّ مُراجَعاً إذا فُحص كل جدده في هذه الجولة؛ وإلا يعود في القادمة
    for team_id, ids in team_fresh.items():
        if all(i in players and players[i][4] == stamp for i in ids):
            checked[team_id] = stamp
    save(out, players)

    # كم بقي من الجدد بلا فحص: إن بقي شيء يعيد سير العمل تشغيل نفسه
    left = sum(1 for a in fresh if a["id"] not in players or players[a["id"]][4] != stamp)
    left += 1 if incomplete else 0
    with open(out + ".left", "w") as file:
        file.write(str(left))
    with_photo = sum(1 for p in players.values() if p[0])
    log(f"بقي من الجدد: {left}. المجموع {len(players)}، منهم بصورة {with_photo}")


BUNDLED = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..",
                       "KoraTimeAndroid", "app", "src", "main", "assets", "ar-names.json")


# بطولات لا يغطيها ESPN ويعرضها التطبيقان من TheSportsDB (ExtraMatches):
# يلو والمصري والإماراتي والقطري. فرق السوبر السعودي فرق دوري روشن نفسها
EXTRA_LEAGUES = ("5627", "4829", "4678", "4663")
DB_API = "https://www.thesportsdb.com/api/v1/json/123/"


def extra_league_teams():
    """أسماء فرق تلك البطولات كما يكتبها TheSportsDB، من جولتها الحالية كاملة:
    طلبان لكل بطولة، بتمهّل المصدر نفسه."""
    names = set()
    for league in EXTRA_LEAGUES:
        try:
            events = []
            for kind in ("eventsnextleague", "eventspastleague"):
                events = (json.loads(paced_fetch(f"{DB_API}{kind}.php?id={league}", db_pacer, "TheSportsDB"))
                          or {}).get("events") or []
                if events:
                    break
            if not events:
                continue
            first = events[0]
            query = urllib.parse.urlencode({"id": league, "r": first.get("intRound") or "", "s": first.get("strSeason") or ""})
            rounds = (json.loads(paced_fetch(f"{DB_API}eventsround.php?{query}", db_pacer, "TheSportsDB"))
                      or {}).get("events") or []
            for event in events + rounds:
                for key in ("strHomeTeam", "strAwayTeam"):
                    if (event.get(key) or "").strip():
                        names.add(event[key].strip())
        except (SourceDown, ValueError, AttributeError) as error:
            log(f"  ✗ فرق البطولة {league}: {error}")
    return sorted(names)


def name_everyone(players, fetched, teams, clubs, words, club_words):
    """أسماء عربية مركّبة لكل لاعب وفريق ومدرب بلا اسم عربي حقيقي، كما يعرض
    365 كل الأسماء بالعربية. تُحفظ منفصلة (arnames وteamnames) فلا تُحسب اسماً
    حقيقياً: يحلّ محلها الحقيقي متى وُجد، ويضعها shards.py في ملفات التطبيق."""
    generated = EXTRA.setdefault("arnames", {})
    count = 0
    for _, athletes in fetched:
        for athlete in athletes:
            entry = players.get(athlete["id"])
            if entry is None:
                continue
            if len(entry) > 6 and entry[6]:
                generated.pop(athlete["id"], None)
                continue
            name = arabic.arabize(athlete["name"], athlete["nat"], words)
            if name:
                generated[athlete["id"]] = name
                count += 1
    # المدربون بلا اسم عربي: [عربي، إنجليزي، صورة، جنسية، يوم الفحص]
    coaches = 0
    for coach in (EXTRA.get("coaches") or {}).values():
        if isinstance(coach, list) and len(coach) > 3 and not coach[0] and coach[1]:
            coach[0] = arabic.arabize(coach[1], coach[3], words)
            coaches += 1 if coach[0] else 0
    # الفرق: ما في قاموس التطبيق المضمَّن يبقى له، والبقية من ويكيداتا أو كلمة كلمة
    try:
        bundled = {arabic.app_key(k) for k in (json.load(open(BUNDLED)).get("teams") or {})}
    except (OSError, ValueError):
        bundled = set()
    names = EXTRA.setdefault("teamnames", {})
    known = composed = 0
    extra = extra_league_teams()
    log(f"  فرق يلو والمصري والإماراتي والقطري من TheSportsDB: {len(extra)}")
    for _, _, team_name in list(teams) + [("", "", name) for name in extra]:
        if not team_name or arabic.app_key(team_name) in bundled:
            continue
        hit = arabic.club_name(team_name, clubs)
        name = hit or arabic.team_arabic(team_name, clubs, club_words, words)
        if name:
            names[team_name] = name
            known += 1 if hit else 0
            composed += 0 if hit else 1
    log(f"  أسماء مركّبة: لاعبون {count} | مدربون {coaches} | فرق من ويكيداتا {known} ومركّبة {composed} "
        f"(وفي قاموس التطبيق {len(bundled)})")


# ما في الملف غير اللاعبين (المدربون والملاعب والقنوات من team_data.py)، يُحفظ كما هو
EXTRA = {}


def load(path):
    try:
        doc = json.load(open(path)) or {}
    except (OSError, ValueError):
        return {}
    if not isinstance(doc, dict):
        return {}
    EXTRA.clear()
    EXTRA.update({k: v for k, v in doc.items() if k not in ("v", "updated", "players")})
    return doc.get("players") or {}


def keep_name(old, entry):
    """يبقي الاسم العربي (الخانة السابعة) عند تحديث صورة لاعب."""
    if old and len(old) > 6:
        while len(entry) < 6:
            entry.append("")
        entry.append(old[6])
    return entry


def save(path, players):
    # الأسماء المحفوظة من قبل أيضاً، لا الجديدة وحدها
    for row in players.values():
        if isinstance(row, list) and len(row) > 6 and isinstance(row[6], str) and "(" in row[6]:
            row[6] = without_note(row[6])
    data = {**EXTRA, "v": 1, "updated": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%MZ"),
            "players": players}
    with open(path + ".tmp", "w") as file:
        json.dump(data, file, ensure_ascii=False, separators=(",", ":"))
    os.replace(path + ".tmp", path)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    collect(sys.argv[1], sys.argv[2])
