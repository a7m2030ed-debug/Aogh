#!/usr/bin/env bash
# يشغّل تبويب المقاطع على محاكي أندرويد ويلتقط صوراً متتابعة وسجلّ المشغّل:
# هل تظهر الصورة فعلاً (لا صوت فقط)، وكم تأخذ حتى تبدأ، وهل يتقدّم الفيديو،
# وهل ينتقل السحب للمقطع التالي.
set -uo pipefail

OUT=clips-check
mkdir -p "$OUT"
PKG=com.koratime.app

adb install -r KoraTime.apk
adb logcat -c
START=$(date +%s)
adb shell am start -n "$PKG/com.koratime.MainActivity" --es KTStartTab CLIPS --ez KTSkipIntro true

shot() {
  adb exec-out screencap -p > "$OUT/$1.png"
  echo "لقطة $1 بعد $(( $(date +%s) - START )) ثانية"
}

sleep 20; shot 1-first-a
sleep 4;  shot 2-first-b
sleep 4;  shot 3-first-c

# السحب للأعلى: المقطع الثاني
adb shell input swipe 540 1600 540 600 200
sleep 15; shot 4-second-a
sleep 4;  shot 5-second-b

# مرة ثالثة
adb shell input swipe 540 1600 540 600 200
sleep 15; shot 6-third-a
sleep 4;  shot 7-third-b

adb logcat -d -v time -s KTClips:D chromium:I AndroidRuntime:E ActivityTaskManager:I > "$OUT/logcat.txt" || true
echo "::group::سجلّ المشغّل"
grep -E "KTClips" "$OUT/logcat.txt" | head -60
echo "::endgroup::"
echo "::group::انهيار أو خروج"
grep -E "AndroidRuntime|FATAL|ActivityTaskManager.*(START|Force|died)" "$OUT/logcat.txt" | head -40
echo "::endgroup::"
echo "::group::رسائل chromium"
grep -E "chromium" "$OUT/logcat.txt" | head -40
echo "::endgroup::"

# اللقطات المتتابعة لنفس المقطع يجب أن تختلف إن كان الفيديو يتحرّك فعلاً
sha256sum "$OUT"/*.png
