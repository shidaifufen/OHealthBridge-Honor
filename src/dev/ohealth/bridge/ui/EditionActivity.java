package dev.ohealth.bridge.ui;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import dev.ohealth.bridge.mijia.MijiaDirect;

/** Launcher for the phone editions that expose a subset of the full settings. */
public class EditionActivity extends Activity {
    protected boolean forwarding() { return false; }
    protected boolean mijia() { return true; }

    public static class Forwarding extends EditionActivity {
        @Override protected boolean forwarding() { return true; }
        @Override protected boolean mijia() { return false; }
    }

    public static final class Combined extends Forwarding {
        @Override protected boolean mijia() { return true; }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int inset = Miuix.dp(this, 24);
        page.setPadding(inset, inset, inset, inset);
        scroll.addView(page);
        setContentView(scroll);
        if (forwarding()) showForwarding(page);
        if (mijia()) {
            text(page, "米家语音与设备中心", 21);
            text(page, "在荣耀上通过 YOYO 或设备中心操作米家设备。需要 Root、LSPosed 和已登录的米家直连。"
                    + "家居指令可能改变设备状态。配对手表可另装米家语音桥。", 15);
            Button open = Miuix.button(this, "打开米家直连");
            page.addView(open);
            open.setOnClickListener(view -> MijiaDirect.open(this));
        }
    }

    private void showForwarding(LinearLayout page) {
        text(page, "荣耀转发", 21);
        text(page, "通过 OPPO 健康把 MagicOS 胶囊及导航发到已配对手表。"
                + "系统更新后需要复测卡片和导航。导航双振可另装两端导航提醒。", 15);
        SharedPreferences prefs = getSharedPreferences(CameraSettings.PREFS, MODE_PRIVATE);
        Switch fluid = toggle(page, "胶囊与导航转发", prefs.getBoolean("edition_fluid_enabled",
                prefs.getBoolean("fluid_enabled", true)));
        Switch watch = toggle(page, "设备中心手表卡", prefs.getBoolean("edition_watch_card_enabled",
                prefs.getBoolean("watch_card_enabled", true)));
        TextView status = text(page, "", 14);
        Button save = Miuix.button(this, "应用转发设置");
        page.addView(save);
        save.setOnClickListener(view -> {
            boolean fluidEnabled = fluid.isChecked(), watchEnabled = watch.isChecked();
            save.setEnabled(false);
            new Thread(() -> {
                boolean saved = RemoteSettings.writeForwardingFlags(fluidEnabled, watchEnabled);
                if (saved) prefs.edit().putBoolean("edition_fluid_enabled", fluidEnabled)
                        .putBoolean("edition_watch_card_enabled", watchEnabled).apply();
                runOnUiThread(() -> {
                    save.setEnabled(true);
                    status.setText(saved ? "设置已保存。重开 OPPO 健康、地图和设备中心后生效。"
                            : "未能保存。请确认 LSPosed 已启用此模块后重试。");
                });
            }, "OHealthForwardingSettings").start();
        });
        Button open = Miuix.button(this, "打开 OPPO 健康");
        page.addView(open);
        open.setOnClickListener(view -> {
            Intent launch = getPackageManager().getLaunchIntentForPackage("com.heytap.health");
            if (launch == null) status.setText("请先安装 OPPO 健康并配对手表。");
            else try { startActivity(launch); }
            catch (ActivityNotFoundException missing) { status.setText("无法打开 OPPO 健康。"); }
        });
    }

    private Switch toggle(LinearLayout page, String label, boolean enabled) {
        Switch row = new Switch(this);
        row.setText(label);
        row.setChecked(enabled);
        page.addView(row);
        return row;
    }

    private TextView text(LinearLayout page, String label, int size) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(size);
        view.setPadding(0, Miuix.dp(this, 8), 0, Miuix.dp(this, 8));
        page.addView(view);
        return view;
    }
}
