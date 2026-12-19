package dev.ohealth.watchlocal;

/** Tests the lateral-shake detector (two alternating bursts in each direction). */
public final class WristTurnDetectorTest {
    private static int checks;
    // Use sensitivity=1 (standard): startThreshold=2.6f
    private final WristTurnDetector detector;

    private WristTurnDetectorTest() { this(false); }

    private WristTurnDetectorTest(boolean singleCycle) {
        detector = new WristTurnDetector(2.6f, 900, null, singleCycle);
    }
    private long time = 100;
    private int hits;

    /** Feed ticks of lateral motion at the given acceleration. */
    private void motion(int ticks, float x, float y, float z) {
        for (int i = 0; i < ticks; i++) {
            time += 20;
            if (detector.update(time, x, y, z, 0, 0)) hits++;
        }
    }

    /** Idle: no acceleration. */
    private void idle(int ticks) { motion(ticks, 0, 0, 0); }

    /**
     * Four alternating bursts: right, left, right, left (or reversed for sign=-1).
     * Each burst 5 ticks × 20 ms = 100 ms at 3.5 m/s² lateral; gap 3 ticks idle.
     */
    private void shake(float sign) {
        for (int i = 0; i < 4; i++) {
            float dir = i % 2 == 0 ? sign : -sign;
            motion(5, 3.5f * dir, 0, 0);
            idle(3);
        }
    }

    public static void main(String[] args) {
        // 1 — basic right-then-left double shake triggers once
        WristTurnDetectorTest t1 = new WristTurnDetectorTest();
        t1.shake(1); check(t1.hits == 1, "right-left shake triggers");

        // 2 — left-first also works
        WristTurnDetectorTest t2 = new WristTurnDetectorTest();
        t2.shake(-1); check(t2.hits == 1, "left-right shake triggers");

        // 3 — cooldown: second shake immediately after is ignored
        WristTurnDetectorTest t3 = new WristTurnDetectorTest();
        t3.shake(1); t3.shake(1); check(t3.hits == 1, "cooldown blocks immediate repeat");

        // 4 — only two bursts (not four) does not trigger
        WristTurnDetectorTest t4 = new WristTurnDetectorTest();
        t4.motion(5, 3.5f, 0, 0); t4.idle(3);
        t4.motion(5, -3.5f, 0, 0); t4.idle(30);
        check(t4.hits == 0, "two bursts not enough");

        WristTurnDetectorTest single = new WristTurnDetectorTest(true);
        single.idle(3);
        for (int cycle = 0; cycle < 2; cycle++) {
            single.motion(4, 3.5f, 0, 0);
            single.idle(2);
            single.motion(4, -3.5f, 0, 0);
            single.idle(5);
            check(single.hits == cycle + 1, "each full lateral cycle is emitted in hands-free mode");
        }

        WristTurnDetectorTest interrupted = new WristTurnDetectorTest(true);
        interrupted.idle(3);
        interrupted.motion(4, 3.5f, 0, 0);
        interrupted.idle(2);
        interrupted.detector.discardSequence();
        interrupted.motion(4, -3.5f, 0, 0);
        interrupted.idle(4);
        check(interrupted.hits == 0, "a flip splits the lateral sequence rather than completing it");

        WristTurnDetectorTest continuous = new WristTurnDetectorTest(true);
        continuous.idle(3);
        for (int burst = 0; burst < 4; burst++) {
            continuous.motion(4, burst % 2 == 0 ? 3.5f : -3.5f, 0, 0);
        }
        continuous.idle(2);
        check(continuous.hits == 2, "continuous back-and-forth motion emits both cycles");
        check(WristGestureRules.continuesShake("launcher", "launcher", 740, 820),
                "the second motion can arrive after the former time limit");
        check(!WristGestureRules.continuesShake("launcher", "settings", 300, 820),
                "separate apps cannot contribute to a double shake");
        check(!WristGestureRules.continuesShake("launcher", "launcher", 821, 820),
                "late shakes start another sequence");
        check(WristGestureRules.shakeRebound(105)
                && !WristGestureRules.continuesShake("launcher", "launcher", 105, 820),
                "short sensor rebound does not open the application list");
        check(WristGestureRules.flipAfterMotion(700, 1.5f), "weak lateral rebound after a flip does not go back");
        check(!WristGestureRules.flipAfterMotion(700, 3.5f), "deliberate shake can follow a flip");
        check(!WristGestureRules.flipAfterMotion(1250, 1.5f), "calibrated sensitivity resumes after a flip");
        check(WristGestureRules.SwipeDirection.page(false, true) == WristGestureRules.SwipeDirection.UP,
                "next vertical page moves the finger up toward older content");
        check(WristGestureRules.SwipeDirection.page(false, false) == WristGestureRules.SwipeDirection.DOWN,
                "previous vertical page moves the finger down toward newer content");
        check(WristGestureRules.SwipeDirection.page(true, true) == WristGestureRules.SwipeDirection.LEFT,
                "next horizontal page moves the finger left");
        check(WristGestureRules.handsFreeAction(Gesture.PINCH, false) == WristGestureRules.NEXT,
                "hands-free pinch pages without focus");
        check(WristGestureRules.handsFreeAction(Gesture.PINCH, true) == WristGestureRules.CONFIRM,
                "hands-free pinch confirms with focus");

        // 5 — z-dominant motion (vertical) mid-sequence resets it
        WristTurnDetectorTest t5 = new WristTurnDetectorTest();
        t5.motion(5, 3.5f, 0, 0); t5.idle(3);          // first burst starts a sequence
        t5.motion(5, 0.3f, 0.3f, 8.0f);               // vertical drop resets it
        t5.motion(5, -3.5f, 0, 0); t5.idle(3);        // remaining bursts are not enough
        t5.motion(5, 3.5f, 0, 0); t5.idle(3);
        t5.motion(5, -3.5f, 0, 0);
        check(t5.hits == 0, "z-dominant motion resets sequence");

        // 6 — y-axis shake also works
        WristTurnDetectorTest t6 = new WristTurnDetectorTest();
        for (int i = 0; i < 4; i++) {
            float dir = i % 2 == 0 ? 1 : -1;
            t6.motion(5, 0, 3.5f * dir, 0); t6.idle(3);
        }
        check(t6.hits == 1, "y-axis shake triggers");

        // 7 — sequence too slow (gap > MAX_GAP_MS) resets
        WristTurnDetectorTest t7 = new WristTurnDetectorTest();
        t7.motion(5, 3.5f, 0, 0); t7.idle(3);
        t7.motion(5, -3.5f, 0, 0); t7.idle(3);
        t7.motion(5, 3.5f, 0, 0);
        // very long gap before 4th burst
        t7.time += 1500;
        t7.motion(5, -3.5f, 0, 0);
        check(t7.hits == 0, "gap timeout resets sequence");

        // 8 — wrong alternation direction resets
        WristTurnDetectorTest t8 = new WristTurnDetectorTest();
        t8.motion(5, 3.5f, 0, 0); t8.idle(3);
        t8.motion(5, 3.5f, 0, 0); // same direction again, should reset
        t8.idle(3);
        t8.motion(5, -3.5f, 0, 0); t8.idle(3);
        t8.motion(5, 3.5f, 0, 0);
        check(t8.hits == 0, "wrong alternation direction resets");

        WristTurnDetectorTest direct = new WristTurnDetectorTest();
        direct.idle(2);
        for (int i = 0; i < 4; i++) direct.motion(5, i % 2 == 0 ? 4f : -3.2f, 0, 0);
        direct.idle(2);
        check(direct.hits == 1, "direction can reverse without a quiet sample");
        check(direct.detector.recognizedStrength == 3.2f, "calibration uses the weakest burst");

        WristTurnDetectorTest diagonal = new WristTurnDetectorTest();
        diagonal.idle(2);
        diagonal.motion(1, 4, 0, 0);
        diagonal.motion(8, 0, 4, 0);
        for (int i = 0; i < 3; i++) {
            diagonal.motion(5, i % 2 == 0 ? -4f : 4f, 0, 0);
            diagonal.idle(2);
        }
        check(diagonal.hits == 0, "different axis cannot prolong a short first burst");

        // 9 — rules coverage
        check(WristGestureRules.location("com.heytap.wearable.launcher").equals(WristGestureRules.WATCH_FACE), "watch face");
        check(WristGestureRules.location("com.heytap.wearable.systemui").equals(WristGestureRules.SYSTEM_UI), "system UI");
        check(WristGestureRules.location("x.y").equals(WristGestureRules.APPS), "normal application");
        check(WristGestureRules.location(null).isEmpty(), "unknown context");
        check(WristGestureRules.defaultAction(WristGestureRules.WATCH_FACE) == WristGestureRules.NONE, "quiet watch face");
        check(WristGestureRules.defaultAction(WristGestureRules.APPS) == WristGestureRules.BACK, "back in applications");
        check(WristGestureRules.defaultAction(WristGestureRules.APP_PREFIX + "x.y") == WristGestureRules.INHERIT, "app rule inherits");

        String app = WristGestureRules.APP_PREFIX + "x.y";
        for (Gesture gesture : Gesture.values()) {
            String suffix = WristGestureRules.suffix(gesture);
            String inherited = WristGestureRules.effectiveRule(WristGestureRules.APPS, "x.y",
                    rule -> WristGestureRules.defaultAction(rule, suffix));
            check(inherited.equals(WristGestureRules.APPS), gesture + " inherits when missing");
            String disabled = WristGestureRules.effectiveRule(WristGestureRules.APPS, "x.y",
                    rule -> WristGestureRules.NONE);
            check(disabled.equals(app), gesture + " explicit off prevents global action");
        }
        int swipe = WristGestureRules.SWIPE_UP_NOTIFICATIONS;
        check(java.util.Arrays.stream(WristGestureRules.actions(WristGestureRules.WATCH_FACE))
                .anyMatch(action -> action == swipe), "face and desktop include swipe up");
        for (String location : new String[]{WristGestureRules.APPS, app, WristGestureRules.SYSTEM_UI}) {
            check(java.util.Arrays.stream(WristGestureRules.actions(location))
                    .noneMatch(action -> action == swipe), "other locations exclude swipe up");
        }
        check(WristGestureRules.actionLabel(WristGestureRules.WATCH_FACE, swipe).equals("上滑通知中心"), "configured action is readable");
        check(WristGestureRules.actionLabel(WristGestureRules.APPS, WristGestureRules.SCROLL_DOWN).equals("下滑"),
                "apps keep the legacy notification shade");
        check(WristGestureRules.actionLabel(WristGestureRules.WATCH_FACE, WristGestureRules.SCROLL_DOWN)
                .equals("下滑"), "face's saved downward action now opens the control center");
        java.util.Map<String, Integer> saved = new java.util.HashMap<>();
        java.util.function.ToIntFunction<String> configured = rule -> WristGestureRules.configuredAction(
                rule, WristGestureRules.GESTURE_SHAKE, key -> saved.getOrDefault(key, WristGestureRules.UNSET));
        check(configured.applyAsInt(WristGestureRules.WATCH_FACE) == WristGestureRules.NONE, "legacy quiet face");
        saved.put(WristGestureRules.GLOBAL, WristGestureRules.BACK);
        for (String surface : new String[]{WristGestureRules.WATCH_FACE, WristGestureRules.APPS,
                WristGestureRules.SYSTEM_UI}) {
            check(WristGestureRules.effectiveRule(surface, "x.y", configured).equals(WristGestureRules.GLOBAL),
                    "unset scene inherits explicitly set global back");
        }
        saved.put(WristGestureRules.APPS, WristGestureRules.HOME);
        saved.put(app, WristGestureRules.NONE);
        check(WristGestureRules.effectiveRule(WristGestureRules.APPS, "x.y", configured).equals(app),
                "explicit app off overrides scene and global");
        saved.remove(app);
        check(WristGestureRules.effectiveRule(WristGestureRules.APPS, "x.y", configured).equals(WristGestureRules.APPS),
                "app follows its explicit scene before global");
        saved.put(WristGestureRules.APPS, WristGestureRules.INHERIT);
        check(WristGestureRules.effectiveRule(WristGestureRules.APPS, "x.y", configured).equals(WristGestureRules.GLOBAL),
                "scene inheritance resumes use of the global target");
        check(WristGestureRules.backRoute("com.android.settings", false, false, false)
                == WristGestureRules.BackRoute.SIDE_EDGE, "system settings use the native edge");
        check(WristGestureRules.backRoute("com.heytap.wearable.launcher", true, false, true)
                == WristGestureRules.BackRoute.CLOSE_CONTROL, "close active controls before underlying launcher");
        check(WristGestureRules.backRoute("com.heytap.wearable.launcher", false, true, false)
                == WristGestureRules.BackRoute.CLOSE_NOTIFICATIONS, "close notifications with the native motion");
        check(WristGestureRules.backRoute("x.y", false, false, false)
                == WristGestureRules.BackRoute.KEY, "ordinary apps use Android back");
        check(WristGestureRules.gesture(".pinch") == Gesture.PINCH, "hardware pinch round-trips as its own gesture");
        check(WristGestureRules.notificationPinchDefault(true) == WristGestureRules.NEXT,
                "keeps the old notification page action on upgrade");
        check(WristGestureRules.notificationPinchDefault(false) == WristGestureRules.NEXT,
                "restores notification pinch upward paging after legacy disable state");
        check(WristGestureRules.configuredAction(WristGestureRules.GLOBAL,
                WristGestureRules.GESTURE_PINCH, key -> WristGestureRules.UNSET) == WristGestureRules.NEXT,
                "the displayed global default matches upward pinch paging");
        check(WristGestureRules.pinchActionOrDefault(WristGestureRules.NONE, false, false, false)
                == WristGestureRules.NEXT, "unbound non-face pages default to upward swipe");
        check(WristGestureRules.pinchActionOrDefault(WristGestureRules.NONE, false, false, true)
                == WristGestureRules.NONE, "explicit no-action binding remains respected");
        check(WristGestureRules.pinchActionOrDefault(WristGestureRules.NONE, true, false, false)
                == WristGestureRules.NONE, "focus confirmation is not replaced with page swipe");
        check(WristGestureRules.pinchActionOrDefault(WristGestureRules.NONE, false, true, false)
                == WristGestureRules.NONE, "watch-face smart routing is not replaced");
        check(WristGestureRules.resolvePinchAction(WristGestureRules.NEXT, true, true, false, false)
                == WristGestureRules.CONFIRM, "focused pinch confirms before hands-free paging");
        check(WristGestureRules.resolvePinchAction(WristGestureRules.NONE, true, false, false, false)
                == WristGestureRules.NEXT, "hands-free pinch pages upward without focus");
        check(WristGestureRules.resolvePinchAction(WristGestureRules.NONE, false, false, false, false)
                == WristGestureRules.NEXT, "unbound app pinch defaults to upward paging");
        check(WristGestureRules.resolvePinchAction(WristGestureRules.NONE, false, false, false, true)
                == WristGestureRules.NONE, "explicit none binding remains respected");
        check(WristGestureRules.focusedMusicPinchPriority(true, WristGestureRules.CONFIRM)
                && !WristGestureRules.focusedMusicPinchPriority(true, WristGestureRules.NEXT)
                && !WristGestureRules.focusedMusicPinchPriority(false, WristGestureRules.CONFIRM),
                "music native pinch is suppressed only for a focused local confirmation");
        saved.clear();
        saved.put(WristGestureRules.GLOBAL, WristGestureRules.CONFIRM);
        saved.put(WristGestureRules.NOTIFICATIONS, WristGestureRules.NEXT);
        java.util.function.ToIntFunction<String> pinch = rule -> WristGestureRules.configuredAction(
                rule, WristGestureRules.GESTURE_PINCH, key -> saved.getOrDefault(key, WristGestureRules.UNSET));
        check(WristGestureRules.effectiveRule(WristGestureRules.APPS, "x.y", pinch).equals(WristGestureRules.GLOBAL),
                "unconfigured app inherits global confirmation");
        check(WristGestureRules.effectiveRule(WristGestureRules.NOTIFICATIONS, "launcher", pinch)
                .equals(WristGestureRules.NOTIFICATIONS), "explicit notification paging overrides confirm");
        saved.put(WristGestureRules.NOTIFICATIONS, WristGestureRules.INHERIT);
        saved.put(WristGestureRules.SYSTEM_UI, WristGestureRules.PREV);
        check(WristGestureRules.effectiveRule(WristGestureRules.NOTIFICATIONS, "launcher", pinch)
                .equals(WristGestureRules.SYSTEM_UI), "notification scene can opt into system page binding");
        check(WristGestureRules.nativePinchOwns(true, true, true, false), "stock shortcut owns the actual watch face");
        check(!WristGestureRules.nativePinchOwns(true,
                WristGestureRules.realWatchFace(1, true, false, false), true, false),
                "notification panel overrides stale watch-face flag for routing");
        check(!WristGestureRules.nativePinchOwns(true, true, false, false), "unassigned face uses the custom binding");
        check(WristGestureRules.nativePinchOwns(true, false, false, true), "configured native app retains priority");
        check(!WristGestureRules.nativePinchOwns(false, true, true, true), "disabled native gestures do not reserve actions");
        check(WristGestureRules.Overlay.window("SysUI.NormalNotification") == WristGestureRules.Overlay.MESSAGE,
                "incoming full-window notification has its own route");
        check(WristGestureRules.Overlay.window("SysUI.EventNotification") == WristGestureRules.Overlay.MESSAGE,
                "event notification uses the same foreground card route");
        check(WristGestureRules.Overlay.window("NOTIFICATION_SUSPENSION_CARD_VIEW")
                == WristGestureRules.Overlay.MESSAGE_BANNER, "incoming banner has its own route");
        check(WristGestureRules.Overlay.wechatNotificationActivity("com.heytap.wearable.systemui",
                "com.heytap.wearable.systemui.notification.activity.WeChatDialogActivity"),
                "WeChat reminder activity is routed as a notification overlay");
        check(!WristGestureRules.Overlay.wechatNotificationActivity("com.tencent.mm",
                "com.heytap.wearable.systemui.notification.activity.WeChatDialogActivity")
                && !WristGestureRules.Overlay.wechatNotificationActivity("com.heytap.wearable.systemui",
                "com.heytap.wearable.systemui.notification.activity.OtherActivity"),
                "only the system WeChat reminder activity gets the special route");
        check(WristGestureRules.Overlay.window("SysUI.Charging") == WristGestureRules.Overlay.NONE,
                "charging and other system windows do not use notification actions");
        check(!WristGestureRules.preferLocalPinch(true, false, WristGestureRules.Overlay.NONE, true, false)
                && WristGestureRules.preferLocalPinch(true, false, WristGestureRules.Overlay.NONE, true, true),
                "music prioritizes custom pinch only while a selection has focus");
        check(!WristGestureRules.preferLocalPinch(false, false, WristGestureRules.Overlay.FLUID, false, false)
                && WristGestureRules.preferLocalPinch(true, false, WristGestureRules.Overlay.FLUID, false, false),
                "fluid overlay only reserves pinch while hands-free is active");
        testNavigationSequence();
        check(WristGestureRules.smartPinch(true, false, false, false, true, false)
                == WristGestureRules.SmartPinch.WAIT_FOR_NATIVE, "watch face tries the system priority first");
        check(WristGestureRules.smartPinch(false, true, false, false, true, true)
                == WristGestureRules.SmartPinch.OPEN_MUSIC, "subsequent pinch on Fluid Cloud selects music");
        check(WristGestureRules.smartPinch(false, false, true, false, false, true)
                == WristGestureRules.SmartPinch.OPEN_FLUID, "subsequent pinch on music returns to the active card");
        check(WristGestureRules.smartPinch(false, false, true, true, true, true)
                == WristGestureRules.SmartPinch.CONFIRM, "selected music button still receives pinch first");
        check(WristGestureRules.smartPinch(false, false, true, false, false, false)
                == WristGestureRules.SmartPinch.PAGE, "standalone music keeps its existing pinch behavior");
        check(WristGestureRules.downRoute(true, false, false) == WristGestureRules.DownRoute.OPEN_CONTROLS,
                "downward binding still opens controls from the watch face");
        check(WristGestureRules.downRoute(true, true, false) == WristGestureRules.DownRoute.SCROLL_NOTIFICATIONS,
                "downward binding stays inside the notification list");
        check(WristGestureRules.downRoute(false, false, true) == WristGestureRules.DownRoute.SCROLL_CONTROLS,
                "downward binding stays inside system controls");
        System.out.println("WristTurnDetector: " + checks + " checks passed");
    }

    private static void testNavigationSequence() {
        boolean horizontal = false;
        check(WristGestureRules.FaceNavigation.flip(horizontal, false)
                == WristGestureRules.FaceNavigation.OPEN_NOTIFICATIONS, "first upper flip opens notifications");
        check(WristGestureRules.FaceNavigation.flip(horizontal, true)
                == WristGestureRules.FaceNavigation.OPEN_CONTROLS, "first lower flip opens controls");
        horizontal = !horizontal;
        check(WristGestureRules.FaceNavigation.flip(horizontal, false)
                == WristGestureRules.FaceNavigation.PAGE_RIGHT, "after downward flick, upper flip pages right");
        check(WristGestureRules.FaceNavigation.flip(horizontal, true)
                == WristGestureRules.FaceNavigation.PAGE_LEFT, "after downward flick, lower flip pages left");
        horizontal &= !WristGestureRules.resetFacePaging(true, false, false, false, WristGestureRules.Overlay.NONE);
        check(horizontal, "paging persists between launcher cards");
        check(WristGestureRules.appListBack(true, WristGestureRules.Overlay.NONE), "one shake from app list returns");
        check(!WristGestureRules.appListBack(true, WristGestureRules.Overlay.MESSAGE),
                "incoming message is handled before the underlying app list");
        horizontal &= !WristGestureRules.resetFacePaging(true, false, false, true, WristGestureRules.Overlay.NONE);
        check(!horizontal && WristGestureRules.FaceNavigation.flip(horizontal, true)
                == WristGestureRules.FaceNavigation.OPEN_CONTROLS, "app list and return start a fresh watch-face session");
        check(WristGestureRules.resetFacePaging(true, false, false, false, WristGestureRules.Overlay.FLUID),
                "Fluid Cloud suspends the watch-face navigation session");
        check(WristGestureRules.canSwitchFaceAxis(true, false, false), "downward flick can enter face paging");
        check(WristGestureRules.canSwitchFaceAxis(false, true, true), "downward flick can exit paging from a side card");
        check(WristGestureRules.canSwitchFaceAxis(false, false, true), "a side card switches axes in place in either direction");
        check(!WristGestureRules.canSwitchFaceAxis(false, true, false), "an unrelated page cannot switch the face axis");
        check(WristGestureRules.mappedGesture(Gesture.FLIP, true) == Gesture.FLIP_DOWN
                && WristGestureRules.mappedGesture(Gesture.FLIP_DOWN, true) == Gesture.FLIP,
                "flip reversal swaps the two binding slots");
        check(WristGestureRules.mappedGesture(Gesture.FLICK_DOWN, true) == Gesture.FLICK_DOWN
                && WristGestureRules.mappedGesture(Gesture.FLIP, false) == Gesture.FLIP,
                "flip reversal leaves other gestures and the default unchanged");
        int next = WristGestureRules.NEXT;
        for (boolean reverse : new boolean[]{false, true}) {
            check(WristGestureRules.pinchPageAction(next, false, true, false, reverse, false)
                    == WristGestureRules.PAGE_UP_STROKE, "card always moves to later content");
            check(WristGestureRules.pinchPageAction(next, false, false, true, reverse, false)
                    == WristGestureRules.PAGE_UP_STROKE, "notifications page forward");
            check(WristGestureRules.pinchPageAction(WristGestureRules.CONFIRM, false, true, false, reverse, false)
                    == WristGestureRules.CONFIRM, "focus confirmation wins");
            check(WristGestureRules.pinchPageAction(next, true, false, false, reverse, false)
                    == next, "face shortcut priority");
        }
        check(WristGestureRules.pinchPageAction(next, false, false, false, false, false)
                == WristGestureRules.PAGE_UP_STROKE, "apps default to next page");
        check(WristGestureRules.pinchPageAction(next, false, false, false, true, false)
                == WristGestureRules.SCROLL_DOWN, "app opt-in to previous page");
        WristGestureRules.SwipeDirection stroke = WristGestureRules.SwipeDirection.page(false, true);
        check(!stroke.horizontal && stroke.start(46, 374) > 350 && stroke.end(46, 374) < 115,
                "466px round display: next page drags from lower half to upper half");
    }

    private static void check(boolean pass, String reason) {
        if (!pass) throw new AssertionError(reason);
        checks++;
    }
}
