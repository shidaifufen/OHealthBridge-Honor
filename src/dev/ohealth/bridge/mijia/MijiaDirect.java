package dev.ohealth.bridge.mijia;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.net.Uri;

/** Opens the separately installed original application. */
public final class MijiaDirect {
    public static final String PACKAGE = "io.github.mangi.mijiadirect";
    public static final String AUTHORITY = PACKAGE + ".provider";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY);
    private static final String PROVIDER_CLASS = PACKAGE + ".MijiaDirectProvider";

    public static ContentProviderClient connect(Context context) {
        PackageManager packages = context.getPackageManager();
        String authority = AUTHORITY;
        ProviderInfo known = packages.resolveContentProvider(AUTHORITY, 0);
        if (known != null && !PACKAGE.equals(known.packageName)) return null;
        if (known == null) {
            try {
                ProviderInfo[] providers = packages.getPackageInfo(PACKAGE, PackageManager.GET_PROVIDERS).providers;
                if (providers != null) for (ProviderInfo provider : providers) {
                    if (PROVIDER_CLASS.equals(provider.name) && provider.enabled && provider.exported
                            && provider.authority != null && !provider.authority.isEmpty()) {
                        authority = provider.authority.split(";", 2)[0];
                        ProviderInfo selected = packages.resolveContentProvider(authority, 0);
                        if (selected == null || !PACKAGE.equals(selected.packageName)) return null;
                        break;
                    }
                }
            } catch (PackageManager.NameNotFoundException unavailable) {
                return null;
            }
        }
        return context.getContentResolver().acquireContentProviderClient(authority);
    }

    public static String unavailable(Context context) {
        ApplicationInfo app;
        try {
            app = context.getPackageManager().getApplicationInfo(PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException missing) {
            return "当前用户找不到米家直连。请检查是否安装在同一用户或应用空间，包名 " + PACKAGE + "。";
        }
        if (!app.enabled) return "米家直连已停用。请在手机应用设置中启用后重试。";
        if ((app.flags & ApplicationInfo.FLAG_STOPPED) != 0)
            return "米家直连处于停止状态。请打开原应用，确认登录及总开关后重试。";
        return "已安装米家直连，但当前无法取得控制接口。请打开原应用重试；若仍失败，请核对原版版本与 LSPosed 作用域。";
    }

    public static void open(Activity host) {
        Intent launch = host.getPackageManager().getLaunchIntentForPackage(PACKAGE);
        if (launch != null) {
            try {
                host.startActivity(launch);
                return;
            } catch (ActivityNotFoundException ignored) {}
        }
        new AlertDialog.Builder(host).setTitle("打开米家直连")
                .setMessage(unavailable(host))
                .setPositiveButton("知道了", null)
                .setNeutralButton("应用详情", (dialog, which) -> {
                    try { host.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", PACKAGE, null))); }
                    catch (ActivityNotFoundException ignored) {}
                }).show();
    }

    private MijiaDirect() {}
}
