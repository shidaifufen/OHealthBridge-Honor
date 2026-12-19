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
import android.database.ContentObserver;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.EnumMap;
import java.util.EnumSet;

/** Routes wrist gestures to the selected action in the current accessible window. */
public final class WristGestureService extends AccessibilityService {
    static final String HANDS_FREE = "hands_free";
    static final String CALL_GESTURES = "wechat_call_shortcuts";
    static final String SHOW_INDICATOR = "show_gesture_indicator";
    static final String ENABLED = "enabled", SENSITIVITY = "sensitivity";
    static final String WORN_ONLY = "worn_only";
    static final String CYCLING = "cycling_motion";
    static final String AUTO_WORKOUT = "auto_workout_motion";
    // Earlier builds mapped NEXT to a pull-down globally. Start the corrected direction
    // with a fresh opt-in, keeping explicit per-app commands separate.
    static final String REVERSE_FLIPS = "reverse_flips", PINCH_SWIPE_DOWN = "pinch_previous_page";
    private static WristGestureService connected;
    // Registered only for the lifetime of a local incoming-call window.
    static Runnable onWeChatDialog;
    interface CallControls { boolean press(boolean answer); }
    private static CallControls callControls;

    static void setCallFocus(CallControls controls, boolean focused) {
        if (!focused && callControls != controls) return;
        callControls = focused ? controls : null;
        if (connected != null) {
            connected.cancelShake();
            connected.ui.removeCallbacks(connected.syncActiveWindow);
            connected.ui.post(connected.syncActiveWindow);
        }
    }
    private static boolean practice;
    private static Runnable pinchPractice;

    static boolean setPinchPractice(Runnable callback) {
        pinchPractice = callback;
        if (connected == null) {
            pinchPractice = null;
            return false;
        }
        connected.schedulePanelCheck();
        return true;
    }
    private WristMotion motion;
    private WristWorkoutMode workoutMode;
    private WristWorkoutProfile workout = WristWorkoutProfile.NORMAL;
    private SharedPreferences prefs;
    private boolean running;
    private boolean singleShake;
    private boolean facePaging;
    private boolean faceNodeVisible;
    private static final String HEALTH_CARDS = "com.heytap.wearable.healthcenter";
    private EnumSet<Gesture> activeGestures = EnumSet.noneOf(Gesture.class);
    private String foreground = "", foregroundActivity = "";
    private static final long SHAKE_PAIR_MS = 820;
    private long lastMotionActionAt;
    private boolean swipeInProgress;
    private int swipeGeneration;
    private String swipeFeedback;
    private final Runnable swipeTimeout = this::resetSwipe;
    private WristGestureIndicator indicator;
    private final WristWearMonitor wearMonitor = new WristWearMonitor();
    private long lastNativeWakeAt;
    private long ignoreWakePinchUntil;
    private long displayOnAt;
    private boolean wornConfirmed;
    private boolean raiseListening;
    private static final int WRIST_TILT_GESTURE = 26;
    static final String RAISE_WAKE = "raise_wake";
    private final SensorEventListener tiltListener = new SensorEventListener() {
        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
        @Override public void onSensorChanged(SensorEvent event) {
            onRaise("wrist_tilt", event.timestamp / 1_000_000L);
        }
    };
    static final String PINCH_WAKE = "pinch_wake";
    private boolean nativeDownFlipGuard;
    private java.lang.reflect.Method setNotHangWristToSleep;
    private Object wearManager;
    private String shakePackage = "";
    private long shakeAt;
    private boolean shakeOnFace;
    private int shakeSurface;
    private int shakeWindow;
    private final Runnable finishShake = this::finishSingleShake;
    private final Runnable openAppListAfterClosing = this::finishOpeningAppList;
    private AccessibilityNodeInfo focusTarget;
    private View focusOutline;
    private boolean focusMode, focusScrollForward;
    private final Runnable completeFocusScroll = () -> {
        if (!focusMode || focusTarget != null) return;
        java.util.List<AccessibilityNodeInfo> nodes = focusableControls(activeRoot());
        if (nodes.isEmpty()) clearFocus();
        else showFocus(nodes.get(focusScrollForward ? 0 : nodes.size() - 1));
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceChanged = (p, key) -> {
        if (key == null || AUTO_WORKOUT.equals(key) || ENABLED.equals(key)) updateWorkoutTracking();
        if (key == null || RAISE_WAKE.equals(key) || ENABLED.equals(key)) updateRaiseListener();
        if (key == null || SENSITIVITY.equals(key) || CYCLING.equals(key) || WORN_ONLY.equals(key)
                || key.startsWith(WristMotion.PROFILE_PREFIX)
                || key.startsWith("action.") || key.startsWith("target.")) {
            motion.stop();
            running = false;
        }
        if (key == null || HANDS_FREE.equals(key) || ENABLED.equals(key) || CALL_GESTURES.equals(key)) {
            cancelShake();
            clearFocus();
            facePaging = false;
            if (motion != null) motion.stop();
            running = false;
        }
        syncNativeMusicPinchPriority();
        refresh();
        schedulePanelCheck();
    };
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            ui.removeCallbacks(syncActiveWindow);
            ui.removeCallbacks(retryWake);
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                suspendForSleep();
            } else {
                recoverAfterWake();
            }
        }
    };
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int displayId) {}
        @Override public void onDisplayRemoved(int displayId) {}
        @Override public void onDisplayChanged(int displayId) {
            if (displayId != Display.DEFAULT_DISPLAY) return;
            Display display = getSystemService(DisplayManager.class).getDisplay(displayId);
            if (display == null) return;
            boolean on = display.getState() == Display.STATE_ON;
            if (displayWasOn != on) {
                displayWasOn = on;
                if (on) {
                    displayOnAt = android.os.SystemClock.elapsedRealtime();
                    recoverAfterWake();
                } else suspendForSleep();
            }
        }
    };

    private void suspendForSleep() {
        cancelWakeFlip();
        ignoreWakePinchUntil = 0;
        ui.removeCallbacks(stopUnfinishedWake);
        wakeStarted = lastMotionActionAt = lastPinchAt = 0;
        ui.removeCallbacks(retryWake);
        wakeDeadline = 0;
        resetSwipe();
        clearFocus();
        faceNodeVisible = false;
        foreground = foregroundActivity = "";
        panelVisible = controlsVisible = shortcutsVisible = appListVisible = false;
        overlay = WristGestureRules.Overlay.NONE;
        overlayRoot = null;
        overlayWindow = -1;
        facePaging = false;
        cancelSmartTransition();
        indicator.clear();
        ui.removeCallbacks(openAppListAfterClosing);
        cancelShake();
        ui.removeCallbacks(panelCheck);
        ui.removeCallbacks(panelRecheck);
        ui.removeCallbacks(reapplyPinch);
        checkQueued = false;
        customPinch = false;
        if (running) android.util.Log.i("WatchWristGesture", "motion suspended for sleep");
        motion.stop();
        running = false;
    }

    static boolean ready() { return connected != null; }

    static boolean tryAction(int action, String target) {
        return connected != null && connected.interactive() && connected.applyAction(action, target);
    }

    static void setPractice(boolean active) {
        practice = active;
        if (connected != null) {
            if (active) {
                connected.cancelShake();
                connected.clearFocus();
            }
            connected.refresh();
            connected.schedulePanelCheck();
        }
    }

    @Override protected void onServiceConnected() {
        if (prefs != null) {
            recoverAfterWake();
            return;
        }
        prefs = getSharedPreferences(WristMotion.PREFS, MODE_PRIVATE);
        motion = new WristMotion(this, this::onGesture, null, this::setDownFlipSleepGuard);
        indicator = new WristGestureIndicator(this, ui);
        IntentFilter states = new IntentFilter(Intent.ACTION_SCREEN_ON);
        states.addAction(Intent.ACTION_SCREEN_OFF);
        states.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screen, states);
        getSystemService(DisplayManager.class).registerDisplayListener(displayListener, ui);
        prefs.registerOnSharedPreferenceChangeListener(preferenceChanged);
        getContentResolver().registerContentObserver(Settings.System.getUriFor(FLUID_SHOW_SETTING),
                false, fluidObserver);
        getContentResolver().registerContentObserver(Settings.System.getUriFor("watch_face_flag"),
                false, faceObserver);
        workoutMode = new WristWorkoutMode(getContentResolver(), ui, profile -> {
            workout = profile;
            cancelShake();
            motion.stop();
            running = false;
            android.util.Log.i("WatchWristGesture", "workout motion profile=" + profile);
            if (connected == this) refresh();
        });
        updateWorkoutTracking();
        wearMonitor.start(this,worn->{
            if(motion!=null){
                wornConfirmed = worn;
                motion.authoritativeWearingChanged(worn);
                android.util.Log.i("WatchWristGesture","authoritative MCU worn="+worn
                        +" sensorArmed="+motion.armed());
            }
        });
        connected = this;
        updateRaiseListener();
        displayWasOn = isDisplayOn();
        if (displayWasOn) displayOnAt = android.os.SystemClock.elapsedRealtime();
        syncNativeMusicPinchPriority();
        // Register the MCU double-tap callback even if the accessibility service reconnects
        // while the display is asleep. Refresh keeps this listener independent of motion sensors.
        refresh();
        if (displayWasOn || getSystemService(PowerManager.class).isInteractive()) recoverAfterWake();
    }

    private boolean isDisplayOn() {
        Display display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        return display != null && display.getState() == Display.STATE_ON;
    }

    private boolean interactive() {
        return isDisplayOn() && getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private void updateWorkoutTracking() {
        if (workoutMode != null) workoutMode.track(prefs.getBoolean(ENABLED, false)
                && prefs.getBoolean(AUTO_WORKOUT, true));
    }

    private void refresh() {
        EnumSet<Gesture> next = EnumSet.noneOf(Gesture.class);
        boolean enabled = prefs.getBoolean(ENABLED, false);
        boolean awake = interactive();
        if (WristGestureRules.nativePinchListenerRequired(enabled,
                prefs.getBoolean(PINCH_WAKE, true) || WristWakeActivity.selected(this), handsFree(), awake)) startPinch();
        if (enabled && !practice && awake) {
            for (Gesture gesture : Gesture.values()) {
                if (gesture == Gesture.PINCH) continue;
                Gesture mapped = mappedGesture(gesture);
                String suffix = WristGestureRules.suffix(mapped);
                String rule = currentRule(mapped);
                int action = boundAction(mapped, rule, suffix);
                if (action != WristGestureRules.NONE
                        && (action != WristGestureRules.OPEN_APP || !target(rule, suffix).isEmpty())) {
                    next.add(gesture);
                }
            }
        }
        listenForMotion(next);
    }

    private void listenForMotion(EnumSet<Gesture> next) {
        boolean single = handsFree() || shortcut(Gesture.DOUBLE_SHAKE) == WristGestureRules.DECLINE_CALL
                || boundAction(Gesture.DOUBLE_SHAKE, currentRule(Gesture.DOUBLE_SHAKE),
                        WristGestureRules.GESTURE_SHAKE) == WristGestureRules.BACK_OR_HOME;
        if (running && next.equals(activeGestures) && singleShake == single) return;
        singleShake = single;
        activeGestures = next;
        if (next.isEmpty()) {
            if (running) motion.stop();
            running = false;
            return;
        }
        EnumMap<Gesture, WristGestureProfile> profiles = new EnumMap<>(Gesture.class);
        for (Gesture gesture : next) profiles.put(gesture, WristMotion.profile(prefs, gesture));
        motionStarted = android.os.SystemClock.uptimeMillis();
        running = motion.start(profiles, false, singleShake,
                WristWorkoutProfile.select(prefs.getBoolean(AUTO_WORKOUT, true), workout,
                        prefs.getBoolean(CYCLING, false)));
        android.util.Log.i("WatchWristGesture", "motion listening=" + running + " gestures=" + next);
    }

    private String currentRule(Gesture gesture) {
        String location = overlay != WristGestureRules.Overlay.NONE ? overlay.location()
                : panelVisible ? WristGestureRules.NOTIFICATIONS
                : controlsVisible ? WristGestureRules.SYSTEM_UI
                : WristGestureRules.location(foreground);
        return WristGestureRules.effectiveRule(location, foreground,
                rule -> action(rule, WristGestureRules.suffix(gesture)));
    }

    private boolean handsFree() { return prefs != null && prefs.getBoolean(HANDS_FREE, false); }

    private int shortcut(Gesture gesture) {
        if (callControls == null) return WristGestureRules.INHERIT;
        return WristGestureRules.incomingShortcut(gesture,
                prefs.getBoolean(CALL_GESTURES, true) && prefs.getBoolean(ENABLED, false), true);
    }

    private boolean routeCallGesture(Gesture gesture) {
        int action = shortcut(gesture);
        if (!WristGestureRules.callAction(action)) return false;
        cancelShake();
        cancelSmartTransition();
        boolean clicked = callControls.press(action == WristGestureRules.ANSWER_CALL);
        if (clicked) {
            clearFocus();
            vibrate(this);
            lastMotionActionAt = android.os.SystemClock.uptimeMillis();
        }
        android.util.Log.i("WatchWristGesture", "incoming gesture=" + gesture + " clicked=" + clicked);
        // The visible invitation owns this input even while waiting for the phone's acknowledgement.
        return true;
    }

    private int boundAction(Gesture gesture, String rule, String suffix) {
        int preset = shortcut(gesture);
        if (WristGestureRules.callAction(preset)) return preset;
        int callAction = action(WristGestureRules.WECHAT_CALL, suffix);
        if (WristGestureRules.callAction(callAction) && callButton(callAction) != null) return callAction;
        int action = handsFree() ? WristGestureRules.handsFreeAction(gesture, focusMode) : action(rule, suffix);
        if (gesture == Gesture.PINCH) {
            action = WristGestureRules.resolvePinchAction(action, handsFree(), focusMode,
                    WristGestureRules.WATCH_FACE.equals(rule),
                    prefs.contains(WristGestureRules.actionKey(rule, suffix)));
            boolean special = overlay == WristGestureRules.Overlay.FLUID
                    || overlay == WristGestureRules.Overlay.MESSAGE_BANNER
                    || MUSIC.equals(foreground) && overlay == WristGestureRules.Overlay.NONE;
            return WristGestureRules.pinchPageAction(action, onWatchFace(), isFaceCard(),
                    panelVisible || overlay == WristGestureRules.Overlay.MESSAGE,
                    prefs.getBoolean(PINCH_SWIPE_DOWN, false), special);
        }
        return action;
    }

    private Gesture mappedGesture(Gesture gesture) {
        return WristGestureRules.mappedGesture(gesture, prefs.getBoolean(REVERSE_FLIPS, false));
    }

    private int action(String rule, String suffix) {
        if (rule.isEmpty()) return WristGestureRules.INHERIT;
        return configuredAction(prefs, rule, suffix);
    }

    static int configuredAction(SharedPreferences prefs, String rule, String suffix) {
        return WristGestureRules.configuredAction(rule, suffix, key -> {
            int defaultValue = WristGestureRules.NOTIFICATIONS.equals(key) && WristGestureRules.GESTURE_PINCH.equals(suffix)
                    ? WristGestureRules.notificationPinchDefault(prefs.getBoolean(WristGestureRules.LEGACY_PINCH_PAGE, true))
                    : WristGestureRules.UNSET;
            return prefs.getInt(WristGestureRules.actionKey(key, suffix), defaultValue);
        });
    }

    private String target(String rule, String suffix) {
        return prefs.getString(WristGestureRules.targetKey(rule, suffix), "");
    }

    private void setDownFlipSleepGuard(boolean active) {
        if (nativeDownFlipGuard == active) return;
        try {
            if (wearManager == null || setNotHangWristToSleep == null) {
                Class<?> managerType = Class.forName("android.os.WearManager");
                wearManager = getSystemService("wear.manager");
                if (wearManager == null) throw new IllegalStateException("WearManager unavailable");
                setNotHangWristToSleep = managerType.getMethod("setNotHangWristToSleep", boolean.class);
            }
            setNotHangWristToSleep.invoke(wearManager, active);
            nativeDownFlipGuard = active;
            android.util.Log.i("WatchWristGesture", "native down-flip sleep guard=" + active);
        } catch (ReflectiveOperationException | RuntimeException error) {
            android.util.Log.w("WatchWristGesture", "native down-flip sleep guard unavailable", error);
        }
    }

    private void onGesture(Gesture gesture) {
        if (!running || practice || !interactive() || swipeInProgress) return;
        if (motion.permitsPinch() && routeCallGesture(gesture)) return;
        long now = android.os.SystemClock.uptimeMillis();
        boolean waitingForSecondShake = gesture == Gesture.DOUBLE_SHAKE && !shakePackage.isEmpty();
        if (!waitingForSecondShake && lastMotionActionAt != 0 && now - lastMotionActionAt < 350) {
            android.util.Log.d("WatchWristGesture", "overlapping motion ignored: " + gesture);
            return;
        }
        cancelWakeFlip();
        AccessibilityNodeInfo root = activeRoot();
        if (root == null || root.getPackageName() == null) {
            if (WristGestureRules.recoverableFlip(gesture, handsFree(), focusMode, onWatchFace(),
                    facePaging, now - wakeStarted)) {
                pendingWakeFlip = gesture;
                flipExpires = now + 200;
                ui.postDelayed(retryFlip, 40);
            }
            if (wakeDeadline != 0) recoverAfterWake();
            return;
        }
        if (chargingWindow(root)) return;
        updateGesturePage(root);
        handleMotion(gesture, now);
    }

    private void handleMotion(Gesture gesture, long now) {
        gesture = mappedGesture(gesture);
        int action = boundAction(gesture, currentRule(gesture), WristGestureRules.suffix(gesture));
        if (action != WristGestureRules.NONE
                && (smartStage == SmartStage.WAIT_NATIVE
                    || smartStage == SmartStage.OPEN_FLUID && onWatchFace())) cancelSmartTransition();
        if (smartStage != SmartStage.IDLE) return;
        ui.removeCallbacks(openAppListAfterClosing);
        boolean handled = dispatchBoundGesture(gesture);
        if (handled) lastMotionActionAt = now;
        android.util.Log.i("WatchWristGesture", "gesture=" + gesture + " action=" + action
                + " handled=" + handled + " surface=" + launcherSurface() + " overlay=" + overlay
                + " watchFace=" + onWatchFace() + " handsFree=" + handsFree());
        refresh();
    }

    private boolean dispatchBoundGesture(Gesture gesture) {
        String rule = currentRule(gesture);
        String suffix = WristGestureRules.suffix(gesture);
        int action = boundAction(gesture, rule, suffix);
        if (action == WristGestureRules.BACK_OR_HOME) {
            queueShake();
            return false;
        }
        // A recognized flip wins over a pending return from movements during the same motion.
        if (action != WristGestureRules.NONE && (gesture.isFlip()
                || (gesture == Gesture.FLICK_DOWN && android.os.SystemClock.uptimeMillis() - shakeAt < 180))) {
            cancelShake();
        }
        if (action == WristGestureRules.NONE) return false;
        boolean selectingFaceAxis = action == WristGestureRules.ENTER_FOCUS && canSwitchFaceAxis();
        String label = WristGestureRules.actionLabel(rule, action);
        if (WristGestureRules.callAction(action)) label = "已触发微信来电操作";
        if (action == WristGestureRules.ENTER_FOCUS && handsFree() && focusMode) label = "退出焦点";
        if (!WristGestureRules.callAction(action) && gesture.isFlip() && handsFree() && onWatchFace() && !facePaging)
            label = gesture == Gesture.FLIP ? "通知中心" : "控制中心";
        if (applyAction(action, target(rule, suffix))) {
            android.util.Log.i("WatchWristGesture", "gesture=" + gesture + " action=" + action);
            if (!confirmingNotificationBack()) {
                vibrate(this);
                if (!selectingFaceAxis) {
                    if (swipeInProgress) swipeFeedback = label;
                    else showFeedback(label, true);
                }
            }
            return true;
        }
        switch (action) {
            case WristGestureRules.PAGE_UP_STROKE:
            case WristGestureRules.NEXT:
            case WristGestureRules.PREV:
                showFeedback(focusMode ? "已到边界" : "当前方向无可翻页", false);
                break;
            case WristGestureRules.CONFIRM:
                showFeedback("当前选项不可确认", false);
                break;
            case WristGestureRules.ENTER_FOCUS:
                showFeedback("当前页面无可选项", false);
                break;
            default: break;
        }
        return false;
    }

    private void showFeedback(String text, boolean accepted) {
        if (interactive() && prefs.getBoolean(SHOW_INDICATOR, true)) indicator.show(text, accepted);
    }

    static void vibrate(Context context) {
        Vibrator vibrator = context.getSystemService(Vibrator.class);
        if (vibrator != null && vibrator.hasVibrator())
            vibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private boolean applyAction(int action, String target) {
        switch (action) {
            case WristGestureRules.BACK:
                clearFocus();
                return goBack();
            case WristGestureRules.ENTER_FOCUS:
                if (canSwitchFaceAxis()) return toggleFaceDirection();
                if (handsFree() && focusMode) {
                    clearFocus();
                    return true;
                }
                return enterFocus();
            case WristGestureRules.HOME:
                clearFocus();
                return performGlobalAction(GLOBAL_ACTION_HOME);
            case WristGestureRules.SCROLL_DOWN: return swipeDown();
            case WristGestureRules.PAGE_UP_STROKE: return nextContentPage();
            case WristGestureRules.SWIPE_UP_NOTIFICATIONS:
                return swipeWatchEdge(true);
            case WristGestureRules.RECENT:      return performGlobalAction(GLOBAL_ACTION_RECENTS);
            case WristGestureRules.SCREENSHOT:  return performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT);
            case WristGestureRules.NEXT:        return focusMode ? moveFocus(true) : scrollFocused(true);
            case WristGestureRules.PREV:        return focusMode ? moveFocus(false) : scrollFocused(false);
            case WristGestureRules.CONFIRM:     return clickFocused();
            case WristGestureRules.ANSWER_CALL:
            case WristGestureRules.DECLINE_CALL:
                AccessibilityNodeInfo button = callButton(action);
                return button != null && button.performAction(AccessibilityNodeInfo.ACTION_CLICK);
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

    private AccessibilityNodeInfo callButton(int action) {
        boolean localCard = getPackageName().equals(foreground);
        if (!localCard && !panelVisible && overlay != WristGestureRules.Overlay.MESSAGE) return null;
        AccessibilityNodeInfo root = overlayRoot != null ? overlayRoot : activeRoot();
        if (root == null || root.getPackageName() == null) return null;
        String owner = root.getPackageName().toString();
        if (!SYSTEM_UI.equals(owner) && !LAUNCHER.equals(owner) && !"com.android.systemui".equals(owner)
                && !(localCard && getPackageName().equals(owner))) return null;
        String label = WristGestureRules.actionLabel(WristGestureRules.WECHAT_CALL, action);
        String other = action == WristGestureRules.ANSWER_CALL ? WristGestureRules.DECLINE_CALL_LABEL : WristGestureRules.ANSWER_CALL_LABEL;
        AccessibilityNodeInfo found = null;
        for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(label)) {
            if (!node.isVisibleToUser() || !node.isEnabled() || !hasExactLabel(node, label)) continue;
            for (int depth = 0; node != null && depth < 3; depth++, node = node.getParent()) {
                if (!node.isVisibleToUser() || !node.isEnabled() || !node.isClickable()) continue;
                if (!isIncomingCallAction(node, other)) break;
                if (found != null && !found.equals(node)) return null;
                found = node;
                break;
            }
        }
        return found;
    }

    private static boolean isIncomingCallAction(AccessibilityNodeInfo button, String otherLabel) {
        if (containsExactLabel(button, otherLabel)) return false;
        AccessibilityNodeInfo frame = button.getParent();
        for (int depth = 0; frame != null && depth < 5; depth++, frame = frame.getParent()) {
            if (containsExactLabel(frame, otherLabel) && (containsExactLabel(frame, "微信语音来电")
                    || containsExactLabel(frame, "微信视频来电"))) return true;
        }
        return false;
    }

    private static boolean containsExactLabel(AccessibilityNodeInfo root, String label) {
        for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(label)) {
            if (hasExactLabel(node, label)) return true;
        }
        return false;
    }

    private static boolean hasExactLabel(AccessibilityNodeInfo node, String label) {
        return node.getText() != null && label.contentEquals(node.getText())
                || node.getContentDescription() != null && label.contentEquals(node.getContentDescription());
    }

    private boolean nextContentPage() {
        if (onWatchFace() || focusMode || swipeInProgress) return false;
        if (panelVisible) return pageNotifications(true);
        if (overlay != WristGestureRules.Overlay.NONE) return pageOverlay(true);
        AccessibilityNodeInfo root = activeRoot();
        if (root == null || chargingWindow(root)) return false;
        if (isFaceCard()) return scrollCard(true);
        if (controlsVisible) root = visibleNode(root, CONTROLS_ID);
        else if (appListVisible) root = visibleNode(root, APP_LIST_ID);
        if (root == null) return false;
        AccessibilityNodeInfo list = scrollable(root, 0);
        return swipePage(list == null ? root : list, false, true);
    }

    private boolean scrollCard(boolean up) {
        AccessibilityNodeInfo root = activeRoot();
        if (root == null || chargingWindow(root)) return false;
        AccessibilityNodeInfo list = shortcutsVisible ? visibleNode(root, SHORTCUTS_ID) : null;
        if (list == null) list = scrollable(root, 0);
        if (list == null && !up) return false;
        // The launcher may report success for a semantic scroll while pulling the
        // panel in the other direction. Send a single unambiguous finger stroke.
        return swipePage(list == null ? root : list, false, up);
    }

    private boolean swipeDown() {
        if (isFaceCard()) return scrollCard(false);
        if (overlay != WristGestureRules.Overlay.NONE) {
            AccessibilityNodeInfo list = scrollable(overlayRoot, 0);
            AccessibilityNodeInfo target = list != null ? list : overlayRoot;
            return target != null && swipePage(target, false, false);
        }
        switch (WristGestureRules.downRoute(onWatchFace(), panelVisible, controlsVisible)) {
            case OPEN_CONTROLS: return swipeWatchEdge(false);
            case SCROLL_NOTIFICATIONS: return pageNotifications(false);
            case SCROLL_CONTROLS:
                return scrollContent(visibleNode(activeRoot(), CONTROLS_ID), false, false);
            default:
                AccessibilityNodeInfo root = activeRoot();
                AccessibilityNodeInfo list = scrollable(root, 0);
                return root != null && swipePage(list != null ? list : root, false, false);
        }
    }

    private boolean onWatchFace() {
        if (!LAUNCHER.equals(foreground) || overlay != WristGestureRules.Overlay.NONE) return false;
        return WristGestureRules.realWatchFace(
                faceNodeVisible ? 1 : Settings.System.getInt(getContentResolver(), "watch_face_flag", 0),
                panelVisible, controlsVisible, shortcutsVisible || appListVisible);
    }

    private boolean goBack() {
        switch (overlay) {
            case FLUID:
                return closeFluid(false);
            case MESSAGE:
                return swipe(.17f, .50f, .84f, .50f, "close " + overlay);
            case MESSAGE_BANNER:
                return swipePage(overlayRoot, true, false);
            default: break;
        }
        if (shortcutsVisible && appListVisible) return openLauncherSurface(false);
        if (isFaceCard() && handsFree()) {
            facePaging = false;
            return openLauncherSurface(false);
        }
        if (onWatchFace() && handsFree()) {
            facePaging = false;
            return openLauncherSurface(false);
        }
        switch (WristGestureRules.backRoute(foreground, controlsVisible, panelVisible, shortcutsVisible)) {
            case CLOSE_CONTROL:
                return swipe(.50f, .97f, .50f, .30f, "close control center");
            case CLOSE_NOTIFICATIONS:
                return closeNotificationPanel();
            case CLOSE_SHORTCUTS:
                facePaging = false;
                return openLauncherSurface(false);
            case SIDE_EDGE:
                return swipe(.03f, .50f, .67f, .50f, "settings back")
                        || performGlobalAction(GLOBAL_ACTION_BACK);
            default:
                if (LAUNCHER.equals(foreground) && visibleNode(activeRoot(), APP_LIST_ID) != null
                        && openLauncherSurface(false)) return true;
                return performGlobalAction(GLOBAL_ACTION_BACK);
        }
    }

    private boolean swipeWatchEdge(boolean upward) {
        if (!onWatchFace()) return false;
        return swipe(.50f, upward ? .97f : .03f, .50f, upward ? .30f : .70f,
                upward ? "open notifications" : "open control center");
    }

    private boolean swipe(float x0, float y0, float x1, float y1, String action) {
        WindowManager windows = getSystemService(WindowManager.class);
        if (windows == null) return false;
        Point size = new Point();
        windows.getDefaultDisplay().getRealSize(size);
        if (size.x <= 0 || size.y <= 0) return false;
        return dispatchSwipe(size.x * x0, size.y * y0, size.x * x1, size.y * y1, action);
    }

    private boolean dispatchSwipe(float x0, float y0, float x1, float y1, String action) {
        Path path = new Path();
        path.moveTo(x0, y0);
        path.lineTo(x1, y1);
        return dispatchStroke(path, 280, action);
    }

    private void resetSwipe() {
        ui.removeCallbacks(swipeTimeout);
        swipeGeneration++;
        swipeInProgress = false;
        swipeFeedback = null;
    }

    private boolean dispatchStroke(Path path, long duration, String action) {
        if (swipeInProgress) return false;
        int generation = ++swipeGeneration;
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration)).build();
        swipeInProgress = dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription completed) {
                if (generation != swipeGeneration) return;
                ui.removeCallbacks(swipeTimeout);
                swipeInProgress = false;
                android.util.Log.i("WatchWristGesture", action + (duration == 280 ? " swipe sent" : " tap sent"));
                if (swipeFeedback != null) showFeedback(swipeFeedback, true);
                swipeFeedback = null;
                ui.removeCallbacks(panelCheck);
                checkPanel();
            }

            @Override public void onCancelled(GestureDescription cancelled) {
                if (generation != swipeGeneration) return;
                ui.removeCallbacks(swipeTimeout);
                swipeInProgress = false;
                android.util.Log.d("WatchWristGesture", action + " swipe cancelled");
                if (swipeFeedback != null) showFeedback("滑动已取消", false);
                swipeFeedback = null;
                schedulePanelCheck();
            }
        }, ui);
        if (swipeInProgress) ui.postDelayed(swipeTimeout, duration + 600);
        return swipeInProgress;
    }

    private boolean openLauncherSurface(boolean appList) {
        Intent intent = launcherIntent();
        if (appList) {
            intent.putExtra("extra_show_applist", true);
        } else {
            intent.putExtra("extra_show_watch", true);
        }
        try {
            startActivity(intent);
            android.util.Log.i("WatchWristGesture", appList ? "requested app list" : "requested watch face");
            return true;
        } catch (ActivityNotFoundException | SecurityException error) {
            android.util.Log.w("WatchWristGesture", "launcher entry unavailable", error);
            return false;
        }
    }

    private Intent launcherIntent() {
        return new Intent(Intent.ACTION_MAIN).setClassName(LAUNCHER, LAUNCHER + ".Launcher")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    }

    private boolean isFaceCard() {
        return overlay == WristGestureRules.Overlay.NONE
                && (shortcutsVisible || HEALTH_CARDS.equals(foreground)
                    || LAUNCHER.equals(foreground) && !onWatchFace()
                        && !controlsVisible && !panelVisible && !appListVisible);
    }

    private void queueShake() {
        if (foreground.isEmpty()) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (panelVisible && overlay == WristGestureRules.Overlay.NONE) {
            cancelShake();
            clearFocus();
            if (closeNotificationPanel()) lastMotionActionAt = now;
            return;
        }
        if (WristGestureRules.appListBack(appListVisible, overlay)) {
            cancelShake();
            clearFocus();
            if (openLauncherSurface(false)) {
                lastMotionActionAt = now;
                vibrate(this);
                showFeedback("表盘", true);
            }
            return;
        }
        boolean sameSurface = shakePackage.equals(foreground) && shakeSurface == launcherSurface()
                && shakeWindow == overlayWindow && shakeOnFace == onWatchFace();
        if (sameSurface && WristGestureRules.shakeRebound(now - shakeAt)) {
            android.util.Log.d("WatchWristGesture", "lateral rebound ignored");
            return;
        }
        if (sameSurface && WristGestureRules.continuesShake(shakePackage, foreground, now - shakeAt, SHAKE_PAIR_MS)) {
            cancelShake();
            clearFocus();
            boolean opened = openAppList();
            if (opened) {
                lastMotionActionAt = now;
                vibrate(this);
            }
            android.util.Log.i("WatchWristGesture", "double lateral shake appList=" + opened);
            return;
        }
        cancelShake();
        shakePackage = foreground;
        shakeSurface = launcherSurface();
        shakeWindow = overlayWindow;
        shakeOnFace = onWatchFace();
        shakeAt = now;
        ui.postDelayed(finishShake, SHAKE_PAIR_MS);
        android.util.Log.d("WatchWristGesture", "lateral shake queued on " + shakePackage
                + " surface=" + shakeSurface);
    }

    private void finishSingleShake() {
        if (!interactive() || practice || swipeInProgress || !motion.permitsPinch()) {
            cancelShake();
            return;
        }
        AccessibilityNodeInfo root = activeRoot();
        boolean samePage = root != null && root.getPackageName() != null
                && shakePackage.contentEquals(root.getPackageName())
                && shakePackage.equals(foreground);
        updateLauncherSurface();
        samePage &= shakeSurface == launcherSurface() && shakeWindow == overlayWindow && shakeOnFace == onWatchFace();
        if (samePage && motion.flipInProgress()
                && android.os.SystemClock.uptimeMillis() - shakeAt < SHAKE_PAIR_MS + 500) {
            ui.postDelayed(finishShake, 100);
            return;
        }
        cancelShake();
        if (!samePage) {
            android.util.Log.d("WatchWristGesture", "lateral shake dropped after page change");
            return;
        }
        clearFocus();
        boolean back = goBack();
        if (back && smartStage != SmartStage.CLOSE_FLUID && !confirmingNotificationBack()) {
            vibrate(this);
            String label = isFaceCard() ? "表盘" : "返回";
            if (swipeInProgress) swipeFeedback = label;
            else showFeedback(label, true);
        }
        android.util.Log.i("WatchWristGesture", "single lateral shake back=" + back);
    }

    private boolean openAppList() {
        if (appListVisible && !shortcutsVisible && overlay == WristGestureRules.Overlay.NONE) return false;
        if (handsFree() && isFaceCard()) return goBack();
        if (overlay == WristGestureRules.Overlay.NONE && !shortcutsVisible) return requestAppList();
        if (overlay == WristGestureRules.Overlay.FLUID) return closeFluid(false);
        if (!goBack()) return false;
        ui.removeCallbacks(openAppListAfterClosing);
        ui.postDelayed(openAppListAfterClosing, 560);
        return true;
    }

    private void finishOpeningAppList() {
        if (!interactive() || practice || !prefs.getBoolean(ENABLED, false) || !motion.permitsPinch()) return;
        updateLauncherSurface();
        if (!(onWatchFace() && !appListVisible && requestAppList())) {
            android.util.Log.w("WatchWristGesture", "app list skipped: previous page still open");
        }
    }

    private boolean requestAppList() {
        if (!openLauncherSurface(true)) return false;
        startSmartTransition(SmartStage.OPEN_APPS, 950, 120);
        return true;
    }

    private void cancelShake() {
        ui.removeCallbacks(finishShake);
        shakePackage = "";
    }

    private boolean enterFocus() {
        java.util.List<AccessibilityNodeInfo> nodes = focusableControls(activeRoot());
        if (nodes.isEmpty()) return false;
        if (focusMode && focusTarget != null && nodes.contains(focusTarget)) return true;
        return showFocus(nodes.get(0));
    }

    private boolean moveFocus(boolean forward) {
        java.util.List<AccessibilityNodeInfo> nodes = focusableControls(activeRoot());
        if (focusTarget == null) return false;
        if (nodes.isEmpty()) {
            clearFocus();
            return false;
        }
        int index = nodes.indexOf(focusTarget);
        int next = index < 0 ? (forward ? 0 : nodes.size() - 1) : index + (forward ? 1 : -1);
        if (next >= 0 && next < nodes.size()) return showFocus(nodes.get(next));
        if (!scrollFocused(forward)) return false;
        removeFocusOutline();
        focusTarget = null;
        focusScrollForward = forward;
        ui.removeCallbacks(completeFocusScroll);
        ui.postDelayed(completeFocusScroll, 450);
        return true;
    }

    private boolean showFocus(AccessibilityNodeInfo node) {
        Rect bounds = bounds(node);
        if (bounds.width() < 2 || bounds.height() < 2) return false;
        WindowManager windows = getSystemService(WindowManager.class);
        if (windows == null) return false;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(bounds.width(), bounds.height(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = bounds.left;
        params.y = bounds.top;
        try {
            if (focusOutline == null) {
                View outline = new View(this);
                outline.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                GradientDrawable border = new GradientDrawable();
                border.setColor(0x1538D6FF);
                border.setCornerRadius(9 * getResources().getDisplayMetrics().density);
                border.setStroke(Math.max(2, (int)(3 * getResources().getDisplayMetrics().density)), 0xFF4FE0FF);
                outline.setBackground(border);
                windows.addView(outline, params);
                focusOutline = outline;
            } else {
                windows.updateViewLayout(focusOutline, params);
            }
        } catch (RuntimeException error) {
            android.util.Log.w("WatchWristGesture", "focus outline unavailable", error);
            clearFocus();
            return false;
        }
        boolean entering = !focusMode || focusTarget == null;
        focusTarget = node;
        focusMode = true;
        if (entering && MUSIC.equals(foreground)) {
            syncNativeMusicPinchPriority();
            updatePinchScene();
        }
        return true;
    }

    private void clearFocus() {
        boolean wasFocused = focusMode;
        focusMode = false;
        focusTarget = null;
        ui.removeCallbacks(completeFocusScroll);
        removeFocusOutline();
        if (wasFocused && MUSIC.equals(foreground)) {
            syncNativeMusicPinchPriority();
            schedulePanelCheck();
        }
    }

    private void removeFocusOutline() {
        if (focusOutline == null) return;
        WindowManager windows = getSystemService(WindowManager.class);
        if (windows != null && focusOutline.isAttachedToWindow()) windows.removeView(focusOutline);
        focusOutline = null;
    }

    private java.util.List<AccessibilityNodeInfo> focusableControls(AccessibilityNodeInfo root) {
        java.util.List<AccessibilityNodeInfo> nodes = new java.util.ArrayList<>();
        if (overlay != WristGestureRules.Overlay.NONE) root = overlayRoot;
        else if (panelVisible) root = visibleNode(root, PANEL_ID);
        else if (controlsVisible) root = visibleNode(root, CONTROLS_ID);
        addFocusable(root, nodes, 0);
        nodes.sort(java.util.Comparator.comparingInt((AccessibilityNodeInfo node) -> bounds(node).centerY())
                .thenComparingInt(node -> bounds(node).centerX()));
        return nodes;
    }

    private static void addFocusable(AccessibilityNodeInfo node, java.util.List<AccessibilityNodeInfo> nodes, int depth) {
        if (node == null || depth > 15 || nodes.size() >= 80 || !node.isVisibleToUser()) return;
        int before = nodes.size();
        for (int i = 0; i < node.getChildCount() && nodes.size() < 80; i++) addFocusable(node.getChild(i), nodes, depth + 1);
        if (before == nodes.size() && node.isEnabled() && node.isClickable() && !bounds(node).isEmpty()) nodes.add(node);
    }

    private static Rect bounds(AccessibilityNodeInfo node) {
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        return bounds;
    }

    private boolean toggleFaceDirection() {
        facePaging = !facePaging;
        String label = facePaging ? "左右翻页" : "上下滑";
        if (prefs.getBoolean(SHOW_INDICATOR, true)) showFeedback(label, true);
        else android.widget.Toast.makeText(this, label, android.widget.Toast.LENGTH_SHORT).show();
        return true;
    }

    private boolean canSwitchFaceAxis() {
        return handsFree() && WristGestureRules.canSwitchFaceAxis(onWatchFace(), facePaging, isFaceCard());
    }

    private boolean stepPage(boolean forward) {
        float start = forward ? .75f : .25f, end = forward ? .25f : .75f;
        return swipe(start, .50f, end, .50f, "page " + (forward ? "next" : "previous"));
    }

    /** Scroll the currently focused or first scrollable node forward/backward. */
    private boolean scrollFocused(boolean forward) {
        if (overlay != WristGestureRules.Overlay.NONE) return pageOverlay(forward);
        if (panelVisible) return pageNotifications(forward);
        AccessibilityNodeInfo root = activeRoot();
        if (root == null) return false;
        if (controlsVisible) {
            root = visibleNode(root, CONTROLS_ID);
            if (root == null) return false;
        }
        if (handsFree() && onWatchFace()) {
            switch (WristGestureRules.FaceNavigation.flip(facePaging, forward)) {
                case OPEN_NOTIFICATIONS: return swipeWatchEdge(true);
                case OPEN_CONTROLS: return swipeWatchEdge(false);
                case PAGE_LEFT: return stepPage(true);
                case PAGE_RIGHT: return stepPage(false);
            }
        }
        if (handsFree() && facePaging && (LAUNCHER.equals(foreground) || HEALTH_CARDS.equals(foreground))
                && !controlsVisible && (!appListVisible || shortcutsVisible))
            return shortcutsVisible ? forward && stepPage(true) : stepPage(forward);
        if (handsFree() && "com.heytap.wearable.musiccontroller.activity.MainActivity".equals(foregroundActivity))
            return stepPage(forward);
        return scrollContent(root, forward, !controlsVisible && handsFree());
    }

    private boolean pageOverlay(boolean forward) {
        if (overlay == WristGestureRules.Overlay.MESSAGE_BANNER) return forward && enterFocus();
        if (overlay == WristGestureRules.Overlay.FLUID) {
            int direction = (forward ? AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT
                    : AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT).getId();
            AccessibilityNodeInfo pager = scrollTarget(overlayRoot, direction, 0);
            if (pager != null) return swipePage(pager, true, forward) || pager.performAction(direction);
            // A blind horizontal swipe on the firmware's FluidDetailsView reveals its delete control.
            AccessibilityNodeInfo list = scrollable(overlayRoot, 0);
            return list == null ? forward && enterFocus() : scrollContent(list, forward, false);
        }
        AccessibilityNodeInfo list = scrollable(overlayRoot, 0);
        if (list != null) return scrollContent(list, forward, false);
        return swipePage(overlayRoot, false, forward);
    }

    private boolean scrollContent(AccessibilityNodeInfo root, boolean forward, boolean allowHorizontal) {
        if (root == null) return false;
        if (allowHorizontal) {
            AccessibilityNodeInfo horizontal = scrollTarget(root, forward
                    ? AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.getId()
                    : AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.getId(), 0);
            if (horizontal != null) return swipePage(horizontal, true, forward);
        }
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        AccessibilityNodeInfo target = focused != null && focused.isScrollable() && focused.isVisibleToUser()
                ? focused : scrollable(root, 0);
        if (target != null) {
            int fallback = forward ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
            return swipePage(target, false, forward) || target.performAction(fallback);
        }
        if (!allowHorizontal) return false;
        if (appListVisible) {
            AccessibilityNodeInfo appList = visibleNode(root, APP_LIST_ID);
            return appList != null && swipePage(appList, false, forward);
        }
        // Custom surfaces may not expose a scrolling node.
        return !LAUNCHER.contentEquals(root.getPackageName()) && swipePage(root, false, forward);
    }

    private boolean swipePage(AccessibilityNodeInfo target, boolean horizontal, boolean forward) {
        Rect area = bounds(target);
        WindowManager manager = getSystemService(WindowManager.class);
        if (manager == null) return false;
        Point size = new Point();
        manager.getDefaultDisplay().getRealSize(size);
        // Keep the stroke near the central axis on a round panel, away from system edge gestures.
        int xInset = size.x / (horizontal ? 10 : 5);
        int yInset = size.y / (horizontal ? 5 : 10);
        if (!area.intersect(xInset, yInset, size.x - xInset, size.y - yInset)) return false;
        WristGestureRules.SwipeDirection direction = WristGestureRules.SwipeDirection.page(horizontal, forward);
        float axisStart = direction.horizontal ? area.left : area.top;
        float length = direction.horizontal ? area.width() : area.height();
        if (length < (horizontal ? size.x : size.y) / 8f) return false;
        float start = direction.start(axisStart, length);
        float end = direction.end(axisStart, length);
        float cx = area.exactCenterX(), cy = area.exactCenterY();
        String label = "page swipe " + direction + " from=" + Math.round(start) + " to=" + Math.round(end);
        return direction.horizontal ? dispatchSwipe(start, cy, end, cy, label)
                : dispatchSwipe(cx, start, cx, end, label);
    }

    private static AccessibilityNodeInfo scrollTarget(AccessibilityNodeInfo node, int action, int depth) {
        if (node == null || depth > 10 || !node.isVisibleToUser()) return null;
        for (AccessibilityNodeInfo.AccessibilityAction candidate : node.getActionList()) {
            if (candidate.getId() == action) return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo target = scrollTarget(node.getChild(i), action, depth + 1);
            if (target != null) return target;
        }
        return null;
    }

    /** Confirm the focused control, or the single visible selection on rotary-driven pages. */
    private boolean clickFocused() {
        AccessibilityNodeInfo root = overlayRoot != null ? overlayRoot : activeRoot();
        if (focusMode) {
            if (focusTarget == null) return false;
            java.util.List<AccessibilityNodeInfo> nodes = focusableControls(root);
            int index = nodes.indexOf(focusTarget);
            if (index < 0 || !nodes.get(index).performAction(AccessibilityNodeInfo.ACTION_CLICK)) return false;
            if (!MUSIC.equals(foreground)) clearFocus();
            return true;
        }
        if (root == null) return false;
        if (handsFree()) return false;
        for (int focus : new int[]{AccessibilityNodeInfo.FOCUS_ACCESSIBILITY, AccessibilityNodeInfo.FOCUS_INPUT}) {
            if (clickAncestor(root.findFocus(focus))) return true;
        }
        java.util.List<AccessibilityNodeInfo> selected = new java.util.ArrayList<>(2);
        findSelected(root, selected, 0);
        return selected.size() == 1 && clickAncestor(selected.get(0));
    }

    private static boolean clickAncestor(AccessibilityNodeInfo node) {
        for (int depth = 0; node != null && depth < 5; depth++, node = node.getParent()) {
            if (node.isVisibleToUser() && node.isEnabled() && node.isClickable())
                return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        return false;
    }

    private static void findSelected(AccessibilityNodeInfo node, java.util.List<AccessibilityNodeInfo> selected, int depth) {
        if (node == null || depth > 8 || selected.size() > 1 || !node.isVisibleToUser()) return;
        if (node.isSelected() && node.isEnabled() && node.isClickable()) selected.add(node);
        for (int i = 0; i < node.getChildCount() && selected.size() < 2; i++) {
            findSelected(node.getChild(i), selected, depth + 1);
        }
    }

    private static final String LAUNCHER = "com.heytap.wearable.launcher";
    private static final String SYSTEM_UI = "com.heytap.wearable.systemui";
    private static final String MUSIC = "com.heytap.wearable.musiccontroller";
    private static final String MUSIC_PINCH_SETTING = "heytap_music_gesture_enable";
    private static final String SAVED_MUSIC_PINCH_SETTING = "saved_native_music_pinch";
    private static final String FLUID_DETAILS = LAUNCHER + ".hintstatus.fluid.FluidDetailsView";
    private static final String FLUID_PANEL_ID = LAUNCHER + ":id/main_panel";
    private static final String FLUID_PROGRESS_ID = LAUNCHER + ":id/node_progress";
    private static final String FACE_ID = LAUNCHER + ":id/watch_face_layout";
    private static final String FLUID_SHOW_SETTING = "cloud_card_show";
    private static final String FLUID_SHORTCUT = WristGestureRules.FLUID_SHORTCUT;
    private static final String MESSAGE_LIST_ID = SYSTEM_UI + ":id/rv";
    private static final String MESSAGE_CONTENT_ID = SYSTEM_UI + ":id/layout_card";
    private static final String MESSAGE_CARD_LIST_ID = SYSTEM_UI + ":id/recycler_view";
    private static final String PANEL_ID = LAUNCHER + ":id/notification_panel_view";
    private static final String CONTROLS_ID = LAUNCHER + ":id/status_panel_view";
    private static final String SHORTCUTS_ID = LAUNCHER + ":id/quick_list";
    private static final String APP_LIST_ID = LAUNCHER + ":id/id_app_list_view_3d";
    private static final java.util.Set<String> SYSTEM_PINCH_PAGES = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.heytap.wearable.dialer", "com.heytap.wearable.clock", "com.heytap.wearable.musiccontroller",
            "com.heytap.wearable.sports", "com.heytap.wearable.cameraassistant", "com.heytap.wearable.breeno",
            "com.oplus.fluidcloud", "cn.kuwo.wearplayer", "com.tencent.qqmusicwatch", "bubei.tingshu.wear",
            "com.ximalayaos.wear.common", "com.netease.cloudmusic.watch", "com.kugou.android.watch.lite",
            "com.renben.watch", "com.eusoft.ting.en.wear", "com.allsaints.wearmusic"));
    private final McuPinch pinch = new McuPinch();
    private boolean pinchReady, customPinch, panelVisible, controlsVisible, shortcutsVisible, appListVisible, checkQueued;
    private WristGestureRules.Overlay overlay = WristGestureRules.Overlay.NONE;
    private AccessibilityNodeInfo overlayRoot;
    private int overlayWindow = -1;
    private boolean fluidVisited;
    private enum SmartStage {
        IDLE, WAIT_NATIVE, OPEN_FLUID, OPEN_MUSIC, CLOSE_FLUID, RETURN_TO_FLUID, OPEN_APPS,
        CLOSE_NOTIFICATION_PANEL, CLOSE_NOTIFICATION_SWIPE
    }
    private SmartStage smartStage = SmartStage.IDLE;
    private long smartDeadline;
    private boolean triedFluidHome;
    private boolean triedFluidTap;
    private long lastPinchAt;
    private final Runnable advanceSmart = this::checkSmartTransition;
    private String pinchPage = "";
    private long lastPanelCheck;
    private final Runnable panelCheck = this::checkPanel;
    private final Runnable panelRecheck = () -> { if (!checkQueued) checkPanel(); };
    private final Runnable reapplyPinch = () -> {
        if (customPinch && wantsCustomPinch()) pinch.scene(1);
    };
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final ContentObserver fluidObserver = new ContentObserver(ui) {
        @Override public void onChange(boolean selfChange) { schedulePanelCheck(); }
    };
    private final ContentObserver faceObserver = new ContentObserver(ui) {
        @Override public void onChange(boolean selfChange) {
            ui.removeCallbacks(syncActiveWindow);
            ui.post(syncActiveWindow);
        }
    };

    private final Runnable syncActiveWindow = () -> {
        if (!interactive()) return;
        updateGesturePage();
        refresh();
        updatePinchScene();
    };
    private long wakeDeadline, wakeStarted, motionStarted;
    private boolean restartedSensors;
    private Gesture pendingWakeFlip;
    private long flipExpires;
    private final Runnable retryFlip = this::retryFaceFlip;

    private void cancelWakeFlip() {
        ui.removeCallbacks(retryFlip);
        pendingWakeFlip = null;
    }

    private void retryFaceFlip() {
        Gesture gesture = pendingWakeFlip;
        long now = android.os.SystemClock.uptimeMillis();
        if (gesture == null || now > flipExpires || !interactive() || !running || practice
                || !motion.permitsPinch() || !motion.armed() || !handsFree() || focusMode || facePaging
                || !prefs.getBoolean(ENABLED, false) || smartStage != SmartStage.IDLE) {
            cancelWakeFlip();
            return;
        }
        AccessibilityNodeInfo root = activeRoot();
        if (root == null || root.getPackageName() == null) {
            ui.postDelayed(retryFlip, 40);
            return;
        }
        cancelWakeFlip();
        if (chargingWindow(root) || !LAUNCHER.contentEquals(root.getPackageName())) return;
        updateGesturePage(root);
        if (onWatchFace()) handleMotion(gesture, now);
    }
    private boolean displayWasOn;
    private final Runnable retryWake = this::recoverWakeWindow;
    private final Runnable stopUnfinishedWake = () -> {
        if (connected == this && !interactive()) suspendForSleep();
    };

    private void prepareHandsFreeMotion() {
        if (running || practice || !handsFree() || !prefs.getBoolean(ENABLED, false)) return;
        // Fixed hands-free bindings are independent of the accessibility tree.
        // Start settling while the low-power display is handing off to Android.
        EnumSet<Gesture> gestures = EnumSet.allOf(Gesture.class);
        gestures.remove(Gesture.PINCH);
        listenForMotion(gestures);
        ui.removeCallbacks(stopUnfinishedWake);
        ui.postDelayed(stopUnfinishedWake, 900);
    }

    private void recoverAfterWake() {
        ui.removeCallbacks(retryWake);
        long now = android.os.SystemClock.uptimeMillis();
        if (wakeDeadline == 0) {
            wakeStarted = now;
            restartedSensors = false;
            wakeDeadline = now + 4000;
            wearMonitor.refresh();
        }
        ui.post(retryWake);
    }

    private void recoverWakeWindow() {
        if (!prefs.getBoolean(ENABLED, false) || practice) {
            wakeDeadline = 0;
            return;
        }
        if (interactive()) {
            prepareHandsFreeMotion();
            AccessibilityNodeInfo root = activeRoot();
            updateGesturePage(root);
            refresh();
            updatePinchScene();
            long now = android.os.SystemClock.uptimeMillis();
            // A successful registerListener does not guarantee that the HAL delivers samples.
            if (running && WristGestureRules.retrySensors(now - motionStarted, motion.hasFreshSample(), restartedSensors)) {
                restartedSensors = true;
                motion.stop();
                running = false;
                refresh();
                android.util.Log.i("WatchWristGesture", "wake retry missing motion samples");
            }
            if (root != null && readyGesturePage() && (activeGestures.isEmpty()
                    || running && motion.hasFreshSample() && motion.armed())
                    && (!handsFree() || pinchReady) && (!wantsCustomPinch() || customPinch)) {
                android.util.Log.d("WatchWristGesture", "wake ready face=" + onWatchFace()
                        + " motion=" + running + " armed=" + motion.armed() + " pinch=" + pinchReady
                        + " latencyMs=" + (now - wakeStarted));
                wakeDeadline = 0;
                return;
            }
        }
        if (android.os.SystemClock.uptimeMillis() < wakeDeadline) ui.postDelayed(retryWake, 180);
        else {
            wakeDeadline = 0;
            android.util.Log.d("WatchWristGesture", "wake recovery waiting for system event: display="
                    + isDisplayOn() + " unlocked=" + interactive() + " page=" + !foreground.isEmpty()
                    + " fresh=" + motion.hasFreshSample() + " armed=" + motion.armed()
                    + " wearAllowed=" + motion.permitsPinch());
        }
    }

    private void setForeground(String pkg) {
        if (!pkg.equals(foreground)) {
            cancelWakeFlip();
            cancelShake();
            clearFocus();
            foregroundActivity = "";
        }
        foreground = pkg;
    }

    private boolean readyGesturePage() {
        return !foreground.isEmpty() && (overlay != WristGestureRules.Overlay.NONE
                || !WristGestureRules.SYSTEM_UI.equals(WristGestureRules.location(foreground)));
    }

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
        if (!interactive()) {
            ui.removeCallbacks(reapplyPinch);
            customPinch = false;
            return;
        }
        boolean pageChanged = updateGesturePage();
        if (!running || pageChanged) refresh();
        if (panelVisible || controlsVisible || overlay != WristGestureRules.Overlay.NONE)
            ui.postDelayed(panelRecheck, 1000);
        updatePinchScene();
    }

    private boolean nativePinchOwnsPage() {
        if (shortcut(Gesture.PINCH) == WristGestureRules.ANSWER_CALL) return false;
        int callAction = action(WristGestureRules.WECHAT_CALL, WristGestureRules.GESTURE_PINCH);
        if (WristGestureRules.callAction(callAction) && callButton(callAction) != null) return false;
        android.content.ContentResolver resolver = getContentResolver();
        boolean enabled = Settings.System.getInt(resolver, "heytap_gesture_enable", 0) == 1;
        int localPinch = boundAction(Gesture.PINCH, currentRule(Gesture.PINCH),
                WristGestureRules.GESTURE_PINCH);
        if (WristGestureRules.focusedMusicPinchPriority(focusMode && MUSIC.equals(foreground), localPinch))
            return false;
        if(handsFree()&&isFaceCard())return false;
        if (WristGestureRules.preferLocalPinch(handsFree(),
                panelVisible || "com.oplus.fluidcloud".equals(foreground), overlay,
                MUSIC.equals(foreground), focusMode)
                || handsFree() && MUSIC.equals(foreground) && fluidVisited) {
            return false;
        }
        boolean face = onWatchFace();
        String faceTarget = Settings.System.getString(resolver, "heytap_gesture_quick_launch_component");
        String apps = Settings.System.getString(resolver, "heytap_gesture_enable_app_list");
        boolean appConfigured = !LAUNCHER.equals(foreground) && (apps == null ? SYSTEM_PINCH_PAGES.contains(foreground)
                : java.util.Arrays.asList(apps.split(";")).contains(foreground)
                && Settings.System.getInt(resolver, "heytap_app_gesture_enable", 1) == 1);
        if ("com.heytap.wearable.dialer".equals(foreground))
            appConfigured = Settings.System.getInt(resolver, "heytap_call_gesture_enable", 0) == 1;
        if ("com.heytap.wearable.clock".equals(foreground))
            appConfigured = Settings.System.getInt(resolver, "heytap_alarm_gesture_enable", 0) == 1;
        if (MUSIC.equals(foreground))
            appConfigured = Settings.System.getInt(resolver, "heytap_music_gesture_enable", 0) == 1;
        if ("com.heytap.wearable.breeno".equals(foreground))
            appConfigured = Settings.System.getInt(resolver, "oplus_breeno_gesture_enable", 0) == 1;
        if ("com.oplus.fluidcloud".equals(foreground))
            appConfigured = Settings.System.getInt(resolver, "oplus_fluid_cloud_gesture_enable", 0) == 1;
        return WristGestureRules.nativePinchOwns(enabled, face, faceTarget != null && !faceTarget.isEmpty(), appConfigured);
    }

    private boolean wantsCustomPinch() {
        if (pinchPracticeActive()) return true;
        if (practice || !interactive() || foreground.isEmpty() || nativePinchOwnsPage()) return false;
        String rule = currentRule(Gesture.PINCH);
        String suffix = WristGestureRules.GESTURE_PINCH;
        int action = boundAction(Gesture.PINCH, rule, suffix);
        // Preserve the standalone notification switch's behavior across the upgrade.
        boolean legacyNotification = !handsFree() && panelVisible && WristGestureRules.NOTIFICATIONS.equals(rule)
                && !prefs.contains(WristGestureRules.actionKey(rule, suffix));
        return (prefs.getBoolean(ENABLED, false) || legacyNotification) && action != WristGestureRules.NONE
                && (action != WristGestureRules.OPEN_APP || !target(rule, suffix).isEmpty());
    }

    /** Temporarily suppress the stock music next-track pinch while the focused control owns confirmation. */
    private void syncNativeMusicPinchPriority() {
        if (prefs == null) return;
        int localPinch = boundAction(Gesture.PINCH, currentRule(Gesture.PINCH),
                WristGestureRules.GESTURE_PINCH);
        boolean localPriority = prefs.getBoolean(ENABLED, false)
                && WristGestureRules.focusedMusicPinchPriority(focusMode && MUSIC.equals(foreground), localPinch);
        android.content.ContentResolver resolver = getContentResolver();
        try {
            if (localPriority) {
                if (prefs.contains(SAVED_MUSIC_PINCH_SETTING)) {
                    if (Settings.System.getInt(resolver, MUSIC_PINCH_SETTING, 0) != 0)
                        Settings.System.putInt(resolver, MUSIC_PINCH_SETTING, 0);
                    return;
                }
                int original = Settings.System.getInt(resolver, MUSIC_PINCH_SETTING, 0);
                if (original == 0) return;
                prefs.edit().putInt(SAVED_MUSIC_PINCH_SETTING, original).apply();
                if (!Settings.System.putInt(resolver, MUSIC_PINCH_SETTING, 0))
                    android.util.Log.w("WatchPinchPager", "could not suppress stock music pinch");
                else android.util.Log.i("WatchPinchPager", "stock music pinch temporarily suppressed for focus");
            } else if (prefs.contains(SAVED_MUSIC_PINCH_SETTING)) {
                int original = prefs.getInt(SAVED_MUSIC_PINCH_SETTING, 0);
                if (Settings.System.putInt(resolver, MUSIC_PINCH_SETTING, original)) {
                    prefs.edit().remove(SAVED_MUSIC_PINCH_SETTING).apply();
                    android.util.Log.i("WatchPinchPager", "stock music pinch restored=" + original);
                } else android.util.Log.w("WatchPinchPager", "could not restore stock music pinch");
            }
        } catch (RuntimeException failure) {
            android.util.Log.w("WatchPinchPager", "stock music pinch priority unavailable "
                    + failure.getClass().getSimpleName());
        }
    }

    private boolean pinchPracticeActive() {
        return pinchPractice != null && interactive() && getPackageName().equals(foreground);
    }

    private boolean phoneMusicPlaying() {
        try {
            Class<?> properties = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method getBoolean = properties.getDeclaredMethod(
                    "getBoolean", String.class, boolean.class);
            getBoolean.setAccessible(true);
            return (Boolean)getBoolean.invoke(null, "sys.oplus.musiccontroller_playing", false);
        } catch (ReflectiveOperationException | RuntimeException error) {
            android.util.Log.w("WatchPinchPager", "phone music state unavailable", error);
            return false;
        }
    }

    private boolean requestPhoneMusic() {
        Intent music = new Intent("heytap.wearable.intent.action.music.BLUETOOTH_MUSIC")
                .setPackage(MUSIC)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(music);
            startSmartTransition(SmartStage.OPEN_MUSIC, 1000, 100);
            return true;
        } catch (ActivityNotFoundException | SecurityException error) {
            android.util.Log.e("WatchPinchPager", "phone music page unavailable", error);
            return false;
        }
    }

    private boolean requestFluid() {
        triedFluidTap = false;
        try {
            if (Settings.System.getInt(getContentResolver(), "heytap_gesture_enable", 0) == 1
                    && FLUID_SHORTCUT.equals(Settings.System.getString(getContentResolver(),
                            "heytap_gesture_quick_launch_component"))) {
                startActivity(launcherIntent().putExtra("singleClick", true).putExtra("requestId", 204));
            } else {
                AccessibilityNodeInfo indicatorNode = visibleNode(activeRoot(), LAUNCHER + ":id/indicator_view");
                if (indicatorNode == null || !indicatorNode.isClickable()
                        || !indicatorNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return false;
            }
            startSmartTransition(SmartStage.OPEN_FLUID, 720, 120);
            return true;
        } catch (ActivityNotFoundException | SecurityException error) {
            android.util.Log.w("WatchPinchPager", "native priority card unavailable", error);
            return false;
        }
    }

    private boolean tapFluidIndicator() {
        boolean fluidShortcut = FLUID_SHORTCUT.equals(Settings.System.getString(getContentResolver(),
                "heytap_gesture_quick_launch_component"));
        if ((!fluidVisited && !fluidShortcut) || !onWatchFace() || !"OWW261".equals(android.os.Build.DEVICE)) return false;
        AccessibilityNodeInfo indicatorNode = visibleNode(activeRoot(), LAUNCHER + ":id/indicator_view");
        if (indicatorNode == null || !indicatorNode.isClickable()) return false;
        Rect bounds = bounds(indicatorNode);
        if (bounds.isEmpty()) return false;
        // On Watch X3 the indicator owns the full face, with the current card pill at the top.
        Path path = new Path();
        path.moveTo(bounds.exactCenterX(), bounds.top + bounds.height() * .123f);
        if (!dispatchStroke(path, 65, "native fluid indicator")) return false;
        triedFluidTap = true;
        startSmartTransition(SmartStage.OPEN_FLUID, 720, 120);
        return true;
    }

    private boolean closeFluid(boolean switchToMusic) {
        cancelShake();
        triedFluidHome = false;
        // FluidDetailsView closes when its content is pushed past the top.
        if (!swipe(.50f, .86f, .50f, .16f, "close fluid card")) {
            if (!openLauncherSurface(false)) return false;
            triedFluidHome = true;
        }
        startSmartTransition(SmartStage.CLOSE_FLUID, 1350, 500);
        closingFluidForMusic = switchToMusic;
        return true;
    }

    private boolean closingFluidForMusic;

    private boolean closeNotificationPanel() {
        if (openLauncherSurface(false)) {
            startSmartTransition(SmartStage.CLOSE_NOTIFICATION_PANEL, 480, 115);
            return true;
        }
        return swipeNotificationPanelClosed();
    }

    private boolean swipeNotificationPanelClosed() {
        if (!swipe(.50f, .25f, .50f, .92f, "close notifications")) return false;
        startSmartTransition(SmartStage.CLOSE_NOTIFICATION_SWIPE, 950, 385);
        return true;
    }

    private boolean confirmingNotificationBack() {
        return smartStage == SmartStage.CLOSE_NOTIFICATION_PANEL || smartStage == SmartStage.CLOSE_NOTIFICATION_SWIPE;
    }

    private void startSmartTransition(SmartStage stage, long timeoutMs, long nextCheckMs) {
        ui.removeCallbacks(advanceSmart);
        smartStage = stage;
        smartDeadline = android.os.SystemClock.uptimeMillis() + timeoutMs;
        ui.postDelayed(advanceSmart, nextCheckMs);
    }

    private void cancelSmartTransition() {
        smartStage = SmartStage.IDLE;
        closingFluidForMusic = false;
        ui.removeCallbacks(advanceSmart);
    }

    private void checkSmartTransition() {
        if (!interactive() || practice || !prefs.getBoolean(ENABLED, false)) {
            cancelSmartTransition();
            return;
        }
        updateGesturePage();
        boolean expired = android.os.SystemClock.uptimeMillis() >= smartDeadline;
        switch (smartStage) {
            case WAIT_NATIVE:
                if (overlay == WristGestureRules.Overlay.FLUID) {
                    finishSmart("流体云");
                    return;
                }
                cancelSmartTransition();
                if (!onWatchFace()) return;
                if ((FLUID_SHORTCUT.equals(Settings.System.getString(getContentResolver(),
                        "heytap_gesture_quick_launch_component")) || WristWakeActivity.selected(this))
                        && requestFluid()) return;
                if (phoneMusicPlaying() && requestPhoneMusic()) return;
                if (facePaging) stepPage(true);
                return;
            case RETURN_TO_FLUID:
                if (onWatchFace()) {
                    if (!requestFluid()) cancelSmartTransition();
                    return;
                }
                break;
            case OPEN_FLUID:
                if (overlay == WristGestureRules.Overlay.FLUID) {
                    finishSmart("流体云");
                    return;
                }
                if (expired) {
                    if (!triedFluidTap && tapFluidIndicator()) return;
                    fluidVisited = false;
                    cancelSmartTransition();
                    if (onWatchFace() && phoneMusicPlaying()) requestPhoneMusic();
                    return;
                }
                break;
            case CLOSE_FLUID:
                if (overlay != WristGestureRules.Overlay.FLUID) {
                    if (closingFluidForMusic) {
                        if (overlay != WristGestureRules.Overlay.NONE && !expired) break;
                        cancelSmartTransition();
                        if (overlay == WristGestureRules.Overlay.NONE && phoneMusicPlaying()) requestPhoneMusic();
                    } else {
                        finishSmart("返回");
                    }
                    return;
                }
                if (!triedFluidHome && !swipeInProgress) {
                    triedFluidHome = true;
                    openLauncherSurface(false);
                }
                break;
            case OPEN_MUSIC:
                if (MUSIC.equals(foreground) && overlay == WristGestureRules.Overlay.NONE) {
                    finishSmart("手机音乐");
                    return;
                }
                break;
            case OPEN_APPS:
                if (appListVisible && !shortcutsVisible && overlay == WristGestureRules.Overlay.NONE) {
                    finishSmart("应用列表");
                    return;
                }
                break;
            case CLOSE_NOTIFICATION_PANEL:
            case CLOSE_NOTIFICATION_SWIPE:
                if (onWatchFace()) {
                    finishSmart("表盘");
                    return;
                }
                if (expired && smartStage == SmartStage.CLOSE_NOTIFICATION_PANEL
                        && panelVisible && overlay == WristGestureRules.Overlay.NONE
                        && swipeNotificationPanelClosed()) return;
                break;
            default: return;
        }
        if (expired) {
            android.util.Log.i("WatchPinchPager", "transition unconfirmed stage=" + smartStage + " overlay=" + overlay);
            cancelSmartTransition();
        } else {
            ui.postDelayed(advanceSmart, 100);
        }
    }

    private void finishSmart(String action) {
        android.util.Log.i("WatchPinchPager", "transition confirmed stage=" + smartStage + " target=" + action);
        cancelSmartTransition();
        updatePinchScene();
        vibrate(this);
        showFeedback(action, true);
    }

    private void updatePinchScene() {
        boolean desired = wantsCustomPinch();
        String page = foreground + "|" + launcherSurface();
        if (desired == customPinch && (!desired || page.equals(pinchPage))) return;
        pinchPage = page;
        ui.removeCallbacks(reapplyPinch);
        if (desired) {
            startPinch();
            customPinch = pinchReady && pinch.scene(1);
            if (customPinch) ui.postDelayed(reapplyPinch, 650);
        } else {
            if (customPinch && interactive() && !nativePinchOwnsPage()) pinch.scene(0);
            customPinch = false;
        }
        android.util.Log.i("WatchPinchPager", "custom pinch scene=" + customPinch
                + " notifications=" + panelVisible);
    }

    private AccessibilityNodeInfo activeRoot() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            AccessibilityWindowInfo rootWindow = root == null ? null : root.getWindow();
            if (rootWindow != null && rootWindow.isFocused() && root.getPackageName() != null
                    && rootWindow.getType() != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return root;
            AccessibilityNodeInfo active = null;
            AccessibilityNodeInfo focused = null;
            for (AccessibilityWindowInfo window : getWindows()) {
                if (window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                        || (!window.isFocused() && !window.isActive())) continue;
                AccessibilityNodeInfo candidate = window.getRoot();
                if (candidate == null || candidate.getPackageName() == null) continue;
                // Some full-screen system windows take accessibility focus before input focus changes.
                if (window.isActive() && window.getType() == AccessibilityWindowInfo.TYPE_SYSTEM) return candidate;
                if (focused == null && window.isFocused()) focused = candidate;
                if (active == null) active = candidate;
            }
            if (focused != null) return focused;
            if (active != null) return active;
            if (root != null && root.getPackageName() != null && (rootWindow == null
                    || rootWindow.getType() != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY)) return root;
            return null;
        } catch (RuntimeException error) { return null; }
    }

    private static boolean chargingWindow(AccessibilityNodeInfo root) {
        AccessibilityWindowInfo window = root.getWindow();
        return window != null && "SysUI.Charging".contentEquals(
                window.getTitle() == null ? "" : window.getTitle());
    }

    private boolean updateGesturePage() {
        return updateGesturePage(activeRoot());
    }

    private boolean updateGesturePage(AccessibilityNodeInfo active) {
        if (workoutMode != null) workoutMode.inspect(active);
        if (active == null || active.getPackageName() == null) return false;
        String previous = foreground;
        setForeground(active.getPackageName().toString());
        return updateLauncherSurface(active) || !previous.equals(foreground);
    }

    private boolean updateLauncherSurface() {
        return updateLauncherSurface(interactive() ? activeRoot() : null);
    }

    private boolean updateLauncherSurface(AccessibilityNodeInfo root) {
        int before = launcherSurface();
        WristGestureRules.Overlay previousOverlay = overlay;
        int previousOverlayWindow = overlayWindow;
        updateOverlay(root);
        if (previousOverlay != overlay && overlay == WristGestureRules.Overlay.NONE
                && root != null && root.getPackageName() != null) setForeground(root.getPackageName().toString());
        if (root != null && LAUNCHER.contentEquals(root.getPackageName())) {
            faceNodeVisible = visibleNode(root, FACE_ID) != null;
            panelVisible = visibleNode(root, PANEL_ID) != null;
            controlsVisible = visibleNode(root, CONTROLS_ID) != null;
            shortcutsVisible = visibleNode(root, SHORTCUTS_ID) != null;
            appListVisible = visibleNode(root, APP_LIST_ID) != null;
        } else {
            faceNodeVisible = false;
            panelVisible = controlsVisible = shortcutsVisible = appListVisible = false;
        }
        if (WristGestureRules.resetFacePaging(LAUNCHER.equals(foreground) || HEALTH_CARDS.equals(foreground),
                panelVisible, controlsVisible, appListVisible && !shortcutsVisible, overlay)) facePaging = false;
        boolean changed = before != launcherSurface() || previousOverlayWindow != overlayWindow;
        if (changed) {
            cancelShake();
            clearFocus();
            android.util.Log.i("WatchWristGesture", "surface=" + launcherSurface() + " overlay=" + overlay
                    + " window=" + overlayWindow);
        }
        return changed;
    }

    private void updateOverlay(AccessibilityNodeInfo active) {
        overlay = WristGestureRules.Overlay.NONE;
        overlayRoot = null;
        overlayWindow = -1;
        if (!interactive()) return;
        for (AccessibilityWindowInfo window : getWindows()) {
            if (window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
            boolean activeWindow = window.isActive() || window.isFocused()
                    || active != null && window.getId() == active.getWindowId();
            if (setOverlay(window.getRoot(), window.getTitle(), activeWindow)) return;
            if (activeWindow) break;
        }
        AccessibilityWindowInfo activeWindow = active == null ? null : active.getWindow();
        if (setOverlay(active, activeWindow == null ? null : activeWindow.getTitle(), true)) return;
        if (active != null && LAUNCHER.contentEquals(active.getPackageName()) && expandedFluid()) {
            overlay = WristGestureRules.Overlay.FLUID;
            overlayWindow = active.getWindowId();
            fluidVisited = true;
        }
    }

    private boolean expandedFluid() {
        return Settings.System.getInt(getContentResolver(), FLUID_SHOW_SETTING, 0) == 1;
    }

    private boolean setOverlay(AccessibilityNodeInfo root, CharSequence title, boolean active) {
        if (root == null || root.getPackageName() == null) return false;
        WristGestureRules.Overlay found = WristGestureRules.Overlay.NONE;
        AccessibilityNodeInfo content = root;
        if (SYSTEM_UI.contentEquals(root.getPackageName()) || "com.android.systemui".contentEquals(root.getPackageName())) {
            found = WristGestureRules.Overlay.wechatNotificationActivity(
                    root.getPackageName().toString(), foregroundActivity)
                    ? WristGestureRules.Overlay.MESSAGE
                    : WristGestureRules.Overlay.window(title == null ? "" : title.toString());
            if (found == WristGestureRules.Overlay.NONE
                    && (visibleNode(root, MESSAGE_LIST_ID) != null
                        || visibleNode(root, MESSAGE_CONTENT_ID) != null
                            && visibleNode(root, MESSAGE_CARD_LIST_ID) != null)) {
                found = WristGestureRules.Overlay.MESSAGE;
            }
        } else if (LAUNCHER.contentEquals(root.getPackageName())) {
            AccessibilityNodeInfo panel = visibleNode(root, FLUID_PANEL_ID);
            AccessibilityNodeInfo parent = panel == null ? null : panel.getParent();
            if (FLUID_DETAILS.contentEquals(root.getClassName())
                    || parent != null && FLUID_DETAILS.contentEquals(parent.getClassName())
                    || panel != null && visibleNode(root, FLUID_PROGRESS_ID) != null) {
                content = parent != null ? parent : root;
                found = WristGestureRules.Overlay.FLUID;
            }
        }
        if (found == WristGestureRules.Overlay.NONE || (!active && !content.isVisibleToUser())) return false;
        overlay = found;
        overlayRoot = content;
        overlayWindow = root.getWindowId();
        if (found == WristGestureRules.Overlay.FLUID) fluidVisited = true;
        return true;
    }

    private int launcherSurface() {
        if (overlay != WristGestureRules.Overlay.NONE) return 4 + overlay.ordinal();
        return panelVisible ? 1 : controlsVisible ? 2 : shortcutsVisible ? 3 : appListVisible ? 4 : 0;
    }

    private AccessibilityNodeInfo panelNode() { return visibleNode(activeRoot(), PANEL_ID); }

    private static AccessibilityNodeInfo visibleNode(AccessibilityNodeInfo root, String id) {
        if (root == null) return null;
        for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByViewId(id)) {
            if (node != null && node.isVisibleToUser()) return node;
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

    private void updateRaiseListener() {
        boolean enabled = prefs.getBoolean(ENABLED, false) && prefs.getBoolean(RAISE_WAKE, true);
        if (enabled == raiseListening) return;
        raiseListening = enabled;
        wearMonitor.listenForRaise(enabled, this::onRaise);
        SensorManager sensors = getSystemService(SensorManager.class);
        if (sensors == null) return;
        if (!enabled) {
            sensors.unregisterListener(tiltListener);
            return;
        }
        Sensor tilt = sensors.getDefaultSensor(WRIST_TILT_GESTURE, true);
        boolean listening = tilt != null && sensors.registerListener(tiltListener, tilt,
                SensorManager.SENSOR_DELAY_NORMAL, ui);
        android.util.Log.i("WatchWristGesture", "wake-up wrist tilt listener=" + listening);
    }

    private boolean quietMode() {
        android.content.ContentResolver resolver = getContentResolver();
        return Settings.System.getInt(resolver, "sleep_mode", 0) != 0
                || Settings.Global.getInt(resolver, "sleep_mode_start_now", 0) != 0
                || Settings.Global.getInt(resolver, "health_sleep_state", 0) != 0
                || Settings.Global.getInt(resolver, "theater_mode_on", 0) != 0
                || Settings.Global.getInt(resolver, "zen_mode", 0) != 0;
    }

    private void onRaise(String source, long eventTime) {
        if (!raiseListening || connected != this || practice || interactive()) return;
        long now = android.os.SystemClock.elapsedRealtime();
        android.util.Log.d("WatchWristGesture", "raise event=" + source + " ageMs=" + (now - eventTime));
        boolean systemLift = Settings.System.getInt(getContentResolver(), "lift_wrist_switch", 0) == 1
                && Settings.System.getInt(getContentResolver(), "tilt_to_wake_switch", 1) == 1;
        if (!WristGestureRules.raiseMayWake(wornConfirmed && motion.permitsPinch(), systemLift, quietMode(),
                getSystemService(KeyguardManager.class).isKeyguardLocked(), now - eventTime,
                now - lastNativeWakeAt)) return;
        wakeForGesture(source, now);
    }

    private boolean pinchOnlyWakes() {
        long now = android.os.SystemClock.elapsedRealtime();
        return WristGestureRules.pinchOnlyWakes(interactive(), now - displayOnAt, now - lastNativeWakeAt);
    }

    static void onWakeShortcut() {
        WristGestureService service = connected;
        if (service == null || !service.prefs.getBoolean(ENABLED, false)) return;
        if (service.pinchOnlyWakes()) {
            service.ignoreWakePinchUntil = android.os.SystemClock.elapsedRealtime() + 550;
            service.cancelSmartTransition();
            if (!service.interactive()) service.wakeByNativePinch();
            else service.recoverAfterWake();
        }
    }

    private void wakeByNativePinch() {
        long now = android.os.SystemClock.elapsedRealtime();
        boolean worn = motion != null && motion.permitsPinch();
        boolean fullyInteractive = interactive();
        boolean cooldownElapsed = now - lastNativeWakeAt >= 1_500;
        if (prefs == null || !WristGestureRules.nativePinchMayWake(
                prefs.getBoolean(ENABLED, false), prefs.getBoolean(PINCH_WAKE, true) || WristWakeActivity.selected(this),
                worn, fullyInteractive, cooldownElapsed)) return;
        if (!quietMode() && !getSystemService(KeyguardManager.class).isKeyguardLocked())
            wakeForGesture("pinch", now);
    }

    private void wakeForGesture(String source, long now) {
        lastNativeWakeAt = now;
        PowerManager power = getSystemService(PowerManager.class);
        if (power != null && !power.isInteractive() && !isDisplayOn()) {
            try {
                PowerManager.WakeLock wakeLock = power.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "dev.ohealth.watchlocal:WristGestureWake");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire(1200);
            } catch (RuntimeException failure) {
                android.util.Log.w("WatchWristGesture", "gesture wake lock unavailable "
                        + failure.getClass().getSimpleName());
            }
        }
        android.util.Log.i("WatchWristGesture", "gesture wake requested via " + source);
        prepareHandsFreeMotion();
        recoverAfterWake();
    }

    private void onPinch(int result) {
        if (result != McuPinch.PINCH) return;
        if (android.os.SystemClock.elapsedRealtime() < ignoreWakePinchUntil) return;
        if (!interactive()) {
            wakeByNativePinch();
            return;
        }
        cancelWakeFlip();
        if (swipeInProgress || (practice && pinchPractice == null)) return;
        AccessibilityNodeInfo root = activeRoot();
        if (root == null || root.getPackageName() == null) {
            if (wakeDeadline != 0) recoverAfterWake();
            android.util.Log.d("WatchPinchPager", "pinch ignored: active window unavailable");
            return;
        }
        boolean wasFace = onWatchFace();
        if (updateGesturePage(root)) refresh();
        if (onWatchFace() && WristWakeActivity.selected(this) && pinchOnlyWakes()) {
            android.util.Log.i("WatchPinchPager", "consumed wake pinch on face");
            return;
        }
        if (pinchPracticeActive()) {
            pinchPractice.run();
            android.util.Log.d("WatchPinchPager", "practice pinch received");
            return;
        }
        if (chargingWindow(root)) return;
        if (!motion.permitsPinch()) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (lastPinchAt != 0 && now - lastPinchAt < 330) return;
        lastPinchAt = now;
        cancelShake();
        if (!practice && routeCallGesture(Gesture.PINCH)) return;
        if (!practice && prefs.getBoolean(ENABLED, false)
                && WristGestureRules.callAction(boundAction(Gesture.PINCH, currentRule(Gesture.PINCH),
                        WristGestureRules.GESTURE_PINCH))) {
            cancelSmartTransition();
            dispatchBoundGesture(Gesture.PINCH);
            return;
        }
        if (!practice && prefs.getBoolean(ENABLED, false) && handsFree()) {
            if (focusMode && focusTarget != null) {
                boolean handled = dispatchBoundGesture(Gesture.PINCH);
                android.util.Log.d("WatchPinchPager", "focused pinch handled=" + handled);
                return;
            }
            if (smartStage != SmartStage.IDLE) return;
            boolean fluid = overlay == WristGestureRules.Overlay.FLUID;
            boolean music = MUSIC.equals(foreground) && overlay == WristGestureRules.Overlay.NONE;
            if (wasFace && fluid) {
                finishSmart("流体云");
                return;
            }
            switch (WristGestureRules.smartPinch(onWatchFace(), fluid, music, focusMode,
                    fluid && phoneMusicPlaying(), fluidVisited)) {
                case WAIT_FOR_NATIVE:
                    android.util.Log.d("WatchPinchPager", "watch face pinch awaiting native action");
                    int delay = nativePinchOwnsPage() ? 280 : 0;
                    startSmartTransition(SmartStage.WAIT_NATIVE, delay, delay);
                    return;
                case OPEN_MUSIC:
                    closeFluid(true);
                    return;
                case OPEN_FLUID:
                    if (openLauncherSurface(false)) startSmartTransition(SmartStage.RETURN_TO_FLUID, 1000, 150);
                    return;
                default: break;
            }
        }
        if (!wantsCustomPinch()) {
            android.util.Log.d("WatchPinchPager", "pinch ignored: "
                    + (nativePinchOwnsPage() ? "native binding" : "no active custom binding")
                    + " notifications=" + panelVisible);
            return;
        }
        int binding = boundAction(Gesture.PINCH, currentRule(Gesture.PINCH), WristGestureRules.GESTURE_PINCH);
        boolean handled = dispatchBoundGesture(Gesture.PINCH);
        android.util.Log.d("WatchPinchPager", "pinch binding=" + binding
                + " handled=" + handled + " notifications=" + panelVisible + " overlay=" + overlay);
    }

    private boolean pageNotifications(boolean forward) {
        AccessibilityNodeInfo list = scrollable(panelNode(), 0);
        if (list == null) return false;
        int action = forward ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
        // At the top, a down swipe can close the entire notification panel.
        int direction = (forward ? AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN
                : AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP).getId();
        for (AccessibilityNodeInfo.AccessibilityAction available : list.getActionList()) {
            int id = available.getId();
            if (id == action || id == direction) return swipePage(list, false, forward) || list.performAction(id);
        }
        android.util.Log.d("WatchWristGesture", "notification page at boundary forward=" + forward);
        return false;
    }

    private void verifyWeChatDialog(int windowId) {
        Runnable listener = onWeChatDialog;
        if (listener == null || windowId < 0) return;
        // A window-state event can precede loss of input focus. Re-check the
        // exact window so a newer app or notification cannot trigger recovery.
        ui.postDelayed(() -> {
            if (connected != this || listener != onWeChatDialog || !interactive()) return;
            AccessibilityNodeInfo current = activeRoot();
            if (current != null && current.getWindowId() == windowId
                    && SYSTEM_UI.contentEquals(current.getPackageName())) listener.run();
        }, 120);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (prefs == null) return;
        int typeId = event.getEventType();
        if (onWeChatDialog != null && typeId == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && WristGestureRules.Overlay.wechatNotificationActivity(
                        String.valueOf(event.getPackageName()), String.valueOf(event.getClassName()))) {
            verifyWeChatDialog(event.getWindowId());
        }
        if (typeId == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                && !LAUNCHER.contentEquals(event.getPackageName() == null ? "" : event.getPackageName())
                && !SYSTEM_UI.contentEquals(event.getPackageName() == null ? "" : event.getPackageName())
                && !WristWorkoutMode.PACKAGE.contentEquals(event.getPackageName() == null ? "" : event.getPackageName())) return;
        if (!interactive()) return;
        if (typeId == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            schedulePanelCheck();
            return;
        }
        if (event.getPackageName() == null) return;
        if (typeId != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            boolean launcherEvent = LAUNCHER.contentEquals(event.getPackageName());
            if (launcherEvent && interactive()
                    && !panelVisible && panelNode() != null) {
                setForeground(LAUNCHER);
                checkPanel();
            }
            if (foreground.isEmpty()) {
                ui.removeCallbacks(syncActiveWindow);
                ui.post(syncActiveWindow);
            }
            schedulePanelCheck();
            return;
        }
        if (event.getClassName() == null) return;
        if (SYSTEM_UI.contentEquals(event.getPackageName())) {
            android.util.Log.d("WatchWristGesture", "system window change type=" + event.getClassName()
                    + " id=" + event.getWindowId());
        }
        schedulePanelCheck();
        String pkg = event.getPackageName().toString(), type = event.getClassName().toString();
        String location = WristGestureRules.location(pkg);
        if (type.equals("android.widget.Toast") || type.equals("android.app.Dialog")) return;
        if (WristGestureRules.APPS.equals(location) && !pkg.equals(getPackageName())) {
            if (type.startsWith(".")) type = pkg + type;
            try { getPackageManager().getActivityInfo(new ComponentName(pkg, type), 0); }
            catch (PackageManager.NameNotFoundException e) { return; }
        }
        // Firmware may report a transient window before it becomes the active page.
        // Reconcile from the current window tree before changing the gesture scene.
        AccessibilityNodeInfo root = activeRoot();
        if (root == null) return;
        boolean changed = updateGesturePage(root);
        if (pkg.equals(foreground)) {
            if (!foregroundActivity.equals(type)) clearFocus();
            foregroundActivity = type;
            changed = updateLauncherSurface(root) || changed;
        }
        if (changed || !running) refresh();
        updatePinchScene();
    }

    @Override public void onInterrupt() {
        cancelWakeFlip();
        resetSwipe();
        cancelShake();
        cancelSmartTransition();
        ui.removeCallbacks(openAppListAfterClosing);
        if (indicator != null) indicator.clear();
        clearFocus();
        if (motion != null) motion.stop();
        running = false;
        if (connected == this && interactive()) schedulePanelCheck();
    }

    @Override public void onDestroy() {
        ui.removeCallbacks(stopUnfinishedWake);
        SensorManager sensors = getSystemService(SensorManager.class);
        if (raiseListening && sensors != null) sensors.unregisterListener(tiltListener);
        raiseListening = false;
        ui.removeCallbacks(panelCheck);
        ui.removeCallbacks(panelRecheck);
        ui.removeCallbacks(syncActiveWindow);
        ui.removeCallbacks(retryWake);
        ui.removeCallbacks(reapplyPinch);
        cancelSmartTransition();
        ui.removeCallbacks(openAppListAfterClosing);
        if (customPinch && interactive() && !nativePinchOwnsPage()) pinch.scene(0);
        pinch.stop();
        if (connected == this) connected = null;
        if (prefs != null) {
            if (workoutMode != null) workoutMode.track(false);
            getSystemService(DisplayManager.class).unregisterDisplayListener(displayListener);
            prefs.unregisterOnSharedPreferenceChangeListener(preferenceChanged);
            getContentResolver().unregisterContentObserver(fluidObserver);
            getContentResolver().unregisterContentObserver(faceObserver);
            unregisterReceiver(screen);
        }
        onInterrupt();
        wearMonitor.stop();
        ui.removeCallbacks(panelCheck);
        super.onDestroy();
    }
}
