package dev.ohealth.watchlocal;

final class WristGestureRules {
    // Action constants (stored as int in SharedPreferences).
    static final int NONE = 0, BACK = 1, OPEN_APP = 2, HOME = 3, INHERIT = 4,
                     SCROLL_DOWN = 5, RECENT = 6, SCREENSHOT = 7,
                     NEXT = 8, CONFIRM = 9, PREV = 10, SWIPE_UP_NOTIFICATIONS = 11, ENTER_FOCUS = 12, BACK_OR_HOME = 13,
                     ANSWER_CALL = 14, DECLINE_CALL = 15, PAGE_UP_STROKE = 16;

    // Location rule keys.
    static final int UNSET = -1;
    static final String GLOBAL = "global", WATCH_FACE = "watch_face", SYSTEM_UI = "system_ui",
                        APPS = "apps", NOTIFICATIONS = "notifications", WECHAT_CALL = "wechat_call", APP_PREFIX = "app:";
    static final String ANSWER_CALL_LABEL = "接听微信来电", DECLINE_CALL_LABEL = "拒接微信来电";

    enum Overlay {
        NONE, MESSAGE, MESSAGE_BANNER, FLUID;

        static Overlay window(String title) {
            if ("SysUI.NormalNotification".equals(title) || "SysUI.EventNotification".equals(title))
                return MESSAGE;
            if ("NOTIFICATION_SUSPENSION_CARD_VIEW".equals(title)) return MESSAGE_BANNER;
            return NONE;
        }

        static boolean wechatNotificationActivity(String packageName, String activityName) {
            return "com.heytap.wearable.systemui".equals(packageName)
                    && activityName != null
                    && ("com.heytap.wearable.systemui.notification.activity.WeChatDialogActivity".equals(activityName)
                        || activityName.endsWith(".WeChatDialogActivity"));
        }

        String location() { return this == FLUID ? SYSTEM_UI : NOTIFICATIONS; }
    }

    enum FaceNavigation {
        OPEN_NOTIFICATIONS, OPEN_CONTROLS, PAGE_LEFT, PAGE_RIGHT;

        static FaceNavigation flip(boolean horizontal, boolean forward) {
            if (horizontal) return forward ? PAGE_LEFT : PAGE_RIGHT;
            return forward ? OPEN_CONTROLS : OPEN_NOTIFICATIONS;
        }
    }

    static boolean resetFacePaging(boolean onLauncher, boolean notifications, boolean controls,
                                   boolean appList, Overlay overlay) {
        return !onLauncher || notifications || controls || appList || overlay != Overlay.NONE;
    }

    static boolean canSwitchFaceAxis(boolean face, boolean horizontal, boolean card) {
        return face || card;
    }

    static boolean appListBack(boolean appList, Overlay overlay) {
        return appList && overlay == Overlay.NONE;
    }

    enum SmartPinch { CONFIRM, WAIT_FOR_NATIVE, OPEN_MUSIC, OPEN_FLUID, PAGE }

    static SmartPinch smartPinch(boolean face, boolean fluid, boolean music, boolean focused,
                                 boolean musicPlaying, boolean fluidVisited) {
        if (focused) return SmartPinch.CONFIRM;
        if (face) return SmartPinch.WAIT_FOR_NATIVE;
        if (fluid && musicPlaying) return SmartPinch.OPEN_MUSIC;
        if (music && fluidVisited) return SmartPinch.OPEN_FLUID;
        return SmartPinch.PAGE;
    }

    static boolean preferLocalPinch(boolean handsFree, boolean notification, Overlay overlay,
                                    boolean music, boolean focused) {
        return handsFree && (notification || overlay != Overlay.NONE || music && focused);
    }

    /** Keep the low-power MCU pinch callback alive for wake fallback, even outside hands-free mode. */
    static boolean nativePinchListenerRequired(boolean enabled, boolean wakeEnabled,
                                               boolean handsFree, boolean interactive) {
        return enabled && (wakeEnabled || handsFree && interactive);
    }

    static final String FLUID_SHORTCUT = "com.oplus.fluidcloud/com.oplus.fluidcloud.CardService";

    static boolean pinchOnlyWakes(boolean interactive, long sinceDisplayOn, long sinceWakeRequest) {
        return !interactive || sinceDisplayOn < 850 || sinceWakeRequest < 850;
    }

    /** Waking is only a fallback while the watch is worn and the service is not fully interactive. */
    static boolean nativePinchMayWake(boolean enabled, boolean wakeEnabled, boolean worn,
                                      boolean interactive, boolean cooldownElapsed) {
        return enabled && wakeEnabled && worn && !interactive && cooldownElapsed;
    }

    // Gesture prefs key suffixes (GESTURE_SHAKE="" keeps existing keys unchanged).
    static final String GESTURE_SHAKE = "";
    static final String GESTURE_FLICK = ".flick";
    static final String GESTURE_FLIP  = ".flip";
    static final String GESTURE_FLIP_DOWN = ".flip_down";
    static final String GESTURE_PINCH = ".pinch";
    static final String LEGACY_PINCH_PAGE = "pinch_page";

    private static final int[] ACTION_VALUES = {
            NONE, CONFIRM, ENTER_FOCUS, SCROLL_DOWN, NEXT, PREV, BACK, BACK_OR_HOME, HOME, RECENT, SCREENSHOT, OPEN_APP};
    private static final String[] ACTION_LABELS = {
            "不触发", "确认", "进入焦点", "下滑", "下一页／项", "上一页／项", "返回", "横晃返回／应用列表", "回表盘", "最近任务", "截图", "打开应用"};

    static int[] actions(String rule) {
        if (WECHAT_CALL.equals(rule)) return new int[]{INHERIT, ANSWER_CALL, DECLINE_CALL};
        if (GLOBAL.equals(rule)) return ACTION_VALUES;
        boolean face = WATCH_FACE.equals(rule);
        int[] choices = java.util.Arrays.copyOf(ACTION_VALUES, ACTION_VALUES.length + (face ? 2 : 1));
        choices[ACTION_VALUES.length] = INHERIT;
        if (face) {
            choices[1] = SWIPE_UP_NOTIFICATIONS;
            System.arraycopy(ACTION_VALUES, 1, choices, 2, ACTION_VALUES.length - 1);
            choices[choices.length - 1] = INHERIT;
        }
        return choices;
    }

    static String actionLabel(String rule, int action) {
        if (action == PAGE_UP_STROKE) return "下一页";
        if (action == ANSWER_CALL) return ANSWER_CALL_LABEL;
        if (action == DECLINE_CALL) return DECLINE_CALL_LABEL;
        if (WECHAT_CALL.equals(rule) && action == INHERIT) return "保持原动作";
        if (action == SWIPE_UP_NOTIFICATIONS) return "上滑通知中心";
        if (action == INHERIT) return rule.startsWith(APP_PREFIX) || NOTIFICATIONS.equals(rule) ? "跟随场景" : "跟随全局";
        for (int i = 0; i < ACTION_VALUES.length; i++) {
            if (ACTION_VALUES[i] == action) return ACTION_LABELS[i];
        }
        return ACTION_LABELS[0];
    }

    private static final String WATCH_LAUNCHER  = "com.heytap.wearable.launcher";
    private static final String WATCH_SYSTEM_UI = "com.heytap.wearable.systemui";

    static String location(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        if (WATCH_LAUNCHER.equals(pkg)) return WATCH_FACE;
        if (WATCH_SYSTEM_UI.equals(pkg) || "com.android.systemui".equals(pkg)) return SYSTEM_UI;
        return APPS;
    }

    static String suffix(Gesture gesture) {
        switch (gesture) {
            case FLICK_DOWN: return GESTURE_FLICK;
            case FLIP: return GESTURE_FLIP;
            case FLIP_DOWN: return GESTURE_FLIP_DOWN;
            case PINCH: return GESTURE_PINCH;
            default: return GESTURE_SHAKE;
        }
    }

    static Gesture gesture(String suffix) {
        if (GESTURE_FLICK.equals(suffix)) return Gesture.FLICK_DOWN;
        if (GESTURE_PINCH.equals(suffix)) return Gesture.PINCH;
        if (GESTURE_FLIP_DOWN.equals(suffix)) return Gesture.FLIP_DOWN;
        if (GESTURE_FLIP.equals(suffix)) return Gesture.FLIP;
        return Gesture.DOUBLE_SHAKE;
    }

    static int handsFreeAction(Gesture gesture, boolean hasFocus) {
        switch (gesture) {
            case FLIP: return PREV;
            case FLIP_DOWN: return NEXT;
            case FLICK_DOWN: return ENTER_FOCUS;
            case PINCH: return hasFocus ? CONFIRM : NEXT;
            case DOUBLE_SHAKE: return BACK_OR_HOME;
            default: return NONE;
        }
    }

    static Gesture mappedGesture(Gesture gesture, boolean reverseFlip) {
        if (!reverseFlip) return gesture;
        if (gesture == Gesture.FLIP) return Gesture.FLIP_DOWN;
        if (gesture == Gesture.FLIP_DOWN) return Gesture.FLIP;
        return gesture;
    }

    static boolean recoverableFlip(Gesture gesture, boolean handsFree, boolean focused,
                                    boolean face, boolean horizontal, long sinceWake) {
        return gesture.isFlip() && handsFree && !focused && face && !horizontal
                && sinceWake >= 0 && sinceWake <= 1200;
    }

    static boolean retrySensors(long elapsed, boolean fresh, boolean tried) {
        return elapsed >= 650 && !fresh && !tried;
    }

    static boolean raiseMayWake(boolean worn, boolean systemLift, boolean quietMode,
                                boolean locked, long eventAgeMs, long sinceWakeMs) {
        return worn && systemLift && !quietMode && !locked
                && eventAgeMs >= 0 && eventAgeMs <= 600 && sinceWakeMs >= 2500;
    }

    static int pinchPageAction(int action, boolean face, boolean card, boolean notification,
                               boolean reverse, boolean specialPage) {
        if (action != NEXT || face || specialPage) return action;
        if (card || notification || !reverse) return PAGE_UP_STROKE;
        return SCROLL_DOWN;
    }

    static int pinchActionOrDefault(int action, boolean focused, boolean watchFace,
                                    boolean explicitBinding) {
        return action != NONE || focused || watchFace || explicitBinding ? action : NEXT;
    }

    static int resolvePinchAction(int configured, boolean handsFree, boolean focused,
                                  boolean watchFace, boolean explicitBinding) {
        if (focused) return CONFIRM;
        if (handsFree) return NEXT;
        return pinchActionOrDefault(configured, false, watchFace, explicitBinding);
    }

    static boolean focusedMusicPinchPriority(boolean focusedMusic, int action) {
        return focusedMusic && action == CONFIRM;
    }

    static boolean flipAfterMotion(long sinceFlipMs, float strength) {
        return sinceFlipMs >= 0 && sinceFlipMs < 1250 && strength < 2.4f;
    }

    enum SwipeDirection {
        UP(false, true), DOWN(false, false), LEFT(true, true), RIGHT(true, false);

        final boolean horizontal, forward;

        SwipeDirection(boolean horizontal, boolean forward) {
            this.horizontal = horizontal;
            this.forward = forward;
        }

        float start(float origin, float length) {
            return origin + length * (forward ? .97f : .03f);
        }

        float end(float origin, float length) {
            return origin + length * (forward ? .03f : .97f);
        }

        static SwipeDirection page(boolean horizontal, boolean forward) {
            if (horizontal) return forward ? LEFT : RIGHT;
            return forward ? UP : DOWN;
        }
    }

    static boolean continuesShake(String before, String after, long gapMs, long pairMs) {
        return !before.isEmpty() && before.equals(after) && gapMs >= 140 && gapMs <= pairMs;
    }

    static boolean shakeRebound(long gapMs) { return gapMs >= 0 && gapMs < 140; }

    static int defaultAction(String rule, String suffix) {
        if (rule.startsWith(APP_PREFIX)) return INHERIT;
        return suffix.isEmpty() ? defaultAction(rule) : NONE;
    }

    static int configuredAction(String rule, String suffix, java.util.function.ToIntFunction<String> saved) {
        int action = saved.applyAsInt(rule);
        if (action != UNSET) return action;
        if (GLOBAL.equals(rule)) return suffix.isEmpty() ? BACK
                : GESTURE_PINCH.equals(suffix) ? NEXT : NONE;
        if (WATCH_FACE.equals(rule) && suffix.isEmpty() && saved.applyAsInt(GLOBAL) == UNSET) return NONE;
        return INHERIT;
    }

    static boolean callAction(int action) { return action == ANSWER_CALL || action == DECLINE_CALL; }

    static int incomingShortcut(Gesture gesture, boolean enabled, boolean focusedInvitation) {
        if (!enabled || !focusedInvitation) return INHERIT;
        if (gesture == Gesture.PINCH) return ANSWER_CALL;
        if (gesture == Gesture.DOUBLE_SHAKE) return DECLINE_CALL;
        return INHERIT;
    }

    static String effectiveRule(String location, String foreground,
                                java.util.function.ToIntFunction<String> action) {
        if (NOTIFICATIONS.equals(location)) {
            if (action.applyAsInt(location) != INHERIT) return location;
            location = SYSTEM_UI;
        }
        if (APPS.equals(location)) {
            String override = APP_PREFIX + foreground;
            if (action.applyAsInt(override) != INHERIT) return override;
        }
        return location.isEmpty() || action.applyAsInt(location) == INHERIT ? GLOBAL : location;
    }

    static int notificationPinchDefault(boolean legacyEnabled) { return NEXT; }

    static boolean realWatchFace(int watchFaceFlag, boolean notifications, boolean controls, boolean shortcuts) {
        return watchFaceFlag == 1 && !notifications && !controls && !shortcuts;
    }

    static boolean nativePinchOwns(boolean enabled, boolean face, boolean configuredFaceShortcut,
                                  boolean configuredApp) {
        return enabled && (face && configuredFaceShortcut || configuredApp);
    }

    enum DownRoute { OPEN_CONTROLS, SCROLL_NOTIFICATIONS, SCROLL_CONTROLS, SWIPE_APP }

    static DownRoute downRoute(boolean home, boolean notifications, boolean controls) {
        if (notifications) return DownRoute.SCROLL_NOTIFICATIONS;
        if (controls) return DownRoute.SCROLL_CONTROLS;
        return home ? DownRoute.OPEN_CONTROLS : DownRoute.SWIPE_APP;
    }

    enum BackRoute { KEY, SIDE_EDGE, CLOSE_CONTROL, CLOSE_NOTIFICATIONS, CLOSE_SHORTCUTS }

    static BackRoute backRoute(String foreground, boolean controls, boolean notifications, boolean shortcuts) {
        if (controls) return BackRoute.CLOSE_CONTROL;
        if (notifications) return BackRoute.CLOSE_NOTIFICATIONS;
        if (shortcuts) return BackRoute.CLOSE_SHORTCUTS;
        if ("com.android.settings".equals(foreground)) return BackRoute.SIDE_EDGE;
        return BackRoute.KEY;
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

    private WristGestureRules() {}
}
