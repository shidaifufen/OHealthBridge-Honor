package dev.ohealth.watchlocal;

import java.util.Locale;

enum WristWorkoutProfile {
    NORMAL(1.45f, 3.1f, 150, 0f, 0f),
    CYCLING(2.65f, 4.75f, 150, 3.5f, 4.25f),
    INDOOR_BIKE(2.1f, 3.8f, 175, 3.5f, 4.1f),
    RUNNING(2.15f, 5.4f, 250, 4.8f, 5.8f),
    WALKING(1.75f, 3.75f, 175, 3.3f, 3.7f),
    SWIMMING(1.45f, 3.5f, 300, 5.5f, 6.5f);

    final float quietAccel, roughAccel, shakeFloor, flickFloor;
    final long settleMs;

    WristWorkoutProfile(float quiet, float rough, long settle, float shake, float flick) {
        quietAccel = quiet;
        roughAccel = rough;
        settleMs = settle;
        shakeFloor = shake;
        flickFloor = flick;
    }

    static WristWorkoutProfile named(CharSequence title) {
        if (title == null) return NORMAL;
        String name = title.toString().trim().toLowerCase(Locale.ROOT);
        if (name.contains("室内骑行") || name.contains("室內騎行") || name.contains("动感单车")
                || name.contains("室內單車") || name.startsWith("indoor cycl") || name.startsWith("stationary bik"))
            return INDOOR_BIKE;
        if (name.contains("骑行") || name.contains("騎行") || name.contains("單車")
                || name.endsWith("cycling") || name.endsWith("bike ride")) return CYCLING;
        if (name.contains("跑步") || name.contains("越野跑") || name.contains("馬拉松") || name.contains("马拉松")
                || name.endsWith("run") || name.endsWith("running") || name.endsWith("marathon")) return RUNNING;
        if (name.contains("健走") || name.contains("徒步") || name.endsWith("walk")
                || name.endsWith("walking") || name.endsWith("hiking")) return WALKING;
        if (name.contains("游泳") || name.contains("游水") || name.endsWith("swim")
                || name.endsWith("swimming")) return SWIMMING;
        return NORMAL;
    }

    static WristWorkoutProfile select(boolean automatic, WristWorkoutProfile workout, boolean manualCycling) {
        if (automatic && workout != NORMAL) return workout;
        return manualCycling ? CYCLING : NORMAL;
    }
}
