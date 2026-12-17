package dev.ohealth.watchlocal;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public final class WristGestureActivity extends WatchPage {
    static final String EXTRA_SUFFIX = "gesture_suffix";

    private SharedPreferences prefs;
    private TextView serviceStatus, conflictStatus;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences(WristMotion.PREFS, MODE_PRIVATE);
        LinearLayout root = page("手腕手势");
        LinearLayout controls = card(root);
        toggle(controls, "手势控制", WristGestureService.ENABLED, false);
        serviceStatus = body(controls, "");
        toggle(controls, "免触屏模式", WristGestureService.HANDS_FREE, false);
        toggle(controls, "手势响应提示", WristGestureService.SHOW_INDICATOR, true);
        body(controls, "表盘上翻腕进通知中心，下翻腕进控制中心。下甩腕切换左右翻页。其他页面下甩开启或退出焦点，双指轻点确认蓝框。横晃一次返回，连续两次打开应用列表。表盘双指轻点可进入正在播放的手机音乐。");

        LinearLayout gestures = card(root);
        for (Gesture gesture : Gesture.values()) {
            action(gestures, gestureName(gesture) + " ›", () -> startActivity(
                    new Intent(this, WristGestureDetailActivity.class)
                            .putExtra(EXTRA_SUFFIX, WristGestureRules.suffix(gesture))));
        }

        LinearLayout system = card(root);
        action(system, "无障碍设置 ›", this::openAccessibility);
        action(system, "系统手势设置 ›", () -> {
            try {
                startActivity(new Intent().setClassName("com.android.settings",
                        "com.android.settings.heytap.gesture.GestureMainActivity"));
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, "请打开「系统设置 → 辅助功能 → 手势」",
                        Toast.LENGTH_SHORT).show();
            }
        });
        conflictStatus = body(system, "");
    }

    private void toggle(LinearLayout parent, String title, String key, boolean defaultValue) {
        Switch view = new Switch(this);
        view.setText(title);
        view.setTextSize(14);
        view.setMinHeight(dp(44));
        view.setChecked(prefs.getBoolean(key, defaultValue));
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        view.setOnCheckedChangeListener((v, enabled) -> {
            prefs.edit().putBoolean(key, enabled).apply();
            refreshStatus();
            if (enabled && !WristGestureService.ready()) openAccessibility();
        });
    }

    private void openAccessibility() {
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    @Override protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void refreshStatus() {
        boolean ready = WristGestureService.ready();
        serviceStatus.setText(ready ? "无障碍服务已连接" : "请在无障碍设置启用手腕手势控制");
        serviceStatus.setTextColor(ready ? 0xFF89D79A : 0xFFFFAD67);
        conflictStatus.setText(nativeConflictSummary());
    }

    private String nativeConflictSummary() {
        if (Settings.System.getInt(getContentResolver(), "heytap_gesture_enable", 0) != 1)
            return "原生手势已关闭";
        List<String> taken = new ArrayList<>();
        if (Settings.System.getInt(getContentResolver(), "heytap_music_gesture_enable", 0) == 1)
            taken.add("音乐");
        if (Settings.System.getInt(getContentResolver(), "heytap_call_gesture_enable", 0) == 1)
            taken.add("来电");
        if (Settings.System.getInt(getContentResolver(), "heytap_alarm_gesture_enable", 0) == 1)
            taken.add("闹钟");
        return taken.isEmpty() ? "原生手势无已知冲突" : "系统手势已用于" + String.join("、", taken);
    }

    static String gestureName(Gesture g) {
        switch (g) {
            case FLICK_DOWN: return "向下甩腕";
            case FLIP: return "上翻腕";
            case FLIP_DOWN: return "下翻腕";
            case PINCH: return "双指轻点";
            default: return "双向横晃";
        }
    }
}
