package dev.ohealth.watchlocal;

public final class WristGestureProfileTest {
    private static int checks;

    public static void main(String[] args) {
        for (Gesture g : Gesture.values()) {
            if (g == Gesture.PINCH) continue;
            WristGestureProfile initial = WristGestureProfile.defaults(g, 1);
            WristGestureProfile probe = WristGestureProfile.probe(g, initial);
            WristGestureProfile.Calibration learning = new WristGestureProfile.Calibration();
            check(!learning.add(Float.NaN, 40) && learning.count() == 0, "reject invalid amplitude");
            int longAttempt = WristGestureProfile.maxWindow(g) - 20;
            check(!learning.add(initial.threshold() + 2f, 100), "first success");
            check(!learning.add(initial.threshold() + 1f, longAttempt), "second success");
            check(learning.add(initial.threshold(), 110), "third success");
            WristGestureProfile result = learning.result(g, initial);
            check(result.threshold() < initial.threshold() && result.thresholdTenths >= WristGestureProfile.minThreshold(g),
                    "learning lowers threshold within bounds");
            check(probe.windowMs == WristGestureProfile.maxWindow(g), "probe allows measured slow gestures");
            check(result.thresholdTenths <= probe.thresholdTenths, "saved threshold remains as easy as the probe");
            check(result.windowMs == WristGestureProfile.maxWindow(g), "time window has a ceiling");
        }
        check(WristGestureProfile.defaults(Gesture.DOUBLE_SHAKE, 0).thresholdTenths == 18, "lower sensitive shake default");
        check(WristGestureProfile.defaults(Gesture.FLICK_DOWN, 2).thresholdTenths == 72, "lower steady flick default");
        check(WristGestureProfile.defaults(Gesture.FLIP, 2).thresholdTenths == 270, "lower flip default in degrees");
        check(WristGestureProfile.defaults(Gesture.FLIP, 1).thresholdTenths == 210
                && WristGestureProfile.defaults(Gesture.FLIP, 0).thresholdTenths == 180,
                "upper flip sensitivity setting changes the default angle");
        WristGestureProfile legacyFlip = WristGestureProfile.fromLegacyFlip(50, 600);
        check(legacyFlip.thresholdTenths == 310 && legacyFlip.windowMs == 900, "old flip settings migrate to angle and return time");
        check(sample(45f, 700).result(Gesture.FLIP, WristGestureProfile.defaults(Gesture.FLIP, 1))
                .thresholdTenths == 150, "flip calibration lowers the angle from 21 to 15 degrees");
        Gesture shake = Gesture.DOUBLE_SHAKE;
        WristGestureProfile profile = new WristGestureProfile(shake, 20, 900);
        WristGestureProfile.Calibration strong = sample(15.8f, 1100);
        WristGestureProfile first = strong.result(shake, profile);
        WristGestureProfile second = strong.result(shake, first);
        check(first.thresholdTenths == 15, "high amplitude still lowers the sensitive 2.0 threshold to 1.5");
        check(second.thresholdTenths == 11, "explicit recalibration at 1.5 lowers the threshold to 1.1");
        check(strong.result(shake, second).thresholdTenths == 11, "repeat stops at the minimum");
        check(first.windowMs >= 1100, "observed long gaps still fit the saved window");
        check(!recognizesShake(profile, 1.8f, 75), "old threshold rejects a gentle shake");
        check(recognizesShake(first, 1.8f, 75), "the calibrated detector accepts the same gentle shake");
        check(!recognizesShake(first, 0.8f, 75), "calibration still rejects below-threshold motion");
        check(recognizesShake(first, 1.8f, 1100), "calibration allows the observed slower cadence");
        check(WristGestureProfile.defaults(Gesture.FLIP_DOWN, 1).thresholdTenths == 180, "gentler default down flip");
        WristGestureProfile original = new WristGestureProfile(Gesture.FLICK_DOWN, 50, 350);
        WristGestureProfile gentle = sample(4.3f, 200).result(Gesture.FLICK_DOWN, original);
        check(gentle.thresholdTenths == 34, "weak samples allow a lower bounded threshold");
        check(WristGestureProfile.previousThreshold(26) == 23, "previously saved 2.6 is lowered once");
        check(WristGestureProfile.previousThreshold(70) == 63, "previously saved 7.0 is lowered once");
        check(WristGestureProfile.previousThreshold(300) == 270, "previously saved 30 degrees is lowered once");
        check(recognizesShake(WristGestureProfile.defaults(shake, 0), 1.85f, 75),
                "new sensitive default accepts an input below the old default");
        check(!recognizesShake(profile, 1.85f, 75), "the same input misses on the previous default");
        System.out.println("WristGestureProfile: " + checks + " checks passed");
    }

    private static WristGestureProfile.Calibration sample(float strength, long time) {
        WristGestureProfile.Calibration calibration = new WristGestureProfile.Calibration();
        for (int i = 0; i < WristGestureProfile.SAMPLE_COUNT; i++) calibration.add(strength, time);
        return calibration;
    }

    private static boolean recognizesShake(WristGestureProfile profile, float amplitude, int gap) {
        WristTurnDetector detector = new WristTurnDetector(profile.threshold(), profile.windowMs, null);
        long now = 1000;
        detector.update(now, 0, 0, 0, 0, 0);
        for (int burst = 0; burst < 4; burst++) {
            float x = burst % 2 == 0 ? amplitude : -amplitude;
            for (int step = 0; step < 5; step++)
                if (detector.update(now += 20, x, 0, 0, 0, 0)) return true;
            for (int step = 0; step <= gap / 20; step++)
                if (detector.update(now += 20, 0, 0, 0, 0, 0)) return true;
        }
        return false;
    }

    private static void check(boolean pass, String reason) {
        if (!pass) throw new AssertionError(reason);
        checks++;
    }
}
