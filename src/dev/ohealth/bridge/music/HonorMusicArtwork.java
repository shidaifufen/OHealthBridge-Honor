package dev.ohealth.bridge.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;

import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Apple Music 7 can publish only HTTPS artwork. Let MagicOS crop and tint the loaded cover. */
public final class HonorMusicArtwork {
    private static final String TAG = "OHealthBridge.MusicArt";
    private static final String APPLE = "com.apple.android.music";
    private static final String BIND = "addOrUpdateCapsuleForMedia";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor();
    private static final LruCache<String, Icon> CACHE = new LruCache<>(6);
    private static volatile long generation;
    private static boolean binding;
    private static String failedUrl;
    private static long retryAt;

    public static void install(ClassLoader loader) {
        try {
            Class<?> type = Class.forName("com.android.systemui.media.HnMediaDynamicControllerImpl", false, loader);
            int hooks = Xp.hookAllMethods(type, BIND, new Xp.MethodHook() {
                @Override protected Object after(XposedInterface.Chain chain, Object result) {
                    if (binding || chain.getArgs().size() != 3) return result;
                    try {
                        Object data = chain.getArg(0);
                        long current = ++generation;
                        if (data == null || !APPLE.equals(Xp.getObjectField(data, "packageName"))) return result;
                        if (Xp.getObjectField(data, "artwork") != null) return result;
                        Request request = new Request(current, chain.getThisObject(), data, chain.getArg(1), chain.getArg(2));
                        LOADER.execute(request);
                    } catch (RuntimeException error) {
                        Xp.log(TAG, "binding skipped " + error.getClass().getSimpleName());
                    }
                    return result;
                }
            });
            Xp.log(TAG, "media capsule hooks=" + hooks);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            Xp.log(TAG, "media capsule unavailable " + error.getClass().getSimpleName());
        }
    }

    private static final class Request implements Runnable {
        final long id;
        final Object controller, data, starter, panel;

        Request(long id, Object controller, Object data, Object starter, Object panel) {
            this.id = id;
            this.controller = controller;
            this.data = data;
            this.starter = starter;
            this.panel = panel;
        }

        @Override public void run() {
            if (generation != id) return;
            try {
                Context context = (Context) Xp.getObjectField(controller, "mContext");
                MediaSession.Token token = (MediaSession.Token) Xp.getObjectField(data, "token");
                if (context == null || token == null) {
                    Xp.log(TAG, "Apple Music missing session");
                    return;
                }
                MediaController session = new MediaController(context, token);
                if (!APPLE.equals(session.getPackageName())) return;
                String url = cover(session.getMetadata());
                if (url == null || generation != id) return;
                Icon artwork = CACHE.get(url);
                if (artwork == null) {
                    if (url.equals(failedUrl) && SystemClock.elapsedRealtime() < retryAt) return;
                    failedUrl = url;
                    retryAt = SystemClock.elapsedRealtime() + 15000;
                    Bitmap bitmap = download(url);
                    if (bitmap == null) {
                        Xp.log(TAG, "Apple Music image unavailable");
                        return;
                    }
                    artwork = Icon.createWithBitmap(bitmap);
                    CACHE.put(url, artwork);
                    failedUrl = null;
                    Xp.log(TAG, "Apple Music cover loaded " + bitmap.getWidth() + "x" + bitmap.getHeight());
                }
                if (generation != id || !url.equals(cover(session.getMetadata()))) return;
                Icon ready = artwork;
                MAIN.post(() -> apply(ready));
            } catch (Exception | LinkageError error) {
                Xp.log(TAG, "cover unavailable " + error.getClass().getSimpleName());
            }
        }

        private void apply(Icon artwork) {
            if (generation != id || !Boolean.FALSE.equals(Xp.getObjectField(controller, "isRemoved"))
                    || !APPLE.equals(Xp.getObjectField(controller, "prevPackageName"))
                    || Xp.getObjectField(data, "artwork") != null) return;
            // The native renderer snapshots artwork before dispatching its drawing task.
            // Restore the shared MediaData immediately so the next song can request a new cover.
            binding = true;
            try {
                Xp.setObjectField(data, "artwork", artwork);
                if (Xp.getObjectField(data, "artwork") == artwork)
                    Xp.callMethod(controller, BIND, data, starter, panel);
            } finally {
                Xp.setObjectField(data, "artwork", null);
                binding = false;
            }
        }
    }

    private static String cover(MediaMetadata metadata) {
        if (metadata == null) return null;
        for (String key : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI}) {
            String url = metadata.getString(key);
            if (url == null || url.length() > 2048) continue;
            URI uri;
            try { uri = URI.create(url); }
            catch (IllegalArgumentException invalid) { continue; }
            String host = uri.getHost();
            if ("https".equals(uri.getScheme()) && host != null && host.matches("is[0-9]+(-ssl)?[.]mzstatic[.]com")
                    && uri.getPort() == -1 && uri.getRawUserInfo() == null && uri.getRawQuery() == null
                    && uri.getRawFragment() == null && uri.getPath().startsWith("/image/")) return url;
        }
        return null;
    }

    private static Bitmap download(String url) throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) URI.create(url).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(3500);
        connection.setReadTimeout(4000);
        try {
            int limit = 2 * 1024 * 1024;
            if (connection.getResponseCode() != 200 || connection.getContentLength() > limit) return null;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = connection.getInputStream()) {
                byte[] chunk = new byte[8192];
                int count;
                while ((count = input.read(chunk)) != -1) {
                    if (bytes.size() + count > limit) return null;
                    bytes.write(chunk, 0, count);
                }
            }
            byte[] image = bytes.toByteArray();
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(image, 0, image.length, options);
            if (options.outWidth < 1 || options.outHeight < 1
                    || options.outWidth > 4096 || options.outHeight > 4096) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 256)
                options.inSampleSize *= 2;
            return BitmapFactory.decodeByteArray(image, 0, image.length, options);
        } finally {
            connection.disconnect();
        }
    }
}
