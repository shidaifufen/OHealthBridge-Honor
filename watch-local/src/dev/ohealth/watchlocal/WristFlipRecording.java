package dev.ohealth.watchlocal;

/** Learns the dominant signed rotation of an out-and-back movement from the watch gyroscope. */
final class WristFlipRecording {
    static final long MAX_MS = 2200;
    private static final float START_RATE = .8f, REST_RATE = .4f, MIN_ANGLE = 10f;
    private static final long REST_MS = 100;
    enum State { WAITING, READY, MOVE, RETURN, DONE }

    static final class Sample {
        final float x, y, z, degrees;
        final long durationMs;
        Sample(float x, float y, float z, long durationMs) {
            degrees = size(x, y, z);
            this.x = degrees > 0 ? x / degrees : 0;
            this.y = degrees > 0 ? y / degrees : 0;
            this.z = degrees > 0 ? z / degrees : 0;
            this.durationMs = durationMs;
        }

        boolean valid() { return Float.isFinite(degrees) && degrees >= MIN_ANGLE && degrees <= 160
                && durationMs >= 160 && durationMs <= MAX_MS; }
        float similarity(Sample other) { return x * other.x + y * other.y + z * other.z; }
    }

    private final Sample template;
    private final boolean recording;
    private final float threshold;
    private final long limit;
    private long previous, stillSince, startedAt, settledAt, blockedUntil;
    private float x, y, z, reverseDegrees;
    private Sample peak;
    Sample recognized;
    State state = State.WAITING;

    WristFlipRecording(Sample template, boolean recording, float threshold, long limit) {
        this.template = template;
        this.recording = recording;
        this.threshold = Math.max(MIN_ANGLE, threshold);
        this.limit = limit;
    }

    void observeRest(long now, float wx, float wy, float wz) {
        if (size(wx, wy, wz) < REST_RATE) update(now, wx, wy, wz);
        else discardSequence();
    }

    boolean update(long now, float wx, float wy, float wz) {
        long dt = now - previous;
        previous = now;
        if (dt <= 0 || dt > 120) { reset(); return false; }
        if (now < blockedUntil) return false;

        float rate = size(wx, wy, wz);
        if (!Float.isFinite(rate) || rate > 25f) { reset(); return false; }
        if (startedAt == 0) {
            if (rate < REST_RATE) {
                if (stillSince == 0) stillSince = now;
                if (now - stillSince >= REST_MS) state = State.READY;
            } else {
                if (state == State.READY && rate >= START_RATE) {
                    startedAt = now - dt;
                    state = State.MOVE;
                } else if (state != State.READY) stillSince = 0;
            }
            if (startedAt == 0) return false;
        }

        long elapsed = now - startedAt;
        if (elapsed > limit) { reset(); return false; }
        float scale = dt * .05729578f;
        if (peak != null && peak.degrees >= threshold) {
            float along = wx * peak.x + wy * peak.y + wz * peak.z;
            reverseDegrees += Math.max(0f, -along * scale);
        }
        x += wx * scale;
        y += wy * scale;
        z += wz * scale;
        float angle = size(x, y, z);
        if (angle > 160f) { reset(); return false; }
        if (peak == null || angle > peak.degrees) peak = new Sample(x, y, z, elapsed);
        if (peak.degrees < threshold) {
            if (rate < REST_RATE && angle < 4f) reset();
            return false;
        }
        state = State.RETURN;
        boolean aligned = recording || template == null || peak.similarity(template) >= .82f;
        float tolerance = Math.min(20f, Math.max(7f, peak.degrees * .28f));
        if (angle > tolerance || rate > .7f) { settledAt = 0; return false; }
        if (settledAt == 0) settledAt = now;
        if (now - settledAt < 40) return false;

        recognized = new Sample(peak.x * peak.degrees, peak.y * peak.degrees, peak.z * peak.degrees, elapsed);
        boolean hit = recognized.valid() && aligned && reverseDegrees >= peak.degrees * .55f;
        reset();
        if (hit) {
            blockedUntil = now + (recording ? 1000 : 420);
            state = State.DONE;
        }
        return hit;
    }

    boolean inProgress() {
        return startedAt != 0 && template != null && peak != null
                && peak.degrees >= threshold * .8f && peak.similarity(template) >= .82f;
    }

    void discardSequence() {
        reset();
        previous = 0;
    }

    private void reset() {
        stillSince = startedAt = settledAt = 0;
        x = y = z = reverseDegrees = 0;
        peak = null;
        state = State.WAITING;
    }

    private static float size(float x, float y, float z) {
        return (float)Math.sqrt(x * x + y * y + z * z);
    }
}
