package dev.ohealth.watchlocal;

/**
 * Detects a quick wrist flip — palm rotating from face-up to face-down (or vice versa)
 * within a short window, identified by a Z-axis gravity sign reversal.
 *
 * <p>The accelerometer includes gravity. When the watch face is up, raw Z ≈ +9.8;
 * when flipped face-down, raw Z ≈ -9.8. A flip is registered when Z crosses the zero
 * line (via a gravity-indeterminate transition zone) and the new stable orientation is
 * confirmed within MAX_FLIP_MS of the last stable read.
 *
 * <p>COOLDOWN of 2 s prevents accidental re-trigger from the return flip.
 */
final class WristFlipDetector {
    interface Report { void accept(String message); }

    private static final float GRAVITY_ZONE  = 5.0f;  // |z| must exceed this to count as gravity-dominant
    private static final float LATERAL_LIMIT = 5.0f;  // lateral must stay below this during the flip
    private static final long  MAX_FLIP_MS   = 600;
    private static final long  COOLDOWN_MS   = 2000;

    /** Exposed for practice-page verdict messages. */
    static final long MAX_FLIP_MS_PUBLIC = MAX_FLIP_MS;

    private final Report report;
    private long previous, lastStableAt, blockedUntil;
    // -1 = face-down, +1 = face-up, 0 = unknown / in-transition
    private int stableSide;

    WristFlipDetector(Report report) {
        this.report = report;
    }

    /** Returns true when a wrist flip (palm reversal) is recognised. */
    boolean update(long now, float rawX, float rawY, float rawZ) {
        long dt = previous == 0 ? 0 : now - previous;
        previous = now;
        if (dt <= 0 || dt > 200) {
            stableSide = 0;
            lastStableAt = 0;
            return false;
        }
        if (now < blockedUntil) return false;

        float lateral = Math.max(Math.abs(rawX), Math.abs(rawY));
        boolean gravityDominant = Math.abs(rawZ) > GRAVITY_ZONE && lateral < LATERAL_LIMIT;

        if (!gravityDominant) {
            // In-transition: don't update stableSide; just check timeout
            if (stableSide != 0 && lastStableAt > 0 && now - lastStableAt > MAX_FLIP_MS) {
                // Transition took too long — abandon
                stableSide = 0;
                lastStableAt = 0;
                debug("flip transition timeout");
            }
            return false;
        }

        int side = rawZ > 0 ? 1 : -1;

        if (stableSide == 0) {
            // First stable read after reset
            stableSide = side;
            lastStableAt = now;
            return false;
        }

        if (side == stableSide) {
            // Same orientation — update timestamp, no flip
            lastStableAt = now;
            return false;
        }

        // Side reversed — check that the transition was fast enough
        long elapsed = now - lastStableAt;
        int from = stableSide;
        stableSide = side;
        lastStableAt = now;

        if (elapsed > MAX_FLIP_MS) {
            debug("flip too slow elapsed=" + elapsed);
            return false;
        }

        blockedUntil = now + COOLDOWN_MS;
        debug("flip recognized " + (from > 0 ? "face-up→down" : "face-down→up") + " elapsed=" + elapsed);
        return true;
    }

    private void debug(String msg) {
        if (report != null) report.accept(msg);
    }
}
