package dev.ohealth.bridge.mijia;

import android.app.KeyguardManager;
import android.content.Context;
import android.net.Uri;
import android.os.*;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Routes only final watch ASR that the original MijiaDirect matcher accepts. */
public final class WatchMijiaBridge {
    private static final String TAG = "OHealthBridge.WatchMijia";
    private static final String BASE = "com.heytap.health.voiceassistant.";
    private static final ExecutorService jobs = Executors.newSingleThreadExecutor();
    private static final ThreadLocal<Boolean> localReply = new ThreadLocal<>();
    private static final Map<String, Long> handled = new HashMap<>();
    private static boolean installed, senderInstalled;
    private static final java.util.concurrent.atomic.AtomicBoolean providerChecked=new java.util.concurrent.atomic.AtomicBoolean();
    private static ClassLoader loader;
    private static volatile String ownedSession;
    private static volatile long ownedAt;
    private static Object sender;
    private static Method send;
    private static int serviceId;
    private static final Set<Integer> commandsSeen = Collections.synchronizedSet(new HashSet<>());

    public static synchronized void install(ClassLoader cl) {
        if (installed) return;
        loader = cl;
        try {
            Class<?> event = type("com.oplus.wearable.linkservice.sdk.common.MessageEvent");
            Class<?> receiver = type(BASE + "VoiceAssistantMessageReceiver");
            Xp.hookMethod(receiver, "onMessageReceived", new Class<?>[]{String.class, event}, new Xp.MethodHook() {
                @Override protected Object before(XposedInterface.Chain chain) {
                    try {
                        int cmd = (Integer)Xp.callMethod(chain.getArg(1), "getCommandId");
                        if (cmd == 4) ownedSession = null;
                        if (commandsSeen.add(cmd)) Xp.log(TAG, "watch voice channel seen cmd=" + cmd);
                        installSender();
                    } catch (Throwable e) { Xp.log(TAG, "voice channel unavailable: " + e.getClass().getSimpleName()); }
                    return PROCEED;
                }
            });
            boolean old = hookAsr("HOldAsrResult"), modern = hookAsr("HNewAsrResult");
            installed = true;
            Xp.log(TAG, "final ASR hooks old=" + old + " modern=" + modern);
        } catch (Throwable e) { Xp.log(TAG, "watch voice adapter unavailable", e); }
    }
    private static Class<?> type(String name) throws ClassNotFoundException { return Class.forName(name, false, loader); }
    private static boolean hookAsr(String name) {
        try {
            return Xp.hookMethod(type(BASE + "speech.operation." + name), "process", new Class<?>[0], new Xp.MethodHook() {
                @Override protected Object before(XposedInterface.Chain chain) {
                    try {
                        Object apiCallback = ((AtomicReference<?>)Xp.getStaticObjectField(type(BASE + "speech.n"), "o")).get();
                        if (apiCallback != null) return PROCEED; // Not a watch assistant conversation.
                        Object directive = Xp.callMethod(chain.getThisObject(), "getDirective");
                        Object payload = directive == null ? null : Xp.callMethod(directive, "getPayload");
                        if (payload == null) return PROCEED;
                        Object finalType = Xp.getStaticObjectField(type("com.heytap.speech.engine.connect.core.manager.g"), "TYPE_FINAL");
                        if (!Objects.equals(finalType, Xp.callMethod(payload, "getType"))) return PROCEED;
                        String text = (String)Xp.callMethod(payload, "getContent");
                        Xp.log(TAG, "watch final transcript available chars=" + (text == null ? 0 : text.length()));
                        route(text);
                    } catch (Throwable e) { Xp.log(TAG, "final ASR skipped: " + e.getClass().getSimpleName()); }
                    return PROCEED; // Keep the original transcript visible on the watch.
                }
            });
        } catch (Throwable e) { return false; }
    }
    private static synchronized void installSender() throws Exception {
        if (senderInstalled) return;
        Object target = dev.ohealth.bridge.Targets.primaryMessageApi();
        if(target==null)throw new IllegalStateException("primary message API unavailable");
        Class<?> event = type("com.oplus.wearable.linkservice.sdk.common.MessageEvent");
        Method method = Xp.findMethodExact(target.getClass(), "d", event);
        serviceId = (Integer)Xp.getStaticObjectField(type(BASE + "proto.VAProto$VoiceAssistant"), "S_VA_ID_VALUE");
        buildReply("接口检查"); // Validate native serialization without sending a card or executing a command.
        Xp.hookMethod(method, new Xp.MethodHook() {
            @Override protected Object before(XposedInterface.Chain chain) {
                if (Boolean.TRUE.equals(localReply.get()) || !ownsCurrent()) return PROCEED;
                Object message = chain.getArg(0);
                int service = (Integer)Xp.callMethod(message, "getServiceId");
                int command = (Integer)Xp.callMethod(message, "getCommandId");
                // Preserve audio/connection control; replace only cloud UI answers for our matched turn.
                return service == serviceId && (command == 3 || command == 9) ? null : PROCEED;
            }
        });
        sender = target; send = method; senderInstalled = true;
        Xp.log(TAG, "authenticated native watch reply channel ready");
        checkProvider(context());
    }
    /** One read-only check per main-process lifetime, also reused by the native voice channel. */
    public static void checkProvider(Context ctx) {
        if(ctx==null||!dev.ohealth.bridge.Config.get().enabled||!providerChecked.compareAndSet(false,true))return;
        jobs.execute(() -> {
            try {
                Bundle result = query(ctx, "你好", true);
                Xp.log(TAG, "Health provider match-only ready=" + (result != null && result.containsKey("matched") && !result.containsKey("error")));
            } catch (Throwable e) { Xp.log(TAG, "Health provider fixed greeting check failed",e); }
        });
    }
    private static String session() {
        try { return String.valueOf(Xp.getStaticObjectField(type(BASE + "h"), "i")); }
        catch (Exception e) { return ""; }
    }
    private static boolean ownsCurrent() { return ownedSession != null && ownedSession.equals(session()) && SystemClock.elapsedRealtime() - ownedAt < 8000; }
    private static Context context() {
        try { return (Context)Xp.callStaticMethod(type("android.app.ActivityThread"), "currentApplication"); }
        catch (Exception e) { return null; }
    }
    private static Bundle query(Context ctx, String text, boolean matchOnly) {
        Bundle extras = new Bundle(); extras.putString("query", text); extras.putBoolean("matchOnly", matchOnly);
        // Module process declares Mijia visibility and is already an authorized original-provider caller.
        return ctx.getContentResolver().call(Uri.parse("content://dev.ohealth.bridge.health.mijia"), "voice", null, extras);
    }
    private static void route(String text) throws Exception {
        if (!dev.ohealth.bridge.Config.get().enabled) return;
        if (!senderInstalled || text == null || text.trim().isEmpty() || text.length() > 256) return;
        final Context ctx = context(); if (ctx == null) return;
        final String current = session(); if (current.isEmpty() || "null".equals(current)) return;
        final String command = text.trim(), key = current + "|" + command;
        synchronized (handled) {
            long now = SystemClock.elapsedRealtime(); handled.entrySet().removeIf(e -> now - e.getValue() > 8000);
            if (handled.containsKey(key)) return;
        }
        Future<Bundle> probe = jobs.submit(() -> query(ctx, command, true));
        Bundle match;
        try { match = probe.get(500, TimeUnit.MILLISECONDS); }
        catch (Exception e) { probe.cancel(true); Xp.log(TAG, "matcher unavailable"); return; }
        if (match == null || !match.getBoolean("matched", false)) return;
        ownedSession = current; ownedAt = SystemClock.elapsedRealtime();
        synchronized (handled) { handled.put(key, ownedAt); }
        KeyguardManager lock = (KeyguardManager)ctx.getSystemService(Context.KEYGUARD_SERVICE);
        if (lock == null || lock.isKeyguardLocked()) { reply(current, "请先解锁手机，再执行米家指令"); return; }
        jobs.execute(() -> {
            if (!current.equals(session())) return;
            try {
                Bundle result = query(ctx, command, false);
                boolean ok = result != null && result.getBoolean("ok", false);
                String message = result == null ? "米家直连未返回结果" : result.getString("replyText", "");
                if (message == null || message.trim().isEmpty()) message = ok ? "米家指令已执行" : "米家指令执行失败，请检查米家直连";
                Xp.log(TAG, "watch command returned ok=" + ok);
                reply(current, message);
            } catch (Throwable e) { reply(current, "米家执行失败，请检查登录与网络"); }
        });
    }
    private static void reply(String current, String message) {
        if (!current.equals(session())) return;
        try {
            Object event = buildReply(message);
            localReply.set(true);
            try { send.invoke(sender, event); } finally { localReply.remove(); }
            Xp.log(TAG, "watch result card submitted");
        } catch (Throwable e) { ownedSession = null; Xp.log(TAG, "watch result channel failed", e); }
    }
    private static Object buildReply(String message) throws Exception {
            // Construct the same Template.TextCard directive that Health's HTextCard forwards.
            Object payload = type("com.heytap.speech.engine.protocol.directive.template.TextCard").getConstructor().newInstance();
            Xp.callMethod(payload, "setContent", message.substring(0, Math.min(message.length(), 512)));
            Object directive = type("com.heytap.speech.engine.protocol.directive.Directive").getConstructor().newInstance();
            Object header = Xp.callMethod(directive, "getHeader");
            Xp.callMethod(header, "setId", UUID.randomUUID().toString());
            Xp.callMethod(header, "setNamespace", "Template"); Xp.callMethod(header, "setName", "TextCard");
            Xp.callMethod(header, "setVersion", "2.0"); Xp.callMethod(directive, "setPayload", payload);
            String json = (String)Xp.callStaticMethod(type("com.heytap.health.base.text.d"), "e", directive);
            Object builder = Xp.callStaticMethod(type(BASE + "proto.VAProto$BreenoDirectives"), "newBuilder");
            Xp.callMethod(builder, "setText", json); Xp.callMethod(builder, "setIsMicOn", false);
            byte[] bytes = (byte[])Xp.callMethod(Xp.callMethod(builder, "build"), "toByteArray");
            return type("com.oplus.wearable.linkservice.sdk.common.MessageEvent").getConstructor(int.class, int.class, byte[].class).newInstance(serviceId, 9, bytes);
    }
}
