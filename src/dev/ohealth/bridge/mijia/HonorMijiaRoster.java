package dev.ohealth.bridge.mijia;

import android.content.Context;
import android.content.SharedPreferences;
import android.app.AppOpsManager;
import android.os.Binder;
import android.os.Bundle;
import java.lang.reflect.*;
import java.util.List;
import org.json.*;
import dev.ohealth.bridge.Xp;

/** Exposes the original free device roster, respecting its household filters and master switch. */
final class HonorMijiaRoster {
    static Bundle read(Context ctx, ClassLoader cl, String callingPackage) {
        Bundle result = new Bundle();
        String stage = "caller";
        try {
            int uid = Binder.getCallingUid();
            if (ctx == null || !("dev.ohealth.bridge".equals(callingPackage)
                    || "com.hihonor.controlcenter".equals(callingPackage))) {
                result.putString("error", "PERMISSION_DENIED"); return result;
            }
            // Package lookups can be filtered on Android 11+. Verify Binder ownership through
            // AppOps rather than resolving a different installed package first.
            ((AppOpsManager)ctx.getSystemService(Context.APP_OPS_SERVICE)).checkPackage(uid, callingPackage);
            stage = "preferences";
            Class<?> store = Class.forName("o0.l1.ku0", false, cl);
            SharedPreferences prefs = (SharedPreferences) store.getDeclaredMethod("I1l", Context.class).invoke(null, ctx);
            if (!prefs.getBoolean("mijia_enabled", true)) {
                result.putString("error", "MIJIA_DISABLED"); return result;
            }
            stage = "filtered devices";
            List<?> devices = (List<?>) store.getDeclaredMethod("oO", Context.class).invoke(null, ctx);
            Method power = store.getDeclaredMethod("lI", Context.class, String.class);
            Method iconResolver = null;
            try { iconResolver = Class.forName("o0.l1.jc4", false, cl).getDeclaredMethod("resolveSmartDeviceIconUrl",
                    Context.class, String.class, String.class, String.class, String.class, String.class, String.class); }
            catch (ReflectiveOperationException ignored) { /* Cosmetic fallback for other original-app versions. */ }
            JSONArray rows = new JSONArray();
            for (Object device : devices) {
                if (rows.length() >= 512) break;
                stage = "device fields";
                String did = String.valueOf(field(device, "o0"));
                JSONObject row = new JSONObject().put("did", did).put("name", field(device, "O0"))
                        .put("model", field(device, "l1")).put("category", field(device, "II"))
                        .put("online", field(device, "Il")).put("roomName", field(device, "OO"));
                String icon = String.valueOf(field(device, "ll"));
                if (iconResolver != null) {
                    try { icon = (String)iconResolver.invoke(null, ctx, did, row.optString("name"),
                            row.optString("model"), row.optString("category"), field(device, "I1"), icon); }
                    catch (ReflectiveOperationException ignored) {}
                }
                row.put("iconUrl", icon != null && (icon.startsWith("https://") || icon.startsWith("http://")) ? icon : "");
                stage = "cached power";
                Object state = power.invoke(null, ctx, did);
                row.put("knownPowerState", state == null ? JSONObject.NULL : state);
                rows.put(row);
            }
            result.putBoolean("ok", true); result.putString("devicesJson", rows.toString());
            result.putInt("count", rows.length());
        } catch (Throwable e) {
            // Log schema failures without device names, identifiers or provider exception messages.
            Throwable cause = e instanceof InvocationTargetException ? ((InvocationTargetException)e).getTargetException() : e;
            Xp.log("OHealthBridge.MijiaCenter", "roster adapter failed at " + stage + ": " + cause.getClass().getSimpleName());
            result.putString("error", "ROSTER_UNAVAILABLE");
        }
        return result;
    }
    private static Object field(Object obj, String name) throws Exception {
        Field field = obj.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(obj);
    }
}
