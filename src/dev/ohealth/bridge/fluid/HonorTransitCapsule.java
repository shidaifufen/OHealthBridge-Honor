package dev.ohealth.bridge.fluid;

import android.app.BroadcastOptions;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Map;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Root-module UI integration. Only fixed transit text crosses IPC; no RemoteViews, URI, or commands do. */
public final class HonorTransitCapsule {
    private static final String KEY = HonorTransitDisplay.NOTIFICATION_TAG;
    private static final String AMAP = "com.autonavi.minimap";
    private static final String SELF = "dev.ohealth.bridge";
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Object manager;
    private static Context context;
    private static long expiry;
    private static long generation;
    private static String owner;
    private static Object cards;
    private static String lastModel = "", lastCapsule = "";
    private static HonorTransitCardView content;
    private static Object cluster;
    private static RenderRequest pending;
    private static final class RenderRequest {
        final String sender, title, body; final org.json.JSONObject model; final boolean end; final long sequence;
        RenderRequest(String s, String t, String b, org.json.JSONObject m, boolean e, long q) {
            sender=s; title=t; body=b; model=m; end=e; sequence=q;
        }
    }
    private static final Runnable applyPending = new Runnable() {
        @Override public void run() {
            RenderRequest request = pending; if(request == null) return;
            try {
                if (cluster == null) {
                    try {
                        cluster = Class.forName("com.hihonor.systemui.dynamicserver.helper.DynamicCardClusterHelper", false, manager.getClass().getClassLoader())
                                .getMethod("getInstance", Context.class).invoke(null, context);
                    } catch(Exception e) { Xp.log(HonorTransitDisplay.TAG, "animation_guard_unavailable"); }
                }
                if (request.end) { pending=null;if(request.sender.equals(owner))remove();reply(request.sender,request.sequence,true);return; }
                if (cluster != null && (Boolean.TRUE.equals(call(cluster, "isCardListAnimationRunning"))
                        || Boolean.TRUE.equals(call(cluster, "isAnimating"))
                        || capsuleAnimationRunning())) {
                    main.postDelayed(this, 80); return;
                }
                pending = null;
                show(request.sender, request.title, request.body, request.model);
                long current = generation;
                main.postDelayed(() -> {
                    if (current != generation) return;
                    boolean shown = inflated();
                    if (!shown) remove();
                    reply(request.sender, request.sequence, shown);
                }, 350);
            } catch(Exception e) {
                pending=null; Xp.log(HonorTransitDisplay.TAG, "renderer_failed " + e.getClass().getSimpleName());
                remove(); reply(request.sender, request.sequence, false);
            }
        }
    };
    private static final Runnable expire = () -> remove();

    private static boolean capsuleAnimationRunning() {
        // The card window may finish before the status-bar capsule finishes shrinking.
        // Keep both views untouched until the native capsule's own animators settle.
        try {
            Object layout = Xp.getObjectField(cluster, "mHnDynamicCapsuleSetLayout");
            return layout != null && (Boolean.TRUE.equals(call(layout, "isAnimStarted"))
                    || Boolean.TRUE.equals(call(layout, "isCollapseAnimRunning"))
                    || Boolean.TRUE.equals(call(layout, "isOldAndNewCapsuleAnimRunning")));
        } catch (Exception ignored) { return false; }
    }

    private HonorTransitCapsule() {}
    public static void install(ClassLoader loader) {
        if (!android.os.Build.MANUFACTURER.equalsIgnoreCase("HONOR")) return;
        installContentAnimationGuard(loader);
        try {
            Class<?> type = Class.forName("com.hihonor.systemui.dynamicserver.manager.CapsuleManager", false, loader);
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                Xp.getInterface().hook(constructor).intercept(new Xp.MethodHook() {
                    @Override protected Object after(XposedInterface.Chain chain, Object result) {
                        try {
                            Context ctx = (Context) Xp.getObjectField(chain.getThisObject(), "mContext");
                            register(ctx, chain.getThisObject());
                        } catch (Exception e) { Xp.log(HonorTransitDisplay.TAG, "renderer_registration_failed"); }
                        return result;
                    }
                });
            }
            Xp.log(HonorTransitDisplay.TAG, "renderer_hook_installed");
        } catch (Exception e) { Xp.log(HonorTransitDisplay.TAG, "renderer_unavailable " + e.getClass().getSimpleName()); }
    }
    private static void installContentAnimationGuard(ClassLoader loader) {
        try {
            Class<?> view = Class.forName("com.hihonor.systemui.dynamicserver.view.DynamicCardView", false, loader);
            Xp.hookMethod(view, "dispatchContentAnimEvent", new Class<?>[]{int.class}, new Xp.MethodHook() {
                @Override protected Object before(XposedInterface.Chain chain) {
                    // HONOR resets the card content alpha at dismiss-end while its surface
                    // can survive for one more frame. Hide only our content before that reset.
                    if (Integer.valueOf(2).equals(chain.getArg(0))) setOwnContentVisible(chain.getThisObject(), false);
                    return PROCEED;
                }
            });
            Xp.hookMethod(view, "startContentAnimIfNeed", new Class<?>[]{boolean.class}, new Xp.MethodHook() {
                @Override protected Object before(XposedInterface.Chain chain) {
                    if (Boolean.TRUE.equals(chain.getArg(0))) setOwnContentVisible(chain.getThisObject(), true);
                    return PROCEED;
                }
            });
        } catch (Exception e) { Xp.log(HonorTransitDisplay.TAG, "content_animation_guard_unavailable"); }
    }
    private static void setOwnContentVisible(Object view, boolean visible) {
        try {
            Object record = Xp.getObjectField(view, "mDynamicCardRecord");
            if (record == null || !KEY.equals(Xp.getObjectField(record, "key"))) return;
            Object ownContent = Xp.getObjectField(record, "contentView");
            if (ownContent instanceof HonorTransitCardView) {
                int visibility = visible ? android.view.View.VISIBLE : android.view.View.INVISIBLE;
                ((HonorTransitCardView) ownContent).setVisibility(visibility);
                // Retire the native background with our content; its alpha is reset too.
                // INVISIBLE preserves measurement for the next native expansion.
                ((android.view.View) view).setVisibility(visibility);
            }
        } catch (Exception e) { Xp.log(HonorTransitDisplay.TAG, "content_animation_guard_failed"); }
    }
    private static synchronized void register(Context ctx, Object target) {
        manager = target;
        if (context != null) return;
        context = ctx.getApplicationContext();
        context.registerReceiver(new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
            if(!TrackrSource.ENDED.equals(i.getAction())||!HonorCapsuleSource.trusted(this,c,"com.heytap.health"))return;
            main.post(()->{if(pending!=null&&TrackrSource.PACKAGE.equals(pending.sender))pending=null;if(TrackrSource.PACKAGE.equals(owner))remove();});
        }},new IntentFilter(TrackrSource.ENDED),Context.RECEIVER_EXPORTED);
        context.registerReceiver(new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
            if(!AmapSceneSource.ENDED.equals(i.getAction())||!HonorCapsuleSource.trusted(this,c,"com.heytap.health"))return;
            main.post(()->{if(pending!=null&&AMAP.equals(pending.sender))pending=null;if(AMAP.equals(owner))remove();});
        }},new IntentFilter(AmapSceneSource.ENDED),Context.RECEIVER_EXPORTED);
        context.sendBroadcast(new Intent(TrackrSource.CHECK).setPackage("com.heytap.health"),null,
                android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent event) {
                if (!HonorTransitDisplay.ACTION.equals(event.getAction())) return;
                String sender = getSentFromPackage();
                if ((!AMAP.equals(sender) && !SELF.equals(sender) && !TrackrSource.PACKAGE.equals(sender)) || !HonorCapsuleSource.trusted(this, ctx, sender)) return;
                String title = event.getStringExtra("title"), body = event.getStringExtra("body");
                org.json.JSONObject model=TransitPresentation.validate(event.getStringExtra("presentation"));
                if (title == null || body == null || title.length() > 120 || body.length() > 120) return;
                boolean end = event.getBooleanExtra("end", false);
                long sequence = event.getLongExtra("sequence", -1);
                if (sequence < 1) return;
                main.post(() -> {
                    if (SELF.equals(sender) && AMAP.equals(owner)) return;
                    if (!end && title.isEmpty()) return;
                    pending = new RenderRequest(sender, title, body, model, end, sequence);
                    main.removeCallbacks(applyPending); main.post(applyPending);
                });
            }
        }, new IntentFilter(HonorTransitDisplay.ACTION), Context.RECEIVER_EXPORTED);
        Xp.log(HonorTransitDisplay.TAG, "renderer_ready");
    }
    private static void reply(String sender, long sequence, boolean ok) {
        context.sendBroadcast(new Intent(HonorTransitDisplay.ACK).setPackage(sender)
                .putExtra("sequence", sequence).putExtra("ok", ok), null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
    }
    private static boolean inflated() {
        Map<?, ?> records = (Map<?, ?>) Xp.getObjectField(manager, "mCapsuleRecordMap");
        Object record = records == null ? null : records.get(KEY);
        return record != null && (Xp.getObjectField(record, "capsuleView") != null
                || Xp.getObjectField(record, "coloredCapsuleView") != null);
    }
    private static void show(String sender, String title, String body, org.json.JSONObject model) throws Exception {
        generation++;
        ClassLoader loader = manager.getClass().getClassLoader();
        Object capsule = Class.forName("com.hihonor.android.app.CapsuleData", false, loader).getConstructor().newInstance();
        String compact = TransitPresentation.compactTitle(model, title);
        call(capsule, "setMainText", compact);
        call(capsule, "setMainContent", (Object) new String[]{compact});
        call(capsule, "setSubContent", (Object) new String[]{model == null ? body : compact});
        call(capsule, "setStatusBarTemplate", "image_text");
        Context app = context.createPackageContext(sender, 0);
        int iconId = app.getApplicationInfo().icon;
        if (iconId != 0) call(capsule, "setFirstIcon", Icon.createWithResource(app, iconId));
        Object status = Class.forName("com.hihonor.android.app.CapsuleData$StatusBarData", false, loader).getConstructor().newInstance();
        call(status, "setBusinessName", HonorTransitDisplay.BUSINESS);
        call(status, "setSubText", model == null ? body : compact);
        call(status, "setCapsuleType", 1);
        call(status, "setClickOpenActivity", model == null);
        call(status, "setTextChangeNeedAnim", false);
        Object extra = Class.forName("com.hihonor.android.app.CapsuleData$ExtraData", false, loader).getConstructor().newInstance();
        call(extra, "setStatusBarData", status); call(capsule, "setExtraData", extra);
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(sender);
        PendingIntent click = launch == null ? null : PendingIntent.getActivity(context, 0x4f485452, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Drawable icon = context.getPackageManager().getApplicationIcon(sender);
        Map<?, ?> records = (Map<?, ?>) Xp.getObjectField(manager, "mCapsuleRecordMap");
        int user = android.os.Process.myUid() / 100000;
        String capsuleSignature = sender + "|" + compact + "|" + (model == null ? body : "");
        if (!capsuleSignature.equals(lastCapsule) || !records.containsKey(KEY)) {
            if (records.containsKey(KEY)) call(manager, "onDynamicCapsuleDataUpdate",
                    KEY, sender, capsule, false, click, true, icon, user, "", false);
            else call(manager, "onDynamicCapsuleDataAdd", KEY, sender, sender, capsule,
                    false, 1, click, true, icon, new Bundle(), 33, HonorTransitDisplay.BUSINESS, user, "", false);
            lastCapsule = capsuleSignature;
        }
        if (model != null) {
            if(cards==null)cards=Class.forName("com.hihonor.systemui.dynamicserver.manager.HeadsupCardManager",false,loader)
                    .getMethod("getHeadsupCardManager",Context.class).invoke(null,context);
            String encoded = model.toString();
            if (!encoded.equals(lastModel)) {
                Object factory = Xp.getObjectField(cards, "mHeadsupCardFactory");
                Map<Object,Object> cardRecords = (Map<Object,Object>) Xp.getObjectField(cards, "mHeadsupMap");
                Object record = cardRecords.get(KEY);
                boolean added = record == null;
                if (content == null) content = new HonorTransitCardView(context, model,HonorTransitCapsule::collapseForExternalActivity);
                else content.update(model);
                if (added) {
                    record = call(factory, "createLocalCardRecord", content, KEY, true, false, false,
                            sender, click, model.optInt("color", 0xff2692ee));
                    field(record, "serviceName", HonorTransitDisplay.BUSINESS);
                    field(record, "isShowInImmersive", true);
                    cardRecords.put(KEY, record);
                } else {
                    call(factory, "updateLocalCardRecord", content, record, true, click);
                }
                for (Object listener : (Iterable<?>) Xp.getObjectField(cards, "mListeners"))
                    call(listener, added ? "onHeadsupCardAdded" : "onHeadsupCardChanged", record, true);
                lastModel = encoded;
            }
            Object capsuleRecord = records.get(KEY);
            if (capsuleRecord != null) {
                field(capsuleRecord, "isClickOpenActivity", false);
                Xp.log(HonorTransitDisplay.TAG, "native_card_bound clickOpen="
                        + Xp.getObjectField(capsuleRecord, "isClickOpenActivity"));
            }
            Xp.log(HonorTransitDisplay.TAG,"native_expanded_card_submitted");
        }
        owner = sender;
        expiry = android.os.SystemClock.elapsedRealtime() + (SELF.equals(sender) ? 10_000 : AmapTransitSession.TIMEOUT);
        main.removeCallbacks(expire); main.postDelayed(expire, Math.max(1, expiry - android.os.SystemClock.elapsedRealtime()));
        Xp.log(HonorTransitDisplay.TAG, "native_capsule_submitted demo=" + SELF.equals(sender));
    }
    private static void remove() {
        generation++;
        main.removeCallbacks(expire);
        if (manager == null || owner == null) return;
        try { if(cards!=null)call(cards,"onCardRemove",KEY); call(manager, "onDynamicCapsuleDataRemove", KEY, false); }
        catch (Exception e) { Xp.log(HonorTransitDisplay.TAG, "renderer_remove_failed"); }
        owner = null; lastModel = ""; lastCapsule = ""; content = null;
    }
    private static void collapseForExternalActivity(){
        try{
            if(cluster==null)cluster=Class.forName("com.hihonor.systemui.dynamicserver.helper.DynamicCardClusterHelper",false,manager.getClass().getClassLoader())
                    .getMethod("getInstance",Context.class).invoke(null,context);
            Object top=call(cluster,"getTopDynamicCardRecord");
            if(top!=null&&KEY.equals(Xp.getObjectField(top,"key")))call(cluster,"dismissCardsWindow",true,true);
        }catch(Exception e){Xp.log(HonorTransitDisplay.TAG,"external_activity_collapse_failed "+e.getClass().getSimpleName());}
    }
    private static void field(Object target, String name, Object value) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try { java.lang.reflect.Field f = type.getDeclaredField(name); f.setAccessible(true); f.set(target, value); return; }
            catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }
    private static Object call(Object object, String name, Object... args) throws Exception {
        for (Method m : object.getClass().getMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != args.length) continue;
            m.setAccessible(true); return m.invoke(object, args);
        }
        throw new NoSuchMethodException(name);
    }
}
