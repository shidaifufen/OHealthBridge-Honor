package dev.ohealth.watchlocal;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;

/** X3 launches this shortcut from its low-power face and switches to Android. */
public final class WristWakeActivity extends Activity {
    private static final String SETTING = "heytap_gesture_quick_launch_component";

    static boolean selected(Context context) {
        ComponentName target = ComponentName.unflattenFromString(
                String.valueOf(Settings.System.getString(context.getContentResolver(), SETTING)));
        return new ComponentName(context, WristWakeActivity.class).equals(target);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent launch = getIntent();
        if (Intent.ACTION_MAIN.equals(launch.getAction()) && launch.hasCategory(Intent.CATEGORY_INFO)
                && selected(this)) {
            Log.i("WatchPinchPager", "native pinch Android shortcut received");
            WristGestureService.onWakeShortcut();
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
