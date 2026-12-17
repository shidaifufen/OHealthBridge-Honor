package dev.ohealth.watchlocal;

/** Recognizes a lift toward face-up followed by a return to the initial wrist pose. */
final class WristFlipDetector {
    interface Report { void accept(String message); }
    enum Position { STEADY, LOWER, LIFT, RETURN, COOLDOWN }

    private static final long HOLD_START_MS = 65, HOLD_RETURN_MS = 35, COOLDOWN_MS = 420;
    private static final long MIN_OUTBOUND_MS = 40;
    private static final float START_TOLERANCE = 5f, RETURN_TOLERANCE = 7f;
    private static final float RETURN_ALIGNMENT = .978f; // Within 12° of the starting gravity vector.
    private final float thresholdDegrees;
    private final int direction;
    private final long maxTime;
    private final Report report;
    private long previous, stableAt, startedAt, returnedAt, blockedUntil;
    private boolean filterReady, ready, lifted;
    private float x, y, z, tilt, baseX, baseY, baseZ, baseTilt, peak;
    float recognizedStrength;
    long recognizedTiming;

    WristFlipDetector(float thresholdDegrees, long maxTime, Report report) {
        this(thresholdDegrees, maxTime, report, false);
    }

    WristFlipDetector(float thresholdDegrees, long maxTime, Report report, boolean downward) {
        this.thresholdDegrees = thresholdDegrees;
        direction = downward ? -1 : 1;
        this.maxTime = maxTime;
        this.report = report;
    }

    Position position(long now) {
        if (now < blockedUntil) return Position.COOLDOWN;
        if (!ready) return filterReady && !roomToLift() ? Position.LOWER : Position.STEADY;
        return lifted ? Position.RETURN : Position.LIFT;
    }

    float excursion() { return ready ? Math.max(0f, (tilt - baseTilt) * direction) : 0f; }

    boolean inProgress() { return startedAt != 0 && peak >= thresholdDegrees * .65f; }
    boolean rotationStarted() { return startedAt != 0; }

    void discardSequence() {
        resetPose();
        previous = 0;
        filterReady = false;
    }

    boolean update(long now, float rawX, float rawY, float rawZ) {
        long dt = previous == 0 ? 0 : now - previous;
        previous = now;
        if (dt <= 0 || dt > 180) {
            resetPose();
            filterReady = false;
        }
        if (now < blockedUntil) return false;
        if (startedAt != 0 && now - startedAt > maxTime) {
            resetPose();
            if (report != null) report.accept("flip return timeout");
        }

        float norm = (float)Math.sqrt(rawX * rawX + rawY * rawY + rawZ * rawZ);
        if (!Float.isFinite(norm) || norm < 6.5f || norm > 13f) {
            if (!ready) stableAt = 0;
            returnedAt = 0;
            return false;
        }
        float weight = filterReady ? Math.min(1f, dt / 32f) : 1f;
        x += (rawX / norm - x) * weight;
        y += (rawY / norm - y) * weight;
        z += (rawZ / norm - z) * weight;
        tilt = (float)Math.toDegrees(Math.atan2(z, Math.hypot(x, y)));
        filterReady = true;

        if (!ready) {
            if (stableAt == 0 || !nearBase(START_TOLERANCE)) {
                stableAt = now;
                storeBase();
            }
            if (now - stableAt >= HOLD_START_MS && roomToLift()) ready = true;
            return false;
        }

        float delta = (tilt - baseTilt) * direction;
        if (startedAt == 0) {
            if (delta >= 5f) {
                startedAt = now;
                peak = delta;
            } else if (!nearBase(9f)) {
                resetPose();
            }
            return false;
        }
        peak = Math.max(peak, delta);
        if (!lifted) {
            if (now - startedAt >= MIN_OUTBOUND_MS && delta >= thresholdDegrees * .8f
                    && peak >= thresholdDegrees) lifted = true;
            else if (delta < 3f) startedAt = 0;
            return false;
        }

        if (!nearBase(RETURN_TOLERANCE)) {
            returnedAt = 0;
            return false;
        }
        if (returnedAt == 0) returnedAt = now;
        if (now - returnedAt < HOLD_RETURN_MS) return false;

        recognizedStrength = peak;
        recognizedTiming = now - startedAt;
        blockedUntil = now + COOLDOWN_MS;
        resetPose();
        filterReady = false;
        return true;
    }

    private boolean roomToLift() { return direction * baseTilt + thresholdDegrees <= 90f; }

    private boolean nearBase(float tolerance) {
        if (Math.abs((tilt - baseTilt) * direction) > tolerance) return false;
        float currentNorm = (float)Math.sqrt(x * x + y * y + z * z);
        return x * baseX + y * baseY + z * baseZ >= currentNorm * RETURN_ALIGNMENT;
    }

    private void storeBase() {
        float norm = (float)Math.sqrt(x * x + y * y + z * z);
        if (norm == 0f) return;
        baseX = x / norm;
        baseY = y / norm;
        baseZ = z / norm;
        baseTilt = tilt;
    }

    private void resetPose() {
        ready = false;
        lifted = false;
        stableAt = 0;
        startedAt = 0;
        returnedAt = 0;
    }
}
