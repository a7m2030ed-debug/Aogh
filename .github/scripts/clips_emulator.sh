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

shot() {
  adb exec-out screencap -p > "$OUT/$1.png"
  echo "لقطة $1 بعد $(( $(date +%s) - START )) ثانية"
}

# ١) يوتيوب كما هو، بلا مصغّرة تغطّي المشغّل: يُظهر ما يعرضه يوتيوب فعلاً
adb logcat -c
adb shell am start -W -n "$ACT" --es KTStartTab CLIPS --ez KTSkipIntro true --ez KTClipsReveal true
sleep 20; shot 1-youtube-a
sleep 5;  shot 2-youtube-b
adb shell input swipe 540 1600 540 600 200
sleep 15; shot 3-youtube-next
adb logcat -d -v time -s KTClips:D chromium:I AndroidRuntime:E > "$OUT/logcat-youtube.txt" || true
adb shell am force-stop "$PKG"

# ٢) فيديو MP4 عادي في نفس المشغّل: هل تُرسم الصورة وتتحرّك داخل التطبيق؟
adb logcat -c
adb shell am start -W -n "$ACT" --es KTStartTab CLIPS --ez KTSkipIntro true \
  --es KTClipsTestVideo "https://storage.googleapis.com/gtv-videos-bucket/sample/ForBiggerBlazes.mp4"
sleep 15; shot 4-mp4-a
sleep 3;  shot 5-mp4-b
sleep 3;  shot 6-mp4-c
adb logcat -d -v time -s KTClips:D chromium:I AndroidRuntime:E > "$OUT/logcat-mp4.txt" || true

for f in "$OUT"/logcat-*.txt; do
  echo "::group::$f"
  grep -E "KTClips|AndroidRuntime|FATAL|Uncaught" "$f" | grep -v "progress" | head -40
  grep -E "progress" "$f" | head -3
  grep -E "progress" "$f" | tail -3
  echo "::endgroup::"
done

# لقطات الفيديو المتتابعة يجب أن تختلف إن كانت الصورة تتحرّك فعلاً
sha256sum "$OUT"/*.png
