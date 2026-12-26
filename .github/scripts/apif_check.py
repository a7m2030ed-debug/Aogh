"""فحص تغطية صور API-Football في كل الدوريات قبل الاعتماد عليه أو الاشتراك فيه.

بمفتاح الحساب المجاني (APIFOOTBALL_KEY، ١٠٠ طلب في اليوم): كل الدوريات من
طلب واحد (ومعها هل عندهم بيانات لاعبين لكل دوري)، ثم عيّنة لاعبين من كل
دوري بطلب واحد لكل دوري، وتُحمَّل صورهم من خادم الصور (لا يُحسب من
الطلبات) وتُفرَّق الصورة الحقيقية عن الافتراضية (نفس الملف لأكثر من لاعب).
الحصة اليومية لا تكفي كل الدوريات في يوم، فالحالة تُحفظ (apif-check.json)
وكل تشغيل يكمل من حيث توقف سابقه، بلا تجاوز لما يسمح به الخادم.

لا يطبع شيئاً من بيانات الحساب غير الخطة وعدد الطلبات.

python3 apif_check.py state.json
"""
import collections
import datetime
import hashlib
import json
import os
import re
import sys
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request

API = "https://v3.football.api-sports.io/"
ESPN = "https://site.api.espn.com/apis/site/v2/sports/soccer"
SHARD = "https://github.com/{}/releases/download/data/players-{:02d}.json"
UA = "KoraTime/1.0 (football app)"
KEY = os.environ.get("APIFOOTBALL_KEY", "").strip()
REPO = os.environ.get("GITHUB_REPOSITORY", "a7m2030ed-debug/Aogh")
SUMMARY = os.environ.get("GITHUB_STEP_SUMMARY")
RESERVE = 3

# أولاً: دوريات نعرضها ونهتم بها (رقمها عندهم، والدولة، والاسم، ودوري ESPN للمقارنة)
FIRST = [
    (307, "Saudi-Arabia", "دوري روشن السعودي", "ksa.1"),
    (308, "Saudi-Arabia", "دوري يلو", None),
    (197, "Greece", "الدوري اليوناني", "gre.1"),
    (233, "Egypt", "الدوري المصري", None),
    (301, "United-Arab-Emirates", "الدوري الإماراتي", None),
    (305, "Qatar", "الدوري القطري", None),
    (39, "England", "الدوري الإنجليزي", "eng.1"),
    (140, "Spain", "الدوري الإسباني", "esp.1"),
    (135, "Italy", "الدوري الإيطالي", "ita.1"),
    (78, "Germany", "الدوري الألماني", "ger.1"),
    (61, "France", "الدوري الفرنسي", "fra.1"),
]
# ثم دوريات هذه الدول، ثم كل ما بقي
COUNTRIES = ["Saudi-Arabia", "Egypt", "United-Arab-Emirates", "Qatar", "Morocco", "Tunisia", "Algeria",
             "Kuwait", "Bahrain", "Oman", "Jordan", "Iraq", "England", "Spain", "Italy", "Germany", "France",
             "Portugal", "Netherlands", "Turkey", "Greece", "Belgium", "Scotland", "Brazil", "Argentina", "USA"]
SKIP = re.compile(r"women|femin|\bu1\d|\bu2\d|youth|junior|primavera", re.I)
# الخمسة الذين لم نجد صورهم في أي مصدر (أولمبياكوس وإيك)
MISSING_TEAMS = ["Olympiakos", "AEK Athens"]
MISSING = ["roca", "scipioni", "sa", "pilios", "relvas"]


class Stop(Exception):
    pass


def log(*args):
    print(*args, flush=True)


def fold(text):
    text = unicodedata.normalize("NFD", text or "")
    text = "".join(c for c in text if not unicodedata.combining(c)).lower()
    return re.sub(r"[^a-z0-9]+", " ", text).strip()


class Api:
    """طلبات API-Football بالفاصل الذي يحدده الخادم في كل رد، وبلا تجاوز للحصة."""

    def __init__(self):
        self.gap = 7.0        # الخطة المجانية ١٠ طلبات في الدقيقة؛ يُضبط من ترويسة الرد
        self.last = 0.0
        self.used = 0
        self.budget = 0

    def get(self, path, counted=True, **params):
        if counted and self.used >= self.budget:
            raise Stop("حصة")
        for _ in range(3):
            wait = self.last + self.gap - time.time()
            if wait > 0:
                time.sleep(wait)
            url = API + path + ("?" + urllib.parse.urlencode(params) if params else "")
            request = urllib.request.Request(url, headers={"x-apisports-key": KEY, "User-Agent": UA})
            try:
                with urllib.request.urlopen(request, timeout=30) as response:
                    status, headers, body = response.status, response.headers, response.read()
            except urllib.error.HTTPError as error:
                status, headers, body = error.code, error.headers, error.read()
            except Exception as error:
                raise Stop(f"{path}: {error}")
            self.last = time.time()
            if counted:
                self.used += 1
            per_minute = (headers or {}).get("X-RateLimit-Limit")
            if per_minute and per_minute.isdigit() and int(per_minute) > 0:
                self.gap = max(60 / int(per_minute) + 0.5, 1.0)
            if status == 429:
                pause = (headers or {}).get("Retry-After") or "60"
                time.sleep(min(int(pause) if pause.isdigit() else 60, 120))
                continue
            if status != 200:
                raise Stop(f"{path}: HTTP {status}")
            doc = json.loads(body)
            errors = doc.get("errors")
            if errors:
                text = json.dumps(errors, ensure_ascii=False)
                if "rateLimit" in text:
                    time.sleep(61)
                    continue
                if "request limit" in text.lower() or "requests" in (errors if isinstance(errors, dict) else {}):
                    raise Stop("حصة")
                raise Stop(f"{path}: {text}")
            return doc
        raise Stop(f"{path}: الخادم يطلب التمهّل")


def image(url):
    """بصمة ملف صورة اللاعب، أو "" إن لم تُحمَّل."""
    for _ in range(3):
        time.sleep(0.4)
        try:
            request = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(request, timeout=20) as response:
                return hashlib.md5(response.read()).hexdigest()
        except urllib.error.HTTPError as error:
            if error.code == 429:
                pause = error.headers.get("Retry-After") or "30"
                time.sleep(min(int(pause) if pause.isdigit() else 30, 120))
                continue
            return ""
        except Exception:
            return ""
    return ""


def our_coverage(slug):
    """كم لاعباً من فرق دوري ESPN له صورة عندنا الآن."""
    def get(url):
        return json.load(urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=30))
    try:
        items = get(f"{ESPN}/{slug}/teams")["sports"][0]["leagues"][0]["teams"]
    except Exception:
        return None
    shards, total, photos = {}, 0, 0
    for item in items:
        team_id = item["team"]["id"]
        try:
            roster = get(f"{ESPN}/{slug}/teams/{team_id}/roster")
        except Exception:
            continue
        number = int(team_id) % 64
        if number not in shards:
            try:
                shards[number] = get(SHARD.format(REPO, number))["players"]
            except Exception:
                shards[number] = {}
        for athlete in roster.get("athletes", []):
            total += 1
            row = shards[number].get(str(athlete.get("id")), [])
            photos += bool(row and row[0])
    return total, photos


def order(leagues):
    """الدوريات المهمة أولاً، ثم دوريات الدول المهمة، ثم البقية."""
    first = {league_id: index for index, (league_id, *_rest) in enumerate(FIRST)}

    def rank(item):
        league_id, info = item
        league_id = int(league_id)
        if league_id in first:
            return (0, first[league_id], 0)
        country = COUNTRIES.index(info["country"]) if info["country"] in COUNTRIES else len(COUNTRIES)
        return (1 if country < len(COUNTRIES) else 2, country, league_id)
    return [league_id for league_id, _ in sorted(leagues.items(), key=rank)]


def sample(api, state, league_id, info):
    """عيّنة لاعبي دوري بطلب واحد: الموسم الحالي، أو أحدث موسم تسمح به الخطة."""
    season = state.get("season_cap") and min(info["season"], state["season_cap"]) or info["season"]
    try:
        doc = api.get("players", league=league_id, season=season)
    except Stop as error:
        allowed = re.findall(r"(20\d\d)", str(error))
        if str(error) == "حصة" or not allowed:
            raise
        state["season_cap"] = int(max(allowed))
        doc = api.get("players", league=league_id, season=min(info["season"], state["season_cap"]))
    return [(item.get("player") or {}).get("photo") or "" for item in doc.get("response") or []]


def report(state, api, plan):
    leagues = state["leagues"]
    hashes = collections.Counter(h for info in leagues.values() for h in info.get("hashes", []) if h)
    blank = {h for h, count in hashes.items() if count > 1}

    def real(info):
        return sum(1 for h in info.get("hashes", []) if h and h not in blank)

    sampled = [info for info in leagues.values() if "hashes" in info]
    no_data = [info for info in leagues.values() if not info["players"]]
    waiting = [info for info in leagues.values() if info["players"] and "hashes" not in info]
    players = sum(len(info["hashes"]) for info in sampled)
    photos = sum(real(info) for info in sampled)
    bands = collections.Counter()
    for info in sampled:
        if not info["hashes"]:
            bands["empty"] += 1
            continue
        share = real(info) / len(info["hashes"])
        bands["90" if share >= 0.9 else "70" if share >= 0.7 else "40" if share >= 0.4 else "0"] += 1
    days = -(-len(waiting) // (100 - RESERVE - 1)) if waiting else 0
    lines = [
        f"**الخطة:** {plan} — طلبات هذا التشغيل: {api.used}",
        "",
        f"**كل الدوريات عندهم:** {len(leagues)} دورياً للرجال | بلا بيانات لاعبين: {len(no_data)} | "
        f"فُحصت: {len(sampled)} | باقي: {len(waiting)}" + (f" (نحو {days} يوم بالحصة المجانية)" if days else ""),
        f"**في العيّنات:** {players} لاعباً، منهم بصورة حقيقية {photos}"
        + (f" ({100 * photos / players:.0f}%)" if players else ""),
        f"**الدوريات حسب نسبة الصور:** ٩٠٪ فأكثر: {bands['90']} | ٧٠–٨٩٪: {bands['70']} | "
        f"٤٠–٦٩٪: {bands['40']} | أقل من ٤٠٪: {bands['0']}"
        + (f" | عيّنة فارغة: {bands['empty']}" if bands["empty"] else ""),
        "",
        "| الدوري | اللاعبون في العيّنة | بصورة حقيقية | النسبة |",
        "|---|---|---|---|",
    ]
    for league_id, _country, label, _slug in FIRST:
        info = leagues.get(str(league_id))
        if not info:
            lines.append(f"| {label} | – | – | ليس في قائمتهم الحالية |")
            continue
        label = f"{label} ({info['name']}، {info['country']})"
        if not info["players"]:
            lines.append(f"| {label} | – | – | بلا بيانات لاعبين عندهم |")
        elif "hashes" in info:
            count = len(info["hashes"])
            lines.append(f"| {label} | {count} | {real(info)} | {100 * real(info) / max(count, 1):.0f}% |")
        else:
            lines.append(f"| {label} | – | – | لم يُفحص بعد |")
    worst = sorted((info for info in sampled if info["hashes"]), key=lambda i: real(i) / len(i["hashes"]))[:10]
    if worst:
        lines += ["", "**أقل الدوريات صوراً في العيّنات:** " + "، ".join(
            f"{i['name']} ({i['country']}) {100 * real(i) / len(i['hashes']):.0f}%" for i in worst)]
    if state.get("ours"):
        lines += ["", "**ما عندنا الآن في نفس الدوري (كل لاعبي فرقه في ESPN):**"]
        lines += [f"- {label}: {value}" for label, value in state["ours"].items()]
    if state.get("missing") is not None:
        lines += ["", "**الخمسة الذين لم نجد صورهم في أي مصدر:**"]
        lines += [f"- {name}: {'صورة حقيقية' if h and h not in blank else 'بلا صورة'}"
                  for name, h in state["missing"].items()] or ["- لم يظهروا في قوائم أولمبياكوس وإيك عندهم"]
    text = "\n".join(lines)
    log(text)
    if SUMMARY:
        open(SUMMARY, "a").write(text + "\n")


def main(path):
    if not KEY:
        log("لا يوجد مفتاح APIFOOTBALL_KEY في أسرار المستودع: الفحص لم يبدأ.")
        if SUMMARY:
            open(SUMMARY, "a").write("لا يوجد مفتاح `APIFOOTBALL_KEY` بعد: الفحص لم يبدأ.\n")
        return
    try:
        state = json.load(open(path))
    except (OSError, ValueError):
        state = {}
    state.setdefault("leagues", {})
    today = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%d")

    api = Api()
    status = api.get("status", counted=False).get("response") or {}
    plan = (status.get("subscription") or {}).get("plan", "?")
    requests = status.get("requests") or {}
    left = int(requests.get("limit_day") or 0) - int(requests.get("current") or 0)
    api.budget = max(left - RESERVE, 0)
    log(f"الخطة: {plan} | المتبقي اليوم: {left} طلباً، يستعمل الفحص حتى {api.budget}")

    try:
        # ١) كل الدوريات الحالية بطلب واحد (مرة في اليوم)
        if state.get("listed") != today:
            for item in api.get("leagues", current="true").get("response") or []:
                league = item.get("league") or {}
                country = (item.get("country") or {}).get("name") or ""
                season = next((s for s in item.get("seasons") or [] if s.get("current")), None)
                if not season or league.get("type") != "League" or SKIP.search(league.get("name") or ""):
                    continue
                old = state["leagues"].get(str(league["id"]), {})
                old.update({"name": league.get("name"), "country": country, "season": season.get("year"),
                            "players": bool((season.get("coverage") or {}).get("players"))})
                state["leagues"][str(league["id"])] = old
            state["listed"] = today
            json.dump(state, open(path, "w"))

        # ٢) الخمسة الناقصون: قائمتا أولمبياكوس وإيك (بلا موسم)
        if state.get("missing") is None:
            found = {}
            for name in MISSING_TEAMS:
                teams = api.get("teams", search=name).get("response") or []
                team = next((t["team"] for t in teams if (t.get("team") or {}).get("country") == "Greece"), None)
                if not team:
                    continue
                squad = (api.get("players/squads", team=team["id"]).get("response") or [{}])[0].get("players") or []
                for player in squad:
                    if fold(player.get("name")).split(" ")[-1] in MISSING:
                        found[player.get("name")] = image(player["photo"]) if player.get("photo") else ""
            state["missing"] = found
            json.dump(state, open(path, "w"))

        # ٣) عيّنة من كل دوري بالترتيب، حتى تنتهي حصة اليوم
        for league_id in order(state["leagues"]):
            info = state["leagues"][league_id]
            if not info["players"] or "hashes" in info:
                continue
            photos = sample(api, state, league_id, info)
            info["hashes"] = [image(url) if url else "" for url in photos]
            json.dump(state, open(path, "w"))
    except Stop as error:
        if str(error) != "حصة":
            log(f"✗ توقف: {error}")

    # ٤) ما عندنا الآن في الدوريات الكبرى (ESPN، بلا طلبات من API-Football)
    if not state.get("ours"):
        state["ours"] = {}
        for _id, _country, label, slug in FIRST:
            if slug:
                ours = our_coverage(slug)
                if ours:
                    state["ours"][label] = f"{ours[1]} من {ours[0]} لاعباً بصورة ({100 * ours[1] / max(ours[0], 1):.0f}%)"
    json.dump(state, open(path, "w"))
    report(state, api, plan)
    left = sum(1 for info in state["leagues"].values() if info["players"] and "hashes" not in info)
    open(path + ".left", "w").write(str(left))


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
