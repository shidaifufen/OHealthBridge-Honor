package dev.ohealth.watchlocal;

/** Recognizes two deliberate wrist rolls, each followed by a return. */
final class WristTurnDetector {
    private static final long MIN_PULSE_MS = 55, MAX_PULSE_MS = 480;
    private static final long MAX_GAP_MS = 520, MAX_SEQUENCE_MS = 2100, COOLDOWN_MS = 1200;
    private final float startRate, minAngle;
    private long previous, stableSince, sequenceAt, pulseAt, lastPulseEnd, blockedUntil;
    private int axis, firstSign, completed;
    private boolean pulsing;
    private float angle, netAngle;

    WristTurnDetector(float startRate, float minAngle) {
        this.startRate = startRate;
        this.minAngle = minAngle;
    }

    boolean update(long now, float x, float y, float z, float acceleration, float faceUp) {
        long dt = previous == 0 ? 0 : now - previous;
        previous = now;
        if (dt <= 0 || dt > 90 || !Float.isFinite(acceleration) || acceleration > 4.3f || now < blockedUntil) {
            reset();
            return false;
        }
        final boolean quiet = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) < 0.32f;
        if (sequenceAt == 0) {
            if (quiet && faceUp >= 4.5f) {
                if (stableSince == 0) stableSince = now;
                return false;
            }
            axis = Math.abs(x) > Math.abs(y) ? 0 : 1;
            float rate = axis == 0 ? x : y;
            if (stableSince == 0 || now - stableSince < 160 || Math.abs(rate) < startRate
                    || otherAxis(axis, x, y, z) > Math.abs(rate) * 0.8f) {
                stableSince = 0;
                return false;
            }
            sequenceAt = now;
            firstSign = rate < 0 ? -1 : 1;
            startPulse(now, rate, dt);
            return false;
        }
        if (now - sequenceAt > MAX_SEQUENCE_MS || !pulsing && now - lastPulseEnd > MAX_GAP_MS) {
            reset();
            return false;
        }
        float rate = axis == 0 ? x : y;
        if (Math.abs(rate) >= startRate && otherAxis(axis, x, y, z) > Math.abs(rate) * 0.95f) {
            reset();
            return false;
        }
        int expected = completed % 2 == 0 ? firstSign : -firstSign;
        if (!pulsing && rate * expected >= startRate) {
            startPulse(now, rate, dt);
        } else if (pulsing && rate * expected >= 0.25f) {
            angle += rate * dt / 1000f;
            if (now - pulseAt > MAX_PULSE_MS || Math.abs(angle) > 1.9f) reset();
        } else if (pulsing) {
            if (now - pulseAt < MIN_PULSE_MS || Math.abs(angle) < minAngle) {
                reset();
                return false;
            }
            netAngle += angle;
            completed++;
            lastPulseEnd = now;
            pulsing = false;
            if (completed == 4) {
                boolean match = Math.abs(netAngle) <= 0.5f && faceUp >= 3.0f;
                reset();
                if (match) blockedUntil = now + COOLDOWN_MS;
                return match;
            }
            if (rate * -expected >= startRate) startPulse(now, rate, dt);
        } else if (rate * -expected >= startRate) {
            reset();
        }
        return false;
    }

    private static float otherAxis(int axis, float x, float y, float z) {
        return Math.max(Math.abs(axis == 0 ? y : x), Math.abs(z));
    }

    private void startPulse(long now, float rate, long dt) {
        pulsing = true;
        pulseAt = now;
        angle = rate * dt / 1000f;
    }

    private void reset() {
        sequenceAt = 0;
        stableSince = 0;
        completed = 0;
        netAngle = 0;
        pulsing = false;
    }
}
