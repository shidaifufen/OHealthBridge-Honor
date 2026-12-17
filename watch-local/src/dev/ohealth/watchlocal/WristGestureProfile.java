package dev.ohealth.watchlocal;

/** Magnitude in m/s² or flip angle in degrees, with a timing limit in milliseconds. */
final class WristGestureProfile {
    private static final int[] SHAKE = {18, 24, 31};
    private static final int[] FLICK = {42, 54, 72};
    private static final int[] FLIP_UP = {180, 210, 270};
    private static final int[] FLIP_DOWN = {150, 180, 220};
    static final int SAMPLE_COUNT = 3;

    final int thresholdTenths, windowMs;
    final WristFlickDetector.Direction flickDirection;

    WristGestureProfile(Gesture gesture, int thresholdTenths, int windowMs) {
        this(gesture, thresholdTenths, windowMs, WristFlickDetector.Direction.DOWN);
    }

    WristGestureProfile(Gesture gesture, int thresholdTenths, int windowMs, WristFlickDetector.Direction direction) {
        flickDirection = direction == null ? WristFlickDetector.Direction.DOWN : direction;
        int threshold = gesture.isFlip() ? thresholdTenths / 10 * 10 : thresholdTenths;
        this.thresholdTenths = clamp(threshold, minThreshold(gesture), maxThreshold(gesture));
        this.windowMs = clamp(windowMs, minWindow(gesture), maxWindow(gesture));
    }

    float threshold() { return thresholdTenths / 10f; }

    static WristGestureProfile defaults(Gesture gesture, int sensitivity) {
        int index = clamp(sensitivity, 0, 2);
        switch (gesture) {
            case FLICK_DOWN: return new WristGestureProfile(gesture, FLICK[index], 350);
            case FLIP: return new WristGestureProfile(gesture, FLIP_UP[index], 1100);
            case FLIP_DOWN: return new WristGestureProfile(gesture, FLIP_DOWN[index], 1100);
            default: return new WristGestureProfile(gesture, SHAKE[index], 900);
        }
    }

    static int minThreshold(Gesture g) { return g == Gesture.DOUBLE_SHAKE ? 11 : g.isFlip() ? 100 : 32; }
    static int maxThreshold(Gesture g) { return g == Gesture.DOUBLE_SHAKE ? 65 : g.isFlip() ? 650 : 120; }
    static int minWindow(Gesture g) { return g == Gesture.DOUBLE_SHAKE ? 400 : g.isFlip() ? 500 : 200; }
    static int maxWindow(Gesture g) { return g == Gesture.DOUBLE_SHAKE ? 1500 : g.isFlip() ? 2200 : 550; }

    static int previousThreshold(int tenths) { return Math.round(tenths * .9f); }

    static WristGestureProfile fromLegacyFlip(int accelerationTenths, int windowMs) {
        float normalized = clamp(accelerationTenths, 0, 98) / 98.1f;
        int degrees = (int)Math.round(Math.toDegrees(Math.asin(normalized)));
        return new WristGestureProfile(Gesture.FLIP, degrees * 10, Math.round(windowMs * 1.5f));
    }

    static WristGestureProfile probe(Gesture g, WristGestureProfile current) {
        // A deliberate recalibration tests gentler movements than the current profile.
        return new WristGestureProfile(g, current.thresholdTenths * 3 / 4, maxWindow(g), current.flickDirection);
    }

    /** Three complete recognitions, each with the weakest required peak and the observed timing. */
    static final class Calibration {
        private float weakest = Float.POSITIVE_INFINITY;
        private long longest;
        private int count;
        private final WristFlickDetector.Direction[] directions = new WristFlickDetector.Direction[SAMPLE_COUNT];

        boolean add(float strength, long time) { return add(strength, time, null); }

        boolean add(float strength, long time, WristFlickDetector.Direction direction) {
            if (count == SAMPLE_COUNT || !Float.isFinite(strength) || strength <= 0 || time < 0) return false;
            if (direction != null) {
                for (int i = 0; i < count; i++) {
                    if (directions[i] != null && direction.project(directions[i].x,
                            directions[i].y, directions[i].z) < .78f) return false;
                }
            }
            directions[count] = direction;
            weakest = Math.min(weakest, strength);
            longest = Math.max(longest, time);
            return ++count == SAMPLE_COUNT;
        }

        int count() { return count; }

        WristGestureProfile result(Gesture g, WristGestureProfile current) {
            if (count != SAMPLE_COUNT) throw new IllegalStateException("Calibration incomplete");
            // Preserve the amplitude that accepted the samples and leave margin for weaker repeats.
            int threshold = Math.min(probe(g, current).thresholdTenths, (int)(weakest * 8f));
            int window = (int)(longest * 1.3f + 40);
            WristFlickDetector.Direction direction = current.flickDirection;
            if (g == Gesture.FLICK_DOWN && directions[0] != null && directions[1] != null && directions[2] != null) {
                direction = WristFlickDetector.Direction.from(directions[0].x + directions[1].x + directions[2].x,
                        directions[0].y + directions[1].y + directions[2].y,
                        directions[0].z + directions[1].z + directions[2].z);
            }
            return new WristGestureProfile(g, threshold, Math.max(current.windowMs, window), direction);
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
