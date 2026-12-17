package dev.ohealth.watchlocal;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Receives the watch MCU's two-finger pinch result (class 13, msg 78) and switches the MCU
 * pinch scene on or off (msg 83). The firmware only detects the pinch on whitelisted pages,
 * so the notification panel needs the scene enabled explicitly while it is open.
 * All access is reflective: if the firmware API is missing or blocked, {@link #start} returns
 * false and nothing else changes.
 */
final class McuPinch {
    interface Listener { void onPinch(int result); }

    private static final String TAG = "WatchPinchPager";
    static final int PINCH = 1;
    private static final int CLASS_GESTURE = 13, MSG_NOTIFY = 78, MSG_SCENE = 83;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Object manager;
    private Method send, unregister;
    private Object callbackProxy;

    boolean start(Context context, Listener listener) {
        if (manager != null) return true;
        try {
            Class<?> type = Class.forName("android.app.wear.McuManager");
            Class<?> callback = Class.forName("android.app.wear.DataEventListener");
            type.getMethod("GlobalInit", Context.class, int.class).invoke(null, context.getApplicationContext(), 1);
            Object instance = type.getMethod("getInstance").invoke(null);
            if (instance == null) { Log.w(TAG, "McuManager unavailable"); return false; }
            Object proxy = Proxy.newProxyInstance(callback.getClassLoader(), new Class<?>[]{callback}, (self, method, args) -> {
                if ("onDataChanged".equals(method.getName()) && args != null && args.length == 1) deliver(args[0], listener);
                else if ("hashCode".equals(method.getName())) return System.identityHashCode(self);
                else if ("equals".equals(method.getName())) return args != null && self == args[0];
                else if ("toString".equals(method.getName())) return TAG;
                return null;
            });
            Method register = type.getMethod("registerListener", callback, int.class, int.class);
            Method release = type.getMethod("unregisterListener", callback, int.class, int.class);
            Method transport = type.getMethod("sendMessageToMcu", int.class, int.class, byte[].class);
            Object ok = register.invoke(instance, proxy, CLASS_GESTURE, MSG_NOTIFY);
            if (!Boolean.TRUE.equals(ok)) { Log.w(TAG, "registerListener refused"); return false; }
            send = transport;
            unregister = release;
            callbackProxy = proxy;
            manager = instance;
            Log.i(TAG, "pinch listener ready");
            return true;
        } catch (Throwable error) {
            Log.w(TAG, "pinch listener unavailable: " + error);
            return false;
        }
    }

    void stop() {
        if (manager == null) return;
        try {
            unregister.invoke(manager, callbackProxy, CLASS_GESTURE, MSG_NOTIFY);
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG, "unregister failed", error);
        } finally {
            main.removeCallbacksAndMessages(null);
            manager = null;
            callbackProxy = null;
            send = unregister = null;
        }
    }

    /** pageType 1 enables pinch detection; 0 disables it. Encodes gesture_page_change_req_t. */
    boolean scene(int pageType) {
        if (manager == null || send == null) return false;
        byte[] payload = pageType == 0 ? new byte[0] : new byte[]{0x08, (byte) pageType};
        try {
            boolean sent = Boolean.TRUE.equals(send.invoke(manager, CLASS_GESTURE, MSG_SCENE, payload));
            Log.d(TAG, "MCU scene=" + pageType + " sent=" + sent);
            return sent;
        }
        catch (Throwable error) { Log.w(TAG, "scene " + pageType + " failed: " + error); return false; }
    }

    private void deliver(Object event, Listener listener) {
        try {
            int classId = field(event, "classId"), msgId = field(event, "msgId");
            if (classId != CLASS_GESTURE || msgId != MSG_NOTIFY) return;
            Field values = event.getClass().getField("values");
            int result = result((byte[]) values.get(event));
            Log.d(TAG, "MCU event result=" + result);
            if (result == PINCH) main.post(() -> {
                if (manager != null) listener.onPinch(result);
            });
        } catch (Throwable error) {
            Log.w(TAG, "bad gesture event: " + error);
        }
    }

    private static int field(Object event, String name) throws ReflectiveOperationException {
        return event.getClass().getField(name).getInt(event);
    }

    /** gesture_notify_t: field 1 (tag 0x08) varint result; other fields are skipped. */
    static int result(byte[] data) {
        if (data == null) return 0;
        int i = 0;
        while (i < data.length) {
            int tag = data[i++] & 0xff;
            long value = 0; int shift = 0;
            if ((tag & 7) != 0) return 0;
            while (i < data.length) {
                int b = data[i++] & 0xff;
                value |= (long) (b & 0x7f) << shift; shift += 7;
                if ((b & 0x80) == 0) break;
                if (shift >= 35 || i == data.length) return 0;
            }
            if (tag == 0x08) return (int) value;
        }
        return 0;
    }
}
