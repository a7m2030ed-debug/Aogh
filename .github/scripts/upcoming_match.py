"""يطبع رقم مباراة قادمة (لم تبدأ) خلال الأيام الأربعة المقبلة من ESPN.

يُستخدم في لقطات الفحص الآلي لصفحة المباراة: التشكيلة المتوقعة تظهر فقط
لمباراة لم تبدأ. يفضّل الدوريات الكبرى، ولا يطبع شيئاً إن لم يجد.
"""
import datetime
import gzip
import json
import urllib.request

PREFER = ["ksa.1", "eng.1", "esp.1", "ita.1", "ger.1", "fra.1", "uefa.champions", "afc.champions"]

found = []
for offset in range(0, 4):
    day = (datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(days=offset)).strftime("%Y%m%d")
    try:
        req = urllib.request.Request(
            f"https://site.api.espn.com/apis/site/v2/sports/soccer/scorepanel?dates={day}",
            headers={"Accept-Encoding": "gzip"},
        )
        raw = urllib.request.urlopen(req, timeout=20)
        body = raw.read()
        if raw.headers.get("Content-Encoding") == "gzip":
            body = gzip.decompress(body)
        data = json.loads(body)
    except Exception:
        continue
    for group in data.get("scores", []):
        slug = (group.get("leagues") or [{}])[0].get("slug", "")
        for event in group.get("events", []):
            if event["status"]["type"]["state"] == "pre":
                rank = PREFER.index(slug) if slug in PREFER else len(PREFER)
                found.append((rank, offset, event["id"]))
print(sorted(found)[0][2] if found else "")
