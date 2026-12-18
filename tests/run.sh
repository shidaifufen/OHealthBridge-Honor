#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-$ROOT/../toolchain/sdk}"
ANDROID_JAR="$SDK/platforms/${ANDROID_PLATFORM:-android-35}/android.jar"
CLASSES="$ROOT/build/obj"
TEST_CLASSES="$ROOT/build/tests"
[ -f "$ANDROID_JAR" ] || { echo "Android platform jar missing; set ANDROID_HOME" >&2; exit 1; }
[ -d "$CLASSES" ] || { echo "Run bash build.sh first" >&2; exit 1; }
mkdir -p "$TEST_CLASSES"
tests=(
 dev.ohealth.bridge.HealthInterfaceResolverTest
 dev.ohealth.bridge.earbuds.EarbudCycleTest
 dev.ohealth.bridge.fluid.HonorMilestoneTrackerTest
 dev.ohealth.bridge.fluid.HonorCardFilterTest
 dev.ohealth.bridge.fluid.TransitWatchTextTest
 dev.ohealth.bridge.fluid.TransitAlertsTest
 dev.ohealth.bridge.wechat.CallReadinessTest
 dev.ohealth.bridge.installer.InstallTargetTest
 dev.ohealth.bridge.sleep.SnoreSessionTest
 dev.ohealth.bridge.watchcard.WatchCardStatusTest
 dev.ohealth.bridge.watchcard.RelayRecoveryGateTest
 dev.ohealth.bridge.widget.ResponsiveWidgetTest
 dev.ohealth.bridge.battery.ChargeCycleTest
)
sources=()
for test in "${tests[@]}"; do sources+=("$ROOT/tests/${test//.//}.java"); done
javac -encoding UTF-8 -cp "$CLASSES:$ANDROID_JAR" -d "$TEST_CLASSES" "${sources[@]}"
for test in "${tests[@]}"; do java -cp "$TEST_CLASSES:$CLASSES:$ANDROID_JAR" "$test"; done
javac -encoding UTF-8 -d "$TEST_CLASSES" \
 "$ROOT/watch-local/src/dev/ohealth/watchlocal/HapticPattern.java" \
 "$ROOT/watch-local/tests/dev/ohealth/watchlocal/HapticPatternTest.java"
java -cp "$TEST_CLASSES" dev.ohealth.watchlocal.HapticPatternTest
wrist="$ROOT/watch-local/src/dev/ohealth/watchlocal"
wrist_tests="$ROOT/watch-local/tests/dev/ohealth/watchlocal"
javac -encoding UTF-8 -d "$TEST_CLASSES" \
 "$wrist/Gesture.java" "$wrist/WristGestureRules.java" "$wrist/WristGestureProfile.java" \
 "$wrist/WristTurnDetector.java" "$wrist/WristFlickDetector.java" "$wrist/WristFlipDetector.java" "$wrist/WristFlipRecording.java" "$wrist/WristMotionGate.java" "$wrist/WristWorkoutProfile.java" \
 "$wrist_tests/WristTurnDetectorTest.java" "$wrist_tests/WristGestureDetectorTest.java" \
 "$wrist_tests/WristGestureProfileTest.java" "$wrist_tests/WristWakeTest.java"
for name in WristTurnDetectorTest WristGestureDetectorTest WristGestureProfileTest WristWakeTest; do
 java -cp "$TEST_CLASSES" "dev.ohealth.watchlocal.$name"
done
python3 "$ROOT/tests/check_editions.py"
