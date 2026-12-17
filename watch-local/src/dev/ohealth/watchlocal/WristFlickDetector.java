package dev.ohealth.watchlocal;

/**
 * Detects a single quick downward flick of the wrist — a sharp impulse in the
 * negative Z direction (gravity-removed), like shaking water off your hand.
 *
 * <p>Requirements: a Z-dominant negative burst exceeding {@code threshold} m/s²
 * lasting 40–350 ms, while lateral (x/y) stays below Z so it doesn't cross with
 * the lateral shake detector. A COOLDOWN prevents re-triggering within 1.5 s.
 */
final class WristFlickDetector {
    interface Report { void accept(String message); }

    // thresholds — intentionally higher than the lateral shake to avoid false positives
    // from walking / sitting-down bumps.
    private static final float Z_LATERAL_MARGIN = 1.5f;  // z must dominate by this margin
    private static final long  MIN_BURST_MS      = 40;
    private static final long  MAX_BURST_MS      = 350;
    private static final long  COOLDOWN_MS       = 1500;

    private final float threshold;
    private final Report report;
    private long previous, burstStart, blockedUntil;
    private boolean inBurst;

    WristFlickDetector(float threshold, Report report) {
        this.threshold = threshold;
        this.report = report;
    }

    /** Returns true when a downward wrist flick is recognised. */
    boolean update(long now, float x, float y, float z) {
        long dt = previous == 0 ? 0 : now - previous;
        previous = now;
        if (dt <= 0 || dt > 200 || now < blockedUntil) {
            if (inBurst) { inBurst = false; burstStart = 0; }
            return false;
        }

        float az = Math.abs(z);
        float lateral = Math.max(Math.abs(x), Math.abs(y));
        // Negative Z = downward impulse; must clearly dominate lateral axes.
        boolean downImpulse = z < -threshold && az > lateral + Z_LATERAL_MARGIN;

        if (!inBurst) {
            if (downImpulse) {
                inBurst = true;
                burstStart = now;
                debug("flick start z=" + z);
            }
            return false;
        }

        // We are in a burst: wait for it to end (z goes back above threshold).
        if (downImpulse) {
            if (now - burstStart > MAX_BURST_MS) {
                inBurst = false;
                burstStart = 0;
                debug("flick overrun");
            }
            return false;
        }

        // Burst ended — check duration.
        long dur = now - burstStart;
        inBurst = false;
        burstStart = 0;
        if (dur < MIN_BURST_MS) {
            debug("flick too short dur=" + dur);
            return false;
        }
        blockedUntil = now + COOLDOWN_MS;
        debug("flick recognized dur=" + dur);
        return true;
    }

    private void debug(String msg) {
        if (report != null) report.accept(msg);
    }
}
