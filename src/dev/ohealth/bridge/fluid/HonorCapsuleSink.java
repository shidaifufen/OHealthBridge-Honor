package dev.ohealth.bridge.fluid;

import android.app.BroadcastOptions;
import android.content.*;
import android.os.*;
import java.lang.reflect.Method;
import java.util.*;
import dev.ohealth.bridge.Xp;

/** Serializes Health dispatch on its main looper; accepts events only from the actual SystemUI UID. */
final class HonorCapsuleSink {
    interface Connection { String current(); }
    private final Context ctx;
    private final Object postTarget, removeTarget;
    private final Method post, remove;
    private final Connection connection;
    private final java.util.function.BooleanSupplier nativeNavigation;
    private final SharedPreferences active;
    private final HonorFluidPolicy policy;
    private final HonorMilestoneTracker milestones = new HonorMilestoneTracker();
    private final Map<String, String> signatures = new HashMap<>();
    private final Set<String> navigationKeys = new HashSet<>();
    private final Map<String, byte[]> icons = new HashMap<>();
    private final Map<String, Bundle> pending = new LinkedHashMap<>();
    private final Map<String, Long> routeSkipped = new HashMap<>();
    private boolean dispatchScheduled;
    private final Handler worker = new Handler(Looper.getMainLooper());
    private String lastConnection;
    private long lastReconcile;
    HonorCapsuleSink(Context context, Object pt, Method p, Object rt, Method r, Connection c,
                     java.util.function.BooleanSupplier nativeNavigation) {
        ctx = context; postTarget = pt; post = p; removeTarget = rt; remove = r; connection = c;
        this.nativeNavigation = nativeNavigation;
        active = ctx.getSharedPreferences("ohealth_bridge_honor_capsules", Context.MODE_PRIVATE);
        policy = HonorFluidPolicy.get(ctx);
        policy.listen(() -> worker.post(() -> {
            for (String key : new ArrayList<>(active.getAll().keySet())) {
                if (!policy.allows(active.getString(key, ""))) {
                    try { withdraw(key); } catch (Exception e) { Xp.log("OHealthBridge.HonorCapsule", "policy withdrawal failed", e); }
                }
            }
            if (policy.enabled()) request();
        }));
        ctx.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent event) {
                if (!HonorCapsuleSource.ACTION.equals(event.getAction())
                        || !HonorCapsuleSource.trusted(this, context, HonorCapsuleSource.SYSTEM_UI)) return;
                Bundle data = event.getExtras(); if (data != null) worker.post(() -> schedule(data));
            }
        }, new IntentFilter(HonorCapsuleSource.ACTION), Context.RECEIVER_EXPORTED);
        worker.post(new Runnable() {
            @Override public void run() {
                String current = connection.current();
                boolean changed=!Objects.equals(current,lastConnection);
                refreshConnection(current);
                long interval=active.getAll().isEmpty()?120000L:30000L;
                if (current != null && (changed||SystemClock.elapsedRealtime()-lastReconcile>=interval)) request();
                worker.postDelayed(this, 15000);
            }
        });
        Xp.log("OHealthBridge.HonorCapsule", "authenticated receiver ready");
    }
    private void schedule(Bundle data) {
        // Coalesce bursts per capsule; lifecycle removals and snapshots keep their order.
        String key = data.getString("key", "");
        if (!"upsert".equals(data.getString("op"))) {
            flushPending(); accept(data); return;
        }
        pending.put(key, data);
        if (!dispatchScheduled) { dispatchScheduled = true; worker.postDelayed(this::flushPending, 80); }
    }
    private void flushPending() {
        dispatchScheduled = false;
        ArrayList<Bundle> work = new ArrayList<>(pending.values()); pending.clear();
        for (Bundle data : work) accept(data);
    }
    private void request() {
        if(!policy.enabled())return;
        lastReconcile=SystemClock.elapsedRealtime();
        ctx.sendBroadcast(new Intent(HonorCapsuleSource.REQUEST).setPackage(HonorCapsuleSource.SYSTEM_UI), null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
    }
    void nativeNavigationChanged() {
        worker.post(() -> {
            if (nativeNavigation.getAsBoolean()) {
                for (String key : new ArrayList<>(navigationKeys)) {
                    try { withdraw(key); } catch (Exception e) { Xp.log("OHealthBridge.HonorCapsule", "duplicate withdrawal failed", e); }
                }
            } else request();
        });
    }
    private void accept(Bundle data) {
        String current = connection.current();
        refreshConnection(current);
        if (current == null) return;
        try {
            String op = data.getString("op", "");
            if ("snapshot".equals(op)) {
                ArrayList<String> keys = data.getStringArrayList("keys");
                if (keys == null || keys.size() > 64) return;
                for (String key : active.getAll().keySet()) if (!keys.contains(key)
                        || !policy.allows(active.getString(key, ""))) withdraw(key);
                return;
            }
            String key = data.getString("key", "");
            if (key.isEmpty() || key.length() > 512) return;
            if ("remove".equals(op)) { withdraw(key); return; }
            if (!"upsert".equals(op)) return;
            String pkg = data.getString("pkg", "");
            if (!pkg.matches("[A-Za-z0-9_.]+")) return;
            if (!policy.allows(pkg)) { withdraw(key); return; }
            String title = HonorCapsuleSource.text(data.getString("title"));
            String body = HonorCapsuleSource.text(data.getString("body"));
            if (HonorCardFilter.music(key, pkg, data.getString("business", ""))
                    || HonorCardFilter.placeholder(title, body)
                    || (AmapRouteSource.AMAP_PACKAGE.equals(pkg) && HonorCardFilter.bareDistance(title, body))) {
                withdraw(key); return;
            }
            byte[] picture = data.getByteArray("picture");
            if (!HonorRemoteContent.validImage(picture)) picture = null;
            long deadline = data.getLong("deadline", 0);
            int progress = data.getInt("progress", -1);
            String signature = connection.current() + "|" + pkg + "|" + title + "|" + body + "|" + deadline + "|" + progress + "|" + Arrays.hashCode(picture);
            if (signature.equals(signatures.get(key))) return;
            byte[] icon = icons.get(pkg);
            if (!icons.containsKey(pkg)) {
                try { icon = FluidNotificationContent.drawableToPng(ctx.getPackageManager().getApplicationIcon(pkg)); } catch (Throwable ignored) {}
                if (icons.size() >= 64) icons.clear(); icons.put(pkg, icon);
            }
            HyperOsFocusParser.FocusData focus = new HyperOsFocusParser.FocusData();
            focus.title = title; focus.content = body; focus.progress = progress;
            focus.business = data.getString("business", "");
            focus.mainIconPng = picture;
            FluidTemplateSpec spec = FluidTemplateRouter.route(pkg, title, body, picture != null ? picture : icon, picture, focus);
            if (spec == null) {
                long now = SystemClock.elapsedRealtime();
                if (now - routeSkipped.getOrDefault(key, -60000L) > 60000L) {
                    routeSkipped.put(key, now);
                    Xp.log("OHealthBridge.HonorCapsule", "route skipped pkg=" + pkg + " titleChars=" + title.length() + " bodyChars=" + body.length());
                }
                // An ended/placeholder-only update must not leave the previous detailed card alive.
                withdraw(key); return;
            }
            boolean amapNavigation = AmapRouteSource.AMAP_PACKAGE.equals(pkg)
                    && ("navigation".equals(spec.sceneName) || "public-transit".equals(spec.sceneName)
                    || "transit-arrive".equals(spec.sceneName) || "realtime-vehicle".equals(spec.sceneName));
            if (amapNavigation && nativeNavigation.getAsBoolean()) { withdraw(key); return; }
            if (progress >= 0 && progress <= 100 && spec.process == null) {
                spec.process = new FluidTemplateSpec.ProcessSpec(1, 1, progress, 0x33ffffff, 0xff009dff, null, new String[]{"", ""});
            }
            if (deadline > System.currentTimeMillis()) { spec.countDownTargetMs = deadline; spec.countDownStart = true; }
            String oldPkg = active.getString(key, null);
            if (oldPkg != null && !oldPkg.equals(pkg)) withdraw(key);
            long age = SystemClock.elapsedRealtime() - data.getLong("emittedAt", 0);
            HonorMilestoneTracker.Decision decision = milestones.prepare(key, pkg, spec, title, body,
                    age >= 0 && age < 5000, amapNavigation ? policy.navigationVibration() : policy.vibrateOnMajorUpdate());
            post.invoke(postTarget, FluidCardPayload.build(pkg, title, body, spec, id(key), decision.alert ? 1 : 0));
            milestones.commit(decision);
            active.edit().putString(key, pkg).apply(); signatures.put(key, signature);
            if (amapNavigation) navigationKeys.add(key); else navigationKeys.remove(key);
            Xp.log("OHealthBridge.HonorCapsule", "sent keyHash=" + key.hashCode() + " pkg=" + pkg
                    + " milestoneAlert=" + decision.alert
                    + " bridgeMs=" + (data.getLong("emittedAt", 0) > 0 ? SystemClock.elapsedRealtime() - data.getLong("emittedAt") : -1));
        } catch (Throwable e) { Xp.log("OHealthBridge.HonorCapsule", "delivery failed", e); }
    }
    private void refreshConnection(String current) {
        if (!Objects.equals(current, lastConnection)) {
            signatures.clear(); milestones.clear(); lastConnection = current;
        }
    }
    private void withdraw(String key) throws Exception {
        navigationKeys.remove(key);
        milestones.remove(key);
        String pkg = active.getString(key, null); if (pkg == null) return;
        Bundle b = new Bundle(); b.putString("sbn_package", pkg); b.putInt("sbn_id", id(key));
        remove.invoke(removeTarget, b); active.edit().remove(key).apply(); signatures.remove(key);
    }
    private static int id(String key) { return 0x65000000 | (key.hashCode() & 0x00ffffff); }
}
