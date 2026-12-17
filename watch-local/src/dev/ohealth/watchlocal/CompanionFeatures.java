package dev.ohealth.watchlocal;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;

/** Capabilities registered by the installed companion APK. */
final class CompanionFeatures {
    static final int VOICE = 1, NAVIGATION = 2, GESTURES = 4, INSTALL_ENDPOINT = 8;
    private static final int ALL = VOICE | NAVIGATION | GESTURES | INSTALL_ENDPOINT;
    private static volatile int installed;

    static boolean has(Context context, int feature) {
        int mask = installed;
        if (mask == 0) {
            try {
                Bundle metadata = context.getPackageManager().getApplicationInfo(context.getPackageName(),
                        PackageManager.GET_META_DATA).metaData;
                mask = metadata == null ? ALL : metadata.getInt("dev.ohealth.watchlocal.FEATURES", ALL);
                installed = mask;
            } catch (PackageManager.NameNotFoundException error) {
                return false;
            }
        }
        return (mask & feature) != 0;
    }

    static boolean isWatch(Context context) {
        return context.getPackageManager().hasSystemFeature("android.hardware.type.watch");
    }

    private CompanionFeatures() {}
}
