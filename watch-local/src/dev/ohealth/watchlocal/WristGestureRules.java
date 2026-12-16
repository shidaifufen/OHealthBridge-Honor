package dev.ohealth.watchlocal;

final class WristGestureRules {
    static final int NONE = 0, BACK = 1, OPEN_APP = 2, HOME = 3, INHERIT = 4;
    static final String WATCH_FACE = "watch_face", SYSTEM_UI = "system_ui", APPS = "apps", APP_PREFIX = "app:";
    private static final String WATCH_LAUNCHER = "com.heytap.wearable.launcher";
    private static final String WATCH_SYSTEM_UI = "com.heytap.wearable.systemui";

    static String location(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        if (WATCH_LAUNCHER.equals(pkg)) return WATCH_FACE;
        if (WATCH_SYSTEM_UI.equals(pkg) || "com.android.systemui".equals(pkg)) return SYSTEM_UI;
        return APPS;
    }

    static int defaultAction(String rule) {
        if (rule.startsWith(APP_PREFIX)) return INHERIT;
        return WATCH_FACE.equals(rule) ? NONE : BACK;
    }

    static String actionKey(String rule) { return "action." + rule; }
    static String targetKey(String rule) { return "target." + rule; }

    private WristGestureRules() {}
}
