"""ملفات التطبيق من players.json: ملف لكل مجموعة فرق، وملف للمدربين والملاعب والقنوات.

ملف كل اللاعبين يكبر مع كل فريق يُضاف (عشرات الميغابايت لكل البطولات)، والتشكيلة
لا تحتاج إلا لاعبي فريقيها. فيُقسَّم على الفرق: رقم الفريق في ESPN باقي قسمته على
SHARDS يحدّد ملفه، فالتشكيلة تحمّل ملفين صغيرين فقط.

والأسماء العربية المركّبة (arnames) توضع في خانة الاسم العربي لمن ليس له اسم
حقيقي، وأسماء الفرق (teamnames) في team-names.json يحمّله التطبيقان مع القائمة.

python3 shards.py players.json outdir
"""
import json
import os
import sys

SHARDS = 64
# ما يحتاجه التطبيق من سطر اللاعب: الصورة والجنسية والمركز وعلامة «لم يُسأل بعد»
# والاسم العربي؛ تاريخ الفحص للخادم وحده
KEEP = 7


def slim(entry, composed=""):
    row = list(entry[:KEEP])
    if len(row) > 4:
        row[4] = ""
    if composed and not (len(row) > 6 and row[6]):
        while len(row) < KEEP:
            row.append("")
        row[6] = composed
    while row and row[-1] == "":
        row.pop()
    return row


def build(path, out):
    doc = json.load(open(path))
    players = doc.get("players") or {}
    squads = doc.get("squads") or {}
    composed = doc.get("arnames") or {}
    os.makedirs(out, exist_ok=True)
    shards = [{} for _ in range(SHARDS)]
    for team_id, ids in squads.items():
        if not str(team_id).isdigit():
            continue
        shard = shards[int(team_id) % SHARDS]
        for player_id in ids:
            entry = players.get(player_id)
            if entry and (entry[0] or (len(entry) > 6 and entry[6]) or (len(entry) > 5 and entry[5])
                          or entry[1] or entry[2] or player_id in composed):
                shard[player_id] = slim(entry, composed.get(player_id, ""))
    sizes = []
    for index, shard in enumerate(shards):
        name = os.path.join(out, f"players-{index:02d}.json")
        with open(name + ".tmp", "w") as file:
            json.dump({"v": 1, "updated": doc.get("updated"), "players": shard},
                      file, ensure_ascii=False, separators=(",", ":"))
        os.replace(name + ".tmp", name)
        sizes.append(os.path.getsize(name))
    extra = {k: v for k, v in doc.items() if k not in ("players", "squads", "rosters", "arnames", "teamnames", "wordcount")}
    teams = doc.get("teamnames") or {}
    if teams:
        with open(os.path.join(out, "team-names.json"), "w") as file:
            json.dump({"v": 1, "updated": doc.get("updated"), "teams": teams},
                      file, ensure_ascii=False, separators=(",", ":"))
    with open(os.path.join(out, "teams-extra.json"), "w") as file:
        json.dump(extra, file, ensure_ascii=False, separators=(",", ":"))
    print(f"ملفات الفرق: {SHARDS}، أكبرها {max(sizes) // 1024} ك.ب، ومجموعها {sum(sizes) // 1024} ك.ب "
          f"| لاعبون فيها: {sum(len(s) for s in shards)} | المدربون والملاعب: "
          f"{os.path.getsize(os.path.join(out, 'teams-extra.json')) // 1024} ك.ب | أسماء مركّبة: "
          f"لاعبون {len(composed)} وفرق {len(teams)}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    build(sys.argv[1], sys.argv[2])
