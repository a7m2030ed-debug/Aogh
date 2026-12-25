#!/usr/bin/env bash
# يبني nadeem.apk بأدوات Ubuntu الرسمية، بلا Gradle ولا Android Studio:
#   apt-get install aapt apksigner zipalign dalvik-exchange libandroid-23-java default-jdk-headless
# التوقيع: KEYSTORE و KEYSTORE_PASS. احتفظ بالملف: بدونه لا يُثبَّت أي تحديث فوق النسخة القديمة.
set -euo pipefail
cd "$(dirname "$0")"
ONLY=${1:-}
: "${KEYSTORE:?مسار ملف التوقيع}" "${KEYSTORE_PASS:?كلمة مروره}"
VERSION_CODE=${VERSION_CODE:-1} VERSION_NAME=${VERSION_NAME:-1.0}
JAR=/usr/lib/android-sdk/platforms/android-23/android.jar
N=../node_modules W=build/assets/www
rm -rf build && mkdir -p $W/vendor $W/fonts build/gen build/classes build/dex

cp ../public/{app.js,styles.css,sadu.svg} $W/ && cp -r ../public/icons $W/
sed -e '/rel="manifest"/d' -e 's#<script src="/app.js"#<script src="/local.js" defer></script>\n&#' ../public/index.html > $W/index.html
grep -q local.js $W/index.html
cp $N/marked/lib/marked.umd.js $W/vendor/marked.js
cp $N/dompurify/dist/purify.min.js $W/vendor/purify.js
cp $N/@highlightjs/cdn-assets/highlight.min.js $W/vendor/highlight.js
for s in "ar arabic" "la latin"; do set -- $s
  for w in 400 600; do cp $N/@fontsource/ibm-plex-sans-arabic/files/ibm-plex-sans-arabic-$2-$w-normal.woff2 $W/fonts/plex-$1-$w.woff2; done
  cp $N/@fontsource-variable/readex-pro/files/readex-pro-$2-wght-normal.woff2 $W/fonts/readex-$1.woff2
done
npx --yes esbuild@0.28.2 local.js --bundle --minify --format=iife --platform=browser --target=chrome100 --outfile=$W/local.js --log-level=warning
[ "$ONLY" = web ] && exit 0

aapt package -f -m -M AndroidManifest.xml -S res -A build/assets -I $JAR -J build/gen -F build/raw.apk \
  --min-sdk-version 24 --target-sdk-version 34 --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"
javac -nowarn -Xlint:-options -encoding UTF-8 -source 8 -target 8 -bootclasspath $JAR -d build/classes build/gen/app/nadeem/chat/R.java java/app/nadeem/chat/*.java
dalvik-exchange --dex --min-sdk-version=24 --output=build/dex/classes.dex build/classes
(cd build/dex && zip -q ../raw.apk classes.dex)
zipalign -f 4 build/raw.apk build/aligned.apk
apksigner sign --ks "$KEYSTORE" --ks-pass env:KEYSTORE_PASS --min-sdk-version 24 --out nadeem.apk build/aligned.apk
rm -f nadeem.apk.idsig
apksigner verify --min-sdk-version 24 nadeem.apk
ls -l nadeem.apk
