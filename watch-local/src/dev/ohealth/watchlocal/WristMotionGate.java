package dev.ohealth.watchlocal;

/** Waits for a steady wrist before arming the motion detectors. */
final class WristMotionGate {
    private static final long START_SETTLE_MS = 420;
    private static final long MCU_WEAR_HOLD_MS = 20_000;
    private static final long WAKE_QUIET_MS = 100;
    private static final long QUIET_MS = 150;
    private static final long ROUGH_MS = 420;
    private WristWorkoutProfile workout = WristWorkoutProfile.NORMAL;
    private boolean worn = true;
    private boolean wornOnly = true;
    private long previous, armAfter, quiet, rough, armWindow = WAKE_QUIET_MS;
    private long authoritativeAt;
    private boolean authoritativeWorn;
    private boolean armed;

    void reset() {
        if (authoritativeAt == 0) worn = true; else worn = authoritativeWorn;
        previous = armAfter = quiet = rough = 0;
        armed = false;
        armWindow = workout == WristWorkoutProfile.NORMAL ? WAKE_QUIET_MS : workout.settleMs;
    }

    boolean armed() { return armed; }
    void workout(WristWorkoutProfile profile) { workout = profile; }

    /** When false, gestures respond even when the watch is not being worn. Default true. */
    void wornOnly(boolean value) { wornOnly = value; }

    void authoritativeWearingChanged(boolean wearing,long now) {
        authoritativeAt=now; authoritativeWorn=wearing; applyWorn(wearing,now);
    }
    void wearingChanged(boolean wearing, long now) {
        if(authoritativeAt!=0&&now-authoritativeAt>=0&&now-authoritativeAt<MCU_WEAR_HOLD_MS){
            if(wearing!=authoritativeWorn)return;
        }
        applyWorn(wearing,now);
    }
    private void applyWorn(boolean wearing,long now) {
        if (worn == wearing) return;
        worn = wearing;
        armed = false;
        quiet = rough = 0;
        armWindow = Math.max(QUIET_MS, workout.settleMs);
        armAfter = now + START_SETTLE_MS;
    }

    boolean permitsPinch(long now) { return (!wornOnly || worn) && now >= armAfter; }

    boolean sample(long now, float x, float y, float z) {
        long dt = previous == 0 ? 0 : now - previous;
        previous = now;
        if (dt <= 0 || dt > 180) {
            quiet = rough = 0;
            armed = false;
            if (dt > 180) armWindow = Math.max(QUIET_MS, workout.settleMs);
            return false;
        }
        if (!permitsPinch(now)) return false;
        float strength = x * x + y * y + z * z;
        float quietLimit = workout.quietAccel;
        float roughLimit = workout.roughAccel;
        if (strength <= quietLimit * quietLimit) quiet = Math.min(armWindow, quiet + dt);
        else quiet = Math.max(0, quiet - dt / 2);

        if (strength >= roughLimit * roughLimit) rough = Math.min(ROUGH_MS, rough + dt);
        else rough = Math.max(0, rough - dt);

        if (rough >= ROUGH_MS) {
            armed = false;
            armWindow = Math.max(QUIET_MS, workout.settleMs);
        }
        if (quiet >= armWindow && rough == 0) armed = true;
        return armed;
    }
}
