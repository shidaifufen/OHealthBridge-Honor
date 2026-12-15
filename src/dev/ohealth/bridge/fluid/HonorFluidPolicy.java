package dev.ohealth.bridge.fluid;

import android.app.BroadcastOptions;
import android.content.*;
import android.os.*;
import java.util.*;
import dev.ohealth.bridge.Xp;

/** Only the Health settings UI writes disk; Health's transport gets authenticated snapshots. */
final class HonorFluidPolicy {
    private static final String ACTION = "dev.ohealth.bridge.action.HONOR_FLUID_POLICY";
    private static HonorFluidPolicy instance;
    private final Context ctx;
    private final SharedPreferences prefs;
    private final List<Runnable> listeners = new ArrayList<>();
    private volatile boolean enabled;
    private volatile boolean vibrateOnMajorUpdate;
    private volatile boolean navigationVibration;
    private volatile String navigationStrength;
    private volatile Set<String> blocked;

    static synchronized HonorFluidPolicy get(Context ctx) {
        if (instance == null) instance = new HonorFluidPolicy(ctx.getApplicationContext());
        return instance;
    }
    private HonorFluidPolicy(Context context) {
        ctx = context;
        prefs = ctx.getSharedPreferences("ohealth_bridge_honor_fluid_policy", Context.MODE_PRIVATE);
        enabled = prefs.getBoolean("enabled", true);
        vibrateOnMajorUpdate = prefs.getBoolean("vibrate_on_major_update", true);
        navigationVibration = prefs.getBoolean("navigation_vibration", true);
        navigationStrength = prefs.getString("navigation_strength","gentle");
        blocked = new HashSet<>(prefs.getStringSet("blocked", Collections.emptySet()));
        ctx.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent event) {
                if (!ACTION.equals(event.getAction()) || !HonorCapsuleSource.trusted(this, c, HonorCapsuleSource.HEALTH)) return;
                ArrayList<String> values = event.getStringArrayListExtra("blocked");
                if (values == null || values.size() > 1024) return;
                enabled = event.getBooleanExtra("enabled", true);
                vibrateOnMajorUpdate = event.getBooleanExtra("vibrate_on_major_update", true);
                navigationVibration = event.getBooleanExtra("navigation_vibration", true);
                navigationStrength=event.getStringExtra("navigation_strength");if(!"strong".equals(navigationStrength))navigationStrength="gentle";
                blocked = new HashSet<>(values);
                Xp.log("OHealthBridge.Fluid", "Honor policy received enabled=" + enabled
                        + " vibrateOnMajorUpdate=" + vibrateOnMajorUpdate + " blocked=" + blocked.size());
                notifyListeners();
            }
        }, new IntentFilter(ACTION), Context.RECEIVER_EXPORTED);
    }
    boolean enabled() { return enabled; }
    boolean vibrateOnMajorUpdate() { return vibrateOnMajorUpdate; }
    boolean navigationVibration() { return navigationVibration; }
    String navigationStrength(){return navigationStrength;}
    boolean setNavigationStrength(String strength){
        if(!"gentle".equals(strength)&&!"strong".equals(strength))return false;
        navigationStrength=strength;return save(enabled,blocked(),vibrateOnMajorUpdate,navigationVibration);
    }
    boolean setNavigationVibration(boolean value) { return save(enabled, blocked(), vibrateOnMajorUpdate, value); }
    boolean selected(String pkg) { return !blocked.contains(pkg); }
    boolean allows(String pkg) { return enabled && selected(pkg); }
    Set<String> blocked() { return new HashSet<>(blocked); }
    synchronized void listen(Runnable listener) { listeners.add(listener); }
    private synchronized void notifyListeners() {
        for (Runnable listener : listeners) listener.run();
    }
    boolean save(boolean nextEnabled, Set<String> nextBlocked, boolean nextVibrateOnMajorUpdate) {
        return save(nextEnabled, nextBlocked, nextVibrateOnMajorUpdate, navigationVibration);
    }
    private boolean save(boolean nextEnabled, Set<String> nextBlocked, boolean nextVibrateOnMajorUpdate, boolean nextNavigation) {
        if (nextBlocked.size() > 1024) return false;
        for (String pkg : nextBlocked) if (!pkg.matches("[A-Za-z0-9_.]+")) return false;
        Set<String> copy = new HashSet<>(nextBlocked);
        if (!prefs.edit().putBoolean("enabled", nextEnabled).putBoolean("vibrate_on_major_update", nextVibrateOnMajorUpdate)
                .putBoolean("navigation_vibration", nextNavigation).putString("navigation_strength",navigationStrength).putStringSet("blocked", copy).commit()) return false;
        enabled = nextEnabled; vibrateOnMajorUpdate = nextVibrateOnMajorUpdate; navigationVibration = nextNavigation; blocked = copy;
        notifyListeners();
        NavigationHapticBridge.settings(ctx);
        ctx.sendBroadcast(new Intent(ACTION).setPackage(HonorCapsuleSource.HEALTH)
                .putExtra("enabled", enabled).putExtra("vibrate_on_major_update", vibrateOnMajorUpdate)
                .putExtra("navigation_vibration", navigationVibration).putExtra("navigation_strength",navigationStrength).putStringArrayListExtra("blocked", new ArrayList<>(copy)), null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        return true;
    }
}
