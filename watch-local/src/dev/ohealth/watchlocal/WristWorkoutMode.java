package dev.ohealth.watchlocal;

import android.content.ContentResolver;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.function.Consumer;

/** Tracks the selected firmware workout and the independent system session state. */
final class WristWorkoutMode extends ContentObserver {
    static final String PACKAGE = "com.heytap.wearable.sports";
    private static final String IN_SPORT = "heytap_in_sport";
    private static final String TITLE = PACKAGE + ":id/tv_sport_type";
    private static final long START_WINDOW_MS = 30_000;
    private final ContentResolver settings;
    private final Consumer<WristWorkoutProfile> changed;
    private WristWorkoutProfile prepared = WristWorkoutProfile.NORMAL, active = WristWorkoutProfile.NORMAL;
    private long preparedAt;
    private boolean started, tracking;

    WristWorkoutMode(ContentResolver settings, Handler handler, Consumer<WristWorkoutProfile> changed) {
        super(handler);
        this.settings = settings;
        this.changed = changed;
    }

    void track(boolean enabled) {
        if (enabled == tracking) return;
        tracking = enabled;
        if (enabled) {
            settings.registerContentObserver(Settings.Global.getUriFor(IN_SPORT), false, this);
            onChange(false);
        } else {
            settings.unregisterContentObserver(this);
            started = false;
            preparedAt = 0;
            update(WristWorkoutProfile.NORMAL);
        }
    }

    @Override public void onChange(boolean selfChange) {
        if (!tracking) return;
        boolean inSport = Settings.Global.getInt(settings, IN_SPORT, 0) == 1;
        if (started == inSport) return;
        started = inSport;
        long age = SystemClock.elapsedRealtime() - preparedAt;
        update(inSport && preparedAt != 0 && age <= START_WINDOW_MS ? prepared : WristWorkoutProfile.NORMAL);
        preparedAt = 0;
    }

    void inspect(AccessibilityNodeInfo root) {
        if (!tracking || root == null || root.getPackageName() == null || !PACKAGE.contentEquals(root.getPackageName())) return;
        for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByViewId(TITLE)) {
            if (!node.isVisibleToUser()) continue;
            CharSequence title = node.getContentDescription();
            WristWorkoutProfile profile = WristWorkoutProfile.named(title == null ? node.getText() : title);
            if (Settings.Global.getInt(settings, IN_SPORT, 0) == 1) {
                started = true;
                if (active == WristWorkoutProfile.NORMAL) update(profile);
            } else {
                prepared = profile;
                preparedAt = SystemClock.elapsedRealtime();
            }
            return;
        }
    }

    private void update(WristWorkoutProfile next) {
        if (next == active) return;
        active = next;
        changed.accept(next);
    }
}
