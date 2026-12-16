#!/usr/bin/env python3
"""مؤقّت: ما القنوات الرياضية في الفهرس خارج الدول التي نغطّيها، وعلى أي خوادم؟"""
import json, collections, urllib.request, urllib.parse
def get(u):
    with urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "KoraTime/1.0"}), timeout=60) as r:
        return json.loads(r.read())
channels = {c["id"]: c for c in get("https://iptv-org.github.io/api/channels.json")}
streams = get("https://iptv-org.github.io/api/streams.json")
covered = set("SA AE QA KW BH OM EG IQ JO LB MA DZ TN LY SD YE SY PS MR GB IE FR DE AT CH IT ES PT NL BE LU DK SE NO FI IS PL CZ SK HU RO BG GR CY TR HR RS SI BA ME MK AL XK UA MD LT LV EE MT AD MC SM".split())
hosts = collections.Counter(); per_country = collections.Counter(); rows = []
for s in streams:
    c = channels.get(s.get("channel") or "")
    if not c or "sports" not in (c.get("categories") or []) or c.get("closed") or c.get("is_nsfw"):
        continue
    if c.get("country") in covered: continue
    host = urllib.parse.urlparse(s["url"]).hostname or "?"
    base = ".".join(host.split(".")[-2:])
    hosts[base] += 1; per_country[c.get("country")] += 1
    rows.append((c.get("country"), c["name"], base, ",".join(s.get("labels") or [])))
print("COUNTRIES", per_country.most_common(40))
print("HOSTS", hosts.most_common(60))
for r in sorted(rows):
    if any(k in r[1].lower() for k in ("bein", "xtra", "kass", "fifa", "uefa", "goal", "football", "soccer", "laliga", "serie", "bundesliga", "premier")):
        print("ROW", r)
