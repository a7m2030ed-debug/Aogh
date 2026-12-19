#!/usr/bin/env bash
# صوت الجماهير لشاشة البداية (٣٫٥ ثانية تقريباً مع تلاشٍ في آخرها).
#
# المصدر: "Millerntor Stadium Crowd Reaction Mood Waves" — itmightgetloud
#   https://freesound.org/s/829456/
# الرخصة: CC0 1.0 (ملكية عامة؛ لا يلزم ذكر المصدر، ونذكره للأمانة).
#
# يُقتطع من الثانية 45.5 ثلاث ثوانٍ ونصف فيها هتاف يعلو ثم يهدأ، ويُخفَّض
# ٥ ديسيبل حتى لا يكون مزعجاً، ثم يُوضع في أندرويد و iOS معاً.
set -euo pipefail
cd "$(dirname "$0")/../.."

src="${1:?usage: make_splash_sound.sh <829456 preview or original file>}"
out=$(mktemp -d)/splash_crowd.mp3

ffmpeg -v error -y -ss 45.5 -t 3.5 -i "$src" \
  -af "volume=-5dB,afade=t=in:st=0:d=0.2,afade=t=out:st=2.4:d=1.1" \
  -ar 44100 -ac 2 -c:a libmp3lame -b:a 128k "$out"

cp "$out" KoraTimeAndroid/app/src/main/res/raw/splash_crowd.mp3
cp "$out" KoraTime/KoraTime/Resources/Assets.xcassets/SplashCrowd.dataset/splash_crowd.mp3
echo "done: $(stat -c %s "$out") bytes"
