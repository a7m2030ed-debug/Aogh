#!/usr/bin/env python3
"""
صور اللاعبين وجنسياتهم ومراكزهم، مُعدّة مسبقاً لكل التطبيقات.

التشكيلة تطلب أربعين لاعباً دفعة واحدة، ومصدر الصور المجاني لا يقبل أكثر من
نحو ثلاثين طلباً في الدقيقة من الجهاز الواحد ثم يوقفه دقيقتين. فلو سأل كل
جوال وحده لظهرت نصف الصور فقط. هنا يسأل GitHub ببطء وبالترتيب، مرة واحدة
لكل لاعب، ويحفظ الجواب في ملف واحد يحمّله التطبيق بطلب واحد.

الملف: {"v": 1, "updated": "...", "players": {"<ESPN id>": [صورة, جنسية, مركز, مركز ESPN, يوم الفحص]}}
الصورة: "" لا صورة، "e" صورة ESPN برقم اللاعب، "~..." صورة TheSportsDB بعد
البادئة، وغير ذلك رابط كامل.

الاستعمال: player_photos.py <الملف الحالي> <ملف الناتج>

جهاز واحد، وطلب كل ٢٫٢ ثانية تحت حد المصدر. ما لا يتّسع له وقت الجولة
يبقى للجولة التالية.
"""

import datetime
import json
import os
import re
import sys
import time
import unicodedata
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
WINDOW = range(-2, 4)          # من أول أمس إلى بعد ثلاثة أيام
RECHECK_DAYS = 14              # من لم نجد صورته نعيد البحث عنه بعد أسبوعين
BUDGET = float(os.environ.get("BUDGET_MINUTES", "45")) * 60
START = time.time()


def log(*args):
    print(*args, flush=True)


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
    """فاصل أدنى بين طلبين لمصدر واحد."""

    def __init__(self, seconds):
        self.seconds = seconds
        self.last = 0.0

    def wait(self):
        gap = self.last + self.seconds - time.time()
        if gap > 0:
            time.sleep(gap)
        self.last = time.time()


db_pacer = Pacer(2.2)     # نحو ٢٧ طلباً في الدقيقة، تحت حد الثلاثين
wiki_pacer = Pacer(1.0)


def paced_fetch(url, pacer):
    """طلب بفاصل، وإذا ردّ «طلبات كثيرة» انتظر ما يطلبه وأعاد مرتين."""
    for _ in range(3):
        pacer.wait()
        status, headers, body = fetch(url)
        if status != 429:
            return status, body
        try:
            pause = int((headers or {}).get("Retry-After", "30"))
        except ValueError:
            pause = 30
        pause = min(max(pause, 5), 150)
        log(f"  ⏸ 429 — انتظار {pause} ثانية")
        time.sleep(pause)
    return 429, b""


class SourceDown(Exception):
    """المصدر لم يُجب (حدّ طلبات أو انقطاع): لا نسجّل اللاعب «بلا صورة»."""


def tokens(text):
    """أجزاء الاسم بلا تشكيل ولا حالة أحرف ولا شَرطات: «Al-Dawsari» = {al, dawsari}."""
    folded = unicodedata.normalize("NFD", text or "")
    folded = "".join(ch for ch in folded if not unicodedata.combining(ch)).lower()
    return {part for part in re.split(r"[^a-z0-9]+", folded) if part}


# ————— المصادر —————

def espn_headshot(athlete_id):
    status, headers, _ = fetch(ESPN_HEADSHOT.format(athlete_id), method="HEAD")
    return status == 200 and (headers.get("Content-Type") or "").startswith("image")


def sportsdb(name, team):
    """(صورة، مركز) أو None. الاسم نفسه أولاً، وإلا اسم فيه كل أجزائه، وإلا
    لاعب الفريق نفسه يشترك معه في جزء من الاسم (مثل «Gabriel» لـ«Gabriel Magalhães»)."""
    want = tokens(name)
    if not want:
        return None
    status, body = paced_fetch(DB_SEARCH + urllib.parse.quote(name), db_pacer)
    if status != 200:
        raise SourceDown(f"TheSportsDB {status}")
    try:
        players = (json.loads(body) or {}).get("player") or []
    except ValueError:
        raise SourceDown("TheSportsDB: ردّ غير مفهوم")
    players = [p for p in players if (p.get("strSport") or "").lower() == "soccer"]
    team_tokens = tokens(team)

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
    photo = found.get("strCutout") or found.get("strRender") or found.get("strThumb") or ""
    return photo.strip(), (found.get("strPosition") or "").strip()


def wikipedia(name):
    want = tokens(name)
    if not want:
        return ""
    query = urllib.parse.urlencode({
        "action": "query", "format": "json", "generator": "search",
        "gsrsearch": f"{name} footballer", "gsrlimit": 1, "gsrnamespace": 0,
        "prop": "pageimages", "piprop": "thumbnail", "pithumbsize": 256,
    })
    status, body = paced_fetch(WIKI + query, wiki_pacer)
    if status != 200:
        raise SourceDown(f"Wikipedia {status}")
    try:
        pages = ((json.loads(body).get("query") or {}).get("pages") or {})
    except ValueError:
        return ""
    page = next(iter(pages.values()), {})
    if not want <= tokens(page.get("title")):
        return ""
    return ((page.get("thumbnail") or {}).get("source") or "").strip()


# ————— من نبحث عنه —————

def window_teams():
    """فرق مباريات الأيام القريبة، والدوريات الكبرى أولاً."""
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
    return teams


def league_teams(slug):
    data = fetch_json(f"{ESPN}/{slug}/teams") or {}
    try:
        items = data["sports"][0]["leagues"][0]["teams"]
    except (KeyError, IndexError, TypeError):
        return []
    return [(slug, t["team"]["id"], t["team"].get("displayName", "")) for t in items if t.get("team", {}).get("id")]


def roster(slug, team_id):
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
        })
    return athletes


# ————— التشغيل —————

def load(path):
    try:
        return (json.load(open(path)) or {}).get("players") or {}
    except (OSError, ValueError, AttributeError):
        return {}


def collect(base, out):
    players = load(base)
    log(f"في الملف الآن: {len(players)} لاعباً")

    today = datetime.datetime.now(datetime.timezone.utc).date()
    stamp = today.strftime("%Y%m%d")
    recheck = (today - datetime.timedelta(days=RECHECK_DAYS)).strftime("%Y%m%d")

    # الترتيب: فرق الدوريات الكبرى في مباريات الأيام القريبة، ثم كل فرق
    # الدوريات الكبرى، ثم بقية فرق الأيام القريبة
    near = window_teams()
    big = [t for t in near if t[0] in LEAGUES]
    other = [t for t in near if t[0] not in LEAGUES]
    teams, seen_teams = [], set()
    for entry in big + [t for slug in LEAGUES for t in league_teams(slug)] + other:
        if entry[1] not in seen_teams:
            seen_teams.add(entry[1])
            teams.append(entry)
    log(f"فرق للفحص: {len(teams)}")

    pending, seen_players = [], set()
    for slug, team_id, team_name in teams:
        if time.time() - START > BUDGET / 3:
            log("وقت جمع القوائم انتهى، نكمل بمن جُمع")
            break
        for athlete in roster(slug, team_id):
            if athlete["id"] in seen_players:
                continue
            seen_players.add(athlete["id"])
            old = players.get(athlete["id"])
            if old:
                # الجنسية والمركز من ESPN تتحدّث بلا طلب إضافي
                old[1] = athlete["nat"] or old[1]
                old[3] = athlete["pos"] or old[3]
                if old[0] or old[4] >= recheck:
                    continue
            athlete["team"] = team_name
            pending.append(athlete)
    # قوائم لم تكتمل تعني جولة ناقصة ولو فُحص كل من جُمع
    incomplete = time.time() - START > BUDGET / 3
    log(f"لاعبون بلا صورة بعد: {len(pending)}")

    found = done = 0
    left = len(pending) + (1 if incomplete else 0)
    for athlete in pending:
        if time.time() - START > BUDGET:
            log("انتهى وقت هذه الجولة، والبقية في الجولة القادمة")
            break
        photo, position = "", ""
        try:
            if espn_headshot(athlete["id"]):
                photo = "e"
            db = sportsdb(athlete["name"], athlete["team"])
            if db:
                position = db[1]
                if not photo and db[0]:
                    photo = "~" + db[0][len(DB_PREFIX):] if db[0].startswith(DB_PREFIX) else db[0]
            if not photo:
                photo = wikipedia(athlete["name"])
        except SourceDown as error:
            # يبقى في «الباقي» فيُعاد في الجولة القادمة
            log(f"  ✗ {athlete['name']}: {error}")
            continue
        players[athlete["id"]] = [photo, athlete["nat"], position, athlete["pos"], stamp]
        done += 1
        left -= 1
        found += 1 if photo else 0
        if done % 25 == 0:
            log(f"  {done}/{len(pending)} — بصورة {found}")
            save(out, players)
    save(out, players)
    # كم بقي: إن بقي شيء يعيد سير العمل تشغيل نفسه
    with open(out + ".left", "w") as file:
        file.write(str(left))
    with_photo = sum(1 for p in players.values() if p[0])
    log(f"هذه الجولة: {done} لاعباً، وجدنا صور {found}. المجموع {len(players)}، منهم بصورة {with_photo}")


def save(path, players):
    data = {"v": 1, "updated": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%MZ"), "players": players}
    with open(path + ".tmp", "w") as file:
        json.dump(data, file, ensure_ascii=False, separators=(",", ":"))
    os.replace(path + ".tmp", path)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    collect(sys.argv[1], sys.argv[2])
