package dev.ohealth.bridge.music;

import android.media.MediaMetadata;
import android.text.TextUtils;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;

import dev.ohealth.bridge.Config;
import dev.ohealth.bridge.HookEntry;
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
            String signature = apk.length() + ":" + apk.lastModified() + ":4";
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
                Method updateLyrics = resolveMethod(bridge, targets, loader, "lyrics");
                if (updateLyrics != null && create != null && hasLyricTitle(create)) {
                    installLyrics(framework, updateLyrics);
                }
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
                String pkg = (String) chain.getArg(0);
                // Prevent music apps from ever entering the blacklist in the first place.
                // This is more robust than removing them after-the-fact because Health may call
                // parse() multiple times after our initial clear.
                if (pkg != null && MUSIC_ALLOWLIST.contains(pkg)) {
                    Xp.log(TAG, "music blacklist blocked for allowlisted pkg=" + pkg);
                    return null;
                }
                Object result = chain.proceed();
                // After any parse call, also evict video blockers and currently-playing sessions.
                Object value = field.get(chain.getThisObject());
                if (value instanceof Set) {
                    refreshLiveMedia();
                    ((Set<?>) value).removeAll(VIDEO_BLOCKERS);
                    ((Set<?>) value).removeAll(MUSIC_ALLOWLIST);
                    ((Set<?>) value).removeAll(liveMedia);
                }
                return result;
            });
        } catch (Throwable error) {
            Xp.log(TAG, "music blacklist hooks unavailable", error);
        }
    }

    private static void installPresenter(XposedInterface framework, Method create) {
        boolean hideLyrics = hasLyricTitle(create) && !Config.get().watchMusicLyrics;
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
                        if (hideLyrics) {
                            args[3] = null;
                            args[4] = null;
                        }
                        return chain.proceed(args);
                    }
                });
    }

    private static boolean hasLyricTitle(Method create) {
        Class<?>[] types = create.getParameterTypes();
        return types.length == 5 && types[3] == String.class && !types[4].isPrimitive()
                && types[4].getName().startsWith("com.heytap.health.watch.music.control.");
    }

    private static void installLyrics(XposedInterface framework, Method updateLyrics) {
        boolean enabled = Config.get().watchMusicLyrics;
        framework.hook(updateLyrics).intercept(chain -> {
            MediaMetadata metadata = (MediaMetadata) chain.getArg(0);
            MediaMetadata lyrics = enabled ? WatchLyrics.forHealth(metadata) : null;
            return lyrics == metadata ? chain.proceed()
                    : chain.proceed(new Object[] {lyrics, chain.getArg(1)});
        });
        Xp.log(TAG, "watch lyrics adapter enabled=" + enabled);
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
        try {
            org.luckypray.dexkit.result.MethodData lyrics = pick(bridge,
                    org.luckypray.dexkit.query.matchers.MethodMatcher.create()
                            .usingStrings("lyricInfo", "MCS_Wrapper", "parse empty lrc lines")
                            .paramTypes("android.media.MediaMetadata", "boolean").returnType("boolean"),
                    "lyrics");
            if (lyrics != null) result.setProperty("lyrics", lyrics.getDescriptor());
        } catch (RuntimeException error) {
            Xp.log(TAG, "watch lyrics target unavailable", error);
        }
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

    // Video apps that are known to block Health's music channel by being added to its blacklist.
    // We remove only these packages rather than clearing the entire set, so other entries
    // the user or Health itself added for legitimate reasons are preserved.
    private static final java.util.Set<String> VIDEO_BLOCKERS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.ss.android.ugc.aweme",   // 抖音
            "tv.danmaku.bili",             // 哔哩哔哩
            "com.duowan.kiwi",
            "com.bilibili.app.blue",
            "com.bilibili.app.in",
            "com.coloros.video",
            "com.android.chrome",
            "com.smile.gifmaker",
            "com.kuaishou.nebula"
    ));

    // Music apps that must never appear in Health's blacklist regardless of what Health originally
    // puts there. Apple Music and other non-OPPO players may end up blacklisted on some builds.
    private static final java.util.Set<String> MUSIC_ALLOWLIST = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.apple.android.music",    // Apple Music
            "com.netease.cloudmusic",     // 网易云音乐
            "com.tencent.qqmusic",        // QQ音乐
            "com.kugou.android",          // 酷狗音乐
            "cn.kuwo.player",             // 酷我音乐
            "com.spotify.music"           // Spotify
    ));

    /** Packages holding an active media session right now; refreshed whenever Health rebuilds its blacklist. */
    private static volatile java.util.Set<String> liveMedia = java.util.Collections.emptySet();

    private static void refreshLiveMedia() {
        try {
            android.content.Context ctx = dev.ohealth.bridge.Targets.appContext();
            if (ctx == null) return;
            android.media.session.MediaSessionManager sessions =
                    ctx.getSystemService(android.media.session.MediaSessionManager.class);
            if (sessions == null) return;
            android.content.ComponentName listener = new android.content.ComponentName(
                    HookEntry.TARGET_PKG,
                    "com.heytap.health.watch.commonnotification.HeytapNotificationListenerService");
            java.util.Set<String> playing = new java.util.HashSet<>();
            for (android.media.session.MediaController controller : sessions.getActiveSessions(listener)) {
                android.media.session.PlaybackState state = controller.getPlaybackState();
                if (state == null) continue;
                int s = state.getState();
                if (s == android.media.session.PlaybackState.STATE_PLAYING
                        || s == android.media.session.PlaybackState.STATE_BUFFERING
                        || s == android.media.session.PlaybackState.STATE_PAUSED) {
                    playing.add(controller.getPackageName());
                }
            }
            liveMedia = playing;
            dev.ohealth.bridge.fluid.HonorCardFilter.setLiveMedia(playing);
        } catch (Throwable t) {
            Xp.log(TAG, "live media refresh unavailable " + t.getClass().getSimpleName());
        }
    }

    private static void clearKnownBlacklist(Object value, boolean noArgConstructor) {
        if (!(value instanceof Set)) {
            return;
        }
        @SuppressWarnings("unchecked")
        Set<Object> set = (Set<Object>) value;
        refreshLiveMedia();
        // Always remove video-app entries that block the music channel.
        set.removeAll(VIDEO_BLOCKERS);
        // Additionally ensure known music apps are never blacklisted.
        set.removeAll(MUSIC_ALLOWLIST);
        // Generic rule: whatever is actually holding a media session right now is exempt too,
        // so any player the user launches gets its watch music controls without a module update.
        set.removeAll(liveMedia);
    }
}
