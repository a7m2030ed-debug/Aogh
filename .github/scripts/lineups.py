"""التشكيلات الرسمية قبل المباريات من API-Football، لكل مستخدمي التطبيق بلا مفتاح فيه.

ESPN لا يحمل كأس السوبر ودوري يلو والدوري المصري والإماراتي والقطري، فكانت
صفحاتها بلا تشكيلة رسمية. هذا السكربت يحمل مفتاح الحساب (سرّ المستودع
APIFOOTBALL_KEY) ويعمل نحو ساعة في كل تشغيل:

- جدول اليوم من طلب واحد (يُعاد كل ست ساعات لتغيّر المواعيد)، ويُبقي مباريات
  السعودية ومصر والإمارات وقطر.
- من قبل كل مباراة بخمس وسبعين دقيقة إلى بعد بدايتها بعشرين: كل خمس دقائق طلب
  واحد يجمع حتى عشرين مباراة بتشكيلاتها، حتى تُعلن الرسمية.
- يُنشر الملف lineups.json على وسم data كلما تغيّر، والتطبيق يقرؤه.

الحصة المجانية ١٠٠ طلب في اليوم: يُسأل الخادم عن المستهلك قبل كل جولة (سؤال
لا يُحسب) ويتوقف قبل الحد بهامش. لا يطبع من بيانات الحساب غير الخطة والعدد.

python3 lineups.py lineups.json MINUTES
"""
import datetime
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

API = "https://v3.football.api-sports.io/"
UA = "KoraTime/1.0 (football app)"
KEY = os.environ.get("APIFOOTBALL_KEY", "").strip()
REPO = os.environ.get("GITHUB_REPOSITORY", "a7m2030ed-debug/Aogh")
SUMMARY = os.environ.get("GITHUB_STEP_SUMMARY")

COUNTRIES = {"Saudi-Arabia", "Egypt", "United-Arab-Emirates", "Qatar"}
BEFORE = 75 * 60
AFTER = 20 * 60
EVERY = 5 * 60
DAY_AGAIN = 6 * 3600
RESERVE = 6
KEEP = 2 * 86400


def log(*args):
    print(*args, flush=True)


def get(path, **params):
    """طلب واحد، أو None. ٤٢٩ وحد الدقيقة: ننتظر ما يطلبه الخادم ثم نعيد."""
    url = API + path + ("?" + urllib.parse.urlencode(params) if params else "")
    request = urllib.request.Request(url, headers={"x-apisports-key": KEY, "User-Agent": UA})
    for _ in range(3):
        try:
            with urllib.request.urlopen(request, timeout=40) as response:
                status, headers, body = response.status, response.headers, response.read()
        except urllib.error.HTTPError as error:
            status, headers, body = error.code, error.headers, error.read()
        except Exception as error:
            log(f"{path}: {error}")
            return None
        if status == 429:
            pause = (headers or {}).get("Retry-After") or "60"
            time.sleep(min(int(pause) if pause.isdigit() else 60, 120))
            continue
        if status != 200:
            log(f"{path}: HTTP {status}")
            return None
        doc = json.loads(body)
        errors = doc.get("errors")
        if errors:
            text = json.dumps(errors, ensure_ascii=False)
            if "rateLimit" in text:
                time.sleep(61)
                continue
            log(f"{path}: {text[:300]}")
            return None
        return doc
    return None


def quota():
    """(المستهلك اليوم، حد اليوم، الخطة) — سؤال لا يُحسب من الحصة."""
    doc = get("status")
    if not doc:
        return None
    info = doc.get("response") or {}
    if isinstance(info, list):
        info = info[0] if info else {}
    requests = info.get("requests") or {}
    plan = (info.get("subscription") or {}).get("plan") or "?"
    return int(requests.get("current") or 0), int(requests.get("limit_day") or 100), plan


def trim_lineup(item):
    team = item.get("team") or {}

    def players(rows):
        out = []
        for row in rows or []:
            p = (row or {}).get("player") or {}
            if not p.get("name"):
                continue
            out.append({"player": {k: p.get(k) for k in ("id", "name", "number", "pos", "grid")}})
        return out

    return {
        "team": {"id": team.get("id"), "name": team.get("name"), "colors": team.get("colors")},
        "formation": item.get("formation"),
        "coach": {"name": ((item.get("coach") or {}).get("name"))},
        "startXI": players(item.get("startXI")),
        "substitutes": players(item.get("substitutes")),
    }


def entry_from(item):
    fixture = item.get("fixture") or {}
    league = item.get("league") or {}
    teams = item.get("teams") or {}
    return {
        "id": fixture.get("id"),
        "kickoff": fixture.get("timestamp"),
        "status": ((fixture.get("status") or {}).get("short")),
        "league": league.get("name"),
        "country": league.get("country"),
        "home": ((teams.get("home") or {}).get("name")),
        "away": ((teams.get("away") or {}).get("name")),
    }


def complete(lineups):
    return len(lineups) == 2 and all(len(x.get("startXI") or []) >= 11 for x in lineups)


def publish(path):
    result = subprocess.run(["gh", "release", "upload", "data", path, "--clobber", "-R", REPO],
                            capture_output=True, text=True)
    if result.returncode != 0:
        log("النشر لم ينجح:", result.stderr.strip()[:300])
    else:
        log("نُشر", path)


def main():
    path = sys.argv[1]
    minutes = float(sys.argv[2]) if len(sys.argv) > 2 else 54
    if not KEY:
        log("لا يوجد مفتاح APIFOOTBALL_KEY في أسرار المستودع: لا تشكيلات.")
        return
    try:
        state = json.load(open(path, encoding="utf-8"))
    except Exception:
        state = {}
    days = state.setdefault("days", {})
    fixtures = state.setdefault("fixtures", {})
    end = time.time() + minutes * 60
    first = True
    while True:
        now = time.time()
        changed = False
        q = quota()
        if q:
            used, limit, plan = q
            if first:
                log(f"الخطة: {plan} — المستهلك اليوم {used} من {limit}")
                first = False
            if used >= limit - RESERVE:
                log("الحصة اليومية قاربت الحد: توقف حتى الغد.")
                break

        # جدول اليوم (ومعه الغد قرب منتصف الليل بتوقيت UTC)
        today = datetime.datetime.fromtimestamp(now, datetime.timezone.utc)
        wanted = [today.strftime("%Y-%m-%d")]
        if today.hour >= 21:
            wanted.append((today + datetime.timedelta(days=1)).strftime("%Y-%m-%d"))
        for day in wanted:
            if now - float(days.get(day, 0)) < DAY_AGAIN:
                continue
            doc = get("fixtures", date=day)
            if doc is None:
                continue
            days[day] = now
            count = 0
            for item in doc.get("response") or []:
                entry = entry_from(item)
                if entry["country"] not in COUNTRIES or not entry["id"]:
                    continue
                key = str(entry["id"])
                old = fixtures.get(key, {})
                entry["lineups"] = old.get("lineups")
                fixtures[key] = entry
                count += 1
            log(f"جدول {day}: {count} مباراة في الدول المتابعة")
            changed = True

        # مباريات قريبة بلا تشكيلة رسمية بعد
        pending = [f for f in fixtures.values()
                   if not f.get("lineups") and f.get("kickoff")
                   and f["kickoff"] - BEFORE <= now <= f["kickoff"] + AFTER]
        for start in range(0, len(pending), 20):
            chunk = pending[start:start + 20]
            doc = get("fixtures", ids="-".join(str(f["id"]) for f in chunk))
            if doc is None:
                continue
            for item in doc.get("response") or []:
                entry = entry_from(item)
                key = str(entry["id"])
                lineups = [trim_lineup(x) for x in item.get("lineups") or []]
                if complete(lineups):
                    entry["lineups"] = lineups
                    entry["found"] = int(now)
                    log(f"تشكيلة رسمية: {entry['home']} - {entry['away']} ({entry['league']})")
                    changed = True
                else:
                    entry["lineups"] = None
                fixtures[key] = entry

        # ما مضى عليه يومان يُحذف
        for key in [k for k, f in fixtures.items() if (f.get("kickoff") or 0) < now - KEEP]:
            del fixtures[key]
            changed = True
        for day in [d for d, at in days.items() if float(at) < now - KEEP]:
            del days[day]

        if changed:
            state["updated"] = int(now)
            with open(path, "w", encoding="utf-8") as out:
                json.dump(state, out, ensure_ascii=False, separators=(",", ":"))
            publish(path)

        if time.time() + EVERY > end:
            break
        time.sleep(EVERY)

    found = [f for f in fixtures.values() if f.get("lineups")]
    if SUMMARY:
        with open(SUMMARY, "a", encoding="utf-8") as out:
            out.write(f"مباريات متابعة: {len(fixtures)} — بتشكيلة رسمية: {len(found)}\n")
            for f in sorted(found, key=lambda f: f.get("kickoff") or 0)[-15:]:
                out.write(f"- {f.get('home')} - {f.get('away')} ({f.get('league')})\n")


if __name__ == "__main__":
    main()
