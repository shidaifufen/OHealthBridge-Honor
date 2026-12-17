package dev.ohealth.bridge.fluid;

import java.util.Locale;
import java.util.regex.Pattern;

/** Content-only rules shared by native capsules and notification fallback. */
public final class HonorCardFilter {
    private static final Pattern PACKAGE = Pattern.compile("[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z][a-zA-Z0-9_]*){2,}(?:[ .·…]*|正在运行|运行中)?");
    private static final Pattern DISTANCE_ONLY = Pattern.compile(
            "(?i)[↑⬆\\s·]*(?:直行|继续直行)?\\s*[0-9]+(?:\\.[0-9]+)?\\s*(?:公里|千米|米|km|m)\\s*(?:直行|继续直行)?[↑⬆\\s·]*");
    /** Packages that currently hold a live system media session. Generic: any player counts. */
    private static volatile java.util.Set<String> liveMediaPackages = java.util.Collections.emptySet();

    public static void setLiveMedia(java.util.Set<String> packages) {
        liveMediaPackages = packages == null ? java.util.Collections.emptySet() : packages;
    }

    static boolean music(String key, String pkg, String business) {
        if ("MediaCard".equals(key)) return true;
        if (pkg != null && liveMediaPackages.contains(pkg)) return true;
        String b = clean(business).toLowerCase(Locale.ROOT);
        if (b.equals("music") || b.equals("media") || b.equals("音乐") || b.equals("音乐播放")) return true;
        return "com.apple.android.music".equals(pkg) || "com.netease.cloudmusic".equals(pkg)
                || "com.tencent.qqmusic".equals(pkg) || "com.spotify.music".equals(pkg)
                || "com.kugou.android".equals(pkg) || "cn.kuwo.player".equals(pkg);
    }
    static boolean placeholder(String title, String body) {
        String t = clean(title), b = clean(body);
        if (transientStatus(t) && (b.isEmpty() || transientStatus(b) || PACKAGE.matcher(b).matches())) return true;
        if (t.isEmpty()) return b.isEmpty() || PACKAGE.matcher(b).matches();
        return PACKAGE.matcher(t).matches() && (b.isEmpty() || b.equals(t)
                || b.equals("音乐运行中") || b.equals("正在播放") || PACKAGE.matcher(b).matches());
    }
    private static boolean transientStatus(String s) {
        return s.matches("(?:生成失败|加载失败|识别失败|请求失败|网络异常|正在生成|生成中|加载中|请稍候|更多资讯内容)[。.！!…\\s]*");
    }
    static boolean bareDistance(String title, String body) {
        String t = clean(title), b = clean(body);
        if (t.equals(b)) b = "";
        return DISTANCE_ONLY.matcher((t + " " + b).trim()).matches();
    }
    private static String clean(String s) { return s == null ? "" : s.trim(); }
}
