#!/usr/bin/env bash
# Build PulseT.apk from source without Gradle.
#   export BT=$ANDROID_HOME/build-tools/34.0.0
#   export ANDROID_JAR=$ANDROID_HOME/platforms/android-36/android.jar
#   ./build.sh
set -euo pipefail
BT="${BT:?set BT to your build-tools dir}"
ANDROID_JAR="${ANDROID_JAR:?set ANDROID_JAR}"
OUT="${OUT:-$(pwd)/PulseT.apk}"
KS="${KS:-keystore/pulset-release.jks}"
KS_PASS="${KS_PASS:-pulset}"
WANT_CODE=23
WANT_NAME=1.2
grep -q "android:versionCode=\"$WANT_CODE\"" AndroidManifest.xml
grep -q "android:versionName=\"$WANT_NAME\"" AndroidManifest.xml
B=build
rm -rf "$B"; mkdir -p "$B/gen" "$B/classes" "$B/dex"

"$BT/aapt2" compile --dir res -o "$B/res.zip"
"$BT/aapt2" link -o "$B/base.apk" -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml --java "$B/gen" "$B/res.zip" --auto-add-overlay
find src "$B/gen" -name '*.java' > "$B/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -nowarn -classpath "$ANDROID_JAR" \
    -d "$B/classes" @"$B/sources.txt"
find "$B/classes" -name '*.class' > "$B/classlist.txt"
"$BT/d8" --release --min-api 23 --lib "$ANDROID_JAR" --output "$B/dex" @"$B/classlist.txt"
(cd "$B/dex" && zip -q ../base.apk classes.dex)
"$BT/zipalign" -f -p 4 "$B/base.apk" "$B/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
    --out "$OUT" "$B/aligned.apk"
"$BT/apksigner" verify "$OUT"
echo "Built: $OUT"
