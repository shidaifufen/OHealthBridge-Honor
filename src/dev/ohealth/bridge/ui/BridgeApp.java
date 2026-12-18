package dev.ohealth.bridge.ui;

import android.app.Application;
import android.os.Build;
import android.util.Log;

import dev.ohealth.bridge.wechat.WeChatConnectionService;

/**
 * 模块自身的 Application。
 *
 * 现代 libxposed 框架通过 {@code <applicationId>.XposedService} 这个 ContentProvider
 * 把 {@code XposedService} 的 Binder 送进模块进程，模块侧用它写入远端 SharedPreferences。
 * 监听器注册得越早越好，否则保存设置时可能还拿不到 service。
 */
public class BridgeApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        RemoteSettings.install();
        // Android package visibility: grant only this relay URI to the known Health package.
        // The provider still verifies the Binder UID and package for every call.
        try { grantUriPermission("com.heytap.health", android.net.Uri.parse("content://dev.ohealth.bridge.health.mijia/relay"),
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (RuntimeException ignored) { /* Health may not be installed on this device. */ }

    }
}
