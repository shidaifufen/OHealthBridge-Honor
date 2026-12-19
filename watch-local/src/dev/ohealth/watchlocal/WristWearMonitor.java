package dev.ohealth.watchlocal;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Passive MCU events stay available when the Android display is off. */
final class WristWearMonitor {
    interface Listener { void changed(boolean worn); }
    interface RaiseListener { void raised(String source, long eventTime); }

    private static final String TAG = "WatchWristGesture";
    private static final int LIFT_WRIST = 410;
    private static final int DISPLAY_CLASS = 13;
    private static final int SCREEN_STATE = 30;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Object manager, callback, liftCallback;
    private Method unregister, request, removeLift, removeScreen;

    boolean start(Context context, Listener listener) {
        if (manager != null) return true;
        try {
            Class<?> type = Class.forName("android.app.wear.McuManager");
            Class<?> api = Class.forName("android.app.wear.callbacks.WristDetectionCallback");
            type.getMethod("GlobalInit", Context.class, int.class).invoke(null, context.getApplicationContext(), 1);
            Object instance = type.getMethod("getInstance").invoke(null);
            if (instance == null) return false;
            Object proxy = Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[]{api}, (self, method, args) -> {
                if ("onWristDetectionResultResponse".equals(method.getName()) && args != null && args.length == 1) {
                    int value = ((Number) args[0]).intValue();
                    if (value == 0 || value == 1) main.post(() -> {
                        if (self == callback) listener.changed(value == 1);
                    });
                }
                return objectMethod(self, method, args);
            });
            unregister = type.getMethod("unregisterWristDetectionCallback", api);
            request = type.getMethod("requestWristDetectionResult");
            if (!Boolean.TRUE.equals(type.getMethod("registerWristDetectionCallback", api).invoke(instance, proxy)))
                return false;
            manager = instance;
            callback = proxy;
            refresh();
            Log.i(TAG, "MCU wrist-state listener registered");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(TAG, "MCU wrist-state listener unavailable " + error.getClass().getSimpleName());
            return false;
        }
    }

    private static Object objectMethod(Object self, Method method, Object[] args) {
        switch (method.getName()) {
            case "hashCode": return System.identityHashCode(self);
            case "equals": return args != null && self == args[0];
            case "toString": return TAG + "Monitor";
            default: return null;
        }
    }

    void refresh() {
        if (manager == null) return;
        try {
            request.invoke(manager);
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG, "MCU wrist-state refresh unavailable");
        }
    }

    // The firmware's registerWristRaiseDetectionCallback also changes the user's
    // lift switch. Listen to existing packets, including the MCU-only display.
    void listenForRaise(boolean enabled, RaiseListener listener) {
        if (manager == null || enabled == (liftCallback != null)) return;
        if (!enabled) {
            remove(removeLift, liftCallback, LIFT_WRIST);
            remove(removeScreen, liftCallback, DISPLAY_CLASS, SCREEN_STATE);
            liftCallback = null;
            return;
        }
        try {
            Class<?> type = Class.forName("android.app.wear.McuManager");
            Class<?> api = Class.forName("android.app.wear.DataEventListener");
            Object proxy = Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[]{api}, (self, method, args) -> {
                if ("onDataChanged".equals(method.getName()) && args != null && args.length == 1)
                    handleRaise(self, args[0], listener);
                return objectMethod(self, method, args);
            });
            Method register = type.getMethod("registerListener", api, int.class);
            Method screen = type.getMethod("registerListener", api, int.class, int.class);
            removeLift = type.getMethod("unregisterListener", api, int.class);
            removeScreen = type.getMethod("unregisterListener", api, int.class, int.class);
            boolean lift = Boolean.TRUE.equals(register.invoke(manager, proxy, LIFT_WRIST));
            if (lift) liftCallback = proxy;
            boolean display = Boolean.TRUE.equals(screen.invoke(manager, proxy, DISPLAY_CLASS, SCREEN_STATE));
            if (display) liftCallback = proxy;
            Log.i(TAG, "passive MCU lift=" + lift + " screen=" + display);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(TAG, "MCU raise listener unavailable " + error.getClass().getSimpleName());
        }
    }

    private void handleRaise(Object self, Object event, RaiseListener listener) {
        try {
            Class<?> type = event.getClass();
            boolean display = type.getField("classId").getInt(event) == DISPLAY_CLASS
                    && type.getField("msgId").getInt(event) == SCREEN_STATE;
            if (!display && type.getField("msgType").getInt(event) != LIFT_WRIST) return;
            // Both packets carry a protobuf varint status at field 1. Zero is lowered/off.
            byte[] data = (byte[]) type.getField("values").get(event);
            if (McuPinch.result(data) != 1) return;
            long at = SystemClock.elapsedRealtime();
            main.post(() -> {
                if (self == liftCallback) listener.raised(display ? "mcu_screen" : "mcu_lift", at);
            });
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG, "Invalid MCU raise event");
        }
    }

    private void remove(Method method, Object... params) {
        try {
            method.invoke(manager, params);
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG, "MCU listener close failed");
        }
    }

    void stop() {
        if (manager == null) return;
        listenForRaise(false, null);
        remove(unregister, callback);
        manager = callback = null;
        unregister = request = removeLift = removeScreen = null;
    }
}
