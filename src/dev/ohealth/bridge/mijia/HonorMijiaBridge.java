package dev.ohealth.bridge.mijia;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.widget.Toast;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.*;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Local YOYO adapter for MijiaDirect 1.4.6. Uses its existing matcher, account and entitlements. */
public final class HonorMijiaBridge {
    public static final String YOYO = "com.hihonor.magicvoice";
    public static final String MIJIA = "io.github.mangi.mijiadirect";
    private static final Uri PROVIDER = Uri.parse("content://io.github.mangi.mijiadirect.provider");
    private static final String TAG = "OHealthBridge.YoyoMijia";
    private static final ExecutorService tasks = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Map<String, Long> recent = new HashMap<>();
    private static boolean installed;
    private static ClassLoader loader;

    public static synchronized void install(String pkg, ClassLoader cl, boolean healthVoice) {
        if (installed) return;
        loader = cl;
        try {
            if (MIJIA.equals(pkg)) {
                Class<?> provider = Class.forName(MIJIA + ".MijiaDirectProvider", false, cl);
                Xp.hookMethod(provider, "onCreate", new Class<?>[0], new Xp.MethodHook() {
                    @Override protected Object after(XposedInterface.Chain chain, Object result) throws Throwable {
                        try {
                        Field f = provider.getDeclaredField("I1"); f.setAccessible(true);
                        Set<Object> original = (Set<Object>) f.get(null);
                        if (original == null || !original.contains("com.heytap.speechassist"))
                            throw new IllegalStateException("Unsupported provider allowlist");
                        // 1.4.6 constructs a mutable LinkedHashSet; keep the final field and original entries.
                        if (healthVoice) original.add("com.heytap.health");
                        original.add(YOYO); original.add("dev.ohealth.bridge"); original.add("com.hihonor.controlcenter");
                        Xp.log(TAG, "provider allowlist extended for YOYO and local diagnostics");
                        } catch (Throwable e) { Xp.log(TAG, "provider adapter unavailable; original policy retained", e); }
                        return result;
                    }
                });
                Xp.hookMethod(provider, "call", new Class<?>[]{String.class, String.class, Bundle.class}, new Xp.MethodHook() {
                    @Override protected Object before(XposedInterface.Chain chain) {
                        if (!"honor_controls_roster".equals(chain.getArg(0))) return PROCEED;
                        ContentProvider instance = (ContentProvider) chain.getThisObject();
                        return HonorMijiaRoster.read(instance.getContext(), cl, instance.getCallingPackage());
                    }
                });
                installed = true; return;
            }
            if (!YOYO.equals(pkg)) return;
            Class<?> sdk = Class.forName("com.hihonor.magicvoice.phonebase.sdkframe.sdk.AiProviderProxy", false, cl);
            Xp.hookMethod(sdk, "displayInputTextImmediately", new Class<?>[]{Intent.class, boolean.class}, new Xp.MethodHook() {
                @Override protected Object before(XposedInterface.Chain chain) {
                    Intent input = (Intent) chain.getArg(0);
                    return input != null && HonorMijiaBridge.intercept(input.getStringExtra("text"), null) ? null : PROCEED;
                }
            });
            // This is the final transcript callback; partial transcripts only update the UI.
            Class<?> bottom = Class.forName("com.hihonor.magicvoice.frameworkui.component.bottom.presenter.MainBottomPresenter", false, cl);
            Class<?> payload = Class.forName("com.hihonor.aipluginengine.voiceservice.common.DisplayAsrPayload", false, cl);
            Xp.hookMethod(bottom, "handleAsrFinalResult", new Class<?>[]{payload}, new Xp.MethodHook() {
                @Override protected Object before(XposedInterface.Chain chain) {
                    Object data = chain.getArg(0);
                    if (!Boolean.TRUE.equals(Xp.callMethod(data, "isAsrFinish"))) return PROCEED;
                    return HonorMijiaBridge.intercept((String) Xp.callMethod(data, "getContent"), chain.getThisObject()) ? null : PROCEED;
                }
            });
            installed = true; Xp.log(TAG, "YOYO final transcript and typed query hooks installed");
        } catch (Throwable e) { Xp.log(TAG, "adapter unavailable", e); }
    }
    private static Context context() {
        try { return (Context) Xp.callStaticMethod(Class.forName("android.app.ActivityThread"), "currentApplication"); }
        catch (Exception e) { return null; }
    }
    private static Bundle query(Context ctx, String query, boolean matchOnly) {
        Bundle options = new Bundle(); options.putString("query", query); options.putBoolean("matchOnly", matchOnly);
        return ctx.getContentResolver().call(PROVIDER, "mijia_voice", query, options);
    }
    private static boolean intercept(String text, Object presenter) {
        if (text == null || text.trim().isEmpty() || text.length() > 256) return false;
        Context ctx = context(); if (ctx == null) return false;
        KeyguardManager keyguard = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard == null || keyguard.isKeyguardLocked()) return false;
        String command = text.trim();
        Future<Bundle> match = tasks.submit(() -> query(ctx, command, true));
        try {
            Bundle result = match.get(700, TimeUnit.MILLISECONDS);
            if (result == null || !result.getBoolean("matched", false)) return false;
        } catch (Exception e) {
            match.cancel(true); Xp.log(TAG, "matcher unavailable: " + e.getClass().getSimpleName()); return false;
        }
        synchronized (recent) {
            long now = SystemClock.elapsedRealtime();
            recent.entrySet().removeIf(e -> now - e.getValue() > 4000);
            if (recent.containsKey(command)) return true;
            recent.put(command, now);
        }
        try {
            Class<?> mgr = Class.forName("com.hihonor.magicvoice.phonebase.sdkframe.PlatformAppMgr", false, loader);
            Object sdk = Xp.getStaticObjectField(mgr, "SDK");
            Xp.callMethod(sdk, "cancelStreamResult");
            if (presenter != null) {
                Xp.setObjectField(presenter, "mRecordingFromBottomBar", false);
                Object view = Xp.callMethod(presenter, "getIBottomView");
                if (view != null) Xp.callMethod(view, "setAsrGone");
            }
        } catch (Throwable ignored) {}
        tasks.execute(() -> {
            String reply;
            try {
                Bundle result = query(ctx, command, false);
                boolean ok = result != null && result.getBoolean("ok", false);
                reply = result == null ? "米家直连未返回执行结果" : result.getString("replyText", "");
                if (reply == null || reply.trim().isEmpty()) reply = ok ? "米家指令已执行" : "米家指令执行失败，请检查米家直连";
                Xp.log(TAG, "execution returned ok=" + ok);
            } catch (Throwable e) { reply = "米家执行失败，请检查登录与网络"; Xp.log(TAG, "execution failed", e); }
            final String message = reply;
            main.post(() -> {
                Toast.makeText(ctx, message, Toast.LENGTH_LONG).show();
                try {
                    Class<?> mgr = Class.forName("com.hihonor.magicvoice.phonebase.sdkframe.PlatformAppMgr", false, loader);
                    Object sdk = Xp.getStaticObjectField(mgr, "SDK");
                    Xp.callMethod(sdk, "displayHumanMsgCard", command);
                    Xp.callMethod(sdk, "disPlayModelTipCard", message);
                    Xp.callMethod(sdk, "textToSpeak", message, new Intent());
                } catch (Throwable ignored) {}
            });
        });
        return true;
    }
}
