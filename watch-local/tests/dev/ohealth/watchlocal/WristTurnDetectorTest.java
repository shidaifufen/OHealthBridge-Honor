package dev.ohealth.watchlocal;

public final class WristTurnDetectorTest {
    private static int checks;
    private final WristTurnDetector detector = new WristTurnDetector(1.15f, 0.27f);
    private long time = 100;
    private int hits;

    private void motion(int ticks, float x, float y, float z, float movement, float face) {
        for (int i = 0; i < ticks; i++) {
            time += 20;
            if (detector.update(time, x, y, z, movement, face)) hits++;
        }
    }

    private void start() { motion(15, 0, 0, 0, 0, 9.8f); }

    private void rolls(float sign) {
        for (int i = 0; i < 4; i++) {
            motion(7, 0, i % 2 == 0 ? 2.7f * sign : -2.7f * sign, 0, 0, 9);
            motion(4, 0, 0, 0, 0, 9);
        }
    }

    public static void main(String[] args) {
        WristTurnDetectorTest right = new WristTurnDetectorTest();
        right.start(); right.rolls(1);
        check(right.hits == 1, "two deliberate returns trigger once");
        right.start(); right.rolls(1);
        check(right.hits == 1, "no repeat during cooldown");
        WristTurnDetectorTest left = new WristTurnDetectorTest();
        left.start(); left.rolls(-1);
        check(left.hits == 1, "other wrist direction works");
        WristTurnDetectorTest single = new WristTurnDetectorTest();
        single.start(); single.motion(7, 0, 2.7f, 0, 0, 9); single.motion(7, 0, -2.7f, 0, 0, 9);
        single.motion(40, 0, 0, 0, 0, 9);
        check(single.hits == 0, "single roll does not trigger");
        WristTurnDetectorTest running = new WristTurnDetectorTest();
        running.start(); running.motion(7, 0, 2.7f, 0, 6, 9); running.rolls(1);
        check(running.hits == 0, "strong acceleration cancels the gesture");
        WristTurnDetectorTest flatTwist = new WristTurnDetectorTest();
        flatTwist.start(); flatTwist.motion(7, 0, 2.7f, 4, 0, 9); flatTwist.rolls(1);
        check(flatTwist.hits == 0, "rotation around the watch face is not a wrist roll");
        WristTurnDetectorTest screenDown = new WristTurnDetectorTest();
        screenDown.motion(15, 0, 0, 0, 0, -9); screenDown.rolls(1);
        check(screenDown.hits == 0, "start requires an upward resting watch face");
        check(WristGestureRules.location("com.heytap.wearable.launcher").equals(WristGestureRules.WATCH_FACE), "watch face");
        check(WristGestureRules.location("com.heytap.wearable.systemui").equals(WristGestureRules.SYSTEM_UI), "system UI");
        check(WristGestureRules.location("x.y").equals(WristGestureRules.APPS), "normal application");
        check(WristGestureRules.location(null).isEmpty(), "unknown context");
        check(WristGestureRules.defaultAction(WristGestureRules.WATCH_FACE) == WristGestureRules.NONE, "quiet watch face");
        check(WristGestureRules.defaultAction(WristGestureRules.APPS) == WristGestureRules.BACK, "back in applications");
        check(WristGestureRules.defaultAction(WristGestureRules.APP_PREFIX + "x.y") == WristGestureRules.INHERIT, "app rule inherits");
        System.out.println("WristTurnDetector: " + checks + " checks passed");
    }

    private static void check(boolean pass, String reason) {
        if (!pass) throw new AssertionError(reason);
        checks++;
    }
}
