#!/usr/bin/env bash
# OHealthBridge standalone build (macOS/Linux/Windows Git Bash + JDK17)
# 现代 libxposed API 模块: META-INF/xposed/{java_init.list,module.prop,scope.list}
set -e

ROOT="$(cd "$(dirname "$0")" && pwd)"
if command -v cygpath >/dev/null 2>&1; then
    SDK="$(cygpath -u "${ANDROID_HOME:-$ROOT/../analysis/tools/android-sdk}")"
    EXE=.exe
    CPSEP=';'
    DEFAULT_BT=36.0.0
else
    SDK="${ANDROID_HOME:-$ROOT/../toolchain/sdk}"
    EXE=
    CPSEP=':'
    DEFAULT_BT=34.0.0
fi
BT="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/$DEFAULT_BT}"
API="${ANDROID_API:-35}"
AJAR="$SDK/platforms/android-$API/android.jar"
BUILD="$ROOT/build"
EDITION="${OHEALTH_EDITION:-full}"
if [ "$EDITION" = full ]; then
    OUT_APK="${OUT_APK:-$ROOT/OHealthBridge-honor.apk}"
else
    case "$EDITION" in forwarding|mijia|combined) ;; *) echo "Unknown phone edition: $EDITION" >&2; exit 1 ;; esac
    OUT_APK="${OUT_APK:-$ROOT/OHealthBridge-$EDITION.apk}"
fi
KOTLIN_LIB="${KOTLIN_LIB:-$ROOT/../toolchain/kotlin}"
if [ ! -f "$KOTLIN_LIB/kotlin-stdlib-1.9.23.jar" ]; then
    PROFILE_DIR="$(cygpath -u "${USERPROFILE:-$HOME}" 2>/dev/null || echo "${USERPROFILE:-$HOME}")"
    KOTLIN_LIB="$(find "$PROFILE_DIR/.gradle/wrapper/dists" -name 'kotlin-compiler-embeddable-1.9.23.jar' -print -quit | while IFS= read -r compiler; do dirname "$compiler"; done)"
fi
STDLIB="$KOTLIN_LIB/kotlin-stdlib-1.9.23.jar"
[ -f "$STDLIB" ] || { echo "Set KOTLIN_LIB to the Gradle 8.9 lib directory (Kotlin 1.9.23)." >&2; exit 1; }

JAVAC="${JAVAC:-javac}"
AAPT="$BT/aapt$EXE"
ZIPALIGN="$BT/zipalign$EXE"
verify_sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum -c -; else shasum -a 256 -c -; fi; }
R8_JAR="${R8_JAR:-$ROOT/../toolchain/r8-8.13.17.jar}"
[ -f "$R8_JAR" ] || R8_JAR="$BT/lib/d8.jar"
D8() { java -cp "$R8_JAR" com.android.tools.r8.D8 "$@"; }
APKSIGNER() { java -cp "$BT/lib/apksigner.jar" com.android.apksigner.ApkSignerTool "$@"; }

# Windows javac/d8 读不了 /c/... 风格路径, 统一转 C:/...
to_win() { cygpath -m "$1" 2>/dev/null || echo "$1"; }

echo "== 0. check toolchain =="
[ -f "$AJAR" ]   || { echo "missing android.jar: $AJAR"; exit 1; }
[ -f "$AAPT" ]   || { echo "missing aapt: $AAPT"; exit 1; }
[ -f "$BT/lib/d8.jar" ] || { echo "missing d8.jar"; exit 1; }

rm -rf "$BUILD"
mkdir -p "$BUILD/obj" "$BUILD/apistub" "$BUILD/dex" "$BUILD/unsigned" "$BUILD/meta/META-INF/xposed" "$BUILD/aidl"

DEPS="$ROOT/.deps"
mkdir -p "$DEPS"
[ -f "$DEPS/dexkit.aar" ] || curl -fL --retry 3 'https://repo.maven.apache.org/maven2/org/luckypray/dexkit/2.0.2/dexkit-2.0.2.aar' -o "$DEPS/dexkit.aar"
[ -f "$DEPS/flatbuffers.jar" ] || curl -fL --retry 3 'https://repo.maven.apache.org/maven2/com/google/flatbuffers/flatbuffers-java/23.5.26/flatbuffers-java-23.5.26.jar' -o "$DEPS/flatbuffers.jar"
echo "430140012bd24a5747dc419485aae01e7e00fa9d18b37343058c0f643e762715  $DEPS/dexkit.aar" | verify_sha256
echo "8d10cac2ea9878896077ba437d76fdb1b9a07f55a863c560bb8a024b04103f8b  $DEPS/flatbuffers.jar" | verify_sha256
(cd "$DEPS" && unzip -oq dexkit.aar)
DEXKIT="$DEPS/classes.jar"
FLATBUFFERS="$DEPS/flatbuffers.jar"
LIBXPOSED_VERSION=102.0.0
LIBXPOSED_REPO=https://repo.maven.apache.org/maven2/io/github/libxposed
[ -f "$DEPS/service.aar" ] || curl -fL --retry 3 "$LIBXPOSED_REPO/service/$LIBXPOSED_VERSION/service-$LIBXPOSED_VERSION.aar" -o "$DEPS/service.aar"
[ -f "$DEPS/interface.aar" ] || curl -fL --retry 3 "$LIBXPOSED_REPO/interface/$LIBXPOSED_VERSION/interface-$LIBXPOSED_VERSION.aar" -o "$DEPS/interface.aar"
echo "a665e4af4638924047f5d5cb610553e15bc2c0ea2ce64a27afb6dee257ff014c  $DEPS/service.aar" | verify_sha256
echo "4e0b76d6050be1d3dc0d35525180ad7d9b60a47fd8d8fe1d18c2bdc840be9ddb  $DEPS/interface.aar" | verify_sha256
unzip -oq "$DEPS/service.aar" classes.jar -d "$DEPS/service"
unzip -oq "$DEPS/interface.aar" classes.jar -d "$DEPS/interface"
SERVICE="$(to_win "$DEPS/service/classes.jar")"
SERVICE_INTERFACE="$(to_win "$DEPS/interface/classes.jar")"
[ -f "$DEPS/dadb.jar" ] || curl -fL --retry 3 'https://repo.maven.apache.org/maven2/dev/mobile/dadb/1.2.10/dadb-1.2.10.jar' -o "$DEPS/dadb.jar"
[ -f "$DEPS/okio.jar" ] || curl -fL --retry 3 'https://repo.maven.apache.org/maven2/com/squareup/okio/okio/2.10.0/okio-2.10.0.jar' -o "$DEPS/okio.jar"
echo "5c46ff53c6d6c280cfc7d19fc00886df3517755dfd0c514a9f9c1cd4c641b8d7  $DEPS/dadb.jar" | verify_sha256
echo "a27f091d34aa452e37227e2cfa85809f29012a8ef2501a9b5a125a978e4fcbc1  $DEPS/okio.jar" | verify_sha256
DADB="$(to_win "$DEPS/dadb.jar")"
OKIO="$(to_win "$DEPS/okio.jar")"

echo "== 1. compile libxposed API stub (compile-only, never dexed) =="
find "$ROOT/apistub" -name '*.java' | while read -r f; do to_win "$f"; done > "$BUILD/api_sources.txt"
"$JAVAC" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$(to_win "$AJAR")" \
    -d "$(to_win "$BUILD/apistub")" @"$(to_win "$BUILD/api_sources.txt")"

echo "== 2. generate and compile camera Binder interfaces =="
find "$ROOT/camera/aidl" -name '*.aidl' | while read -r f; do
    "$BT/aidl$EXE" "-p$(to_win "$SDK/platforms/android-$API/framework.aidl")" \
        "-I$(to_win "$ROOT/camera/aidl")" "-o$(to_win "$BUILD/aidl")" "$(to_win "$f")"
done
find "$BUILD/aidl" -name '*.java' | while read -r f; do to_win "$f"; done > "$BUILD/aidl_sources.txt"
"$JAVAC" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$(to_win "$AJAR")" -d "$(to_win "$BUILD/obj")" @"$(to_win "$BUILD/aidl_sources.txt")"

echo "== 3. compile camera bridge Kotlin =="
find "$ROOT/camera/src" -name '*.kt' | while read -r f; do to_win "$f"; done > "$BUILD/kotlin_sources.txt"
java -cp "$(to_win "$KOTLIN_LIB")/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 \
    -classpath "$(to_win "$AJAR")${CPSEP}$(to_win "$BUILD/apistub")${CPSEP}$(to_win "$BUILD/obj")${CPSEP}$(to_win "$STDLIB")${CPSEP}$(to_win "$DEXKIT")${CPSEP}$(to_win "$FLATBUFFERS")" \
    -d "$(to_win "$BUILD/obj")" @"$(to_win "$BUILD/kotlin_sources.txt")"

echo "== 4. compile module sources (Java 8 + Android API classpath) =="
find "$ROOT/src" "$ROOT/shared/src" -name '*.java' | while read -r f; do to_win "$f"; done > "$BUILD/module_sources.txt"
"$JAVAC" -encoding UTF-8 --release 8 \
    -classpath "$(to_win "$AJAR")${CPSEP}$(to_win "$BUILD/apistub")${CPSEP}$(to_win "$BUILD/obj")${CPSEP}$(to_win "$STDLIB")${CPSEP}$(to_win "$DEXKIT")${CPSEP}$(to_win "$FLATBUFFERS")${CPSEP}$SERVICE${CPSEP}$SERVICE_INTERFACE${CPSEP}$DADB${CPSEP}$OKIO" \
    -d "$(to_win "$BUILD/obj")" \
    -nowarn @"$(to_win "$BUILD/module_sources.txt")"

echo "== 3. dex (module classes only, API stubs excluded) ="
(cd "$BUILD/obj" && find . -name '*.class' | while read -r f; do to_win "$PWD/$f"; done) > "$BUILD/dex_inputs.txt"
D8 --release --min-api 26 --lib "$AJAR" --classpath "$(to_win "$BUILD/apistub")" --output "$BUILD/dex" @"$(to_win "$BUILD/dex_inputs.txt")" "$(to_win "$STDLIB")" "$(to_win "$DEXKIT")" "$(to_win "$FLATBUFFERS")" "$SERVICE" "$SERVICE_INTERFACE" "$DADB" "$OKIO"

echo "== 4. package resources/manifest =="
MANIFEST="$ROOT/AndroidManifest.xml"
cp "$ROOT/META-INF/xposed/"{java_init.list,module.prop,scope.list} "$BUILD/meta/META-INF/xposed/"
if [ "$EDITION" != full ]; then
    python3 "$ROOT/tools/editions.py" phone "$EDITION" "$BUILD/meta"
    MANIFEST="$BUILD/meta/AndroidManifest.xml"
fi
"$AAPT" package -f \
    -M "$MANIFEST" \
    -S "$ROOT/res" \
    -I "$AJAR" \
    -F "$BUILD/unsigned/base.apk"

echo "== 5. add classes.dex =="
(cd "$BUILD/dex" && "$AAPT" add "$BUILD/unsigned/base.apk" classes.dex)

echo "== 6. add META-INF/xposed files =="
cp "$ROOT/META-INF/OHealthFluidUnlock-LICENSE.txt" "$ROOT/META-INF/DexKit-LICENSE.txt" "$ROOT/META-INF/FlatBuffers-LICENSE.txt" "$ROOT/META-INF/libxposed-service-LICENSE.txt" "$BUILD/meta/META-INF/"
(cd "$BUILD/meta" && "$AAPT" add "$(to_win "$BUILD/unsigned/base.apk")" \
    META-INF/xposed/java_init.list META-INF/xposed/module.prop META-INF/xposed/scope.list META-INF/OHealthFluidUnlock-LICENSE.txt META-INF/DexKit-LICENSE.txt META-INF/FlatBuffers-LICENSE.txt META-INF/libxposed-service-LICENSE.txt)
cp "$ROOT/META-INF/ADB-NOTICES.txt" "$BUILD/meta/META-INF/"
(cd "$BUILD/meta" && "$AAPT" add "$(to_win "$BUILD/unsigned/base.apk")" META-INF/ADB-NOTICES.txt)

for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    mkdir -p "$BUILD/native/lib/$abi"
    cp "$DEPS/jni/$abi/libdexkit.so" "$BUILD/native/lib/$abi/"
    (cd "$BUILD/native" && "$AAPT" add "$(to_win "$BUILD/unsigned/base.apk")" "lib/$abi/libdexkit.so")
done

echo "== 7. zipalign =="
"$ZIPALIGN" -f 4 "$BUILD/unsigned/base.apk" "$BUILD/unsigned/aligned.apk"

echo "== 8. sign =="
if [ -n "${OHEALTH_SIGNING_SCRIPT:-}" ]; then
    POWERSHELL="$(command -v pwsh.exe || command -v powershell.exe)"
    "$POWERSHELL" -NoProfile -ExecutionPolicy RemoteSigned -File "$(to_win "$OHEALTH_SIGNING_SCRIPT")" \
        -InputApk "$(to_win "$BUILD/unsigned/aligned.apk")" -OutputApk "$(to_win "$OUT_APK")"
else
    KS="${OHEALTH_KEYSTORE:-$ROOT/debug.keystore}"
    if [ ! -f "$KS" ]; then
        [ -z "${OHEALTH_KEYSTORE:-}" ] || { echo "Configured keystore not found" >&2; exit 1; }
        keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
            -alias androiddebugkey -dname "CN=Android Debug,O=Android,C=US" \
            -keyalg RSA -keysize 2048 -validity 10000
    fi
    APKSIGNER sign --ks "$KS" --ks-pass "${OHEALTH_KS_PASS:-pass:android}" \
        --ks-key-alias "${OHEALTH_KS_ALIAS:-androiddebugkey}" --out "$OUT_APK" "$BUILD/unsigned/aligned.apk"
fi
APKSIGNER verify --print-certs "$OUT_APK" | head -2

echo "== done: $OUT_APK =="
ls -la "$OUT_APK"

