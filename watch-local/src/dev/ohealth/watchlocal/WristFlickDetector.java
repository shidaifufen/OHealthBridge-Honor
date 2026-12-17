package dev.ohealth.watchlocal;

/** Recognizes a short impulse along the default or wearer-calibrated downward direction. */
final class WristFlickDetector {
    interface Report { void accept(String message); }

    static final class Direction {
        static final Direction DOWN = new Direction(0f, 0f, -1f);
        final float x, y, z;

        private Direction(float x, float y, float z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        static Direction from(float x, float y, float z) {
            float magnitude = magnitude(x, y, z);
            if (!Float.isFinite(magnitude) || magnitude <= 0f || -z < magnitude * .25f) return null;
            return new Direction(x / magnitude, y / magnitude, z / magnitude);
        }

        float project(float x, float y, float z) { return this.x * x + this.y * y + this.z * z; }

        int offsetDegrees() { return (int)Math.round(Math.toDegrees(Math.acos(Math.min(1f, -z)))); }
    }

    private static final long MIN_BURST_MS = 36, COOLDOWN_MS = 1150;
    private final float threshold;
    private final long maxBurst;
    private final Direction direction;
    private final boolean learning;
    private final Report report;
    private long previous, burstStart, blockedUntil;
    private boolean waitForRelease;
    private float peak, sumX, sumY, sumZ;
    float recognizedStrength;
    long recognizedTiming;
    Direction recognizedDirection;

    WristFlickDetector(float threshold, Report report) {
        this(threshold, 350, Direction.DOWN, false, report);
    }

    WristFlickDetector(float threshold, long maxBurst, Direction direction, boolean learning, Report report) {
        this.threshold = threshold;
        this.maxBurst = maxBurst;
        this.direction = direction;
        this.learning = learning;
        this.report = report;
    }

    float signal(float x, float y, float z) {
        return learning ? magnitude(x, y, z) : Math.max(0f, direction.project(x, y, z));
    }

    boolean update(long now, float x, float y, float z) {
        long dt = previous == 0 ? 0 : now - previous;
        previous = now;
        if (dt <= 0 || dt > 200) {
            burstStart = 0;
            waitForRelease = false;
            return false;
        }

        float magnitude = magnitude(x, y, z);
        float strength = learning ? magnitude : direction.project(x, y, z);
        float sustain = threshold * .65f;
        boolean directed = learning ? -z >= Math.max(.75f, magnitude * .28f)
                : -z >= Math.max(.6f, magnitude * .25f) && strength >= magnitude * .75f;
        if (strength < sustain || (!directed && z >= 0f)) waitForRelease = false;
        if (now < blockedUntil || waitForRelease) return false;

        if (burstStart == 0) {
            if (directed && strength >= threshold) {
                burstStart = now;
                peak = strength;
                sumX = x;
                sumY = y;
                sumZ = z;
            }
            return false;
        }

        long duration = now - burstStart;
        if (duration > maxBurst || (!directed && z < -.6f && strength >= sustain)) {
            burstStart = 0;
            waitForRelease = strength >= sustain && z < 0f;
            debug(duration > maxBurst ? "flick overrun" : "flick lateral");
            return false;
        }
        if (directed && strength >= sustain) {
            peak = Math.max(peak, strength);
            sumX += x;
            sumY += y;
            sumZ += z;
            return false;
        }

        burstStart = 0;
        // A weak flick needs one extra sensor interval to distinguish it from a bump.
        long minDuration = peak < threshold * 1.15f ? MIN_BURST_MS + 14 : MIN_BURST_MS;
        if (duration < minDuration) {
            debug("flick too short");
            return false;
        }
        recognizedDirection = Direction.from(sumX, sumY, sumZ);
        if (recognizedDirection == null) return false;
        recognizedStrength = peak;
        recognizedTiming = duration;
        blockedUntil = now + COOLDOWN_MS;
        return true;
    }

    void discardSequence() {
        burstStart = 0;
        waitForRelease = false;
    }

    private static float magnitude(float x, float y, float z) {
        return (float)Math.sqrt(x * x + y * y + z * z);
    }

    private void debug(String message) {
        if (report != null) report.accept(message);
    }
}
