package dev.ohealth.watchlocal;

/**
 * Recognizes two deliberate lateral shakes of the wrist — a quick translation
 * left-right-left-right (or right-left-right-left) in the watch plane.
 *
 * <p>Feeding samples of the linear-acceleration sensor (gravity removed) is enough;
 * the wrist turn detection only needs x/y/z lateral components. Timing windows are
 * deliberately generous so a real arm-coupled shake (slower than a bench sine burst)
 * still completes: bursts may last up to 700 ms, gaps up to 900 ms, whole sequence
 * up to 3.5 s. A sub-40 ms lateral blip is treated as noise and ignored instead of
 * discarding the whole sequence.
 */
final class WristTurnDetector {
    /** Optional sink for recognition-path diagnostics; null disables logging. */
    interface Report { void accept(String message); }

    private static final long MAX_BURST_MS     = 700;
    private static final long MIN_BURST_MS     = 40;
    private static final long MAX_GAP_MS       = 900;
    private static final long MAX_SEQUENCE_MS  = 3500;
    private static final long COOLDOWN_MS      = 1200;
    private static final float Z_TOLERANCE      = 1.4f;

    private final float startThreshold;
    private final float sustainThreshold;
    private final Report report;
    private long previous, sequenceAt, burstAt, lastBurstEnd, blockedUntil, lastLog;
    private int completed, axis, firstSign;
    private boolean inBurst;
    private float peakLateral;

    WristTurnDetector(float sensitivityLevel, float ignoredAngle, Report report) {
        startThreshold = sensitivityLevel;
        sustainThreshold = sensitivityLevel * 0.55f;
        this.report = report;
    }

    boolean update(long now, float x, float y, float z,
                   float acceleration, float faceUp) {
        long dt = previous == 0 ? 0 : now - previous;
        previous = now;
        if (dt <= 0 || dt > 200 || now < blockedUntil) { reset(); return false; }

        float ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
        float lateral = Math.max(ax, ay);
        if (lateral > peakLateral) peakLateral = lateral;
        if (az > lateral + Z_TOLERANCE) { reset(now, "vertical lat=" + lateral + " az=" + az); return false; }
        if (lateral > 25.0f) { reset(now, "spike lat=" + lateral); return false; }

        if (sequenceAt == 0) {
            if (lateral < startThreshold) return false;
            axis = ax >= ay ? 0 : 1;
            float raw = axis == 0 ? x : y;
            firstSign = raw >= 0 ? 1 : -1;
            sequenceAt = now;
            inBurst = true;
            burstAt = now;
            debug(now, "seq start axis=" + axis + " sign=" + firstSign + " lat=" + lateral);
            return false;
        }
        if (now - sequenceAt > MAX_SEQUENCE_MS) { reset(now, "sequence timeout peak=" + peakLateral); return false; }
        if (!inBurst && now - lastBurstEnd > MAX_GAP_MS) { reset(now, "gap timeout completed=" + completed + " peak=" + peakLateral); return false; }

        float raw = axis == 0 ? x : y;
        int expected = completed % 2 == 0 ? firstSign : -firstSign;

        if (inBurst) {
            if (lateral >= sustainThreshold) {
                if (now - burstAt > MAX_BURST_MS) { reset(now, "burst overrun lat=" + lateral); return false; }
            } else {
                long dur = now - burstAt;
                if (dur < MIN_BURST_MS) return false;
                completed++;
                lastBurstEnd = now;
                inBurst = false;
                debug(now, "burst " + completed + " dur=" + dur + " peak=" + peakLateral);
                peakLateral = 0;
                if (completed == 4) {
                    reset();
                    blockedUntil = now + COOLDOWN_MS;
                    debug(now, "recognized");
                    return true;
                }
            }
        } else if (lateral >= startThreshold) {
            int sign = raw >= 0 ? 1 : -1;
            if (sign != expected) { reset(now, "wrong dir lat=" + lateral + " want=" + expected); return false; }
            inBurst = true;
            burstAt = now;
            peakLateral = lateral;
        }
        return false;
    }

    private void reset() {
        sequenceAt = 0;
        inBurst = false;
        completed = 0;
        peakLateral = 0;
    }

    private void reset(long now, String reason) {
        reset();
        debug(now, "reset: " + reason);
    }

    private void debug(long now, String message) {
        if (report == null) return;
        boolean important = message.startsWith("burst") || message.startsWith("recognized");
        if (!important && now - lastLog < 300) return;
        lastLog = now;
        report.accept(message);
    }
}
