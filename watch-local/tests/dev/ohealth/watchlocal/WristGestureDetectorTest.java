package dev.ohealth.watchlocal;

/** Tests for WristFlickDetector (downward wrist flick) and WristFlipDetector (palm reversal). */
public final class WristGestureDetectorTest {
    private static int checks;

    // ---- WristFlickDetector tests ----

    private static void testFlick() {
        // 1 — basic downward flick triggers
        {
            WristFlickDetector d = new WristFlickDetector(7.0f, null);
            long t = 1000;
            boolean hit = false;
            for (int i = 0; i < 8; i++) { t += 20; if (d.update(t, 0, 0, -8.5f)) hit = true; }
            t += 20; if (d.update(t, 0, 0, -1f)) hit = true; // end burst
            check(hit, "flick basic triggers");
        }

        // 2 — flick too short (< MIN_BURST_MS = 40ms) does not trigger
        {
            WristFlickDetector d = new WristFlickDetector(7.0f, null);
            long t = 1000;
            boolean hit = false;
            t += 20; d.update(t, 0, 0, -8.5f); // 1 tick = 20ms < 40ms
            t += 20; if (d.update(t, 0, 0, -1f)) hit = true;
            check(!hit, "flick too short rejected");
        }

        // 3 — lateral dominance rejects the downward impulse.
        {
            WristFlickDetector d = new WristFlickDetector(7.0f, null);
            long t = 1000;
            boolean hit = false;
            for (int i = 0; i < 8; i++) { t += 20; if (d.update(t, 8f, 0, -8.5f)) hit = true; }
            t += 20; if (d.update(t, 0, 0, 0)) hit = true;
            check(!hit, "flick lateral dominant rejected");
        }

        // 4 — cooldown: second flick immediately after is ignored
        {
            WristFlickDetector d = new WristFlickDetector(7.0f, null);
            long t = 1000;
            int hits = 0;
            for (int i = 0; i < 8; i++) { t += 20; d.update(t, 0, 0, -8.5f); }
            t += 20; if (d.update(t, 0, 0, 0)) hits++;
            // Second flick immediately
            for (int i = 0; i < 8; i++) { t += 20; d.update(t, 0, 0, -8.5f); }
            t += 20; if (d.update(t, 0, 0, 0)) hits++;
            check(hits <= 1, "flick cooldown blocks repeat");
        }

        // 5 — upward impulse (z positive) does not trigger flick
        {
            WristFlickDetector d = new WristFlickDetector(7.0f, null);
            long t = 1000;
            boolean hit = false;
            for (int i = 0; i < 8; i++) { t += 20; if (d.update(t, 0, 0, 9.5f)) hit = true; }
            t += 20; if (d.update(t, 0, 0, 0)) hit = true;
            check(!hit, "upward impulse not a flick");
        }
    }

    private static boolean diagonalFlick(WristFlickDetector detector, float x, float y, float z) {
        long now = 600;
        detector.update(now, 0, 0, 0);
        for (int i = 0; i < 6; i++) detector.update(now += 20, x, y, z);
        return detector.update(now + 20, 0, 0, 0);
    }

    private static void testWeakFlick() {
        for (int ticks = 2; ticks <= 3; ticks++) {
            WristFlickDetector detector = new WristFlickDetector(4.5f, null);
            long time = 1000;
            detector.update(time, 0, 0, 0);
            for (int i = 0; i < ticks; i++) detector.update(time += 20, 0, 0, -4.9f);
            check(detector.update(time + 20, 0, 0, 0) == (ticks == 3),
                    "weak downward flick needs three sensor intervals");
        }
    }

    private static void testShortAngledFlick() {
        WristFlickDetector detector = new WristFlickDetector(4.2f, null);
        detector.update(1000, 0, 0, 0);
        detector.update(1020, 3.5f, 0, -5.0f);
        detector.update(1039, 3.1f, 0, -4.5f);
        check(detector.update(1058, .4f, 0, -.5f),
                "two directed samples over 38 ms accept a short, moderately angled flick");

        WristFlickDetector impulse = new WristFlickDetector(4.2f, null);
        impulse.update(1000, 0, 0, 0);
        impulse.update(1019, 3.5f, 0, -5.0f);
        check(!impulse.update(1038, 0, 0, 0), "one-sample spike remains rejected");
    }

    private static void testDirectionalCalibration() {
        WristFlickDetector initial = new WristFlickDetector(5f, null);
        check(!diagonalFlick(initial, 7f, -1f, -4f), "vertical-only profile rejects the diagonal gesture");

        WristFlickDetector probe = new WristFlickDetector(4.2f, 350, WristFlickDetector.Direction.DOWN, true, null);
        check(diagonalFlick(probe, 7f, -1f, -4f), "training accepts a strong sideways departure with a downward component");
        check(probe.recognizedDirection.offsetDegrees() > 50 && probe.recognizedDirection.x > 0,
                "training retains both direction and amount of lateral offset");
        WristFlickDetector novice = new WristFlickDetector(4.2f, 350, WristFlickDetector.Direction.DOWN, true, null);
        check(!diagonalFlick(novice, 7f, -1f, 0f), "calibration rejects purely sideways movement");

        WristGestureProfile.Calibration calibration = new WristGestureProfile.Calibration();
        calibration.add(probe.recognizedStrength, probe.recognizedTiming, probe.recognizedDirection);
        calibration.add(7.5f, 120, WristFlickDetector.Direction.from(-6f, 0f, -4f));
        check(calibration.count() == 1, "opposite sideways direction is not a consistent sample");
        calibration.add(7.7f, 110, WristFlickDetector.Direction.from(6f, -1.4f, -4f));
        check(calibration.add(7.2f, 130, WristFlickDetector.Direction.from(7.2f, -.6f, -4.4f)),
                "three consistent samples complete calibration");
        WristGestureProfile tuned = calibration.result(Gesture.FLICK_DOWN,
                WristGestureProfile.defaults(Gesture.FLICK_DOWN, 0));
        check(tuned.flickDirection.x > .7f && tuned.flickDirection.y < 0f, "saved direction uses the sample average");
        check(diagonalFlick(new WristFlickDetector(tuned.threshold(), tuned.windowMs, tuned.flickDirection, false, null),
                5.5f, -.4f, -3f), "calibrated detector accepts a softer diagonal motion");
        check(!diagonalFlick(new WristFlickDetector(tuned.threshold(), tuned.windowMs, tuned.flickDirection, false, null),
                -5.5f, -.4f, -3f), "calibrated detector rejects the mirrored lateral direction");
        check(!diagonalFlick(new WristFlickDetector(tuned.threshold(), tuned.windowMs, tuned.flickDirection, false, null),
                8f, 0, 0f), "calibrated detector rejects pure lateral movement");
    }

    private static final class FlipRun {
        final WristFlipDetector detector;
        long now = 1000;
        int hits;

        FlipRun(float angle, int timeMs) {
            this(angle, timeMs, false);
        }

        FlipRun(float angle, int timeMs, boolean downward) {
            detector = new WristFlipDetector(angle, timeMs, null, downward);
        }

        void hold(float tilt, int ticks) { hold(tilt, 0, ticks); }

        void hold(float tilt, float direction, int ticks) {
            double pitch = Math.toRadians(tilt), yaw = Math.toRadians(direction);
            float x = (float)(9.81 * Math.cos(pitch) * Math.cos(yaw));
            float y = (float)(9.81 * Math.cos(pitch) * Math.sin(yaw));
            float z = (float)(9.81 * Math.sin(pitch));
            for (int i = 0; i < ticks; i++) {
                if (detector.update(now += 20, x, y, z)) hits++;
            }
        }

        WristFlipDetector.Position position() { return detector.position(now); }
    }

    private static void testFlip() {
        FlipRun normal = new FlipRun(30, 900);
        check(normal.position() == WristFlipDetector.Position.STEADY, "waits for a stable start");
        normal.hold(10, 8);
        check(normal.position() == WristFlipDetector.Position.LIFT, "stable start asks for lift");
        normal.hold(50, 8);
        check(normal.detector.inProgress(), "outbound flip holds the lateral detector until return");
        check(normal.hits == 0 && normal.position() == WristFlipDetector.Position.RETURN,
                "lifting alone prompts return");
        normal.hold(10, 8);
        check(normal.hits == 1 && normal.position() == WristFlipDetector.Position.COOLDOWN,
                "recognizes only once on return");
        check(!normal.detector.inProgress(), "completed flip releases the lateral detector");
        check(normal.detector.recognizedStrength >= 30, "calibration records angle in degrees");
        normal.hold(50, 8);
        normal.hold(10, 8);
        check(normal.hits == 1, "cooldown blocks immediate repeat");

        FlipRun downward = new FlipRun(30, 900);
        downward.hold(10, 8);
        downward.hold(-35, 8);
        downward.hold(10, 8);
        check(downward.hits == 0, "rotating down and back does not count");

        FlipRun lower = new FlipRun(30, 900, true);
        lower.hold(0, 12);
        lower.hold(-46, 10);
        check(lower.hits == 0, "downward flip waits for return");
        check(lower.detector.inProgress(), "downward rotation also reserves the detector until return");
        lower.hold(0, 10);
        check(lower.hits == 1, "downward flip is recognized on return");

        FlipRun lowerWrongDirection = new FlipRun(30, 900, true);
        lowerWrongDirection.hold(0, 12);
        lowerWrongDirection.hold(46, 10);
        lowerWrongDirection.hold(0, 10);
        check(lowerWrongDirection.hits == 0, "upward move does not trigger downward flip");

        FlipRun offPose = new FlipRun(30, 900);
        offPose.hold(10, 8);
        offPose.hold(50, 8);
        offPose.hold(10, 85, 12);
        check(offPose.hits == 0, "same tilt on a different axis is not the original pose");

        FlipRun slow = new FlipRun(30, 500);
        slow.hold(10, 8);
        slow.hold(50, 40);
        slow.hold(10, 10);
        check(slow.hits == 0, "late return expires");

        FlipRun tooHigh = new FlipRun(30, 900);
        tooHigh.hold(80, 9);
        check(tooHigh.position() == WristFlipDetector.Position.LOWER, "guides an overly high start");

        FlipRun regular = new FlipRun(30, 900);
        FlipRun calibrated = new FlipRun(22, 900);
        for (FlipRun run : new FlipRun[]{regular, calibrated}) {
            run.hold(15, 8);
            run.hold(42, 8);
            run.hold(15, 8);
        }
        check(regular.hits == 0 && calibrated.hits == 1, "calibrated angle accepts a gentler lift and return");

        FlipRun spike = new FlipRun(30, 900);
        spike.hold(10, 8);
        spike.hold(60, 1);
        spike.hold(10, 12);
        check(spike.hits == 0, "one accelerometer spike cannot count as a flip");

        for (boolean down : new boolean[]{false, true}) {
            Gesture gesture = down ? Gesture.FLIP_DOWN : Gesture.FLIP;
            WristGestureProfile profile = WristGestureProfile.defaults(gesture, 1);
            FlipRun light = new FlipRun(profile.threshold(), profile.windowMs, down);
            float peak = down ? -20 : 23;
            light.hold(0, 5);
            light.hold(peak, 7);
            light.hold(0, 7);
            check(light.hits == 1, "gentle flip recognizes after a short pause and a deliberate return");
            light.hold(0, 26);
            light.hold(peak, 7);
            light.hold(0, 7);
            check(light.hits == 2, "quick repeat does not need the old 1.3 second refractory period");
        }
    }

    private static boolean recordedTurn(WristFlipRecording detector, float x, float y, float z, boolean turnBack) {
        long now = 1000;
        boolean hit = false;
        for (int i = 0; i < 10; i++) hit |= detector.update(now += 20, 0, 0, 0);
        for (int i = 0; i < 9; i++) hit |= detector.update(now += 20, x, y, z);
        if (turnBack) for (int i = 0; i < 9; i++) hit |= detector.update(now += 20, -x, -y, -z);
        for (int i = 0; i < 8; i++) hit |= detector.update(now += 20, 0, 0, 0);
        return hit;
    }

    private static void testRecording() {
        WristFlipRecording capture = new WristFlipRecording(null, true, 12, 2200);
        check(recordedTurn(capture, 1.4f, .6f, 2.9f, true),
                "recording accepts an oblique turn including rotation invisible to gravity tilt");
        WristFlipRecording.Sample learned = capture.recognized;
        check(learned.z > .8f && learned.degrees > 30 && learned.valid(), "records signed axis, angle and duration");
        check(recordedTurn(new WristFlipRecording(learned, false, 18, 900), 1.2f, .4f, 2.2f, true),
                "recorded template recognizes a gentler replay");
        check(!recordedTurn(new WristFlipRecording(learned, false, 18, 900), -1.2f, -.4f, -2.2f, true),
                "recorded template rejects reversed rotation");
        check(!recordedTurn(new WristFlipRecording(learned, false, 18, 900), 3f, 0, 0, true),
                "recorded template rejects a different axis");
        check(!recordedTurn(new WristFlipRecording(learned, false, 18, 900), 1.2f, .4f, 2.2f, false),
                "recorded template waits for the return");
    }

    public static void main(String[] args) {
        testFlick();
        testDirectionalCalibration();
        testWeakFlick();
        testShortAngledFlick();
        testFlip();
        testRecording();
        testMotionGate();
        testCyclingGate();
        testWorkoutProfiles();
        testCallBindings();
        WristFlickDetector prolonged = new WristFlickDetector(7f, null);
        long t = 100;
        prolonged.update(t, 0, 0, 0);
        for (int i = 0; i < 26; i++)
            check(!prolonged.update(t += 20, 0, 0, -9), "sustained impulse cannot re-arm");
        check(!prolonged.update(t += 20, 0, 0, 0), "tail of a sustained impulse is rejected");

        System.out.println("WristGestureDetector: " + checks + " checks passed");
    }

    private static void testMotionGate() {
        WristMotionGate gate = new WristMotionGate();
        long time = 1000;
        gate.wearingChanged(false, time);
        for (int i = 0; i < 40; i++) gate.sample(time += 20, 0f, 0f, 0f);
        check(!gate.permitsPinch(time) && !gate.sample(time += 20, 0f, 0f, 0f),
                "the off-body watch suppresses both motion and a stale pinch");
        gate.wearingChanged(true, time);
        for (int i = 0; i < 30; i++) {
            check(!gate.sample(time += 20, 3.9f, -2.6f, .8f), "putting on the strap cannot arm the detector");
        }
        boolean armed = false;
        for (int i = 0; i < 10; i++) armed = gate.sample(time += 20, .75f, .55f, .25f);
        check(armed, "steady riding with minor vibration arms the detector");
        for (int i = 0; i < 10; i++) armed = gate.sample(time += 20, 0f, 0f, -5f);
        check(armed, "an isolated directed flick does not close the motion gate");
        for (int i = 0; i < 35; i++) armed = gate.sample(time += 20, i % 2 == 0 ? 4f : -4f, 0f, 0f);
        check(!armed, "continuous rough movement disarms the detector");
        for (int i = 0; i < 35; i++) armed = gate.sample(time += 20, .6f, .4f, .2f);
        check(armed, "recognition resumes after movement settles");
    }

    private static void testCallBindings() {
        check(java.util.Arrays.equals(WristGestureRules.actions(WristGestureRules.WECHAT_CALL),
                        new int[]{WristGestureRules.INHERIT, WristGestureRules.ANSWER_CALL, WristGestureRules.DECLINE_CALL}),
                "incoming call actions are confined to their own context");
        check(WristGestureRules.configuredAction(WristGestureRules.WECHAT_CALL, WristGestureRules.GESTURE_SHAKE,
                        rule -> WristGestureRules.UNSET) == WristGestureRules.INHERIT,
                "incoming call cannot answer or decline with an unconfigured gesture");
        check(java.util.Arrays.stream(WristGestureRules.actions(WristGestureRules.GLOBAL))
                        .noneMatch(WristGestureRules::callAction), "ordinary actions cannot bind call control");
    }

    private static void testCyclingGate() {
        WristMotionGate normal = new WristMotionGate(), cycling = new WristMotionGate();
        cycling.workout(WristWorkoutProfile.CYCLING);
        long time = 2000;
        boolean normalArmed = false, cyclingArmed = false;
        for (int i = 0; i < 20; i++) {
            time += 20;
            float bump = i % 2 == 0 ? 2.25f : -2.25f;
            normalArmed = normal.sample(time, .2f, .3f, bump);
            cyclingArmed = cycling.sample(time, .2f, .3f, bump);
        }
        check(!normalArmed && cyclingArmed, "cycling can arm under moderate vibration");
        WristFlickDetector flick = new WristFlickDetector(4.25f, null);
        WristTurnDetector shake = new WristTurnDetector(3.5f, 520, null, true);
        int hits = 0;
        for (int i = 0; i < 40; i++) {
            time += 20;
            float bump = i % 2 == 0 ? 2.25f : -2.25f;
            cyclingArmed = cycling.sample(time, .2f, .3f, bump);
            if (!cyclingArmed) continue;
            if (flick.update(time, .2f, .3f, bump)) hits++;
            if (shake.update(time, .2f, .3f, bump, 0, 0)) hits++;
        }
        check(cyclingArmed && hits == 0, "regular road vibration keeps recognition armed without triggering a flick or shake");
        boolean intentional = false;
        for (int i = 0; i < 5; i++) {
            time += 20;
            float impulse = i < 4 ? -5.5f : .3f;
            if (cycling.sample(time, 0, 0, impulse)) intentional |= flick.update(time, 0, 0, impulse);
        }
        check(intentional, "a deliberate downward flick can pass the cycling gate");
        for (int i = 0; i < 30; i++) cyclingArmed = cycling.sample(time += 20, 5.4f, .3f, 0f);
        check(!cyclingArmed, "sustained strong acceleration still closes the cycling gate");
        cycling.wearingChanged(false, time);
        check(!cycling.permitsPinch(time + 600), "cycling never bypasses the off-body guard");
        normal.reset();
        for (int i = 0; i < 6; i++) normalArmed = normal.sample(time += 20, .2f, .2f, .2f);
        check(normalArmed, "quiet cold start arms within 100 ms of the first sample");
    }

    private static void testWorkoutProfiles() {
        check(WristWorkoutProfile.named("户外骑行") == WristWorkoutProfile.CYCLING, "outdoor cycle mode");
        check(WristWorkoutProfile.named("室内骑行") == WristWorkoutProfile.INDOOR_BIKE, "indoor bike mode");
        check(WristWorkoutProfile.named("户外跑步") == WristWorkoutProfile.RUNNING, "running mode");
        check(WristWorkoutProfile.named("户外健走") == WristWorkoutProfile.WALKING, "walking mode");
        check(WristWorkoutProfile.named("泳池游泳") == WristWorkoutProfile.SWIMMING, "swimming mode");
        check(WristWorkoutProfile.named("羽毛球") == WristWorkoutProfile.NORMAL, "unknown sport keeps ordinary parameters");
        check(WristWorkoutProfile.select(true, WristWorkoutProfile.RUNNING, true) == WristWorkoutProfile.RUNNING,
                "known workout takes precedence over manual cycling fallback");
        check(WristWorkoutProfile.select(true, WristWorkoutProfile.NORMAL, true) == WristWorkoutProfile.CYCLING,
                "manual cycling remains usable without a known system workout");
        check(WristWorkoutProfile.select(false, WristWorkoutProfile.RUNNING, false) == WristWorkoutProfile.NORMAL,
                "turning off auto selection restores the ordinary profile");
        check(WristWorkoutProfile.RUNNING.shakeFloor > WristWorkoutProfile.CYCLING.shakeFloor
                        && WristWorkoutProfile.SWIMMING.settleMs > WristWorkoutProfile.RUNNING.settleMs,
                "repetitive arm motion has stronger shake or settle protections");
    }

    private static void check(boolean pass, String reason) {
        if (!pass) throw new AssertionError(reason);
        checks++;
    }
}
