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

for f in "$OUT"/logcat-*.txt; do
  echo "::group::$f"
  grep -E "KTClips|AndroidRuntime|FATAL|Uncaught" "$f" | grep -vE "progress|frames" | head -40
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
