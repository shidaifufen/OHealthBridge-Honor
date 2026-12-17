package dev.ohealth.watchlocal;

/** Waits for a steady wrist before arming the motion detectors. */
final class WristMotionGate {
    private static final long START_SETTLE_MS = 420;
    private static final long QUIET_MS = 150;
    private static final long ROUGH_MS = 420;
    private static final float QUIET_ACCEL = 1.45f;
    private static final float ROUGH_ACCEL = 3.1f;
    private boolean worn = true;
    private long previous, armAfter, quiet, rough;
    private boolean armed;

    void reset() {
        worn = true;
        previous = armAfter = quiet = rough = 0;
        armed = false;
    }

    void wearingChanged(boolean wearing, long now) {
        if (worn == wearing) return;
        worn = wearing;
        armed = false;
        quiet = rough = 0;
        armAfter = now + START_SETTLE_MS;
    }

    boolean permitsPinch(long now) { return worn && now >= armAfter; }

    boolean sample(long now, float x, float y, float z) {
        long dt = previous == 0 ? 0 : now - previous;
        previous = now;
        if (dt <= 0 || dt > 180) {
            quiet = rough = 0;
            armed = false;
            return false;
        }
        if (!permitsPinch(now)) return false;
        float strength = x * x + y * y + z * z;
        if (strength <= QUIET_ACCEL * QUIET_ACCEL) quiet = Math.min(QUIET_MS, quiet + dt);
        else quiet = Math.max(0, quiet - dt / 2);

        if (strength >= ROUGH_ACCEL * ROUGH_ACCEL) rough = Math.min(ROUGH_MS, rough + dt);
        else rough = Math.max(0, rough - dt);

        if (rough >= ROUGH_MS) armed = false;
        if (quiet >= QUIET_MS && rough == 0) armed = true;
        return armed;
    }
}
