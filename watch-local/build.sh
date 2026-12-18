#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
MODULE="$(cd "$ROOT/.." && pwd)"
SDK="${ANDROID_HOME:-$MODULE/../toolchain/sdk}"
BT="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/34.0.0}"
AJAR="$SDK/platforms/android-${ANDROID_API:-35}/android.jar"
R8="${R8_JAR:-$MODULE/../toolchain/r8-8.13.17.jar}"
KEYSTORE="${OHEALTH_KEYSTORE:-$MODULE/debug.keystore}"
if [ -z "${OHEALTH_SIGNING_SCRIPT:-}" ] && [ ! -f "$KEYSTORE" ]; then
    echo "Build the main module first, or configure its signing key." >&2
    exit 1
fi
BUILD="$ROOT/build"
VERSION="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$ROOT/AndroidManifest.xml")"
OUTPUT="$ROOT/WatchLocalVoice-$VERSION.apk"
EDITION="${OHEALTH_EDITION:-full}"
if [ "$EDITION" != full ]; then
    case "$EDITION" in gestures|voice|navigation|navigation-gestures|voice-gestures|voice-navigation) ;;
        *) echo "Unknown watch edition: $EDITION" >&2; exit 1 ;;
    esac
    OUTPUT="$ROOT/WatchLocalVoice-$EDITION-$VERSION.apk"
fi
rm -rf "$BUILD/classes" "$BUILD/dex"
mkdir -p "$BUILD/classes" "$BUILD/dex"
if [ "$EDITION" = gestures ]; then
    find "$ROOT/src" \( -name 'Wrist*.java' -o -name 'Gesture*.java' -o -name McuPinch.java -o -name WatchPage.java \) > "$BUILD/sources.txt"
else
    find "$ROOT/src" "$MODULE/shared/src" -name '*.java' > "$BUILD/sources.txt"
fi
javac -encoding UTF-8 --release 8 -cp "$AJAR" -d "$BUILD/classes" @"$BUILD/sources.txt"
(cd "$BUILD/classes" && find "$PWD" -name '*.class') > "$BUILD/classes.txt"
java -cp "$R8" com.android.tools.r8.D8 --min-api 26 --lib "$AJAR" --output "$BUILD/dex" @"$BUILD/classes.txt"
if [ "$EDITION" = full ]; then
    cp "$ROOT/AndroidManifest.xml" "$BUILD/AndroidManifest.xml"
    if [ "${LOCAL_PROVISIONING:-0}" = "1" ]; then
        sed -i.bak 's/android:debuggable="false"/android:debuggable="true"/' "$BUILD/AndroidManifest.xml"
    fi
elif [ "${LOCAL_PROVISIONING:-0}" = "1" ]; then
    python3 "$MODULE/tools/editions.py" watch "$EDITION" "$BUILD" --provisioning
else
    python3 "$MODULE/tools/editions.py" watch "$EDITION" "$BUILD"
fi
if [ "${LOCAL_PROVISIONING:-0}" = "1" ]; then
    OUTPUT="${OUTPUT%.apk}-provisioning.apk"
fi
"$BT/aapt" package -f -M "$BUILD/AndroidManifest.xml" -S "$ROOT/res" -I "$AJAR" -F "$BUILD/base.apk"
(cd "$BUILD/dex" && "$BT/aapt" add "$BUILD/base.apk" classes.dex)
"$BT/zipalign" -f 4 "$BUILD/base.apk" "$BUILD/aligned.apk"
if [ -n "${OHEALTH_SIGNING_SCRIPT:-}" ]; then
    POWERSHELL="$(command -v pwsh.exe || command -v powershell.exe)"
    "$POWERSHELL" -NoProfile -ExecutionPolicy RemoteSigned -File "$(cygpath -m "$OHEALTH_SIGNING_SCRIPT")" \
        -InputApk "$(cygpath -m "$BUILD/aligned.apk")" -OutputApk "$(cygpath -m "$OUTPUT")"
else
    java -cp "$BT/lib/apksigner.jar" com.android.apksigner.ApkSignerTool sign --ks "$KEYSTORE" \
        --ks-pass "${OHEALTH_KS_PASS:-pass:android}" --ks-key-alias "${OHEALTH_KS_ALIAS:-androiddebugkey}" \
        --out "$OUTPUT" "$BUILD/aligned.apk"
fi
java -cp "$BT/lib/apksigner.jar" com.android.apksigner.ApkSignerTool verify "$OUTPUT"
