package dev.ohealth.watchlocal;

/** Tests the lateral-shake detector (two alternating bursts in each direction). */
public final class WristTurnDetectorTest {
    private static int checks;
    // Use sensitivity=1 (standard): startThreshold=2.6f
    private final WristTurnDetector detector = new WristTurnDetector(2.6f, 0, null);
    private long time = 100;
    private int hits;

    /** Feed ticks of lateral motion at the given acceleration. */
    private void motion(int ticks, float x, float y, float z) {
        for (int i = 0; i < ticks; i++) {
            time += 20;
            if (detector.update(time, x, y, z, 0, 0)) hits++;
        }
    }

    /** Idle: no acceleration. */
    private void idle(int ticks) { motion(ticks, 0, 0, 0); }

    /**
     * Four alternating bursts: right, left, right, left (or reversed for sign=-1).
     * Each burst 5 ticks × 20 ms = 100 ms at 3.5 m/s² lateral; gap 3 ticks idle.
     */
    private void shake(float sign) {
        for (int i = 0; i < 4; i++) {
            float dir = i % 2 == 0 ? sign : -sign;
            motion(5, 3.5f * dir, 0, 0);
            idle(3);
        }
    }

    public static void main(String[] args) {
        // 1 — basic right-then-left double shake triggers once
        WristTurnDetectorTest t1 = new WristTurnDetectorTest();
        t1.shake(1); check(t1.hits == 1, "right-left shake triggers");

        // 2 — left-first also works
        WristTurnDetectorTest t2 = new WristTurnDetectorTest();
        t2.shake(-1); check(t2.hits == 1, "left-right shake triggers");

        // 3 — cooldown: second shake immediately after is ignored
        WristTurnDetectorTest t3 = new WristTurnDetectorTest();
        t3.shake(1); t3.shake(1); check(t3.hits == 1, "cooldown blocks immediate repeat");

        // 4 — only two bursts (not four) does not trigger
        WristTurnDetectorTest t4 = new WristTurnDetectorTest();
        t4.motion(5, 3.5f, 0, 0); t4.idle(3);
        t4.motion(5, -3.5f, 0, 0); t4.idle(30);
        check(t4.hits == 0, "two bursts not enough");

        // 5 — z-dominant motion (vertical) mid-sequence resets it
        WristTurnDetectorTest t5 = new WristTurnDetectorTest();
        t5.motion(5, 3.5f, 0, 0); t5.idle(3);          // first burst starts a sequence
        t5.motion(5, 0.3f, 0.3f, 8.0f);               // vertical drop resets it
        t5.motion(5, -3.5f, 0, 0); t5.idle(3);        // remaining bursts are not enough
        t5.motion(5, 3.5f, 0, 0); t5.idle(3);
        t5.motion(5, -3.5f, 0, 0);
        check(t5.hits == 0, "z-dominant motion resets sequence");

        // 6 — y-axis shake also works
        WristTurnDetectorTest t6 = new WristTurnDetectorTest();
        for (int i = 0; i < 4; i++) {
            float dir = i % 2 == 0 ? 1 : -1;
            t6.motion(5, 0, 3.5f * dir, 0); t6.idle(3);
        }
        check(t6.hits == 1, "y-axis shake triggers");

        // 7 — sequence too slow (gap > MAX_GAP_MS) resets
        WristTurnDetectorTest t7 = new WristTurnDetectorTest();
        t7.motion(5, 3.5f, 0, 0); t7.idle(3);
        t7.motion(5, -3.5f, 0, 0); t7.idle(3);
        t7.motion(5, 3.5f, 0, 0);
        // very long gap before 4th burst
        t7.time += 1500;
        t7.motion(5, -3.5f, 0, 0);
        check(t7.hits == 0, "gap timeout resets sequence");

        // 8 — wrong alternation direction resets
        WristTurnDetectorTest t8 = new WristTurnDetectorTest();
        t8.motion(5, 3.5f, 0, 0); t8.idle(3);
        t8.motion(5, 3.5f, 0, 0); // same direction again, should reset
        t8.idle(3);
        t8.motion(5, -3.5f, 0, 0); t8.idle(3);
        t8.motion(5, 3.5f, 0, 0);
        check(t8.hits == 0, "wrong alternation direction resets");

        // 9 — rules coverage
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
