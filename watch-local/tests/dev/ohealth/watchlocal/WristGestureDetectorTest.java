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

        // 3 — lateral dominates: not a downward flick
        // lateral=6, az=8.5, margin=1.5 → 8.5 > 6+1.5 is false (8.5 == 7.5 fails), so no flick.
        // But lateral=6, az=8.5: az(8.5) > lateral(6) + margin(1.5) = 7.5 → true, so the check
        // actually passes. Test corrected: use lateral=8 so az(8.5) < lateral(8)+margin(1.5)=9.5.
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

    // ---- WristFlipDetector tests ----

    private static void testFlip() {
        // 6 — basic face-up → face-down flip triggers
        {
            WristFlipDetector d = new WristFlipDetector(null);
            long t = 1000;
            boolean hit = false;
            // Start face-up (z ≈ +9.8)
            for (int i = 0; i < 5; i++) { t += 20; d.update(t, 0, 0, 9.5f); }
            // Transition (not gravity-dominant)
            for (int i = 0; i < 3; i++) { t += 20; d.update(t, 0, 3f, 1f); }
            // Arrive face-down (z ≈ -9.8)
            for (int i = 0; i < 5; i++) { t += 20; if (d.update(t, 0, 0, -9.5f)) hit = true; }
            check(hit, "flip face-up to face-down triggers");
        }

        // 7 — face-down → face-up also triggers
        {
            WristFlipDetector d = new WristFlipDetector(null);
            long t = 1000;
            boolean hit = false;
            for (int i = 0; i < 5; i++) { t += 20; d.update(t, 0, 0, -9.5f); }
            for (int i = 0; i < 3; i++) { t += 20; d.update(t, 0, 3f, -1f); }
            for (int i = 0; i < 5; i++) { t += 20; if (d.update(t, 0, 0, 9.5f)) hit = true; }
            check(hit, "flip face-down to face-up triggers");
        }

        // 8 — flip too slow (> MAX_FLIP_MS = 600ms) does not trigger
        {
            WristFlipDetector d = new WristFlipDetector(null);
            long t = 1000;
            boolean hit = false;
            for (int i = 0; i < 5; i++) { t += 20; d.update(t, 0, 0, 9.5f); }
            // very slow transition
            t += 800;
            for (int i = 0; i < 5; i++) { t += 20; if (d.update(t, 0, 0, -9.5f)) hit = true; }
            check(!hit, "flip too slow rejected");
        }

        // 9 — lateral shake during flip does not trigger
        {
            WristFlipDetector d = new WristFlipDetector(null);
            long t = 1000;
            boolean hit = false;
            for (int i = 0; i < 5; i++) { t += 20; d.update(t, 0, 0, 9.5f); }
            // lateral dominant "transition"
            for (int i = 0; i < 10; i++) { t += 20; if (d.update(t, 8f, 0, -9.5f)) hit = true; }
            check(!hit, "flip lateral dominant rejected");
        }

        // 10 — cooldown: second flip right after is ignored
        {
            WristFlipDetector d = new WristFlipDetector(null);
            long t = 1000;
            int hits = 0;
            for (int i = 0; i < 5; i++) { t += 20; d.update(t, 0, 0, 9.5f); }
            for (int i = 0; i < 3; i++) { t += 20; d.update(t, 0, 3f, 1f); }
            for (int i = 0; i < 5; i++) { t += 20; if (d.update(t, 0, 0, -9.5f)) hits++; }
            // immediate return flip
            for (int i = 0; i < 3; i++) { t += 20; d.update(t, 0, 3f, -1f); }
            for (int i = 0; i < 5; i++) { t += 20; if (d.update(t, 0, 0, 9.5f)) hits++; }
            check(hits <= 1, "flip cooldown blocks immediate repeat");
        }
    }

    public static void main(String[] args) {
        testFlick();
        testFlip();
        System.out.println("WristGestureDetector: " + checks + " checks passed");
    }

    private static void check(boolean pass, String reason) {
        if (!pass) throw new AssertionError(reason);
        checks++;
    }
}
