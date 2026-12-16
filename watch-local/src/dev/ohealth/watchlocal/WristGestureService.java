package dev.ohealth.watchlocal;

import android.accessibilityservice.AccessibilityService;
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
        motion = new WristMotion(this, this::onWristTurn);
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
        String rule = currentRule();
        int action = action(rule);
        if (!prefs.getBoolean(ENABLED, false) || practice || !interactive() || action == WristGestureRules.NONE
                || (action == WristGestureRules.OPEN_APP && target(rule).isEmpty())) {
            if (running) {
                motion.stop();
                android.util.Log.i("WatchWristGesture", "listening stopped");
            }
            running = false;
        } else if (!running) {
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
        return rule.isEmpty() ? WristGestureRules.NONE
                : prefs.getInt(WristGestureRules.actionKey(rule), WristGestureRules.defaultAction(rule));
    }

    private String target(String rule) {
        return prefs.getString(WristGestureRules.targetKey(rule), "");
    }

    private void onWristTurn() {
        String rule = currentRule();
        if (running && interactive() && applyAction(action(rule), target(rule))) vibrate(this);
    }

    static void vibrate(Context context) {
        Vibrator vibrator = context.getSystemService(Vibrator.class);
        if (vibrator != null && vibrator.hasVibrator())
            vibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private boolean applyAction(int action, String target) {
        switch (action) {
            case WristGestureRules.BACK: return performGlobalAction(GLOBAL_ACTION_BACK);
            case WristGestureRules.HOME: return performGlobalAction(GLOBAL_ACTION_HOME);
            case WristGestureRules.OPEN_APP:
                Intent selected = target.isEmpty() ? null : getPackageManager().getLaunchIntentForPackage(target);
                if (selected == null) return false;
                try {
                    startActivity(selected.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return true;
                } catch (ActivityNotFoundException e) { return false; }
            default: return false;
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (prefs == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || event.getPackageName() == null || event.getClassName() == null) return;
        String pkg = event.getPackageName().toString(), type = event.getClassName().toString();
        String location = WristGestureRules.location(pkg);
        if (type.equals("android.widget.Toast") || type.equals("android.app.Dialog")) return;
        if (WristGestureRules.APPS.equals(location) && !pkg.equals(getPackageName())) {
            if (type.startsWith(".")) type = pkg + type;
            try { getPackageManager().getActivityInfo(new ComponentName(pkg, type), 0); }
            catch (PackageManager.NameNotFoundException e) { return; }
        }
        if (!pkg.equals(foreground)) {
            // A partial gesture can never finish on a different screen.
            motion.stop();
            running = false;
            foreground = pkg;
            refresh();
        }
    }
    @Override public void onInterrupt() {
        if (motion != null) motion.stop();
        running = false;
    }

    @Override public void onDestroy() {
        if (connected == this) connected = null;
        if (prefs != null) {
            prefs.unregisterOnSharedPreferenceChangeListener(preferenceChanged);
            unregisterReceiver(screen);
        }
        onInterrupt();
        super.onDestroy();
    }
}
