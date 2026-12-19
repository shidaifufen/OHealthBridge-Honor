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
        toggle(controls, "微信来电快捷手势", WristGestureService.CALL_GESTURES, true);
        body(controls, "微信来电接管页中，双指轻触接听，横晃一个来回拒接。关闭后按单项绑定处理。");
        toggle(controls, "免触屏模式", WristGestureService.HANDS_FREE, false);
        body(controls, "免触屏使用固定动作。自定义页面绑定请关闭此模式后使用。蓝框内双指优先确认，部分固件仍会同时切歌。");
        toggle(controls, "手势响应提示", WristGestureService.SHOW_INDICATOR, true);
        toggle(controls, "跟随系统运动", WristGestureService.AUTO_WORKOUT, true);
        body(controls, "开始骑行、跑步、健走或游泳后自动选用识别参数。运动结束后自动恢复。");
        toggle(controls, "手动骑行抗颠簸", WristGestureService.CYCLING, false);
        body(controls, "系统没有识别到运动项目时，仍可手动使用骑行参数。");
        toggle(controls, "反转上下翻腕动作", WristGestureService.REVERSE_FLIPS, false);
        body(controls, "交换上翻腕与下翻腕的绑定。校准仍按实际手腕方向录入。");
        toggle(controls, "应用内双指轻触看上一页", WristGestureService.PINCH_SWIPE_DOWN, false);
        body(controls, "默认向上滑，查看下一页。此开关只反转普通应用的翻页方向。卡片和通知向上翻页，有蓝框时轻触确认。");
        body(controls, "音乐页进入焦点后，临时屏蔽系统双指切歌，退出焦点或服务恢复时还原原设置。");
        toggle(controls, "抬腕恢复手势", WristGestureService.RAISE_WAKE, true);
        body(controls, "跟随系统抬腕亮屏，在低功耗表盘上恢复手势识别。睡眠模式和勿扰期间暂停。");
        if (WristWakeActivity.selected(this)) {
            body(controls, "双指轻触唤醒 Android 已绑定。低功耗表盘轻触一次后即可翻腕。亮屏后再轻触打开流体云，卡片页轻触看下一页。");
            body(controls, "可在系统手势设置的表盘快捷启动中更换此绑定。");
        } else {
            toggle(controls, "原生双指轻触唤醒", WristGestureService.PINCH_WAKE, true);
            body(controls, "收到系统双指事件时唤醒手表。部分低功耗表盘仅响应原生快捷启动。");
        }
        toggle(controls, "仅佩戴时响应", WristGestureService.WORN_ONLY, true);
        body(controls, "关闭后，手表不在手腕上也会响应手势，适合放在桌上或固定支架使用。");
        body(controls, "表盘上翻腕进通知中心，下翻腕进控制中心。在表盘或卡片页下甩腕可原地切换左右翻页与上下滑。其他页面下甩开启或退出焦点。横晃一次返回，连续两次打开应用列表。");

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
