package dev.ohealth.watchlocal;

final class WristGestureRules {
    // Action constants (stored as int in SharedPreferences).
    static final int NONE = 0, BACK = 1, OPEN_APP = 2, HOME = 3, INHERIT = 4,
                     SCROLL_DOWN = 5, RECENT = 6, SCREENSHOT = 7,
                     NEXT = 8, CONFIRM = 9, PREV = 10;

    // Location rule keys.
    static final String WATCH_FACE = "watch_face", SYSTEM_UI = "system_ui",
                        APPS = "apps", APP_PREFIX = "app:";

    // Gesture prefs key suffixes (GESTURE_SHAKE="" keeps existing keys unchanged).
    static final String GESTURE_SHAKE = "";
    static final String GESTURE_FLICK = ".flick";
    static final String GESTURE_FLIP  = ".flip";

    // Action labels / values for non-app contexts (INHERIT not shown here).
    static final int[]    CONTEXT_ACTION_VALUES = {
            NONE, BACK, HOME, SCROLL_DOWN, RECENT, SCREENSHOT, NEXT, CONFIRM, PREV, OPEN_APP};
    static final String[] CONTEXT_ACTION_LABELS = {
            "不触发", "返回", "回桌面", "下滑通知栏", "最近任务", "截图", "下一项", "确认", "上一项", "打开应用"};

    // Action labels / values for per-app context (adds INHERIT = "跟随全局").
    static final int[]    APP_ACTION_VALUES = {
            NONE, BACK, HOME, SCROLL_DOWN, RECENT, SCREENSHOT, NEXT, CONFIRM, PREV, OPEN_APP, INHERIT};
    static final String[] APP_ACTION_LABELS = {
            "不触发", "返回", "回桌面", "下滑通知栏", "最近任务", "截图", "下一项", "确认", "上一项", "打开应用", "跟随全局"};

    private static final String WATCH_LAUNCHER  = "com.heytap.wearable.launcher";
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

    static String actionKey(String rule) { return actionKey(rule, GESTURE_SHAKE); }
    static String actionKey(String rule, String suffix) { return "action." + rule + suffix; }

    // Backward-compatible: GESTURE_SHAKE uses "target.<rule>"; others use "target.<rule><suffix>".
    static String targetKey(String rule) { return "target." + rule; }
    static String targetKey(String rule, String suffix) {
        return suffix.isEmpty() ? "target." + rule : "target." + rule + suffix;
    }

    // Index in CONTEXT_ACTION_VALUES for the given action constant; -1 if not found.
    static int contextIndex(int action) {
        for (int i = 0; i < CONTEXT_ACTION_VALUES.length; i++)
            if (CONTEXT_ACTION_VALUES[i] == action) return i;
        return 0;
    }

    // Index in APP_ACTION_VALUES for the given action constant; falls back to 0 (NONE).
    static int appIndex(int action) {
        for (int i = 0; i < APP_ACTION_VALUES.length; i++)
            if (APP_ACTION_VALUES[i] == action) return i;
        return 0;
    }

    private WristGestureRules() {}
}
