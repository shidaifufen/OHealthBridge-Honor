package dev.ohealth.watchlocal;

import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** An explicit foreground receiving window using the normal Android installer. */
public final class ReceiveApkActivity extends WatchPage {
    private static final int INSTALL = 1;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable timeout = () -> stop("接收已超时，请重新开启。");
    private TextView status, start;
    private LinearLayout queue;
    private volatile WatchLanReceiver receiver;
    private volatile int generation;
    private String selected;
    private boolean receiving;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (state != null) selected = state.getString("selected");
        LinearLayout root = page("接收 APK");
        LinearLayout connection = card(root);
        status = body(connection, "");
        start = action(connection, "开启接收", this::begin);
        action(connection, "停止接收", () -> stop("接收已停止。"));
        body(connection, "两端使用同一 Wi-Fi。在手机安装页填写上面的接收地址和投送码。");
        queue = card(root);
        refresh();
        if (state == null && files().length == 0) begin();
    }

    private InetAddress wifiAddress() {
        ConnectivityManager connectivity = getSystemService(ConnectivityManager.class);
        if (connectivity == null) return null;
        for (Network network : connectivity.getAllNetworks()) {
            NetworkCapabilities caps = connectivity.getNetworkCapabilities(network);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            LinkProperties links = connectivity.getLinkProperties(network);
            if (links == null) continue;
            for (LinkAddress link : links.getLinkAddresses()) {
                InetAddress ip = link.getAddress();
                if (ip instanceof Inet4Address && ip.isSiteLocalAddress()) return ip;
            }
        }
        return null;
    }

    private void begin() {
        if (receiving) return;
        if (files().length != 0) {
            status.setText("请先安装或清除已接收的 APK。");
            return;
        }
        InetAddress address = wifiAddress();
        if (address == null) {
            status.setText("手表还没有可用的 Wi-Fi 地址。连接 Wi-Fi 后再开启接收。");
            return;
        }
        int current = ++generation;
        receiving = true;
        start.setEnabled(false);
        status.setText("正在准备接收…");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ui.postDelayed(timeout, 10 * 60_000L);
        worker.execute(() -> {
            String outcome;
            try (WatchLanReceiver listener = WatchLanReceiver.open(address)) {
                receiver = listener;
                if (current != generation) return;
                ui.post(() -> {
                    if (current != generation) return;
                    String formatted = listener.code.toUpperCase(java.util.Locale.ROOT).replaceAll("(.{8})(?!$)", "$1\n");
                    status.setText(address.getHostAddress() + ":" + listener.port() + "\n\n投送码\n" + formatted
                            + "\n\n请保持此页打开。");
                });
                listener.receive(ReceivedApkProvider.directory(this), this::isApk);
                outcome = "接收完成。请逐个点击安装。";
            } catch (SocketTimeoutException expired) {
                outcome = "连接或接收超时，请重新开启接收。";
            } catch (Exception error) {
                android.util.Log.w("WatchApkReceive", "receive ended: " + error.getClass().getSimpleName());
                outcome = error instanceof java.net.BindException ? "接收端口不可用。重新打开页面后再试。"
                        : "接收失败，请保持两端 Wi-Fi 已连接，再开启接收。";
            } finally { receiver = null; }
            String result = outcome;
            ui.post(() -> {
                if (current != generation || isDestroyed()) return;
                stop(result);
                refresh();
            });
        });
    }

    private boolean isApk(File file) {
        PackageInfo info = getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), 0);
        return info != null && info.packageName != null
                && (info.splitNames == null || info.splitNames.length == 0);
    }

    private File[] files() {
        File[] stored = ReceivedApkProvider.directory(this).listFiles();
        if (stored == null) return new File[0];
        long cutoff = System.currentTimeMillis() - 24 * 60 * 60_000L;
        return Arrays.stream(stored)
                .filter(file -> {
                    if (file.lastModified() < cutoff) {
                        file.delete();
                        return false;
                    }
                    return ReceivedApkProvider.receivedName(file.getName()) && file.isFile();
                }).sorted(Comparator.comparingLong(File::lastModified)).toArray(File[]::new);
    }

    private void refresh() {
        queue.removeAllViews();
        File[] entries = files();
        if (entries.length == 0) {
            body(queue, "尚未接收 APK。");
            return;
        }
        for (File file : entries) {
            PackageInfo apk = getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), 0);
            String label = apk == null ? "APK" : apk.packageName;
            if (apk != null && apk.versionName != null) label += "  " + apk.versionName;
            action(queue, "安装 " + label, () -> install(file));
        }
        action(queue, "清除已接收的文件", () -> new AlertDialog.Builder(this)
                .setMessage("清除这批待安装的 APK？")
                .setNegativeButton("取消", null)
                .setPositiveButton("清除", (dialog, which) -> {
                    for (File file : files()) discard(file);
                    refresh();
                }).show());
    }

    @SuppressWarnings("deprecation")
    private void install(File file) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            status.setText("请允许联动桥安装未知应用，返回后再点安装。");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", getPackageName(), null)));
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                status.setText("手表未开放应用安装授权，请检查系统限制。");
            }
            return;
        }
        Uri uri = ReceivedApkProvider.uri(file);
        Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true);
        install.setClipData(ClipData.newRawUri("APK", uri));
        try {
            selected = file.getName();
            startActivityForResult(install, INSTALL);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            selected = null;
            status.setText("此固件没有可用的系统安装页面，或禁止从联动桥安装。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != INSTALL || !ReceivedApkProvider.receivedName(selected)) return;
        File file = new File(ReceivedApkProvider.directory(this), selected);
        selected = null;
        if (result == RESULT_OK) {
            discard(file);
            status.setText("系统确认安装成功。");
        } else {
            revokeUriPermission(ReceivedApkProvider.uri(file), Intent.FLAG_GRANT_READ_URI_PERMISSION);
            status.setText("安装未完成。可重新打开系统安装器检查签名、版本和空间。");
        }
        refresh();
    }

    private void discard(File file) {
        revokeUriPermission(ReceivedApkProvider.uri(file), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!file.delete() && file.exists()) status.setText("有文件未能清除。");
    }

    private void stop(String message) {
        generation++;
        receiving = false;
        ui.removeCallbacks(timeout);
        WatchLanReceiver current = receiver;
        if (current != null) try { current.close(); } catch (IOException ignored) {}
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        start.setEnabled(true);
        status.setText(message);
    }

    @Override protected void onStop() {
        if (receiving) stop("已离开接收页。重新开启即可投送。");
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("selected", selected);
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
