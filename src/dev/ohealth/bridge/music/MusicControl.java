package dev.ohealth.bridge.music;

import android.media.MediaMetadata;
import android.text.TextUtils;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;

import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Adapts Health's existing watch music path independently of SceneSense. */
public final class MusicControl {
    private static final String TAG = "OHealthBridge.Music";

    private MusicControl() {
    }


    public static void install(XposedInterface framework, ClassLoader loader,
                               android.content.pm.ApplicationInfo appInfo) {
        try {
            try {
                System.load(framework.getModuleApplicationInfo().nativeLibraryDir + "/libdexkit.so");
            } catch (Throwable loadError) {
                Xp.log(TAG, "dexkit direct load failed, trying loadLibrary");
                System.loadLibrary("dexkit");
            }
            java.io.File apk = new java.io.File(appInfo.sourceDir);
            String signature = apk.length() + ":" + apk.lastModified() + ":3";
            java.io.File cache = new java.io.File(appInfo.dataDir, "cache/ohealth_music_hooks.properties");
            java.util.Properties targets = loadTargets(cache, signature);
            try (org.luckypray.dexkit.DexKitBridge bridge =
                         org.luckypray.dexkit.DexKitBridge.create(appInfo.sourceDir)) {
                if (targets == null) {
                    targets = resolveTargets(bridge);
                    targets.setProperty("signature", signature);
                    saveTargets(cache, targets);
                    Xp.log(TAG, "music targets scanned");
                } else {
                    Xp.log(TAG, "music targets loaded from cache");
                }
                installBlacklist(framework, bridge, targets, loader);
                Method isEmpty = resolveMethod(bridge, targets, loader, "empty");
                Method create = resolveMethod(bridge, targets, loader, "create");
                if (isEmpty != null) framework.hook(isEmpty).intercept(chain ->
                        chain.getArg(0) == null ? chain.proceed() : false);
                if (create != null) installPresenter(framework, create);
                Xp.log(TAG, "music metadata hooks empty=" + (isEmpty != null) + " presenter=" + (create != null));
            }
        } catch (Throwable error) {
            Xp.log(TAG, "music hooks unavailable", error);
        }
    }

    private static void installBlacklist(XposedInterface framework,
                                         org.luckypray.dexkit.DexKitBridge bridge,
                                         java.util.Properties targets, ClassLoader loader) {
        Method parse = resolveMethod(bridge, targets, loader, "parse");
        if (parse == null || targets.getProperty("field") == null) return;
        try {
            Field field = bridge.getFieldData(targets.getProperty("field")).getFieldInstance(loader);
            field.setAccessible(true);
            String descriptor = targets.getProperty("constructor");
            Constructor<?> constructor = descriptor == null ? null
                    : bridge.getMethodData(descriptor).getConstructorInstance(loader);
            if (constructor != null) {
                final boolean noArgConstructor = constructor.getParameterTypes().length == 0;
                framework.hook(constructor).intercept(new XposedInterface.Hooker() {
                    public Object intercept(XposedInterface.Chain chain) throws Throwable {
                        Object result = chain.proceed();
                        clearKnownBlacklist(field.get(chain.getThisObject()), noArgConstructor);
                        return result;
                    }
                });
            }
            framework.hook(parse).intercept(chain -> {
                Object result = chain.proceed();
                Object value = field.get(chain.getThisObject());
                if (value instanceof Set) ((Set<?>) value).clear();
                return result;
            });
        } catch (Throwable error) {
            Xp.log(TAG, "music blacklist hooks unavailable", error);
        }
    }

    private static void installPresenter(XposedInterface framework, Method create) {
        framework.hook(create).intercept(new XposedInterface.Hooker() {
                    public Object intercept(XposedInterface.Chain chain) throws Throwable {
                        Object[] args = chain.getArgs().toArray();
                        MediaMetadata metadata = (MediaMetadata) args[0];
                        String title = metadata == null ? null
                                : metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
                        if (TextUtils.isEmpty(title) || title.trim().isEmpty()) {
                            String app = (String) args[2];
                            String pkg = (String) args[1];
                            String fallback = !TextUtils.isEmpty(app) ? app
                                    : (!TextUtils.isEmpty(pkg) ? pkg : "未知媒体");
                            MediaMetadata.Builder builder = metadata == null
                                    ? new MediaMetadata.Builder() : new MediaMetadata.Builder(metadata);
                            builder.putString(MediaMetadata.METADATA_KEY_TITLE, fallback);
                            if (metadata == null || TextUtils.isEmpty(
                                    metadata.getString(MediaMetadata.METADATA_KEY_ARTIST))) {
                                builder.putString(MediaMetadata.METADATA_KEY_ARTIST, " ");
                            }
                            args[0] = builder.build();
                        }
                        return chain.proceed(args);
                    }
                });
    }

    private static Method resolveMethod(org.luckypray.dexkit.DexKitBridge bridge,
                                        java.util.Properties targets, ClassLoader loader, String key) {
        String descriptor = targets.getProperty(key);
        if (descriptor == null) return null;
        try { return bridge.getMethodData(descriptor).getMethodInstance(loader); }
        catch (RuntimeException | ReflectiveOperationException e) {
            Xp.log(TAG, "music target unavailable " + key);
            return null;
        }
    }

    private static java.util.Properties resolveTargets(org.luckypray.dexkit.DexKitBridge bridge) {
        java.util.Properties result = new java.util.Properties();
        resolveBlacklist(bridge, result);
        org.luckypray.dexkit.result.MethodData empty = pick(bridge,
                org.luckypray.dexkit.query.matchers.MethodMatcher.create()
                        .usingStrings("android.media.metadata.TITLE", "android.media.metadata.ARTIST",
                                "android.media.metadata.ALBUM")
                        .paramTypes("android.media.MediaMetadata").returnType("boolean"), "empty");
        if (empty != null) result.setProperty("empty", empty.getDescriptor());
        org.luckypray.dexkit.result.MethodData create = findPresenter(bridge, "createPlayInfo duration: ");
        if (create == null) create = findPresenter(bridge, "MCS_SendPresenter");
        if (create != null) result.setProperty("create", create.getDescriptor());
        return result;
    }

    private static void resolveBlacklist(org.luckypray.dexkit.DexKitBridge bridge, java.util.Properties result) {
        org.luckypray.dexkit.result.MethodData parse = pick(bridge,
                org.luckypray.dexkit.query.matchers.MethodMatcher.create()
                        .usingStrings("MCS_Blacklist", "packageName")
                        .paramTypes("java.lang.String").returnType("void"), "parse");
        if (parse == null) {
            parse = pick(bridge, org.luckypray.dexkit.query.matchers.MethodMatcher.create()
                    .usingStrings("MCS_Blacklist")
                    .paramTypes("java.lang.String").returnType("void"), "parse(loose)");
        }
        if (parse == null) return;
        org.luckypray.dexkit.result.FieldData field = null;
        for (org.luckypray.dexkit.result.UsingFieldData used : parse.getUsingFields()) {
            org.luckypray.dexkit.result.FieldData candidate = used.getField();
            String type = candidate.getTypeName();
            if (parse.getDeclaredClassName().equals(candidate.getDeclaredClassName())
                    && ("java.lang.Object".equals(type) || "android.util.ArraySet".equals(type)
                    || "java.util.HashSet".equals(type) || "java.util.Set".equals(type))) {
                if (field != null && !field.equals(candidate)) {
                    Xp.log(TAG, "ambiguous music blacklist field");
                    return;
                }
                field = candidate;
            }
        }
        if (field == null) return;
        org.luckypray.dexkit.result.MethodData constructor = pick(bridge,
                org.luckypray.dexkit.query.matchers.MethodMatcher.create()
                        .declaredClass(parse.getDeclaredClassName()).name("<init>")
                        .usingStrings("sp_music_transfer"), "constructor");
        if (constructor == null) {
            constructor = pick(bridge, org.luckypray.dexkit.query.matchers.MethodMatcher.create()
                    .declaredClass(parse.getDeclaredClassName()).name("<init>")
                    .usingStrings("tv.danmaku.bili"), "constructor(fallback)");
        }
        result.setProperty("parse", parse.getDescriptor());
        result.setProperty("field", field.getDescriptor());
        if (constructor != null) result.setProperty("constructor", constructor.getDescriptor());
    }

    private static org.luckypray.dexkit.result.MethodData findPresenter(
            org.luckypray.dexkit.DexKitBridge bridge, String anchor) {
        org.luckypray.dexkit.result.MethodDataList creates = bridge.findMethod(
                org.luckypray.dexkit.query.FindMethod.create().matcher(
                        org.luckypray.dexkit.query.matchers.MethodMatcher.create()
                                .usingStrings(anchor, "android.media.metadata.TITLE")));
        org.luckypray.dexkit.result.MethodData create = null;
        for (int i = 0; i < creates.size(); i++) {
            org.luckypray.dexkit.result.MethodData candidate = creates.get(i);
            java.util.List<String> candidateParams = candidate.getParamTypeNames();
            if (candidateParams.size() >= 3
                    && "android.media.MediaMetadata".equals(candidateParams.get(0))
                    && "java.lang.String".equals(candidateParams.get(1))
                    && "java.lang.String".equals(candidateParams.get(2))) {
                if (create != null) return null;
                create = candidate;
            }
        }
        return create;
    }

    private static org.luckypray.dexkit.result.MethodData pick(
            org.luckypray.dexkit.DexKitBridge bridge,
            org.luckypray.dexkit.query.matchers.MethodMatcher matcher, String what) {
        org.luckypray.dexkit.result.MethodDataList matches = bridge.findMethod(
                org.luckypray.dexkit.query.FindMethod.create().matcher(matcher));
        if (matches.size() == 0) {
            return null;
        }
        if (matches.size() > 1) {
            Xp.log(TAG, "music " + what + " matches=" + matches.size());
            return null;
        }
        return matches.get(0);
    }

    private static java.util.Properties loadTargets(java.io.File cache, String signature) {
        java.util.Properties props = new java.util.Properties();
        try (java.io.FileInputStream input = new java.io.FileInputStream(cache)) {
            props.load(input);
            if (!signature.equals(props.getProperty("signature"))) {
                return null;
            }
            for (String key : new String[]{"parse", "field", "empty", "create"}) {
                if (TextUtils.isEmpty(props.getProperty(key))) {
                    return null;
                }
            }
            return props;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    private static void saveTargets(java.io.File cache, java.util.Properties targets) {
        java.io.File tmp = new java.io.File(cache.getParentFile(),
                cache.getName() + "." + android.os.Process.myPid() + ".tmp");
        try {
            cache.getParentFile().mkdirs();
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(tmp)) {
                targets.store(output, "Music hook targets");
            }
            if (!tmp.renameTo(cache)) {
                Xp.log(TAG, "music cache rename failed");
            }
        } catch (java.io.IOException e) {
            Xp.log(TAG, "music cache write failed");
        } finally {
            tmp.delete();
        }
    }

    private static void clearKnownBlacklist(Object value, boolean noArgConstructor) {
        if (!(value instanceof Set)) {
            return;
        }
        Set<?> set = (Set<?>) value;
        if ((noArgConstructor && !set.isEmpty()) || set.contains("tv.danmaku.bili")
                || set.contains("com.duowan.kiwi") || set.contains("com.bilibili.app.blue")
                || set.contains("com.bilibili.app.in") || set.contains("com.coloros.video")
                || set.contains("com.android.chrome") || set.contains("com.smile.gifmaker")
                || set.contains("com.kuaishou.nebula")) {
            set.clear();
        }
    }
}
