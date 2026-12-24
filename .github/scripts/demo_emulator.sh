#!/usr/bin/env bash
# فحص نسخة العرض على محاكي: تفتح أم تنقفل حسب ملف التحكم، وشاشة «يلزم
# اتصال» حين لا إنترنت في أول فتح. اللقطات في demo-check/.
set -uo pipefail
OUT=demo-check
mkdir -p "$OUT"
PKG=com.koratime.app.demo
ACT="$PKG/com.koratime.MainActivity"

shot() { adb exec-out screencap -p > "$OUT/$1.png"; echo "لقطة $1"; }
resumed() { adb shell dumpsys activity activities | grep -m1 -E "mResumedActivity|topResumedActivity" | tee -a "$OUT/activities.txt"; }

adb install -r KoraTime-Demo.apk
curl -s -D - -o /dev/null "https://raw.githubusercontent.com/a7m2030ed-debug/Aogh/refs/heads/claude/kora-time-ios-app-q9dalt/demo/control.json" | grep -i "^date" || true
adb logcat -c

echo "== أول فتح بالإنترنت" | tee -a "$OUT/activities.txt"
adb shell am start -W -n "$ACT" --ez KTSkipIntro true
sleep 4; shot 1-first-open-toast
sleep 12; shot 2-after-16s; resumed

echo "== بلا إنترنت وبيانات ممسوحة" | tee -a "$OUT/activities.txt"
adb shell am force-stop "$PKG"
adb shell pm clear "$PKG"
adb shell svc wifi disable; adb shell svc data disable
sleep 3
adb shell am start -W -n "$ACT" --ez KTSkipIntro true
sleep 14; shot 3-offline; resumed

echo "== رجوع الإنترنت ثم فتح من جديد" | tee -a "$OUT/activities.txt"
adb shell svc wifi enable; adb shell svc data enable
sleep 10
adb shell am force-stop "$PKG"
adb shell am start -W -n "$ACT" --ez KTSkipIntro true
sleep 16; shot 4-online-again; resumed

adb logcat -d -v time -s AndroidRuntime:E > "$OUT/crash.txt" || true
grep -c "FATAL" "$OUT/crash.txt" && cat "$OUT/crash.txt" | head -40 || echo "لا انهيار"
