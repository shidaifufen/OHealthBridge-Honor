package dev.ohealth.bridge.ui;

import android.app.Application;

/** Receives the settings service for editions without the legacy Health voice adapter. */
public final class EditionApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        RemoteSettings.install();
    }
}
