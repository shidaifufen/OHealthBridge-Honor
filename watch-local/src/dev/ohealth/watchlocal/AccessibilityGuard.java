package dev.ohealth.watchlocal;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.util.Log;

/**
 * Ensures the two watch accessibility services remain enabled after reinstall or reboot.
 *
 * <p>Requires {@code android.permission.WRITE_SECURE_SETTINGS} to be granted
 * (via {@code adb shell pm grant} at install time — the permission is declared in the manifest
 * and is retained across same-signature upgrades).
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
            String updated = merge(current, CompanionFeatures.has(ctx, CompanionFeatures.VOICE),
                    CompanionFeatures.has(ctx, CompanionFeatures.GESTURES));
            if (!updated.equals(current)) {
                Settings.Secure.putString(ctx.getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated);
            }
            if (Settings.Secure.getInt(ctx.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
                Settings.Secure.putInt(ctx.getContentResolver(),
                        Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            }
        } catch (Exception e) {
            Log.w(TAG, "ensure failed: " + e.getClass().getSimpleName());
        }
    }

    /** Merge the installed services into the existing list without duplicates. */
    static String merge(String current, boolean voice, boolean gestures) {
        StringBuilder sb = new StringBuilder(current == null ? "" : current);
        java.util.Set<ComponentName> enabled = new java.util.HashSet<>();
        for (String entry : sb.toString().split(":")) {
            ComponentName component = ComponentName.unflattenFromString(entry);
            if (component != null) enabled.add(component);
        }
        for (String svc : new String[]{voice ? LOCAL_VOICE : "", gestures ? WRIST_GESTURE : ""}) {
            if (svc.isEmpty()) continue;
            if (!enabled.contains(ComponentName.unflattenFromString(svc))) {
                if (sb.length() > 0) sb.append(':');
                sb.append(svc);
            }
        }
        return sb.toString();
    }

    private static boolean hasPermission(Context ctx) {
        return ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                == PackageManager.PERMISSION_GRANTED;
    }
}
