package dev.ohealth.watchlocal;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.accessibility.AccessibilityEvent;

/** Performs only the action the wearer selected. No access to other apps' UI content. */
public final class WristGestureService extends AccessibilityService {
    static final String ENABLED = "enabled", SENSITIVITY = "sensitivity";
    private static WristGestureService connected;
    private static boolean practice;
    private WristMotion motion;
    private SharedPreferences prefs;
    private boolean running;
    private String foreground = "";
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceChanged = (p, key) -> {
        if (SENSITIVITY.equals(key) || key.startsWith("action.") || key.startsWith("target.")) {
            motion.stop();
            running = false;
        }
        refresh();
    };
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) foreground = "";
            refresh();
            schedulePanelCheck();
        }
    };

    static boolean ready() { return connected != null; }

    static boolean tryAction(int action, String target) {
        return connected != null && connected.interactive() && connected.applyAction(action, target);
    }

    static void setPractice(boolean active) {
        practice = active;
        if (connected != null) connected.refresh();
    }

    @Override protected void onServiceConnected() {
        if (prefs != null) return;
        prefs = getSharedPreferences(WristMotion.PREFS, MODE_PRIVATE);
        motion = new WristMotion(this, this::onGesture);
        IntentFilter states = new IntentFilter(Intent.ACTION_SCREEN_ON);
        states.addAction(Intent.ACTION_SCREEN_OFF);
        states.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screen, states);
        prefs.registerOnSharedPreferenceChangeListener(preferenceChanged);
        connected = this;
        refresh();
    }

    private boolean interactive() {
        PowerManager power = getSystemService(PowerManager.class);
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        return power.isInteractive() && !keyguard.isKeyguardLocked();
    }

    private void refresh() {
        boolean base = prefs.getBoolean(ENABLED, false) && !practice && interactive();
        boolean shouldRun = false;
        if (base) {
            String rule = currentRule();
            // Any gesture with a non-NONE action is enough reason to keep the sensor running.
            for (String suffix : new String[]{
                    WristGestureRules.GESTURE_SHAKE,
                    WristGestureRules.GESTURE_FLICK,
                    WristGestureRules.GESTURE_FLIP}) {
                int act = action(rule, suffix);
                if (act == WristGestureRules.INHERIT) act = action(WristGestureRules.location(foreground), suffix);
                if (act != WristGestureRules.NONE
                        && !(act == WristGestureRules.OPEN_APP && target(rule, suffix).isEmpty())) {
                    shouldRun = true;
                    break;
                }
            }
        }
        if (shouldRun == running) return;
        if (!shouldRun) {
            motion.stop();
            android.util.Log.i("WatchWristGesture", "listening stopped");
            running = false;
        } else {
            running = motion.start(prefs.getInt(SENSITIVITY, 1));
            if (running) android.util.Log.i("WatchWristGesture", "listening " + WristGestureRules.location(foreground));
        }
    }

    private String currentRule() {
        String location = WristGestureRules.location(foreground);
        if (WristGestureRules.APPS.equals(location)) {
            String override = WristGestureRules.APP_PREFIX + foreground;
            if (action(override) != WristGestureRules.INHERIT) return override;
        }
        return location;
    }

    private int action(String rule) {
        return action(rule, WristGestureRules.GESTURE_SHAKE);
    }

    private int action(String rule, String gestureSuffix) {
        if (rule.isEmpty()) return WristGestureRules.NONE;
        int stored = prefs.getInt(WristGestureRules.actionKey(rule, gestureSuffix),
                gestureSuffix.isEmpty() ? WristGestureRules.defaultAction(rule) : WristGestureRules.NONE);
        // INHERIT only makes sense for GESTURE_SHAKE per-app rules; for other gestures treat as NONE.
        if (stored == WristGestureRules.INHERIT && !gestureSuffix.isEmpty()) return WristGestureRules.NONE;
        return stored;
    }

    private String target(String rule) { return target(rule, WristGestureRules.GESTURE_SHAKE); }
    private String target(String rule, String suffix) {
        return prefs.getString(WristGestureRules.targetKey(rule, suffix), "");
    }

    private void onGesture(Gesture gesture) {
        if (!running || !interactive()) return;
        String rule = currentRule();
        String suffix = gestureSuffix(gesture);
        int act = action(rule, suffix);
        if (act == WristGestureRules.INHERIT) {
            act = action(WristGestureRules.location(foreground), suffix);
        }
        if (act == WristGestureRules.NONE) return;
        android.util.Log.i("WatchWristGesture", "gesture=" + gesture + " act=" + act);
        if (applyAction(act, target(rule, suffix))) vibrate(this);
    }

    private static String gestureSuffix(Gesture g) {
        switch (g) {
            case FLICK_DOWN: return WristGestureRules.GESTURE_FLICK;
            case FLIP:       return WristGestureRules.GESTURE_FLIP;
            default:         return WristGestureRules.GESTURE_SHAKE;
        }
    }

    static void vibrate(Context context) {
        Vibrator vibrator = context.getSystemService(Vibrator.class);
        if (vibrator != null && vibrator.hasVibrator())
            vibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private boolean applyAction(int action, String target) {
        switch (action) {
            case WristGestureRules.BACK:        return performGlobalAction(GLOBAL_ACTION_BACK);
            case WristGestureRules.HOME:        return performGlobalAction(GLOBAL_ACTION_HOME);
            case WristGestureRules.SCROLL_DOWN: return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
            case WristGestureRules.RECENT:      return performGlobalAction(GLOBAL_ACTION_RECENTS);
            case WristGestureRules.SCREENSHOT:  return performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
            case WristGestureRules.NEXT:        return scrollFocused(true);
            case WristGestureRules.PREV:        return scrollFocused(false);
            case WristGestureRules.CONFIRM:     return clickFocused();
            case WristGestureRules.OPEN_APP:
                Intent selected = target.isEmpty() ? null
                        : getPackageManager().getLaunchIntentForPackage(target);
                if (selected == null) return false;
                try {
                    startActivity(selected.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return true;
                } catch (ActivityNotFoundException e) { return false; }
            default: return false;
        }
    }

    /** Scroll the currently focused or first scrollable node forward/backward. */
    private boolean scrollFocused(boolean forward) {
        android.view.accessibility.AccessibilityNodeInfo root;
        try { root = getRootInActiveWindow(); } catch (RuntimeException e) { return false; }
        if (root == null) return false;
        int action = forward
                ? android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                : android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
        android.view.accessibility.AccessibilityNodeInfo focused = root.findFocus(
                android.view.accessibility.AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        if (focused != null && focused.isScrollable()) return focused.performAction(action);
        android.view.accessibility.AccessibilityNodeInfo scrollable = scrollable(root, 0);
        return scrollable != null && scrollable.performAction(action);
    }

    /** Click the currently accessibility-focused node, or the first clickable node. */
    private boolean clickFocused() {
        android.view.accessibility.AccessibilityNodeInfo root;
        try { root = getRootInActiveWindow(); } catch (RuntimeException e) { return false; }
        if (root == null) return false;
        android.view.accessibility.AccessibilityNodeInfo focused = root.findFocus(
                android.view.accessibility.AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        if (focused != null && focused.isClickable())
            return focused.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
        return false;
    }

    // ---- Two-finger pinch pages the notification panel ----
    static final String PINCH_PAGE = "pinch_page";
    private static final String LAUNCHER = "com.heytap.wearable.launcher";
    private static final String PANEL_ID = LAUNCHER + ":id/notification_panel_view";
    private static final java.util.Set<String> SYSTEM_PINCH_PAGES = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.heytap.wearable.dialer", "com.heytap.wearable.clock", "com.heytap.wearable.musiccontroller",
            "com.heytap.wearable.sports", "com.heytap.wearable.cameraassistant", "com.heytap.wearable.breeno",
            "com.oplus.fluidcloud", "cn.kuwo.wearplayer", "com.tencent.qqmusicwatch", "bubei.tingshu.wear",
            "com.ximalayaos.wear.common", "com.netease.cloudmusic.watch", "com.kugou.android.watch.lite",
            "com.renben.watch", "com.eusoft.ting.en.wear", "com.allsaints.wearmusic"));
    private final McuPinch pinch = new McuPinch();
    private boolean pinchReady, panelOpen, checkQueued;
    private long lastPanelCheck;
    private final Runnable panelCheck = this::checkPanel;
    private final Runnable panelRecheck = () -> { if (panelOpen && !checkQueued) checkPanel(); };
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());

    private void startPinch() {
        if (!pinchReady) pinchReady = pinch.start(this, this::onPinch);
    }

    private void schedulePanelCheck() {
        if (checkQueued) return;
        checkQueued = true;
        long since = android.os.SystemClock.uptimeMillis() - lastPanelCheck;
        ui.postDelayed(panelCheck, since > 300 ? 80 : 300);
    }

    private void checkPanel() {
        checkQueued = false;
        ui.removeCallbacks(panelRecheck);
        lastPanelCheck = android.os.SystemClock.uptimeMillis();
        boolean open = prefs.getBoolean(PINCH_PAGE, true) && LAUNCHER.equals(foreground)
                && interactive() && panelList() != null;
        if (open) ui.postDelayed(panelRecheck, 1000);
        if (open == panelOpen) return;
        panelOpen = open;
        if (open) {
            startPinch();
            boolean sent = pinch.scene(1);
            ui.postDelayed(() -> { if (panelOpen) pinch.scene(1); }, 700);
            android.util.Log.i("WatchPinchPager", "panel open, pinch scene=" + sent);
        } else if (pinchReady) {
            if (SYSTEM_PINCH_PAGES.contains(foreground)) return;
            boolean face = LAUNCHER.equals(foreground) && android.provider.Settings.System.getInt(
                    getContentResolver(), "watch_face_flag", 0) == 1;
            pinch.scene(face ? 1 : 0);
            android.util.Log.i("WatchPinchPager", "panel closed, restore scene=" + (face ? 1 : 0));
        }
    }

    private android.view.accessibility.AccessibilityNodeInfo panelList() {
        android.view.accessibility.AccessibilityNodeInfo root;
        try { root = getRootInActiveWindow(); } catch (RuntimeException e) { return null; }
        if (root == null || root.getPackageName() == null || !LAUNCHER.contentEquals(root.getPackageName())) return null;
        for (android.view.accessibility.AccessibilityNodeInfo panel : root.findAccessibilityNodeInfosByViewId(PANEL_ID)) {
            if (panel == null || !panel.isVisibleToUser()) continue;
            android.view.accessibility.AccessibilityNodeInfo list = scrollable(panel, 0);
            if (list != null) return list;
        }
        return null;
    }

    private static android.view.accessibility.AccessibilityNodeInfo scrollable(
            android.view.accessibility.AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 6) return null;
        if (node.isScrollable() && node.isVisibleToUser()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            android.view.accessibility.AccessibilityNodeInfo found = scrollable(node.getChild(i), depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private void onPinch(int result) {
        if (!panelOpen) return;
        android.view.accessibility.AccessibilityNodeInfo list = panelList();
        if (list == null) { checkPanel(); return; }
        android.graphics.Rect bounds = new android.graphics.Rect();
        list.getBoundsInScreen(bounds);
        if (bounds.isEmpty()) {
            list.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            android.util.Log.i("WatchPinchPager", "pinch result=" + result + " swipe=fallback");
            vibrate(this);
            return;
        }
        int cx = bounds.centerX();
        int top = bounds.top + bounds.height() / 5;
        int bottom = bounds.bottom - bounds.height() / 5;
        android.accessibilityservice.GestureDescription.Builder builder =
                new android.accessibilityservice.GestureDescription.Builder();
        android.graphics.Path path = new android.graphics.Path();
        path.moveTo(cx, bottom);
        path.lineTo(cx, top);
        builder.addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 280));
        boolean dispatched = dispatchGesture(builder.build(), new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(android.accessibilityservice.GestureDescription gestureDescription) {
                android.util.Log.i("WatchPinchPager", "pinch result=" + result + " swipe=ok");
                vibrate(WristGestureService.this);
            }
            @Override public void onCancelled(android.accessibilityservice.GestureDescription gestureDescription) {
                android.util.Log.i("WatchPinchPager", "pinch result=" + result + " swipe=cancelled");
            }
        }, ui);
        if (!dispatched) {
            list.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            android.util.Log.i("WatchPinchPager", "pinch result=" + result + " swipe=dispatch_failed_fallback");
            vibrate(this);
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (prefs == null || event.getPackageName() == null) return;
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (LAUNCHER.contentEquals(event.getPackageName()) || panelOpen) schedulePanelCheck();
            return;
        }
        if (event.getClassName() == null) return;
        schedulePanelCheck();
        String pkg = event.getPackageName().toString(), type = event.getClassName().toString();
        String location = WristGestureRules.location(pkg);
        if (type.equals("android.widget.Toast") || type.equals("android.app.Dialog")) return;
        if (WristGestureRules.APPS.equals(location) && !pkg.equals(getPackageName())) {
            if (type.startsWith(".")) type = pkg + type;
            try { getPackageManager().getActivityInfo(new ComponentName(pkg, type), 0); }
            catch (PackageManager.NameNotFoundException e) { return; }
        }
        if (!pkg.equals(foreground)) {
            foreground = pkg;
            refresh();
        }
    }

    @Override public void onInterrupt() {
        if (motion != null) motion.stop();
        running = false;
    }

    @Override public void onDestroy() {
        ui.removeCallbacks(panelCheck);
        ui.removeCallbacks(panelRecheck);
        if (panelOpen) { panelOpen = false; pinch.scene(0); }
        if (connected == this) connected = null;
        if (prefs != null) {
            prefs.unregisterOnSharedPreferenceChangeListener(preferenceChanged);
            unregisterReceiver(screen);
        }
        onInterrupt();
        super.onDestroy();
    }
}
