#!/usr/bin/env python3
"""
ما تعرضه صفحة المباراة كما في 365 ولا يرسله ESPN، مُعدّاً مسبقاً في ملف
اللاعبين نفسه (players.json) بجانب الصور:

  coaches  مدرب كل فريق الآن: {"<ESPN team id>": [اسم عربي, اسم إنجليزي, صورة, جنسية, يوم الفحص]}
           من ويكيبيديا (صفحة النادي) ثم Wikidata: «المدرب الرئيسي» (P286) بلا تاريخ نهاية.
           ESPN يرسل مدرباً قديماً (أرسين فينغر لأرسنال)، فلا نأخذه منه.
  venues   الملاعب: {"<ESPN venue id>": [اسم عربي, السعة, البلد بالعربية, يوم الفحص]}
  tv       القنوات الناقلة في المنطقة العربية لكل بطولة: {"<slug>": "..."}
  names    في كل لاعب، الخانة السابعة: اسمه في ويكيبيديا العربية ("" لم يوجد).

كل مصدر بطلب في الثانية على الأقل، وبما يطلبه من انتظار.

الاستعمال: team_data.py <الملف الحالي> <ملف الناتج>
"""

import datetime
import hashlib
import json
import os
import sys
import time
import urllib.parse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import player_photos as pp  # noqa: E402

WIKIDATA = "https://www.wikidata.org/w/api.php?"
BUDGET = float(os.environ.get("BUDGET_MINUTES", "12")) * 60
START = time.time()
RECHECK_DAYS = 7
wikidata_pacer = pp.Pacer(1.0, 6.0)

# القناة الناقلة في المنطقة العربية، لما نعرفه يقيناً من البطولات.
# ما ليس هنا لا يظهر له سطر «قنوات تلفزيون».
TV = {
    "ksa.1": "ثمانية",
    "eng.1": "beIN SPORTS",
    "esp.1": "beIN SPORTS",
    "fra.1": "beIN SPORTS",
    "uefa.champions": "beIN SPORTS",
    "uefa.europa": "beIN SPORTS",
    "uefa.europa.conf": "beIN SPORTS",
    "uefa.super_cup": "beIN SPORTS",
    "fifa.world": "beIN SPORTS",
}

STADIUM_WORDS = ("stadium", "arena", "ground", "venue", "park", "sports", "football", "soccer", "multi-purpose")
CLUB_WORDS = ("football club", "soccer club", "association football", "football team", "soccer team", "sports club")


def elapsed():
    return time.time() - START


def wiki(params):
    body = pp.paced_fetch(pp.WIKI + urllib.parse.urlencode({"format": "json", **params}), pp.wiki_pacer, "Wikipedia")
    try:
        return json.loads(body)
    except ValueError:
        raise pp.SourceDown("Wikipedia: ردّ غير مفهوم")


def wikidata(ids, props, languages="ar|en"):
    """كيانات Wikidata، خمسون في الطلب."""
    result = {}
    ids = [i for i in dict.fromkeys(ids) if i]
    for start in range(0, len(ids), 50):
        query = urllib.parse.urlencode({
            "action": "wbgetentities", "format": "json", "ids": "|".join(ids[start:start + 50]),
            "props": props, "languages": languages,
        })
        body = pp.paced_fetch(WIKIDATA + query, wikidata_pacer, "Wikidata")
        try:
            result.update((json.loads(body) or {}).get("entities") or {})
        except ValueError:
            raise pp.SourceDown("Wikidata: ردّ غير مفهوم")
    return result


def label(entity, lang):
    return (((entity or {}).get("labels") or {}).get(lang) or {}).get("value") or ""


def claim_ids(entity, prop):
    """قيم خاصية تشير إلى كيانات، بلا المهجور، ومع تاريخ البداية والنهاية."""
    out = []
    for statement in ((entity or {}).get("claims") or {}).get(prop, []):
        if statement.get("rank") == "deprecated":
            continue
        value = ((statement.get("mainsnak") or {}).get("datavalue") or {}).get("value")
        if not isinstance(value, dict) or not value.get("id"):
            continue
        qualifiers = statement.get("qualifiers") or {}

        def when(key):
            for snak in qualifiers.get(key, []):
                time_value = ((snak.get("datavalue") or {}).get("value") or {}).get("time")
                if time_value:
                    return time_value
            return None
        out.append((value["id"], when("P580"), when("P582"), statement.get("rank") == "preferred"))
    return out


def claim_value(entity, prop):
    for statement in ((entity or {}).get("claims") or {}).get(prop, []):
        if statement.get("rank") == "deprecated":
            continue
        value = ((statement.get("mainsnak") or {}).get("datavalue") or {}).get("value")
        if value is not None:
            return value
    return None


def commons_thumb(filename, width=330):
    """رابط مصغّرة مباشرة من ويكيميديا لملف في كومنز."""
    name = filename.replace(" ", "_")
    digest = hashlib.md5(name.encode("utf-8")).hexdigest()
    quoted = urllib.parse.quote(name)
    suffix = ".png" if name.lower().endswith((".svg", ".tif", ".tiff")) else ""
    return (f"https://upload.wikimedia.org/wikipedia/commons/thumb/{digest[0]}/{digest[:2]}/"
            f"{quoted}/{width}px-{quoted}{suffix}")


def arabic_title(raw):
    """«محمد كنو (لاعب كرة قدم)» ← «محمد كنو»."""
    text = (raw or "").split(" (")[0].strip()
    return text


# ————— الأسماء العربية للاعبين —————

def arabic_names(pairs):
    """[(لاعب، عنوان)] ← {id: الاسم العربي}، بشرط أن تكون الصفحة صفحة لاعب كرة بجنسيته."""
    data = wiki({
        "action": "query", "redirects": 1, "prop": "langlinks|description|pageprops",
        "lllang": "ar", "lllimit": "max", "ppprop": "disambiguation",
        "titles": "|".join(title for _, title in pairs),
    })
    found = data.get("query") or {}
    renamed = {item["from"]: item["to"] for item in found.get("normalized", [])}
    redirected = {item["from"]: item["to"] for item in found.get("redirects", [])}
    pages = {page.get("title"): page for page in (found.get("pages") or {}).values()}
    result = {}
    for athlete, asked in pairs:
        if athlete["id"] in result:
            continue
        title = redirected.get(renamed.get(asked, asked), renamed.get(asked, asked))
        page = pages.get(title)
        if not page or "missing" in page or "pageprops" in page:
            continue
        if not pp.plausible(page.get("description"), athlete["nat"]):
            continue
        links = page.get("langlinks") or []
        name = arabic_title(links[0].get("*") or links[0].get("title")) if links else ""
        result[athlete["id"]] = name
    return result


def fill_names(players, athletes):
    """الخانة السابعة لكل لاعب لم تُملأ: الاسم العربي أو "" (فُحص ولا اسم)."""
    todo = [a for a in athletes if a["id"] in players and len(players[a["id"]]) < 7]
    log_every = 500
    done = 0
    for start in range(0, len(todo), 50):
        if elapsed() > BUDGET * 0.6:
            pp.log("  وقت الأسماء انتهى، البقية في الجولة القادمة")
            break
        group = todo[start:start + 50]
        try:
            names = arabic_names([(a, a["name"]) for a in group])
            rest = [a for a in group if a["id"] not in names]
            pairs = [(a, t) for a in rest for t in pp.title_variants(a)]
            for i in range(0, len(pairs), 50):
                names.update(arabic_names(pairs[i:i + 50]))
        except pp.SourceDown as error:
            pp.log(f"  ✗ الأسماء: {error}")
            break
        for athlete in group:
            entry = players[athlete["id"]]
            while len(entry) < 6:
                entry.append("")
            entry.append(names.get(athlete["id"], ""))
        done += len(group)
        if done % log_every < 50:
            pp.log(f"  الأسماء: {done}/{len(todo)}")
    pp.log(f"الأسماء العربية: فُحص {done} من {len(todo)}")


# ————— المدربون —————

def club_page(team_name):
    """صفحة النادي (أو المنتخب) في ويكيبيديا: (العنوان، رقم Wikidata) أو None."""
    national = team_name.strip().lower() in pp.DEMONYMS
    search = f"{team_name} national football team" if national else f"{team_name} football club"
    data = wiki({
        "action": "query", "generator": "search", "gsrsearch": search, "gsrlimit": 3,
        "gsrnamespace": 0, "prop": "description|pageprops", "ppprop": "wikibase_item",
    })
    pages = sorted(((data.get("query") or {}).get("pages") or {}).values(), key=lambda p: p.get("index", 99))
    want = pp.tokens(team_name) - {"fc", "cf", "sc", "club", "al", "afc"}
    for page in pages:
        description = (page.get("description") or "").lower()
        if not any(word in description for word in CLUB_WORDS):
            continue
        if national != ("national" in description):
            continue
        if want and not want & pp.tokens(page.get("title")):
            continue
        item = (page.get("pageprops") or {}).get("wikibase_item")
        if item:
            return page.get("title"), item
    return None


def current_coach(entity):
    """المدرب الحالي: بلا تاريخ نهاية، والأحدث بداية، والمفضّل أولاً."""
    candidates = [c for c in claim_ids(entity, "P286") if not c[2]]
    if not candidates:
        return None
    candidates.sort(key=lambda c: (c[3], c[1] or ""), reverse=True)
    return candidates[0][0]


def fill_coaches(doc, teams, stamp, recheck):
    coaches = doc.setdefault("coaches", {})
    clubs = doc.setdefault("clubs", {})   # {team id: [Wikidata id, يوم الفحص]} لئلا نبحث كل جولة
    todo = [t for t in teams if (coaches.get(t[1]) or [None] * 5)[4] is None
            or coaches[t[1]][4] < recheck]
    pp.log(f"فرق تحتاج مدرّباً: {len(todo)}")
    for start in range(0, len(todo), 50):
        if elapsed() > BUDGET * 0.9:
            pp.log("  وقت المدربين انتهى، البقية في الجولة القادمة")
            break
        group = todo[start:start + 50]
        try:
            for _, team_id, team_name in group:
                if team_id not in clubs or clubs[team_id][1] < recheck:
                    page = club_page(team_name)
                    clubs[team_id] = [page[1] if page else "", stamp]
            items = {t[1]: clubs[t[1]][0] for t in group if clubs.get(t[1], [""])[0]}
            entities = wikidata(list(items.values()), "claims")
            coach_of = {team_id: current_coach(entities.get(q)) for team_id, q in items.items()}
            people = wikidata([c for c in coach_of.values() if c], "labels|claims")
            countries = wikidata([c[0] for p in people.values() for c in claim_ids(p, "P27")[:1]], "labels", "en")
        except pp.SourceDown as error:
            pp.log(f"  ✗ المدربون: {error}")
            break
        for _, team_id, _ in group:
            person = people.get(coach_of.get(team_id) or "")
            if not person:
                coaches[team_id] = ["", "", "", "", stamp]
                continue
            image = claim_value(person, "P18")
            citizenship = claim_ids(person, "P27")
            country = label(countries.get(citizenship[0][0]), "en") if citizenship else ""
            coaches[team_id] = [
                label(person, "ar"), label(person, "en"),
                commons_thumb(image) if isinstance(image, str) else "", country, stamp,
            ]
    found = sum(1 for c in coaches.values() if c[0] or c[1])
    pp.log(f"المدربون: {found} من {len(coaches)} فريقاً")


# ————— الملاعب —————

def window_venues():
    today = datetime.datetime.now(datetime.timezone.utc).date()
    venues = {}
    for offset in pp.WINDOW:
        day = (today + datetime.timedelta(days=offset)).strftime("%Y%m%d")
        data = pp.fetch_json(f"{pp.ESPN}/scorepanel?dates={day}") or {}
        for score in data.get("scores", []):
            for event in score.get("events", []):
                for competition in event.get("competitions", []):
                    venue = competition.get("venue") or {}
                    if venue.get("id") and venue.get("fullName"):
                        venues[str(venue["id"])] = venue["fullName"]
    return venues


def fill_venues(doc, stamp, recheck):
    stored = doc.setdefault("venues", {})
    todo = [(vid, name) for vid, name in window_venues().items()
            if vid not in stored or stored[vid][3] < recheck]
    pp.log(f"ملاعب للفحص: {len(todo)}")
    for start in range(0, len(todo), 50):
        group = todo[start:start + 50]
        try:
            data = wiki({
                "action": "query", "redirects": 1, "prop": "langlinks|description|pageprops",
                "lllang": "ar", "lllimit": "max", "ppprop": "wikibase_item|disambiguation",
                "titles": "|".join(name for _, name in group),
            })
            found = data.get("query") or {}
            renamed = {item["from"]: item["to"] for item in found.get("normalized", [])}
            redirected = {item["from"]: item["to"] for item in found.get("redirects", [])}
            pages = {page.get("title"): page for page in (found.get("pages") or {}).values()}
            matched = {}
            for vid, name in group:
                title = redirected.get(renamed.get(name, name), renamed.get(name, name))
                page = pages.get(title) or {}
                props = page.get("pageprops") or {}
                description = (page.get("description") or "").lower()
                if "missing" in page or "disambiguation" in props or not any(w in description for w in STADIUM_WORDS):
                    continue
                links = page.get("langlinks") or []
                matched[vid] = (arabic_title(links[0].get("*")) if links else "", props.get("wikibase_item"))
            entities = wikidata([m[1] for m in matched.values()], "claims")
            countries = wikidata([c[0] for e in entities.values() for c in claim_ids(e, "P17")[:1]], "labels", "ar")
        except pp.SourceDown as error:
            pp.log(f"  ✗ الملاعب: {error}")
            break
        for vid, _ in group:
            if vid not in matched:
                stored[vid] = ["", 0, "", stamp]
                continue
            arabic, item = matched[vid]
            entity = entities.get(item or "")
            capacity = claim_value(entity, "P1083")
            try:
                capacity = int(float(str((capacity or {}).get("amount", "0")).lstrip("+")))
            except (ValueError, AttributeError):
                capacity = 0
            country = claim_ids(entity, "P17")
            stored[vid] = [arabic, capacity, label(countries.get(country[0][0]), "ar") if country else "", stamp]
    pp.log(f"الملاعب: {sum(1 for v in stored.values() if v[0] or v[1])} من {len(stored)}")


# ————— التشغيل —————

def main(base, out):
    try:
        doc = json.load(open(base)) or {}
    except (OSError, ValueError):
        doc = {}
    players = doc.setdefault("players", {})
    today = datetime.datetime.now(datetime.timezone.utc).date()
    stamp = today.strftime("%Y%m%d")
    recheck = (today - datetime.timedelta(days=RECHECK_DAYS)).strftime("%Y%m%d")
    doc["tv"] = TV

    near = pp.window_teams()
    big = sorted((t for t in near if t[0] in pp.LEAGUES), key=lambda t: pp.LEAGUES.index(t[0]))
    other = [t for t in near if t[0] not in pp.LEAGUES and not pp.SKIP_SLUGS.search(t[0])]
    teams, seen = [], set()
    for entry in big + other + [t for slug in pp.LEAGUES for t in pp.league_teams(slug)]:
        if entry[1] not in seen:
            seen.add(entry[1])
            teams.append(entry)
    pp.log(f"فرق: {len(teams)}")

    try:
        fill_venues(doc, stamp, recheck)
    except Exception as error:  # الملاعب إضافة: لا توقف البقية
        pp.log(f"  ✗ الملاعب: {error}")
    fill_coaches(doc, teams, stamp, recheck)

    # الأسماء: لاعبو الفرق بالترتيب نفسه، من قوائم ESPN
    athletes, seen_players = [], set()
    for slug, team_id, team_name in teams:
        if elapsed() > BUDGET * 0.35 or len(athletes) > 6000:
            break
        for athlete in pp.roster(slug, team_id, team_name, slug in pp.LEAGUES):
            if athlete["id"] not in seen_players:
                seen_players.add(athlete["id"])
                athletes.append(athlete)
    fill_names(players, athletes)

    doc["v"] = 1
    doc["updated"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%MZ")
    with open(out + ".tmp", "w") as file:
        json.dump(doc, file, ensure_ascii=False, separators=(",", ":"))
    os.replace(out + ".tmp", out)
    named = sum(1 for p in players.values() if len(p) > 6 and p[6])
    pp.log(f"بأسماء عربية: {named} من {len(players)} لاعباً")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
