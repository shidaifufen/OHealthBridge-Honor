package dev.ohealth.watchlocal;

import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.util.Log;

/**
 * Ensures the two watch accessibility services remain enabled after reinstall or reboot.
 *
 * <p>Requires {@code android.permission.WRITE_SECURE_SETTINGS} to be granted
 * (via {@code adb shell pm grant} at install time — the permission is declared in the manifest
 * but is not user-grantable, so it survives reinstalls of the same-signed APK).
 */
final class AccessibilityGuard {
    private static final String TAG = "WatchLocalGuard";
    private static final String LOCAL_VOICE =
            "dev.ohealth.watchlocal/.LocalVoiceService";
    private static final String WRIST_GESTURE =
            "dev.ohealth.watchlocal/.WristGestureService";

    /** Call at boot and at MainActivity start. No-op if permission not held. */
    static void ensure(Context ctx) {
        if (!hasPermission(ctx)) {
            Log.w(TAG, "WRITE_SECURE_SETTINGS not granted — skip");
            return;
        }
        try {
            String current = Settings.Secure.getString(
                    ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String updated = merge(current);
            Settings.Secure.putString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated);
            Settings.Secure.putInt(ctx.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            Log.i(TAG, "accessibility services ensured: " + updated);
        } catch (Exception e) {
            Log.w(TAG, "ensure failed: " + e.getClass().getSimpleName());
        }
    }

    /** Merge our two services into the existing list without duplicates. */
    static String merge(String current) {
        if (current == null || current.isEmpty()) {
            return LOCAL_VOICE + ":" + WRIST_GESTURE;
        }
        StringBuilder sb = new StringBuilder(current);
        for (String svc : new String[]{LOCAL_VOICE, WRIST_GESTURE}) {
            if (!current.contains(svc)) {
                sb.append(':').append(svc);
            }
        }
        return sb.toString();
    }

    private static boolean hasPermission(Context ctx) {
        return ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                == PackageManager.PERMISSION_GRANTED;
    }
}
