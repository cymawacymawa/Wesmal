#!/usr/bin/env bash
# Baut und signiert wesmal.apk
# Nutzung: VERSION=1.2.0 REPO=owner/wesmal KEYSTORE=pfad KS_PASS=... ./build.sh
set -euo pipefail
cd "$(dirname "$0")"
: "${VERSION:?VERSION fehlt}" "${REPO:?REPO fehlt}" "${KEYSTORE:?KEYSTORE fehlt}" "${KS_PASS:?KS_PASS fehlt}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
BT="$SDK/build-tools/35.0.0"; PJ="$SDK/platforms/android-35/android.jar"
IFS=. read -r MA MI PA _ <<<"${VERSION}.0.0"
CODE=$(( ${MA:-0}*10000 + ${MI:-0}*100 + ${PA:-0} ))

rm -rf build && mkdir -p build/gen build/classes build/dex build/assets
sed "s#__REPO__#${REPO}#g" assets/index.html > build/assets/index.html
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$PJ" --manifest AndroidManifest.xml -A build/assets \
  --java build/gen build/res.zip --min-sdk-version 24 --target-sdk-version 35 \
  --version-name "$VERSION" --version-code "$CODE"
javac -nowarn --release 11 -cp "$PJ" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --release --min-api 24 --lib "$PJ" --output build/dex $(find build/classes -name '*.class')
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias wesmal --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" --out wesmal.apk build/aligned.apk
echo "wesmal.apk $VERSION ($CODE) fertig"
