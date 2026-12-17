package dev.ohealth.watchlocal;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Hand-gesture overview page.
 *
 * <p>Layout mirrors the system gesture settings style:
 * master toggle → three gesture rows (each opens its detail page) →
 * native-gesture conflict info → accessibility shortcut.
 */
public final class WristGestureActivity extends Activity {

    static final String EXTRA_SUFFIX = "gesture_suffix";
    static final String EXTRA_NAME   = "gesture_name";

    private SharedPreferences prefs;
    private TextView serviceStatus;

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences(WristMotion.PREFS, MODE_PRIVATE);

        getWindow().setStatusBarColor(0xFF0A0A0A);
        getWindow().setNavigationBarColor(0xFF0A0A0A);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0A0A0A);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(40));
        scroll.addView(root);
        setContentView(scroll);

        // ── 页面标题 ──────────────────────────────────────────────────────────
        heading(root, "手腕手势");

        // ── 总开关 & 双指翻页 ────────────────────────────────────────────────
        card(root, layout -> {
            Switch enabled = sw(layout, "启用手势控制");
            enabled.setChecked(prefs.getBoolean(WristGestureService.ENABLED, false));
            enabled.setOnCheckedChangeListener((v, on) -> {
                prefs.edit().putBoolean(WristGestureService.ENABLED, on).apply();
                refreshServiceStatus();
                if (on && !WristGestureService.ready()) openAccessibility();
            });
            serviceStatus = statusText(layout);
            divider(layout);
            Switch pinch = sw(layout, "双指互捏翻通知页");
            pinch.setChecked(prefs.getBoolean(WristGestureService.PINCH_PAGE, true));
            pinch.setOnCheckedChangeListener((v, on) -> {
                prefs.edit().putBoolean(WristGestureService.PINCH_PAGE, on).apply();
                if (on && !WristGestureService.ready()) openAccessibility();
            });
        });

        // ── 三种手势入口 ──────────────────────────────────────────────────────
        section(root, "手势动作");
        card(root, layout -> {
            gestureRow(layout, "双向横晃",  "水平晃腕两次",
                    WristGestureRules.GESTURE_SHAKE, false);
            divider(layout);
            gestureRow(layout, "向下甩腕",  "向下快速甩动一次",
                    WristGestureRules.GESTURE_FLICK, true);
            divider(layout);
            gestureRow(layout, "快速翻腕",  "掌面快速翻转",
                    WristGestureRules.GESTURE_FLIP,  false);
        });

        // ── 注意事项 ──────────────────────────────────────────────────────────
        section(root, "说明");
        card(root, layout -> {
            hint(layout, "仅亮屏时触发",
                    "手势识别在屏幕熄灭或锁屏时自动暂停，以节省电量。");
            hint(layout, "原生手势冲突检测",
                    nativeConflictSummary());
            actionRow(layout, "查看原生手势设置", () -> {
                try {
                    startActivity(new Intent().setClassName("com.android.settings",
                            "com.android.settings.heytap.gesture.GestureMainActivity"));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(this, "请从手表「设置 → 辅助功能 → 手势」打开",
                            Toast.LENGTH_SHORT).show();
                }
            });
        });

        // ── 无障碍服务 ───────────────────────────────────────────────────────
        section(root, "权限");
        card(root, layout ->
                actionRow(layout, "去无障碍设置开启服务", this::openAccessibility));
    }

    @Override protected void onResume() {
        super.onResume();
        refreshServiceStatus();
    }

    // ── 状态刷新 ──────────────────────────────────────────────────────────────

    private void refreshServiceStatus() {
        if (serviceStatus == null) return;
        boolean ready = WristGestureService.ready();
        serviceStatus.setText(ready ? "✓ 无障碍服务已连接" : "⚠ 请在无障碍设置中启用「手腕手势控制」");
        serviceStatus.setTextColor(ready ? 0xFF4CAF50 : 0xFFFF9800);
    }

    private String nativeConflictSummary() {
        android.content.ContentResolver cr = getContentResolver();
        if (Settings.System.getInt(cr, "heytap_gesture_enable", 0) != 1)
            return "原生手势总开关已关闭，无冲突。";
        List<String> taken = new ArrayList<>();
        if (Settings.System.getInt(cr, "heytap_music_gesture_enable", 0) == 1)
            taken.add("音乐页手势");
        if (Settings.System.getInt(cr, "heytap_call_gesture_enable", 0) == 1)
            taken.add("来电手势");
        if (Settings.System.getInt(cr, "heytap_alarm_gesture_enable", 0) == 1)
            taken.add("闹钟手势");
        if (taken.isEmpty()) return "当前无原生手势冲突。";
        return "已被系统占用：" + String.join("、", taken);
    }

    // ── 视图工厂 ─────────────────────────────────────────────────────────────

    /** 整行可点击的手势入口，右侧显示当前全局动作摘要 + 箭头。 */
    private void gestureRow(LinearLayout parent, String name, String desc,
                            String suffix, boolean hasDividerAbove) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackgroundResource(android.R.drawable.list_selector_background);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout textBlock = new LinearLayout(this);
        textBlock.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textBlock.setLayoutParams(tbLp);

        TextView title = new TextView(this);
        title.setText(name);
        title.setTextSize(15);
        title.setTextColor(0xFFEEEEEE);
        title.setTypeface(null, Typeface.BOLD);
        textBlock.addView(title);

        TextView sub = new TextView(this);
        sub.setText(desc);
        sub.setTextSize(12);
        sub.setTextColor(0xFF8899AA);
        textBlock.addView(sub);

        top.addView(textBlock);

        // 当前全局动作摘要（APPS 上下文）
        int stored = prefs.getInt(WristGestureRules.actionKey(WristGestureRules.APPS, suffix),
                suffix.isEmpty() ? WristGestureRules.defaultAction(WristGestureRules.APPS)
                                 : WristGestureRules.NONE);
        TextView summary = new TextView(this);
        summary.setText(actionLabel(stored));
        summary.setTextSize(13);
        summary.setTextColor(0xFF8899AA);
        summary.setPadding(dp(8), 0, dp(4), 0);
        top.addView(summary);

        // 箭头
        TextView chevron = new TextView(this);
        chevron.setText("›");
        chevron.setTextSize(18);
        chevron.setTextColor(0xFF556677);
        top.addView(chevron);

        row.addView(top);
        parent.addView(row);

        row.setOnClickListener(v -> {
            Intent i = new Intent(this, WristGestureDetailActivity.class);
            i.putExtra(EXTRA_SUFFIX, suffix);
            i.putExtra(EXTRA_NAME,   name);
            startActivity(i);
        });
    }

    private String actionLabel(int action) {
        int idx = WristGestureRules.contextIndex(action);
        return WristGestureRules.CONTEXT_ACTION_LABELS[idx];
    }

    private void heading(LinearLayout parent, String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(22);
        v.setTypeface(null, Typeface.BOLD);
        v.setTextColor(0xFFFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(8));
        v.setLayoutParams(lp);
        parent.addView(v);
    }

    private void section(LinearLayout parent, String text) {
        TextView v = new TextView(this);
        v.setText(text.toUpperCase());
        v.setTextSize(11);
        v.setTypeface(null, Typeface.BOLD);
        v.setTextColor(0xFF8899AA);
        v.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(20), 0, dp(6));
        v.setLayoutParams(lp);
        parent.addView(v);
    }

    private void card(LinearLayout parent, java.util.function.Consumer<LinearLayout> build) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(0xFF181C22);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(2), 0, dp(4));
        card.setLayoutParams(lp);
        build.accept(card);
        parent.addView(card);
    }

    private Switch sw(LinearLayout parent, String text) {
        Switch v = new Switch(this);
        v.setText(text);
        v.setTextColor(0xFFEEEEEE);
        v.setTextSize(14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        v.setLayoutParams(lp);
        parent.addView(v);
        return v;
    }

    private TextView statusText(LinearLayout parent) {
        TextView v = new TextView(this);
        v.setTextSize(12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(2), 0, dp(4));
        v.setLayoutParams(lp);
        parent.addView(v);
        return v;
    }

    private void divider(LinearLayout parent) {
        View v = new View(this);
        v.setBackgroundColor(0xFF2A2F38);
        parent.addView(v, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
    }

    private void hint(LinearLayout parent, String title, String desc) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(2));
        row.setLayoutParams(lp);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(13);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(0xFFCCDDEE);
        row.addView(t);
        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(12);
        d.setTextColor(0xFF8899AA);
        d.setLineSpacing(dp(1), 1f);
        row.addView(d);
        parent.addView(row);
    }

    private void actionRow(LinearLayout parent, String text, Runnable click) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(13);
        v.setTextColor(0xFF4EA8FF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(4));
        v.setLayoutParams(lp);
        v.setOnClickListener(x -> click.run());
        parent.addView(v);
    }

    private void openAccessibility() {
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    // ── 给 DetailActivity 调用的静态工具 ──────────────────────────────────────

    static String gestureName(Gesture g) {
        switch (g) {
            case FLICK_DOWN: return "向下甩腕";
            case FLIP:       return "快速翻腕";
            default:         return "双向横晃";
        }
    }
}
