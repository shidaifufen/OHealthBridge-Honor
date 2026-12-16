package dev.ohealth.bridge.fluid;

import android.app.BroadcastOptions;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.lang.ref.WeakReference;

import dev.ohealth.bridge.Config;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** 读取高德自身派发的行程更新，保留原调用和返回值。 */
final class AmapSceneSource {
    static final String ACTION = "dev.ohealth.bridge.action.AMAP_TRIP";
    static final String ENDED = "dev.ohealth.bridge.action.AMAP_ENDED";
    static final String TAG = "OHealthBridge.AmapScene";
    static final int MAX_PAYLOAD = 65536;
    static final int TRANSIT = 103;
    static final int DRIVE = 111;
    static final int DRIVE_GLASS = 113;
    static final int FOOT_RIDE = 114;
    static final int TAXI = 201;
    static final int TAXI_V2 = 202;
    private static WeakReference<Object> transitPage = new WeakReference<>(null);
    private static WeakReference<Object> transitNavigationPage = new WeakReference<>(null);
    private static boolean transitNavigationEnded;
    private static boolean transitActive;
    private static final java.util.Set<Object> endedPages = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<Object, Boolean>());
    private static final java.util.Map<Object, java.util.Set<Integer>> pageTypes = new java.util.WeakHashMap<>();
    private static final AmapTransitSession transit = new AmapTransitSession();
    private static Handler transitWorker;
    private static boolean tickScheduled;
    private static final java.util.Set<Integer> pendingStarts=new java.util.HashSet<>();

    private static synchronized Handler worker() {
        if (transitWorker == null) {
            HandlerThread thread = new HandlerThread("OHealthTransit"); thread.start();
            transitWorker = new Handler(thread.getLooper());
        }
        return transitWorker;
    }
    private static synchronized void scheduleTick() {
        if (tickScheduled || !transit.hasCard()) return;
        tickScheduled = true;
        worker().postDelayed(() -> {
            synchronized (AmapSceneSource.class) { tickScheduled = false; }
            try {
                AmapSceneData update = transit.tick(SystemClock.elapsedRealtime());
                if (update != null) sendTransit(update, transitPage.get());
            } catch (Exception e) { Xp.log(TAG, "transit_tick_failed " + e.getClass().getSimpleName()); }
            scheduleTick();
        }, 30_000L);
    }

    private AmapSceneSource() {
    }

    static void install() {
        if (Build.VERSION.SDK_INT < 34) {
            return;
        }
        AmapLocalGuidance.install();
        AmapLocalTransitDevice.install();
        Xp.hookMethod(android.app.Service.class,"onTaskRemoved",new Class<?>[]{android.content.Intent.class},new Xp.MethodHook(){
            @Override protected Object after(XposedInterface.Chain chain,Object result){
                if(((android.app.Service)chain.getThisObject()).getPackageName().equals("com.autonavi.minimap")){
                    sendTransitEnd("task_removed");
                    try{send(AmapSceneData.end(DRIVE));send(AmapSceneData.end(FOOT_RIDE));}catch(Exception ignored){}
                }return result;
            }
        });
        boolean transitEnd = hookTransitPageDestroy();
        try {
            Class<?> wearable = Xp.findClass("com.amap.bundle.wearable.ajx.NativesModuleWearable");
            Class<?> callback = Xp.findClass("com.autonavi.minimap.ajx3.core.JsFunctionCallback");
            boolean update = hook(wearable, "sendMessage", int.class, String.class, callback);
            boolean begin = hook(wearable, "bizBeginWithData", int.class, String.class, callback, callback);
            boolean notify = hook(wearable, "sendNotify", int.class, String.class, String.class, callback);
            boolean lock = hook(wearable, "sendLockScreenMessage", int.class, int.class, String.class);
            boolean end = hook(wearable, "bizEnd", int.class);
            Class<?> cb = callback;
            boolean start = Xp.hookMethod(wearable, "bizBegin", new Class<?>[]{int.class, cb, cb}, new Xp.MethodHook() {
                @Override protected Object before(XposedInterface.Chain chain) {
                    if (((Integer) chain.getArg(0)) == TRANSIT) {
                        Object page=Xp.callMethod(chain.getThisObject(),"getContext");
                        beginTransitPage(page);
                        worker().post(transit::begin);
                    }
                    return PROCEED;
                }
            });
            Xp.log(TAG, "hooks message=" + update + " begin=" + begin + " notify=" + notify
                    + " lock=" + lock + " end=" + end + " start=" + start + " transit_destroy=" + transitEnd);
        } catch (ClassNotFoundException ignored) {
            Xp.log(TAG, "wearable_dispatch_unavailable");
        }
    }

    private static boolean hookTransitPageDestroy() {
        try {
            Class<?> context = Xp.findClass("com.autonavi.minimap.ajx3.context.AjxContext");
            return Xp.hookMethod(context, "destroy", new Class<?>[0], new Xp.MethodHook() {
                @Override
                protected Object after(XposedInterface.Chain chain, Object result) {
                    Object page = chain.getThisObject();
                    endTransitPage(page, "page_destroyed");
                    endOtherPage(page);
                    return result;
                }
            });
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    private static boolean hook(Class<?> owner, String method, Class<?>... args) {
        return Xp.hookMethod(owner, method, args, new Xp.MethodHook() {
            @Override
            protected Object before(XposedInterface.Chain chain) {
                int type = (Integer) chain.getArg(0);
                if (!AmapSceneData.supports(type)) {
                    return PROCEED;
                }
                try {
                    if("bizBeginWithData".equals(method))synchronized(AmapSceneSource.class){pendingStarts.add(type);}
                    if (type == TRANSIT || (type == DRIVE_GLASS && !"bizEnd".equals(method))) {
                        String payload = "sendLockScreenMessage".equals(method) ? (String) chain.getArg(2)
                                : "bizEnd".equals(method) || "sendNotify".equals(method) ? null : (String) chain.getArg(1);
                        if ((type == TRANSIT && !"sendNotify".equals(method)) || AmapTransitSession.isLivePayload(payload)) {
                            Object page = Xp.callMethod(chain.getThisObject(), "getContext");
                            worker().post(() -> {
                                try {
                                    if ("bizBeginWithData".equals(method)) { beginTransitPage(page);transit.begin(); }
                                    if (!"bizEnd".equals(method) && endedTransitPage(page)) {
                                        // The 113 data page is often reused separately from the navigation button page.
                                        // Keep its latest data as a preview while stopped; never render until confirmed.
                                        if(type==DRIVE_GLASS&&!Boolean.TRUE.equals(Xp.callMethod(page,"hasDestroy")))transit.accept(type,payload,SystemClock.elapsedRealtime());
                                        return;
                                    }
                                    AmapSceneData update;
                                    if ("bizEnd".equals(method)) update = transit.end();
                                    else update = transit.accept(type, payload, SystemClock.elapsedRealtime());
                                    if (update != null) sendTransit(update, page);
                                    scheduleTick();
                                } catch (Exception e) { Xp.log(TAG, "transit_update_failed " + e.getClass().getSimpleName()); }
                            });
                            return PROCEED;
                        }
                    }
                    AmapSceneData trip;
                    switch (method) {
                        case "bizEnd":
                            trip = AmapSceneData.end(type);
                            break;
                        case "sendNotify":
                            trip = AmapSceneData.fromText(type, (String) chain.getArg(1),
                                    (String) chain.getArg(2));
                            break;
                        case "sendLockScreenMessage":
                            trip = AmapSceneData.fromPayload(type, (String) chain.getArg(2));
                            break;
                        default:
                            trip = AmapSceneData.fromPayload(type, (String) chain.getArg(1));
                            break;
                    }
                    if (trip != null && type == TRANSIT) {
                        if ("sendNotify".equals(method)) {
                            trip.transitNotice = true;
                            send(trip);
                        } else sendTransit(trip, Xp.callMethod(chain.getThisObject(), "getContext"));
                    } else if (trip != null) {
                        Object page = Xp.callMethod(chain.getThisObject(), "getContext");
                        synchronized (AmapSceneSource.class) {
                            if (!trip.end && endedPages.contains(page)) return PROCEED;
                            if (page != null) pageTypes.computeIfAbsent(page, k -> new java.util.HashSet<>()).add(type);
                        }
                        send(trip);
                    }
                } catch (ReflectiveOperationException | RuntimeException e) {
                    Xp.log(TAG, "update_skipped " + e.getClass().getSimpleName());
                }
                return PROCEED;
            }
        });
    }

    static synchronized void markTransitActive() {
        transitActive = true;
    }
    private static synchronized void beginTransitPage(Object page) {
        pendingStarts.add(TRANSIT);
        endedPages.removeIf(p->isTransitPage(p)&&!Boolean.TRUE.equals(Xp.callMethod(p,"hasDestroy")));
        if(page!=null)endedPages.remove(page);
        transitNavigationEnded=false;
        transitNavigationPage=new WeakReference<>(page);
        transitPage=new WeakReference<>(page);
        transitActive=true;
    }

    static synchronized void onTransitNavigationLabel(Object page, Object text) {
        if ("结束导航".equals(text)) {
            endedPages.removeIf(p->isTransitPage(p)&&!Boolean.TRUE.equals(Xp.callMethod(p,"hasDestroy")));
            endedPages.remove(page);
            if (page != transitNavigationPage.get() || transitNavigationEnded) {
                pendingStarts.add(TRANSIT);
                transitNavigationPage = new WeakReference<>(page);
                transitNavigationEnded = false;
                Xp.log(TAG, "transit_navigation_started");
                worker().post(() -> {
                    try { AmapSceneData trip=transit.confirmNavigation(SystemClock.elapsedRealtime()); if(trip!=null)sendTransit(trip,page); scheduleTick(); }
                    catch(Exception e){Xp.log(TAG,"transit_start_failed");}
                });
            }
        } else if ("开始导航".equals(text)
                && ((page == transitNavigationPage.get() && !transitNavigationEnded) || transitActive)) {
            transitNavigationEnded = true;
            Xp.log(TAG, "transit_navigation_stopped");
            sendTransitEnd("navigation_stopped");
        }
    }

    private static synchronized void endTransitPage(Object page, String reason) {
        if (page == null) {
            return;
        }
        endedPages.add(page);
        boolean matched = page == transitPage.get()
                || page == transitNavigationPage.get()
                || (transitActive && isTransitPage(page));
        if (!matched) {
            return;
        }
        sendTransitEnd(reason);
    }

    private static boolean isTransitPage(Object page) {
        Object path = Xp.callMethod(page, "getJsPath");
        return path instanceof String && ((String) path).startsWith("path://amap_bundle_busnavi/");
    }

    private static synchronized boolean endedTransitPage(Object page) {
        return page != null && (endedPages.contains(page) || (page == transitNavigationPage.get() && transitNavigationEnded)
                || Boolean.TRUE.equals(Xp.callMethod(page, "hasDestroy")));
    }

    private static synchronized void endOtherPage(Object page) {
        java.util.Set<Integer> types = pageTypes.remove(page);
        if (types == null) return;
        for (int type : types) try { send(AmapSceneData.end(type)); }
        catch (Exception e) { Xp.log(TAG, "page_end_failed type=" + type); }
    }

    static synchronized void sendTransitEnd(String reason) {
        if (!transitActive && transitPage.get() == null && transitNavigationPage.get() == null) {
            return;
        }
        if (transitPage.get() != null) endedPages.add(transitPage.get());
        if (transitNavigationPage.get() != null) endedPages.add(transitNavigationPage.get());
        transitPage.clear();
        transitNavigationPage.clear();
        transitActive = false;
        transit.end();
        try {
            send(AmapSceneData.end(TRANSIT));
            Xp.log(TAG, "transit_page_end reason=" + reason);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Xp.log(TAG, "transit_page_end_failed " + e.getClass().getSimpleName());
        }
    }

    private static synchronized void sendTransit(AmapSceneData trip, Object page)
            throws ReflectiveOperationException {
        if (!trip.end && endedTransitPage(page)) {
            return;
        }
        send(trip);
        if (trip.end) {
            if (page != null) endedPages.add(page);
            if (transitPage.get() != null) endedPages.add(transitPage.get());
            transitPage.clear();
            transitActive = false;
        } else {
            transitActive = true;
            if (page != null && page != transitPage.get()) {
                transitPage = new WeakReference<>(page);
                Xp.log(TAG, "transit_page_bound");
            }
        }
    }

    static void send(AmapSceneData trip) throws ReflectiveOperationException {
        Class<?> thread = Class.forName("android.app.ActivityThread");
        Context context = (Context) thread.getMethod("currentApplication").invoke(null);
        if (context == null) {
            return;
        }
        trip.sourcePackage = context.getPackageName();
        if (!trip.transitNotice) {
            synchronized(AmapSceneSource.class){trip.started=!trip.end&&pendingStarts.remove(trip.type);if(trip.end)pendingStarts.remove(trip.type);}
            if (trip.type == TRANSIT) HonorTransitDisplay.update(context, trip);
        }
        Intent event = new Intent(ACTION).setPackage(Config.TARGET_PKG)
                .putExtra("type", trip.type).putExtra("end", trip.end)
                .putExtra("started",trip.started)
                .putExtra("transit_notice",trip.transitNotice)
                .putExtra("title", trip.title).putExtra("body", trip.body)
                .putExtra("meters", trip.meters).putExtra("seconds", trip.seconds)
                .putExtra("percent", trip.percent)
                .putExtra("navigation_mode", trip.navigationMode)
                .putExtra("transit_nodes", trip.transitNodes)
                .putExtra("transit_index", trip.transitIndex);
        if (TransitPresentation.validate(trip.transitPresentation) != null)
            event.putExtra("transit_presentation", trip.transitPresentation);
        if (trip.arrow != null) {
            event.putExtra("arrow", trip.arrow);
        }
        BroadcastOptions options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true);
        context.sendBroadcast(event, null, options.toBundle());
    }
}
