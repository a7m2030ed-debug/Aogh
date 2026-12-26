#!/usr/bin/env bash
# يشغّل تبويب المقاطع على محاكي أندرويد ويلتقط صوراً متتابعة وسجلّ المشغّل:
# هل تظهر الصورة فعلاً (لا صوت فقط)، وكم تأخذ حتى تبدأ، وهل يتقدّم الفيديو،
# وهل ينتقل السحب للمقطع التالي.
set -uo pipefail

OUT=clips-check
mkdir -p "$OUT"
PKG=com.koratime.app
ACT="$PKG/com.koratime.MainActivity"

adb install -r KoraTime.apk
START=$(date +%s)

# يضغط على أول عنصر يحمل النص المطلوب، من شجرة الواجهة لا من إحداثيات مخمَّنة
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1
  local XY
  XY=$(python3 - "$OUT/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8").read()
names = sys.argv[2].split("|")
for node in re.findall(r"<node [^>]*>", xml):
    if any(f'text="{n}"' in node or f'content-desc="{n}"' in node for n in names):
        a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
        print((a + c) // 2, (b + d) // 2)
        break
PY
)
  if [ -n "$XY" ]; then
    echo "ضغط «$1» عند $XY"
    adb shell input tap $XY
  else
    echo "لم يُعثر على «$1» في الواجهة — ضغط بالإحداثيات $2"
    adb shell input tap $2
  fi
}

# مثل tap_text لكن على آخر عنصر بالنص: اسم الفريق في زرّ التبديل لا في الرأس
tap_last_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1
  local XY
  XY=$(python3 - "$OUT/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8").read()
names = sys.argv[2].split("|")
found = None
for node in re.findall(r"<node [^>]*>", xml):
    if any(f'text="{n}"' in node for n in names):
        a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
        found = f"{(a + c) // 2} {(b + d) // 2}"
if found:
    print(found)
PY
)
  echo "ضغط آخر «$1» عند ${XY:-$2}"
  adb shell input tap ${XY:-$2}
}

# يسحب شريط أقسام صفحة المباراة أفقياً حتى يظهر آخره (خمسة أقسام لا تتّسع)
swipe_tabs() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1
  local Y
  Y=$(python3 - "$OUT/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8").read()
for node in re.findall(r"<node [^>]*>", xml):
    if 'text="التفاصيل"' in node or 'text="Details"' in node:
        a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
        print((b + d) // 2)
        break
PY
)
  [ -n "$Y" ] && adb shell input swipe 150 "$Y" 950 "$Y" 300
  sleep 1
}

# نافذة «Pixel Launcher isn't responding» من واجهة المحاكي نفسها (لا من
# التطبيق) كانت تغطي اللقطات وتحجب اللمس فلا تُفتح الأقسام: تُخفى نوافذ
# التعليق، وإن ظهرت يُضغط «Wait» قبل كل لقطة
adb shell settings put global hide_error_dialogs 1 >/dev/null 2>&1 || true
dismiss_anr() {
  adb shell uiautomator dump /sdcard/anr.xml >/dev/null 2>&1 || return 0
  local XY
  XY=$(adb exec-out cat /sdcard/anr.xml 2>/dev/null | python3 -c '
import re, sys
xml = sys.stdin.read()
if "responding" not in xml:
    sys.exit()
for node in re.findall(r"<node [^>]*>", xml):
    if re.search(r"text=\"(Wait|انتظار)\"", node):
        a, b, c, d = map(int, re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", node).groups())
        print((a + c) // 2, (b + d) // 2)
        break
')
  if [ -n "$XY" ]; then
    echo "نافذة تعليق من النظام — ضغط Wait"
    adb shell input tap $XY
    sleep 1
  fi
}

shot() {
  dismiss_anr
  adb exec-out screencap -p > "$OUT/$1.png"
  echo "لقطة $1 بعد $(( $(date +%s) - START )) ثانية"
}

# ٠) كل تبويب يفتح وحده من بداية نظيفة: هل يظهر محتواه، وهل ينهار شيء؟
for TAB in MATCHES CHANNELS NEWS SETTINGS; do
  adb logcat -c
  adb shell am start -W -n "$ACT" --es KTStartTab "$TAB" --ez KTSkipIntro true
  sleep 14; shot "0-tab-$TAB"
  if [ "$TAB" = CHANNELS ]; then
    # التبديل بين القنوات: زمن أول صورة لكل قناة يُسجَّل في KTPerf
    adb shell input tap 930 735; sleep 7; shot 0-tab-CHANNELS-2
    adb shell input tap 930 975; sleep 7; shot 0-tab-CHANNELS-3
    adb shell input tap 930 735; sleep 7
  fi
  PID=$(adb shell pidof "$PKG" | tr -d '\r')
  if [ -n "$PID" ]; then
    adb logcat -d -v time --pid="$PID" > "$OUT/logcat-tab-$TAB.txt" || true
  else
    echo "التطبيق غير شغّال بعد فتح $TAB — انهيار؟"
    adb logcat -d -v time > "$OUT/logcat-tab-$TAB.txt" || true
  fi
  adb logcat -d -v time -s AndroidRuntime:E >> "$OUT/logcat-tab-$TAB.txt" || true
  if [ "$TAB" = CHANNELS ]; then
    echo "::group::بدء القنوات (KTPerf)"
    grep -E "KTPerf.*(channel first frame|channels warm)|KTLive.*tune" "$OUT/logcat-tab-$TAB.txt" | sed 's/.*KTPerf[^:]*: //' || true
    echo "::endgroup::"
  fi
  adb shell am force-stop "$PKG"
done

# المظهر الفاتح: كل تبويب مرة، ثم يعود للداكن لبقية الفحص
N=0
for TAB in MATCHES CHANNELS NEWS SETTINGS MATCHES; do
  N=$((N + 1))
  adb logcat -c
  adb shell am start -W -n "$ACT" --es KTStartTab "$TAB" --ez KTSkipIntro true --es KTTheme light
  sleep 8; shot "0-light-$N-$TAB"
  PID=$(adb shell pidof "$PKG" | tr -d '\r')
  if [ -z "$PID" ]; then
    echo "::warning::المظهر الفاتح: التطبيق أُغلق في $TAB"
    adb logcat -d -v time > "$OUT/logcat-light-$N-$TAB.txt" || true
    grep -E "AndroidRuntime|FATAL|Exception|at com\.koratime|ActivityTaskManager.*koratime|ActivityManager.*koratime" "$OUT/logcat-light-$N-$TAB.txt" | head -60 || true
  else
    echo "المظهر الفاتح $TAB: شغّال"
  fi
  adb shell am force-stop "$PKG"
done
adb shell am start -W -n "$ACT" --es KTStartTab MATCHES --ez KTSkipIntro true --es KTTheme dark
sleep 3; adb shell am force-stop "$PKG"

# التنقّل باللمس بين التبويبات (من اليمين: المباريات، القنوات، مقاطع، الأخبار):
# زمن كل لمسة حتى أول إطار للتبويب، مرتين لكل تبويب (الأولى بناء والثانية رجوع)
adb logcat -c
adb shell am start -W -n "$ACT" --es KTStartTab MATCHES --ez KTSkipIntro true
sleep 8
for X in 675 950 127 950 400 950 127 675 950; do adb shell input tap $X 2200; sleep 3; done
shot 0-tabs-tapped
adb logcat -d -v time -s KTPerf:I | sed 's/.*KTPerf[^:]*: //' | grep -E "^tab " | tee "$OUT/perf-tabs.txt" || true
adb shell am force-stop "$PKG"

# جدول المباريات: النزول للبطاقات، ثم «نتائجي» بفرق تجريبية، ثم التقويم.
# النص بين علامتين مفردتين لأن adb يمرّره لصدفة الجهاز و«|» فيها أنبوب.
adb shell am start -W -n "$ACT" --es KTStartTab MATCHES --ez KTSkipIntro true
sleep 12
# مرجع لسرعة الرسم على هذا المحاكي (بلا معالج رسوميات): تمرير جدول المباريات
adb shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1 || true
adb shell input swipe 540 1900 540 900 300; sleep 2; shot 0-matches-scrolled
adb shell input swipe 540 900 540 1900 300; sleep 2
adb shell dumpsys gfxinfo "$PKG" | grep -E "Total frames|Janky frames|50th|90th|95th|99th" | tee "$OUT/frames-baseline-list.txt" || true
# فتح من جديد: المباريات المحفوظة على الجهاز تظهر فوراً قبل أن يردّ النت
adb shell am force-stop "$PKG"
adb shell am start -n "$ACT" --es KTStartTab MATCHES --ez KTSkipIntro true
sleep 2; shot 0-matches-instant
sleep 6
# السحب الأفقي بين الأيام: في العربية سحب الإصبع لليسار = أمس، ولليمين = الغد
adb shell input swipe 900 1300 150 1300 250; sleep 4; shot 0-matches-swipe-yesterday
adb shell input swipe 150 1300 900 1300 250; sleep 2
adb shell input swipe 150 1300 900 1300 250; sleep 4; shot 0-matches-swipe-tomorrow
adb shell am force-stop "$PKG"
adb shell am start -W -n "$ACT" --es KTStartTab MATCHES --ez KTSkipIntro true \
  --es KTFavoriteTeams "'الهلال|النصر|ليفربول|أرسنال|مانشستر سيتي|ريال مدريد|برشلونة|إنتر ميلان|بايرن ميونخ'"
sleep 18; shot 0-matches-mine
adb shell input swipe 540 1900 540 900 300; sleep 2; shot 0-matches-mine-scrolled
adb shell input swipe 900 1300 150 1300 250; sleep 3; shot 0-matches-mine-swipe-yesterday
# السحب للأعلى في «نتائجي» يحمّل أياماً سابقة فوق أمس — بسرعة، ثانية بين كل سحبة
adb shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1 || true
for n in 1 2 3 4 5; do adb shell input swipe 540 700 540 1900 200; sleep 1; done
shot 0-matches-mine-past
# سلاسة السحب للأعلى: الإطارات المتأخرة أثناء وصول الأيام السابقة
adb shell dumpsys gfxinfo "$PKG" | grep -E "Total frames|Janky frames|50th|90th|99th" | sed 's/^/سحب الأيام السابقة: /' || true
adb shell input swipe 540 700 540 1900 200; sleep 1; shot 0-matches-mine-past-more
# رجوع طويل كما يفعل المستخدم: سحبة كل ثانية لعشرين ثانية. كل «matches past»
# يقول كم يوماً كان جاهزاً حين وصله، والإطارات المتأخرة تقيس التقطّع
adb shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1 || true
for n in $(seq 1 20); do adb shell input swipe 540 700 540 1900 150; sleep 1; done
shot 0-matches-mine-past-long
adb shell dumpsys gfxinfo "$PKG" | grep -E "Total frames|Janky frames|90th|99th" | sed 's/^/الرجوع الطويل: /' || true
tap_text "اختر تاريخاً|Pick a date" "860 140"; sleep 2; shot 0-matches-calendar
adb shell input keyevent KEYCODE_BACK; sleep 1
sleep 3
adb logcat -d -v time -s KTPerf:I | sed 's/.*KTPerf[^:]*: //' | grep -E "^matches" | tee "$OUT/perf-matches.txt" || true
# كل ملف ESPN: عدد مبارياته وحجمه ومدة قراءته المتدفّقة
echo "ملفات ESPN:"; adb logcat -d -v time -s KTPerf:I | sed 's/.*KTPerf[^:]*: //' | grep -E "^espn " | head -40 || true
adb shell run-as "$PKG" ls files/matches-past | tee "$OUT/past-files.txt" || true
adb shell am force-stop "$PKG"
# بلا إنترنت: «نتائجي» من المحفوظ، والأيام السابقة من ملفاتها على الجهاز
adb shell cmd connectivity airplane-mode enable || true
sleep 3
adb shell am start -W -n "$ACT" --es KTStartTab MATCHES --ez KTSkipIntro true
sleep 3; shot 0-matches-offline
for n in 1 2 3 4; do adb shell input swipe 540 700 540 1900 200; sleep 1; done
shot 0-matches-offline-past
adb shell am force-stop "$PKG"
adb shell cmd connectivity airplane-mode disable || true
sleep 8

# ١) يوتيوب كما هو، بلا مصغّرة تغطّي المشغّل: يُظهر ما يعرضه يوتيوب فعلاً
adb logcat -c
adb shell am start -W -n "$ACT" --es KTStartTab CLIPS --ez KTSkipIntro true --ez KTClipsReveal true
sleep 20; shot 1-youtube-a
sleep 5;  shot 2-youtube-b
adb shell input swipe 540 1600 540 600 200
sleep 15; shot 3-youtube-next
adb shell input swipe 540 1600 540 600 200; sleep 8; shot 3b-youtube-third
adb shell input swipe 540 1600 540 600 200; sleep 8; shot 3c-youtube-fourth
adb logcat -d -v time -s KTClips:D chromium:I AndroidRuntime:E > "$OUT/logcat-youtube.txt" || true
adb logcat -d -v time -s KTPerf:I > "$OUT/perf-clips.txt" || true
echo "::group::قياس المقاطع (KTPerf)"
sed 's/.*KTPerf[^:]*: //' "$OUT/perf-clips.txt" | grep -E "clips (saved|net|late|tiers|refresh)|clip |prepare" | head -60
adb logcat -d -v time | grep -E "KTyt css" | head -4 || true
echo "خلاصات وصلت: $(grep -c 'clips feed' "$OUT/perf-clips.txt"); فارغة: $(grep -c 'clips feed 0 ' "$OUT/perf-clips.txt")"
echo "::endgroup::"
adb shell am force-stop "$PKG"

# ٢) فيديو MP4 عادي في نفس المشغّل: هل تُرسم الصورة وتتحرّك داخل التطبيق؟
# الفيديو من المستودع نفسه (٧٢٠p، ٣٠ إطاراً، عدّاد إطارات ومربّع يتحرّك)
TEST_URL="https://raw.githubusercontent.com/${GITHUB_REPOSITORY}/${GITHUB_SHA}/.github/scripts/clip-test.mp4"
adb logcat -c
adb shell am start -W -n "$ACT" --es KTStartTab CLIPS --ez KTSkipIntro true \
  --es KTClipsTestVideo "$TEST_URL"
sleep 15; shot 4-mp4-a
sleep 3;  shot 5-mp4-b
sleep 3;  shot 6-mp4-c
# تسجيل الشاشة ٤ ثوانٍ: كم إطاراً مختلفاً يظهر فعلاً على الشاشة
adb shell screenrecord --time-limit 4 /sdcard/rec.mp4 || true
adb pull /sdcard/rec.mp4 "$OUT/rec-mp4.mp4" || true
adb logcat -d -v time -s KTClips:D chromium:I AndroidRuntime:E > "$OUT/logcat-mp4.txt" || true

# ٣) قرب البث من المباشر: بثّ اختبار حيّ يُجهَّز بلا صوت والمستخدم في
# المباريات، ثم يُفتح تبويب القنوات بعد ٤٥ ثانية — كان يُعرض متأخراً بقدرها.
adb shell am force-stop "$PKG"
LIVE_URL=""
for candidate in \
  "https://demo.unified-streaming.com/k8s/live/stable/live.isml/.m3u8" \
  "https://cph-p2p-msl.akamaized.net/hls/live/2000341/test/master.m3u8"; do
  if curl -sf -m 10 "$candidate" | grep -q "#EXTM3U"; then LIVE_URL="$candidate"; break; fi
done
echo "بثّ الاختبار الحيّ: ${LIVE_URL:-لا يوجد}"
[ -n "$LIVE_URL" ] && curl -s -m 10 "$LIVE_URL" | head -20
adb logcat -c
adb shell am start -W -n "$ACT" --es KTStartTab MATCHES --ez KTSkipIntro true \
  --es KTTestStream "$LIVE_URL"
sleep 45
tap_text "القنوات|Channels" "675 2235"
sleep 35; shot 7-live-channels
adb logcat -d -v time -s KTLive:D AndroidRuntime:E > "$OUT/logcat-live.txt" || true
adb shell am force-stop "$PKG"

# ٤) صفحة المباراة: مباراة منتهية (تشكيلة رسمية وأحداث وإحصائيات) ثم مباراة
# قادمة (تشكيلة متوقعة من آخر مباراة لكل فريق)
open_match() {
  adb shell am force-stop "$PKG"
  adb logcat -c
  adb shell am start -W -n "$ACT" --es KTStartTab MATCHES --ez KTSkipIntro true --es KTOpenMatch "$1"
  sleep 14
  dismiss_anr
}
FINISHED_ID=401900900   # الرياض والهلال، دوري روشن ٢١ ديسمبر
open_match "$FINISHED_ID"
shot 8-match-details
adb shell input swipe 540 1900 540 700 300; sleep 2; shot 8-match-details-more
adb shell input swipe 540 700 540 1900 300; sleep 1
# صور اللاعبين تُجلب بعد فتح التشكيلة: ننتظرها قبل اللقطة
tap_text "التشكيلة|التشكيل المتوقع|Lineups|Predicted XI" "800 900"; sleep 15; shot 8-match-lineup
adb shell input swipe 540 1900 540 700 300; sleep 2; shot 8-match-lineup-subs
adb shell input swipe 540 700 540 1900 300; sleep 1
tap_last_text "الهلال|Al Hilal" "285 810"; sleep 15; shot 8-match-lineup-hilal
adb shell input swipe 540 1900 540 700 300; sleep 3; shot 8-match-lineup-hilal-subs
adb shell input swipe 540 700 540 1900 300; sleep 1
tap_text "الأحداث|Events" "600 900"; sleep 2; shot 8-match-events
tap_text "الإحصائيات|Stats" "400 900"; sleep 2; shot 8-match-stats
swipe_tabs
tap_text "وجهاً لوجه|Head to head" "150 900"; sleep 2; shot 8-match-form
adb logcat -d -v time -s AndroidRuntime:E > "$OUT/logcat-match.txt" || true

# قياس السرعة (أول فتح لهذه المباراة، بلا صور محفوظة): الصفحة تُفتح، وبعد ٦ ثوانٍ
# يُضغط قسم التشكيلة وتُلتقط الشاشة بعد ثانية وبعد ثلاث، ثم سحب أفقي لتشكيلة
# الفريق الآخر. أزمنة الملفات والصور من سجلّ KTPerf، والإطارات من gfxinfo
open_match 401879204
sleep 6
adb shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1 || true
tap_text "التشكيلة|التشكيل المتوقع|Lineups|Predicted XI" "800 900"
sleep 1; shot 8d-speed-lineup-1s
sleep 2; shot 8d-speed-lineup-3s
adb shell input swipe 250 1500 850 1500 250; sleep 1; shot 8d-speed-swipe-other-team
adb shell input swipe 850 1500 250 1500 250; sleep 1; shot 8d-speed-swipe-back
tap_text "الأحداث|Events" "600 900"; sleep 1; shot 8d-speed-events-1s
tap_text "التفاصيل|Details" "1000 900"; sleep 1
tap_text "التشكيلة|التشكيل المتوقع|Lineups|Predicted XI" "800 900"; sleep 1; shot 8d-speed-lineup-again
adb shell dumpsys gfxinfo "$PKG" | grep -E "Total frames|Janky frames|50th|90th|95th|99th" | tee "$OUT/frames-lineup-speed.txt" || true
adb logcat -d -v time -s KTPerf:I > "$OUT/perf-match.txt" || true
python3 - "$OUT/perf-match.txt" <<'PY'
import re, statistics, sys
lines = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
print("::group::قياس صفحة المباراة (KTPerf)")
for line in lines:
    if re.search(r"KTPerf.*(detail|file|prefetch|section)", line):
        print(line.split("KTPerf")[-1])
imgs = [re.search(r"img (\w+) (-?\d+)ms", l) for l in lines]
imgs = [(m.group(1), int(m.group(2))) for m in imgs if m]
nets = [re.search(r"net (\d+) (-?\d+)B (\d+)ms", l) for l in lines]
nets = [(int(m.group(2)), int(m.group(3))) for m in nets if m]
if imgs:
    times = sorted(ms for _, ms in imgs)
    print(f"صور: {len(imgs)} | المصدر: " + ", ".join(f"{k}={sum(1 for s, _ in imgs if s == k)}" for k in sorted({s for s, _ in imgs}))
          + f" | الزمن: الوسيط {statistics.median(times)}ms وأقصى {times[-1]}ms")
if nets:
    sizes = [b for b, _ in nets if b >= 0]
    print(f"تنزيلات: {len(nets)} | مجموع الحجم {sum(sizes) // 1024} ك.ب | أكبرها {max(sizes) // 1024 if sizes else 0} ك.ب")
print("::endgroup::")
PY

# صور لاعبي نادٍ كبير: مانشستر يونايتد وآرسنال ٢٠ ديسمبر
open_match 401879204
tap_text "التشكيلة|التشكيل المتوقع|Lineups|Predicted XI" "800 900"; sleep 20; shot 8b-big-lineup
adb shell input swipe 540 1900 540 700 300; sleep 3; shot 8b-big-lineup-subs
adb shell input swipe 540 700 540 1900 300; sleep 1
tap_last_text "مانشستر يونايتد|مان يونايتد|Manchester United" "285 810"; sleep 20; shot 8b-big-lineup-away

# دوري خارج الكبار (اليوناني): أولمبياكوس وأيك أثينا ٢٣ ديسمبر، تشكيلة متوقعة
# وصور من لا يوجد في الملف المنشور بعد
open_match 401896717
adb shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1 || true
tap_text "التشكيلة|التشكيل المتوقع|Lineups|Predicted XI" "800 900"; sleep 30; shot 8c-greek-lineup
adb shell input swipe 540 1900 540 700 300; sleep 3; shot 8c-greek-lineup-subs
adb shell input swipe 540 700 540 1900 300; sleep 1
tap_last_text "أيك أثينا|إيه إي كيه|AEK Athens" "285 810"; sleep 30; shot 8c-greek-lineup-away
tap_text "التفاصيل|Details" "1000 900"; sleep 2; tap_text "الأحداث|Events" "600 900"; sleep 2
tap_text "التشكيلة|التشكيل المتوقع|Lineups|Predicted XI" "800 900"; sleep 2; shot 8c-greek-tab-switch
# سرعة الرسم أثناء التنقّل بين الأقسام: نسبة الإطارات المتأخرة وزمن الإطار
adb shell dumpsys gfxinfo "$PKG" | grep -E "Total frames|Janky frames|50th|90th|95th|99th" | tee "$OUT/frames-match-page.txt" || true

# أول مباراة لم تبدأ بعد في الأيام الثلاثة القادمة، من البطولات الكبرى إن وُجدت
UPCOMING_ID=$(python3 "$(dirname "$0")/upcoming_match.py" || true)
echo "مباراة قادمة للفحص: ${UPCOMING_ID:-لا يوجد}"
if [ -n "$UPCOMING_ID" ]; then
  open_match "$UPCOMING_ID"
  sleep 6; shot 9-upcoming-details
  tap_text "التشكيلة|التشكيل المتوقع|Lineups|Predicted XI" "800 900"; sleep 15; shot 9-upcoming-lineup
  adb logcat -d -v time -s AndroidRuntime:E > "$OUT/logcat-upcoming.txt" || true
fi
adb shell am force-stop "$PKG"

for f in "$OUT"/logcat-*.txt; do
  echo "::group::$f"
  grep -E "KTClips|KTLive|AndroidRuntime|FATAL|Uncaught|Exception" "$f" | grep -vE "progress|frames" | head -40
  grep -E "frames" "$f" | head -2
  grep -E "frames" "$f" | tail -2
  grep -E "progress" "$f" | head -3
  grep -E "progress" "$f" | tail -3
  echo "::endgroup::"
done

# لقطات الفيديو المتتابعة يجب أن تختلف إن كانت الصورة تتحرّك فعلاً
sha256sum "$OUT"/*.png
if [ -f "$OUT/rec-mp4.mp4" ] && command -v ffmpeg >/dev/null; then
  # الإطارات المكرّرة تُحذف؛ الباقي عدد الإطارات المختلفة فعلاً خلال التسجيل
  echo "إطارات مختلفة في التسجيل: $(ffmpeg -v error -i "$OUT/rec-mp4.mp4" -vf mpdecimate -f framemd5 - 2>/dev/null | grep -vc '^#')"
fi

# GitHub يرفض رفع ملف فارغ (سجلّ بلا أخطاء مثلاً)، فيفشل الرفع كله
find "$OUT" -type f -empty -delete
