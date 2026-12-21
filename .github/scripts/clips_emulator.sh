#!/usr/bin/env bash
# يشغّل تبويب المقاطع على محاكي أندرويد ويلتقط صوراً متتابعة وسجلّ المشغّل:
# هل تظهر الصورة فعلاً (لا صوت فقط)، وكم تأخذ حتى تبدأ، وهل يتقدّم الفيديو.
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

sleep 20; shot 1-first-20s
sleep 6;  shot 2-first-26s
sleep 6;  shot 3-first-32s

# السحب للأعلى: المقطع الثاني
adb shell input swipe 540 1700 540 500 250
sleep 15; shot 4-second-15s
sleep 6;  shot 5-second-21s

# مرة ثالثة
adb shell input swipe 540 1700 540 500 250
sleep 15; shot 6-third-15s

adb logcat -d -v time -s KTClips:D chromium:I cr_media:I > "$OUT/logcat.txt" || true
echo "::group::سجلّ المشغّل"
grep -E "KTClips" "$OUT/logcat.txt" | head -60
echo "::endgroup::"
echo "::group::أخطاء chromium"
grep -iE "error|fail|decoder" "$OUT/logcat.txt" | grep -v KTClips | head -40
echo "::endgroup::"

# اللقطات المتتابعة لنفس المقطع يجب أن تختلف إن كان الفيديو يتحرّك فعلاً
sha256sum "$OUT"/*.png
