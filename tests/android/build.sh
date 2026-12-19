#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SDK="${ANDROID_HOME:-$ROOT/../toolchain/sdk}"
BT="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/34.0.0}"
AJAR="$SDK/platforms/android-${ANDROID_API:-35}/android.jar"
BUILD="$ROOT/build/android-check"
SOURCE="$ROOT/tests/android/RenderCheck.java"
MANIFEST="$ROOT/tests/android/AndroidManifest.xml"
if [ "${OHEALTH_ANDROID_CHECK:-phone}" = watch ]; then
    BUILD="$ROOT/build/android-watch-check"
    SOURCE="$ROOT/tests/android/watch/WatchRoutingCheck.java"
    MANIFEST="$ROOT/tests/android/watch/AndroidManifest.xml"
fi
mkdir -p "$BUILD/classes" "$BUILD/dex"
javac --release 8 -encoding UTF-8 -cp "$AJAR" -d "$BUILD/classes" "$SOURCE"
jar cf "$BUILD/check-classes.jar" -C "$BUILD/classes" .
java -cp "$ROOT/../toolchain/r8-8.13.17.jar" com.android.tools.r8.D8 --lib "$AJAR" --output "$BUILD/dex" "$BUILD/check-classes.jar"
"$BT/aapt" package -f -M "$MANIFEST" -I "$AJAR" -F "$BUILD/check-unsigned.apk"
(cd "$BUILD/dex" && "$BT/aapt" add "$BUILD/check-unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$BUILD/check-unsigned.apk" "$BUILD/check-aligned.apk"
java -cp "$BT/lib/apksigner.jar" com.android.apksigner.ApkSignerTool sign \
    --ks "${OHEALTH_KEYSTORE:-$ROOT/debug.keystore}" --ks-key-alias "${OHEALTH_KS_ALIAS:-androiddebugkey}" \
    --ks-pass "${OHEALTH_KS_PASS:-pass:android}" --out "$BUILD/check.apk" "$BUILD/check-aligned.apk"
echo "$BUILD/check.apk"
