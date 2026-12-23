"""فحص تغطية صور API-Football قبل الاعتماد عليه أو الاشتراك فيه.

بمفتاح الحساب المجاني (APIFOOTBALL_KEY، ١٠٠ طلب في اليوم): يجلب لاعبي فرق
دوريات نهتم بها، ويحمّل صورة كل لاعب من خادم صورهم (لا تُحسب من الطلبات)،
ويفرّق الصورة الحقيقية عن الصورة الافتراضية (نفس الملف لأكثر من لاعب).
ثم يقارن بما عندنا الآن لفرق الدوري السعودي واليوناني في ESPN.

لا يطبع شيئاً من بيانات الحساب غير الخطة وعدد الطلبات.

python3 apif_check.py
"""
import collections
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

# (رقم الدوري في API-Football، الدولة كما يكتبونها، اسمه بالعربي، عدد الفرق: 0 = كلها،
#  ودوري ESPN المقابل للمقارنة بما عندنا)
LEAGUES = [
    (307, "Saudi-Arabia", "دوري روشن السعودي", 0, "ksa.1"),
    (308, "Saudi-Arabia", "دوري يلو", 0, None),
    (197, "Greece", "الدوري اليوناني", 0, "gre.1"),
    (233, "Egypt", "الدوري المصري", 8, None),
    (301, "United-Arab-Emirates", "الدوري الإماراتي", 8, None),
    (305, "Qatar", "الدوري القطري", 8, None),
]
# لاعبون لم نجد لهم صورة في أي مصدر (أولمبياكوس وإيك)
MISSING = ["roca", "scipioni", "sa", "pilios", "relvas"]
RESERVE = 5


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
            raise Stop("انتهت حصة اليوم المسموحة لهذا الفحص")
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
                raise Stop(f"{path}: {text}")
            return doc
        raise Stop(f"{path}: الخادم يطلب التمهّل")


def image(url, cache={}):
    """(بصمة الملف، حجمه) لصورة اللاعب، أو None إن لم تُحمَّل."""
    if url in cache:
        return cache[url]
    result = None
    for _ in range(3):
        time.sleep(0.4)
        try:
            request = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(request, timeout=20) as response:
                body = response.read()
            result = (hashlib.md5(body).hexdigest(), len(body))
            break
        except urllib.error.HTTPError as error:
            if error.code == 429:
                time.sleep(int(error.headers.get("Retry-After") or 30))
                continue
            break
        except Exception:
            break
    cache[url] = result
    return result


def our_coverage(slug):
    """كم لاعباً من فرق دوري ESPN له صورة عندنا الآن."""
    try:
        teams = json.load(urllib.request.urlopen(urllib.request.Request(
            f"{ESPN}/{slug}/teams", headers={"User-Agent": UA}), timeout=20))
        items = teams["sports"][0]["leagues"][0]["teams"]
    except Exception:
        return None
    shards, total, photos = {}, 0, 0
    for item in items:
        team_id = item["team"]["id"]
        try:
            roster = json.load(urllib.request.urlopen(urllib.request.Request(
                f"{ESPN}/{slug}/teams/{team_id}/roster", headers={"User-Agent": UA}), timeout=20))
        except Exception:
            continue
        number = int(team_id) % 64
        if number not in shards:
            try:
                shards[number] = json.load(urllib.request.urlopen(SHARD.format(REPO, number), timeout=30))["players"]
            except Exception:
                shards[number] = {}
        for athlete in roster.get("athletes", []):
            total += 1
            row = shards[number].get(str(athlete.get("id")), [])
            photos += bool(row and row[0])
    return total, photos


def main():
    if not KEY:
        log("لا يوجد مفتاح APIFOOTBALL_KEY في أسرار المستودع: الفحص لم يبدأ.")
        if SUMMARY:
            open(SUMMARY, "a").write("لا يوجد مفتاح `APIFOOTBALL_KEY` بعد: الفحص لم يبدأ.\n")
        return

    api = Api()
    api.budget = 1
    status = api.get("status", counted=False).get("response") or {}
    plan = (status.get("subscription") or {}).get("plan", "?")
    requests = status.get("requests") or {}
    left = int(requests.get("limit_day") or 0) - int(requests.get("current") or 0)
    api.budget = max(left - RESERVE, 0)
    log(f"الخطة: {plan} | المتبقي اليوم: {left} طلباً، يستعمل الفحص حتى {api.budget}")

    current = {}
    try:
        for item in api.get("leagues", current="true").get("response") or []:
            league = item.get("league") or {}
            season = next((s for s in item.get("seasons") or [] if s.get("current")), {})
            current[league.get("id")] = (league.get("name"), (item.get("country") or {}).get("name"), season)
    except Stop as error:
        log(f"✗ قائمة الدوريات: {error}")

    rows, all_hashes, players_seen, found_missing = [], collections.Counter(), [], {}
    for league_id, country, label, limit, slug in LEAGUES:
        name, real_country, season = current.get(league_id, (None, None, {}))
        if real_country and real_country != country:
            log(f"✗ {label}: الرقم {league_id} هو «{name}» في {real_country}، لا الدوري المقصود")
            continue
        year = season.get("year")
        coverage = season.get("coverage") or {}
        note = ""
        if not year:
            rows.append((label, None, "لم يُعرف موسمه الحالي"))
            continue
        try:
            try:
                teams = api.get("teams", league=league_id, season=year).get("response") or []
            except Stop as error:
                # الخطة المجانية قد لا تسمح بالموسم الحالي: أحدث موسم تسمح به
                allowed = re.findall(r"(20\d\d)", str(error))
                if not allowed:
                    raise
                note = f"قائمة الفرق من موسم {max(allowed)} (الخطة لا تسمح بموسم {year})"
                teams = api.get("teams", league=league_id, season=max(allowed)).get("response") or []
            teams = teams[:limit] if limit else teams
            squads = []
            for team in teams:
                team_id = (team.get("team") or {}).get("id")
                data = api.get("players/squads", team=team_id).get("response") or []
                squads.append(((team.get("team") or {}).get("name"), (data[0] if data else {}).get("players") or []))
        except Stop as error:
            log(f"✗ {label}: {error}")
            rows.append((label, None, note or str(error)))
            if "حصة" in str(error):
                break
            continue
        league_players = []
        for team_name, players in squads:
            for player in players:
                shot = image(player.get("photo") or "") if player.get("photo") else None
                if shot:
                    all_hashes[shot[0]] += 1
                league_players.append((team_name, player, shot))
                if team_name and re.search(r"olympiacos|olympiakos|aek", fold(team_name)):
                    last = fold(player.get("name")).split(" ")[-1:]
                    if last and last[0] in MISSING:
                        found_missing[player.get("name")] = shot
        players_seen.extend(league_players)
        rows.append((label, (len(squads), league_players, coverage.get("players")), note))
        log(f"{label}: {len(squads)} فريقاً، {len(league_players)} لاعباً")

    # الصورة الافتراضية: نفس الملف لأكثر من لاعب
    blank = {h for h, count in all_hashes.items() if count > 1}
    lines = [f"**الخطة:** {plan} — طلبات هذا الفحص: {api.used}", "",
             "| الدوري | الفرق | اللاعبون | بصورة حقيقية | النسبة | ملاحظة |", "|---|---|---|---|---|---|"]
    for label, data, note in rows:
        if data is None:
            lines.append(f"| {label} | – | – | – | – | {note} |")
            continue
        teams, league_players, flag = data
        real = sum(1 for _, _, shot in league_players if shot and shot[0] not in blank)
        share = f"{100 * real / len(league_players):.0f}%" if league_players else "–"
        if flag is False:
            note = (note + " — " if note else "") + "الدوري بلا بيانات لاعبين عندهم"
        lines.append(f"| {label} | {teams} | {len(league_players)} | {real} | {share} | {note} |")
    lines += ["", "**ما عندنا الآن (نفس الدوري في ESPN):**"]
    for _, _, label, _, slug in LEAGUES:
        if slug:
            ours = our_coverage(slug)
            if ours:
                lines.append(f"- {label}: {ours[1]} من {ours[0]} لاعباً بصورة ({100 * ours[1] / max(ours[0], 1):.0f}%)")
    lines += ["", "**الخمسة الذين لم نجد صورهم في أي مصدر:**"]
    for name, shot in found_missing.items():
        lines.append(f"- {name}: {'صورة حقيقية' if shot and shot[0] not in blank else 'بلا صورة'}")
    if not found_missing:
        lines.append("- لم يظهروا في قوائم أولمبياكوس وإيك عندهم")
    report = "\n".join(lines)
    log(report)
    if SUMMARY:
        open(SUMMARY, "a").write(report + "\n")


if __name__ == "__main__":
    try:
        main()
    except Stop as error:
        sys.exit(f"توقف الفحص: {error}")
