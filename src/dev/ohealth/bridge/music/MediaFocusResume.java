package dev.ohealth.bridge.music;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.Application;
import android.app.BroadcastOptions;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.ohealth.bridge.Config;
import dev.ohealth.bridge.HookEntry;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Returns audio focus to a music session interrupted by a scoped video app. */
public final class MediaFocusResume {
    private static final String TAG = "OHealthBridge.Music";
    private static final String ACTIVITY = "dev.ohealth.bridge.VIDEO_ACTIVITY";
    private static final String RELEASE = "dev.ohealth.bridge.VIDEO_RELEASE_FOCUS";
    private static final ComponentName LISTENER = new ComponentName(HookEntry.TARGET_PKG,
            "com.heytap.health.watch.commonnotification.HeytapNotificationListenerService");
    private static boolean sourceInstalled;
    private static boolean receiverInstalled;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final MediaSessionManager sessions;
    private final AudioManager audio;
    private String foreground = "";
    private MediaSession.Token interrupted;
    private int generation;
    private MediaController observedMusic;
    private boolean observedPlaying;
    private long lastPauseAt;
    private final MediaController.Callback musicCallback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) {
            updateObservedState(state);
        }

        @Override public void onSessionDestroyed() {
            observedMusic = null;
            observedPlaying = false;
            lastPauseAt = 0;
            observeMusic(controllers());
        }
    };

    private MediaFocusResume(Context context) {
        this.context = context;
        sessions = context.getSystemService(MediaSessionManager.class);
        audio = context.getSystemService(AudioManager.class);
    }

    public static boolean supports(String pkg) {
        return "com.ss.android.ugc.aweme".equals(pkg) || "tv.danmaku.bili".equals(pkg);
    }

    private static boolean supportedDevice() {
        return Build.VERSION.SDK_INT >= 34 && "HONOR".equalsIgnoreCase(Build.MANUFACTURER);
    }

    public static synchronized void installSource(String pkg) {
        if (sourceInstalled || !supportedDevice()) return;
        VideoFocus source = new VideoFocus();
        sourceInstalled = Xp.hookMethod(Application.class, "attachBaseContext",
                new Class<?>[]{Context.class}, new Xp.MethodHook() {
            @Override protected Object after(XposedInterface.Chain chain, Object result) {
                Application app = (Application) chain.getThisObject();
                if (pkg.equals(app.getPackageName())) source.attach(app);
                return result;
            }
        });
        if (sourceInstalled) source.observeFocusRequests();
    }

    private static boolean trusted(BroadcastReceiver receiver, Context context, String pkg) {
        if (!pkg.equals(receiver.getSentFromPackage()) || receiver.getSentFromUid() < 0) return false;
        try {
            context.getSystemService(AppOpsManager.class).checkPackage(receiver.getSentFromUid(), pkg);
            return true;
        } catch (RuntimeException e) { return false; }
    }

    private static void send(Context context, Intent intent) {
        context.sendBroadcast(intent.putExtra("at", SystemClock.elapsedRealtime()), null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
    }

    private static boolean fresh(Intent intent) {
        long age = SystemClock.elapsedRealtime() - intent.getLongExtra("at", 0);
        return age >= 0 && age <= 3000;
    }

    public static synchronized void installReceiver(Context context) {
        if (receiverInstalled || context == null || !supportedDevice()) return;
        MediaFocusResume resume = new MediaFocusResume(context);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                String pkg = getSentFromPackage();
                if (ACTIVITY.equals(intent.getAction()) && supports(pkg) && fresh(intent) && trusted(this, ctx, pkg))
                    resume.foregroundChanged(pkg, intent.getBooleanExtra("foreground", false));
            }
        }, new IntentFilter(ACTIVITY), Context.RECEIVER_EXPORTED);
        receiverInstalled = true;
        try {
            resume.sessions.addOnActiveSessionsChangedListener(resume::observeMusic, LISTENER, resume.main);
            resume.main.post(() -> resume.observeMusic(resume.controllers()));
        } catch (RuntimeException e) {
            Xp.log(TAG, "video focus session observation unavailable " + e.getClass().getSimpleName());
        }
        Xp.log(TAG, "video focus receiver ready");
    }

    private List<MediaController> controllers() {
        try { return sessions.getActiveSessions(LISTENER); }
        catch (RuntimeException e) {
            Xp.log(TAG, "video focus cannot read active sessions");
            return Collections.emptyList();
        }
    }

    private boolean enabled() {
        return Config.get().enabled && Config.get().musicControl;
    }

    private static boolean isMusic(MediaController controller) {
        if (supports(controller.getPackageName())) return false;
        MediaMetadata metadata = controller.getMetadata();
        return metadata != null && (metadata.getText(MediaMetadata.METADATA_KEY_ARTIST) != null
                || metadata.getText(MediaMetadata.METADATA_KEY_ALBUM) != null);
    }

    private void observeMusic(List<MediaController> list) {
        for (MediaController controller : list) {
            if (!isMusic(controller) || !playing(controller.getPlaybackState())) continue;
            if (observedMusic != null && observedMusic.getSessionToken().equals(controller.getSessionToken())) {
                return;
            }
            if (observedMusic != null) observedMusic.unregisterCallback(musicCallback);
            observedMusic = controller;
            observedPlaying = true;
            lastPauseAt = 0;
            controller.registerCallback(musicCallback, main);
            return;
        }
    }

    private void updateObservedState(PlaybackState state) {
        boolean nowPlaying = playing(state);
        if (observedPlaying && !nowPlaying) {
            long now = SystemClock.elapsedRealtime();
            long changed = state == null ? 0 : state.getLastPositionUpdateTime();
            lastPauseAt = state != null && state.getState() == PlaybackState.STATE_PAUSED
                    && changed > 0 && changed <= now ? changed : 0;
        }
        if (nowPlaying) lastPauseAt = 0;
        observedPlaying = nowPlaying;
    }

    private void foregroundChanged(String pkg, boolean entered) {
        if (!enabled()) {
            interrupted = null;
            foreground = "";
            generation++;
            return;
        }
        if (entered) {
            if (foreground.equals(pkg)) return;
            foreground = pkg;
            generation++;
            interrupted = null;
            List<MediaController> active = controllers();
            observeMusic(active);
            for (MediaController controller : active) {
                if (isMusic(controller) && playing(controller.getPlaybackState())) {
                    interrupted = controller.getSessionToken();
                    break;
                }
            }
            // A cold start can steal focus before the lifecycle broadcast reaches Health.
            if (interrupted == null && observedMusic != null) {
                MediaSession.Token token = observedMusic.getSessionToken();
                MediaController paused = pausedMusic(active, token);
                if (paused != null) {
                    updateObservedState(paused.getPlaybackState());
                    if (lastPauseAt > 0 && SystemClock.elapsedRealtime() - lastPauseAt <= 750) {
                        interrupted = token;
                    }
                }
            }
            Xp.log(TAG, "video foreground pkg=" + pkg + " captured=" + (interrupted != null));
            return;
        }
        if (!foreground.equals(pkg)) return;
        foreground = "";
        Xp.log(TAG, "video background pkg=" + pkg + " captured=" + (interrupted != null));
        if (interrupted == null) return;
        MediaSession.Token previous = interrupted;
        int currentGeneration = ++generation;
        main.postDelayed(() -> releaseAndResume(pkg, previous, currentGeneration), 250);
    }

    private boolean canRestore(int expectedGeneration) {
        if (!enabled() || generation != expectedGeneration || !foreground.isEmpty()) return false;
        if (audio.getMode() != AudioManager.MODE_NORMAL) return false;
        if (!context.getSystemService(PowerManager.class).isInteractive()) return false;
        if (context.getSystemService(KeyguardManager.class).isDeviceLocked()) return false;
        return true;
    }

    private void releaseAndResume(String pkg, MediaSession.Token previous, int expectedGeneration) {
        if (!canRestore(expectedGeneration)) { if (generation == expectedGeneration) interrupted = null; return; }
        interrupted = null;
        List<MediaController> controllers = controllers();
        if (pausedMusic(controllers, previous) == null) return;
        for (MediaController controller : controllers) {
            PlaybackState playback = controller.getPlaybackState();
            if (playing(playback) && !pkg.equals(controller.getPackageName())) return;
        }
        for (MediaController controller : controllers) {
            PlaybackState playback = controller.getPlaybackState();
            if (pkg.equals(controller.getPackageName()) && playing(playback)
                    && (playback.getActions() & (PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)) != 0) {
                controller.getTransportControls().pause();
            }
        }
        send(context, new Intent(RELEASE).setPackage(pkg));
        main.postDelayed(() -> restore(previous, expectedGeneration, 0), 400);
    }

    private void restore(MediaSession.Token previous, int expectedGeneration, int attempt) {
        if (!canRestore(expectedGeneration)) return;
        List<MediaController> controllers = controllers();
        MediaController paused = pausedMusic(controllers, previous);
        if (paused == null) return;
        boolean playing = audio.isMusicActive();
        for (MediaController controller : controllers) playing |= playing(controller.getPlaybackState());
        if (playing) {
            if (attempt < 3) main.postDelayed(() -> restore(previous, expectedGeneration, attempt + 1), 400);
            else Xp.log(TAG, "video session still holds playback, music resume abandoned");
        } else {
            paused.getTransportControls().play();
            Xp.log(TAG, "video focus released, previous session play requested");
        }
    }

    private static boolean playing(PlaybackState playback) {
        return playback != null && (playback.getState() == PlaybackState.STATE_PLAYING
                || playback.getState() == PlaybackState.STATE_BUFFERING);
    }

    private static MediaController pausedMusic(List<MediaController> controllers, MediaSession.Token previous) {
        for (MediaController controller : controllers) {
            if (!previous.equals(controller.getSessionToken())) continue;
            PlaybackState playback = controller.getPlaybackState();
            if (playback != null && playback.getState() == PlaybackState.STATE_PAUSED
                    && (playback.getActions() & (PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE)) != 0)
                return controller;
        }
        return null;
    }

    private static final class VideoFocus implements Application.ActivityLifecycleCallbacks {
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Map<Object, AudioManager> requests = new HashMap<>();
        private final Set<Activity> visible = new HashSet<>();
        private Application app;
        private boolean foreground;
        private final Runnable leave = () -> {
            if (foreground && visible.isEmpty()) {
                foreground = false;
                publish(false);
            }
        };

        void attach(Application application) {
            if (app != null) return;
            app = application;
            app.registerActivityLifecycleCallbacks(this);
            Xp.log(TAG, "video focus source ready pkg=" + app.getPackageName());
            app.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (RELEASE.equals(intent.getAction()) && fresh(intent) && !foreground && visible.isEmpty()
                            && trusted(this, context, HookEntry.TARGET_PKG)) release();
                }
            }, new IntentFilter(RELEASE), Context.RECEIVER_EXPORTED);
        }

        void observeFocusRequests() {
            observe("requestAudioFocus", true, AudioFocusRequest.class);
            observe("abandonAudioFocusRequest", false, AudioFocusRequest.class);
            observe("requestAudioFocus", true, AudioManager.OnAudioFocusChangeListener.class, int.class, int.class);
            observe("abandonAudioFocus", false, AudioManager.OnAudioFocusChangeListener.class);
        }

        private void observe(String method, boolean grant, Class<?>... parameters) {
            Xp.hookMethod(AudioManager.class, method, parameters, new Xp.MethodHook() {
                @Override protected Object after(XposedInterface.Chain chain, Object result) {
                    if (!Integer.valueOf(AudioManager.AUDIOFOCUS_REQUEST_GRANTED).equals(result)) return result;
                    if (grant && parameters.length == 3 && !Integer.valueOf(AudioManager.STREAM_MUSIC).equals(chain.getArg(1)))
                        return result;
                    AudioManager manager = (AudioManager) chain.getThisObject();
                    Object key = chain.getArg(0) == null ? manager : chain.getArg(0);
                    synchronized (requests) {
                        if (grant) requests.put(key, manager);
                        else requests.remove(key);
                    }
                    return result;
                }
            });
        }

        private void release() {
            Map<Object, AudioManager> snapshot;
            synchronized (requests) { snapshot = new HashMap<>(requests); }
            for (Map.Entry<Object, AudioManager> entry : snapshot.entrySet()) {
                Object key = entry.getKey();
                AudioManager manager = entry.getValue();
                try {
                    if (key instanceof AudioFocusRequest) {
                        AudioFocusRequest request = (AudioFocusRequest) key;
                        int usage = request.getAudioAttributes().getUsage();
                        if (usage == android.media.AudioAttributes.USAGE_MEDIA
                                || usage == android.media.AudioAttributes.USAGE_GAME) manager.abandonAudioFocusRequest(request);
                    } else {
                        manager.abandonAudioFocus(key == manager ? null : (AudioManager.OnAudioFocusChangeListener) key);
                    }
                } catch (RuntimeException e) { Xp.log(TAG, "video focus abandon failed"); }
            }
        }

        private void publish(boolean isForeground) {
            send(app, new Intent(ACTIVITY).setPackage(HookEntry.TARGET_PKG).putExtra("foreground", isForeground));
        }

        private void enter(Activity activity) {
            visible.add(activity);
            main.removeCallbacks(leave);
            if (!foreground) { foreground = true; publish(true); }
        }

        @Override public void onActivityPreCreated(Activity activity, Bundle state) {
            enter(activity);
        }

        @Override public void onActivityPreStarted(Activity activity) {
            enter(activity);
        }

        @Override public void onActivityStopped(Activity activity) {
            if (!activity.isInPictureInPictureMode()) remove(activity);
        }

        private void remove(Activity activity) {
            if (visible.remove(activity) && visible.isEmpty()) {
                main.postDelayed(leave, activity.isChangingConfigurations() ? 800 : 350);
            }
        }

        @Override public void onActivityCreated(Activity a, Bundle state) {}
        @Override public void onActivityStarted(Activity a) {}
        @Override public void onActivityResumed(Activity a) {}
        @Override public void onActivityPaused(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, Bundle state) {}
        @Override public void onActivityDestroyed(Activity a) { remove(a); }
    }
}
