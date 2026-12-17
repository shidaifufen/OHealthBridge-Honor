package dev.ohealth.bridge.fluid;

import android.app.BroadcastOptions;
import android.content.*;
import android.os.*;
import android.graphics.drawable.Icon;
import android.graphics.drawable.Drawable;
import java.util.*;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Honor MagicOS 11 capsule lifecycle. No remote views, URI grants or executable actions cross IPC. */
public final class HonorCapsuleSource {
    static final String SYSTEM_UI = "com.android.systemui";
    static final String HEALTH = "com.heytap.health";
    static final String ACTION = "dev.ohealth.bridge.action.HONOR_CAPSULE";
    static final String REQUEST = "dev.ohealth.bridge.action.HONOR_CAPSULE_REPLAY";
    private static final String TAG = "OHealthBridge.HonorCapsule";
    private static boolean installed;
    private static boolean earbuds;
    private static Object capsuleManager;
    private static final Map<String, Bundle> latest = new LinkedHashMap<>();
    private static Context context;
    private static final Map<String, String> contentSignatures = new HashMap<>();

    public static synchronized void install(ClassLoader cl, boolean includeEarbuds) {
        if (installed || Build.VERSION.SDK_INT < 34) return;
        earbuds = includeEarbuds;
        try {
            Class<?> manager = Class.forName("com.hihonor.systemui.dynamicserver.manager.CapsuleManager", false, cl);
            for (java.lang.reflect.Constructor<?> constructor : manager.getDeclaredConstructors()) {
                Xp.getInterface().hook(constructor).intercept(new Xp.MethodHook() {
                    @Override protected Object after(XposedInterface.Chain chain, Object result) {
                        try {
                            capsuleManager = chain.getThisObject();
                            ensureContext((Context) Xp.getObjectField(capsuleManager, "mContext"));
                        } catch (Throwable e) { Xp.log(TAG, "snapshot_manager_not_ready"); }
                        return result;
                    }
                });
            }
            for (String name : new String[]{"onDynamicCapsuleDataAdd", "onDynamicCapsuleDataUpdate", "onDynamicCapsuleDataRemove"}) {
                Xp.hookAllMethods(manager, name, new Xp.MethodHook() {
                    @Override protected Object after(XposedInterface.Chain chain, Object result) {
                        try {
                            capsuleManager = chain.getThisObject();
                            ensureContext((Context) Xp.getObjectField(chain.getThisObject(), "mContext"));
                            String key = (String) chain.getArg(0);
                            if (name.endsWith("Remove")) remove(key);
                            else {
                                Map<?, ?> data = (Map<?, ?>) Xp.getObjectField(chain.getThisObject(), "mCapsuleDataMap");
                                Map<?, ?> records = (Map<?, ?>) Xp.getObjectField(chain.getThisObject(), "mCapsuleRecordMap");
                                publish(key, data.get(key), records.get(key));
                            }
                        } catch (Throwable e) { Xp.log(TAG, "event skipped: " + e.getClass().getSimpleName()); }
                        return result;
                    }
                });
            }
            installed = true;
            Xp.log(TAG, "native lifecycle hooks installed");
        } catch (Throwable e) { Xp.log(TAG, "unsupported capsule manager", e); }
    }
    private static synchronized void ensureContext(Context ctx) {
        if (context != null) return;
        context = ctx.getApplicationContext();
        if (earbuds) dev.ohealth.bridge.earbuds.HonorEarbudsBootstrap.install(context);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                if (!REQUEST.equals(intent.getAction()) || !trusted(this, ctx, HEALTH)) return;
                synchronized (HonorCapsuleSource.class) {
                    if (!reconcile()) return;
                    for (Bundle value : latest.values()) send(value);
                    Bundle snapshot = new Bundle(); snapshot.putString("op", "snapshot");
                    snapshot.putStringArrayList("keys", new ArrayList<>(latest.keySet())); send(snapshot);
                }
            }
        }, new IntentFilter(REQUEST), Context.RECEIVER_EXPORTED);
    }
    private static boolean reconcile() {
        if (capsuleManager == null) return false;
        try {
            Object values = Xp.getObjectField(capsuleManager, "mCapsuleDataMap");
            Object entries = Xp.getObjectField(capsuleManager, "mCapsuleRecordMap");
            if (!(values instanceof Map) || !(entries instanceof Map)) return false;
            Map<?, ?> data = new HashMap<>((Map<?, ?>) values);
            Map<?, ?> records = new HashMap<>((Map<?, ?>) entries);
            for (String key : new ArrayList<>(latest.keySet()))
                if (!data.containsKey(key) || !records.containsKey(key)) remove(key);
            for (Object key : data.keySet()) if (key instanceof String && records.containsKey(key))
                publish((String) key, data.get(key), records.get(key));
            return true;
        } catch (Throwable error) {
            Xp.log(TAG, "snapshot_reconcile_failed " + error.getClass().getSimpleName());
            return false;
        }
    }
    static boolean trusted(BroadcastReceiver receiver, Context ctx, String pkg) {
        try { return pkg.equals(receiver.getSentFromPackage())
                && receiver.getSentFromUid() == ctx.getPackageManager().getPackageUid(pkg, 0); }
        catch (Exception e) { return false; }
    }
    private static synchronized void publish(String key, Object data, Object record) throws Exception {
        if (key == null || key.length() > 512) return;
        if (data == null || record == null) { remove(key); return; }
        // User-dismissed capsules can stay in the native map with isHide=true.
        // They are absent from the phone UI and must not be replayed to the watch.
        if (Boolean.TRUE.equals(Xp.getObjectField(record, "isHide"))) { remove(key); return; }
        int user = (Integer) Xp.getObjectField(record, "userId");
        if (user != android.os.Process.myUid() / 100000) return;
        String pkg = (String) Xp.getObjectField(record, "pkg");
        if (HonorCardFilter.music(key, pkg, "")) { remove(key); return; }
        if (pkg == null || pkg.equals(HEALTH) || pkg.equals("dev.ohealth.bridge")) return;
        Object extra = Xp.callMethod(data, "getExtraData");
        Object status = extra == null ? null : Xp.callMethod(extra, "getStatusBarData");
        if (status != null && HonorTransitDisplay.BUSINESS.equals(Xp.callMethod(status, "getBusinessName"))) {
            remove(key); return; // The authenticated Amap channel already supplies this card to the watch.
        }
        String title = text(Xp.callMethod(data, "getMainText"));
        String main = join(Xp.callMethod(data, "getMainContent"));
        String sub = join(Xp.callMethod(data, "getSubContent"));
        String subText = status == null ? "" : text(Xp.callMethod(status, "getSubText"));
        if (title.isEmpty()) title = main;
        if (title.isEmpty() && "MediaCard".equals(key)) title = text(Xp.getObjectField(record, "musicSongInfo"));
        HonorRemoteContent remote = HonorRemoteContent.read(context,
                Xp.callMethod(data, "getMainContentRemoteViews"), Xp.callMethod(data, "getSubContentRemoteViews"));
        LinkedHashSet<String> details = new LinkedHashSet<>();
        for (String item : new String[]{main.equals(title) ? "" : main, sub, subText}) if (!item.isEmpty()) details.add(item);
        for (String item : remote.texts) if (!item.equals(title)) details.add(item);
        if (title.isEmpty() && !details.isEmpty()) { title = details.iterator().next(); details.remove(title); }
        String body = text(android.text.TextUtils.join(" · ", details));
        if (title.isEmpty() && status != null) title = text(Xp.callMethod(status, "getBusinessName"));
        // Images-only capsules cannot be represented faithfully as text cards.
        if (title.isEmpty() && body.isEmpty()) { remove(key); return; }
        String business = status == null ? "" : text(Xp.callMethod(status, "getBusinessName"));
        if (HonorCardFilter.music(key, pkg, business) || HonorCardFilter.placeholder(title, body)
                || (AmapRouteSource.AMAP_PACKAGE.equals(pkg) && HonorCardFilter.bareDistance(title, body))) {
            remove(key); return;
        }
        byte[] picture = remote.image;
        if (picture == null) {
            try { picture = FluidNotificationContent.iconPng(context, (Icon) Xp.callMethod(data, "getFirstIcon")); }
            catch (Throwable ignored) {}
        }
        if (picture == null) {
            try { picture = FluidNotificationContent.drawableToPng((Drawable) Xp.getObjectField(record, "primaryDrawable")); }
            catch (Throwable ignored) {}
        }
        Bundle event = new Bundle(); event.putString("op", "upsert");
        if (picture != null && picture.length <= HonorRemoteContent.MAX_IMAGE_BYTES) event.putByteArray("picture", picture); event.putString("key", key);
        event.putString("pkg", pkg); event.putString("title", title); event.putString("body", body);
        event.putInt("progress", remote.progress);
        event.putString("business", business);
        event.putLong("emittedAt", SystemClock.elapsedRealtime());
        if (status != null && Boolean.TRUE.equals(Xp.callMethod(status, "isCountDown"))
                && !Boolean.TRUE.equals(Xp.callMethod(status, "isTimePause"))) {
            long elapsedTarget = (Long) Xp.callMethod(status, "getStartTime");
            if (elapsedTarget > SystemClock.elapsedRealtime())
                event.putLong("deadline", System.currentTimeMillis() + elapsedTarget - SystemClock.elapsedRealtime());
        }
        if (latest.size() >= 64 && !latest.containsKey(key)) return;
        String signature = pkg + "|" + title + "|" + body + "|" + remote.progress + "|" + event.getLong("deadline", 0) + "|" + Arrays.hashCode(picture);
        latest.put(key, event);
        if (!signature.equals(contentSignatures.put(key, signature))) {
            send(event);
            Xp.log(TAG, "upsert keyHash=" + key.hashCode() + " pkg=" + pkg + " remoteTexts=" + remote.texts.size()
                    + " progress=" + remote.progress);
        }
    }
    private static synchronized void remove(String key) {
        latest.remove(key); contentSignatures.remove(key); Bundle event = new Bundle(); event.putString("op", "remove");
        event.putString("key", key); send(event);
    }
    private static void send(Bundle data) {
        if (context == null) return;
        context.sendBroadcast(new Intent(ACTION).setPackage(HEALTH).putExtras(data), null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
    }
    static String text(Object value) {
        String s = value instanceof CharSequence ? value.toString().trim() : "";
        return s.length() > 512 ? s.substring(0, 512) : s;
    }
    private static String join(Object value) {
        if (!(value instanceof String[])) return "";
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (String s : (String[]) value) { String t = text(s); if (!t.isEmpty()) values.add(t); }
        return text(android.text.TextUtils.join(" · ", values));
    }
}
