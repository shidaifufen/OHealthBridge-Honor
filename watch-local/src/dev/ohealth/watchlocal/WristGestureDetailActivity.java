package dev.ohealth.watchlocal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Per-gesture settings page.
 *
 * <p>Receives EXTRA_SUFFIX (gesture prefs key suffix) and EXTRA_NAME (display name)
 * from {@link WristGestureActivity}. Shows:
 * <ol>
 *   <li>Three context rows: 表盘 / 通知中心 / 其他应用 — each with an action spinner</li>
 *   <li>Per-app overrides section — pick an app, pick an action</li>
 *   <li>Sensitivity row (shown only for DOUBLE_SHAKE and FLICK_DOWN)</li>
 *   <li>Practice area</li>
 * </ol>
 */
public final class WristGestureDetailActivity extends Activity {

    private String suffix;   // GESTURE_SHAKE / GESTURE_FLICK / GESTURE_FLIP
    private String name;     // "双向横晃" / "向下甩腕" / "快速翻腕"

    private SharedPreferences prefs;
    private WristMotion motion;
    private TextView statusText, practiceBtn;
    private Spinner sensitivity;
    private GestureDebugView debugView;
    private boolean armed;
    private int count;

    // Context rows: parallels LOCATIONS order.
    private static final String[] LOCATIONS = {
            WristGestureRules.WATCH_FACE,
            WristGestureRules.SYSTEM_UI,
            WristGestureRules.APPS
    };
    private static final String[] LOC_LABELS = {"表盘和桌面", "通知与控制中心", "其他应用"};

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        suffix = getIntent().getStringExtra(WristGestureActivity.EXTRA_SUFFIX);
        name   = getIntent().getStringExtra(WristGestureActivity.EXTRA_NAME);
        if (suffix == null) suffix = WristGestureRules.GESTURE_SHAKE;
        if (name   == null) name   = "双向横晃";

        prefs = getSharedPreferences(WristMotion.PREFS, MODE_PRIVATE);
        motion = new WristMotion(this, gesture -> {
            WristGestureService.vibrate(this);
            count++;
            String label = successLabel(gesture);
            statusText.setText("✓ 识别成功（第 " + count + " 次）");
            if (debugView != null) debugView.mark(true, label);
        }, new WristMotion.Telemetry() {
            @Override public void sample(float shakeLateral, float flickDown, float flipRawZ) {
                GestureDebugView v = debugView;
                if (v == null) return;
                if (WristGestureRules.GESTURE_FLICK.equals(suffix)) v.update(flickDown);
                else if (WristGestureRules.GESTURE_FLIP.equals(suffix)) v.update(flipRawZ);
                else v.update(shakeLateral);
            }
            @Override public void event(String message) { handleDetectorEvent(message); }
        });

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
        heading(root, name);
        body(root, gestureDesc());

        // ── 分场景动作配置 ────────────────────────────────────────────────────
        section(root, "按场景设置");
        body(root, "可对表盘、通知中心、其他应用分别指定不同动作。");
        card(root, layout -> {
            for (int i = 0; i < LOCATIONS.length; i++) {
                final String loc = LOCATIONS[i];
                final boolean isAppCtx = WristGestureRules.APPS.equals(loc);
                if (i > 0) divider(layout);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(8), 0, dp(8));

                TextView locLabel = new TextView(this);
                locLabel.setText(LOC_LABELS[i]);
                locLabel.setTextSize(13);
                locLabel.setTextColor(0xFFCCCCCC);
                LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                locLabel.setLayoutParams(lbLp);
                row.addView(locLabel);

                Spinner sp = spinnerView(row, WristGestureRules.CONTEXT_ACTION_LABELS);
                // Pick stored action
                int stored = prefs.getInt(WristGestureRules.actionKey(loc, suffix),
                        suffix.isEmpty() ? WristGestureRules.defaultAction(loc)
                                         : WristGestureRules.NONE);
                sp.setSelection(WristGestureRules.contextIndex(stored));

                // If action is OPEN_APP show target picker below spinner
                final TextView targetHint = new TextView(this);
                targetHint.setTextSize(11);
                targetHint.setTextColor(0xFF4EA8FF);
                refreshTargetHint(targetHint, loc, suffix,
                        WristGestureRules.CONTEXT_ACTION_VALUES[sp.getSelectedItemPosition()]);
                layout.addView(row);
                layout.addView(targetHint);

                select(sp, idx -> {
                    int act = WristGestureRules.CONTEXT_ACTION_VALUES[idx];
                    prefs.edit().putInt(WristGestureRules.actionKey(loc, suffix), act).apply();
                    refreshTargetHint(targetHint, loc, suffix, act);
                });
                targetHint.setOnClickListener(v ->
                        chooseApp("选择要打开的应用", pkg ->
                                prefs.edit().putString(
                                        WristGestureRules.targetKey(loc, suffix), pkg).apply()));
            }
        });

        // ── 应用覆盖 ──────────────────────────────────────────────────────────
        section(root, "应用覆盖");
        body(root, "为特定应用单独指定动作，覆盖「其他应用」的全局设置。");
        card(root, layout -> {
            // Show all currently configured per-app overrides
            refreshAppOverrideList(layout);

            actionRow(layout, "+ 添加应用覆盖", () ->
                    chooseApp("选择应用", pkg -> {
                        // Open an in-place picker for the action
                        new AlertDialog.Builder(this)
                                .setTitle(appLabel(pkg) + " — 触发动作")
                                .setItems(WristGestureRules.APP_ACTION_LABELS, (d, i) -> {
                                    int act = WristGestureRules.APP_ACTION_VALUES[i];
                                    String appRule = WristGestureRules.APP_PREFIX + pkg;
                                    if (act == WristGestureRules.NONE) {
                                        prefs.edit().remove(WristGestureRules.actionKey(appRule, suffix)).apply();
                                    } else {
                                        prefs.edit().putInt(WristGestureRules.actionKey(appRule, suffix), act).apply();
                                    }
                                    if (act == WristGestureRules.OPEN_APP) {
                                        chooseApp("选择要打开的应用", target ->
                                                prefs.edit().putString(
                                                        WristGestureRules.targetKey(appRule, suffix), target).apply());
                                    }
                                    recreateAppOverrideList(layout);
                                }).show();
                    }));
        });

        // ── 灵敏度（翻腕使用固定值，不显示） ─────────────────────────────────
        if (!WristGestureRules.GESTURE_FLIP.equals(suffix)) {
            section(root, "灵敏度");
            body(root, "影响触发阈值。灵敏容易误触，稳健需要用力。");
            card(root, layout -> {
                label(layout, "触发灵敏度");
                sensitivity = spinnerView(layout, new String[]{"灵敏", "标准", "稳健"});
                sensitivity.setSelection(prefs.getInt(WristGestureService.SENSITIVITY, 1));
                select(sensitivity, idx ->
                        prefs.edit().putInt(WristGestureService.SENSITIVITY, idx).apply());
            });
        }

        // ── 练习区 ───────────────────────────────────────────────────────────
        section(root, "练习");
        body(root, "点击开始后做手势。条形柱显示实时幅度，绿色区域为判定区间，达到阈值后识别。");
        card(root, layout -> {
            // Debug meter
            debugView = new GestureDebugView(this);
            LinearLayout.LayoutParams dvLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(72));
            dvLp.setMargins(0, dp(4), 0, dp(8));
            debugView.setLayoutParams(dvLp);
            layout.addView(debugView);
            configureDebugView();

            statusText = body(layout, "尚未复现手势");
            practiceBtn = actionRowText(layout, "开始练习");
            practiceBtn.setOnClickListener(v -> {
                if (armed) stopPractice("练习已结束");
                else startPractice();
            });
        });
    }

    // ── 应用覆盖列表（动态重建）─────────────────────────────────────────────

    private static final String OVERRIDE_TAG = "app_override_rows";

    private void refreshAppOverrideList(LinearLayout layout) {
        Map<String, ?> all = prefs.getAll();
        String prefix = "action." + WristGestureRules.APP_PREFIX;
        final String flickSuf = WristGestureRules.GESTURE_FLICK;
        final String flipSuf  = WristGestureRules.GESTURE_FLIP;
        List<String> pkgs = new ArrayList<>();
        for (String key : all.keySet()) {
            if (!key.startsWith(prefix) || !key.endsWith(suffix)) continue;
            // Exclude other gestures' keys (shake suffix is "", so their keys also match endsWith).
            if (!suffix.equals(flickSuf) && key.endsWith(flickSuf)) continue;
            if (!suffix.equals(flipSuf) && key.endsWith(flipSuf)) continue;
            String mid = key.substring(prefix.length(), key.length() - suffix.length());
            if (!mid.isEmpty()) pkgs.add(mid);
        }
        if (pkgs.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("尚未添加应用覆盖");
            empty.setTextSize(12);
            empty.setTextColor(0xFF556677);
            empty.setTag(OVERRIDE_TAG);
            layout.addView(empty, 0);
            return;
        }
        pkgs.sort(Comparator.comparing(this::appLabel, String.CASE_INSENSITIVE_ORDER));
        for (String pkg : pkgs) {
            String appRule = WristGestureRules.APP_PREFIX + pkg;
            int act = prefs.getInt(WristGestureRules.actionKey(appRule, suffix),
                    WristGestureRules.NONE);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setTag(OVERRIDE_TAG);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(6), 0, 0);
            row.setLayoutParams(lp);

            TextView appName = new TextView(this);
            appName.setText(appLabel(pkg));
            appName.setTextSize(13);
            appName.setTextColor(0xFFCCCCCC);
            LinearLayout.LayoutParams anLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            appName.setLayoutParams(anLp);
            row.addView(appName);

            TextView actLabel = new TextView(this);
            actLabel.setText(actionLabelFor(act));
            actLabel.setTextSize(12);
            actLabel.setTextColor(0xFF8899AA);
            actLabel.setPadding(dp(8), 0, dp(8), 0);
            row.addView(actLabel);

            TextView del = new TextView(this);
            del.setText("删除");
            del.setTextSize(12);
            del.setTextColor(0xFFFF5555);
            del.setOnClickListener(v -> {
                prefs.edit().remove(WristGestureRules.actionKey(appRule, suffix)).apply();
                recreateAppOverrideList(layout);
            });
            row.addView(del);
            layout.addView(row, layout.getChildCount() - 1);
        }
    }

    private void recreateAppOverrideList(LinearLayout layout) {
        for (int i = layout.getChildCount() - 1; i >= 0; i--) {
            View v = layout.getChildAt(i);
            if (OVERRIDE_TAG.equals(v.getTag())) layout.removeViewAt(i);
        }
        refreshAppOverrideList(layout);
    }

    // ── 目标 app hint ─────────────────────────────────────────────────────────

    private void refreshTargetHint(TextView v, String loc, String suf, int action) {
        if (action != WristGestureRules.OPEN_APP) {
            v.setVisibility(View.GONE);
            return;
        }
        v.setVisibility(View.VISIBLE);
        String pkg = prefs.getString(WristGestureRules.targetKey(loc, suf), "");
        v.setText("  打开：" + (pkg.isEmpty() ? "（点击选择应用）" : appLabel(pkg)));
    }

    // ── 调试视图配置 ──────────────────────────────────────────────────────────

    /** 按手势类型设置幅度条量程和阈值刻度。灵敏度 Spinner 可能还未渲染，读 prefs 兜底。 */
    private void configureDebugView() {
        if (debugView == null) return;
        int sens = prefs.getInt(WristGestureService.SENSITIVITY, 1);
        if (WristGestureRules.GESTURE_FLICK.equals(suffix)) {
            float thr = WristMotion.flickThreshold(sens);
            debugView.configure(thr, thr * 2.0f);
        } else if (WristGestureRules.GESTURE_FLIP.equals(suffix)) {
            // Raw Z gravity magnitude: stable face-up ≈ 9.8, transition zone ≈ 0–5
            debugView.configure(5.0f, 12.0f);
        } else {
            float thr = WristMotion.shakeThreshold(sens);
            debugView.configure(thr, thr * 3.0f);
        }
    }

    /**
     * 解析检测器事件字符串（调试日志格式）并更新幅度条标注。
     * 检测器发出"too short"/"too slow"/"overrun"/"wrong dir"时标记为未达标；
     * "recognized" 由 gesture 回调处理（已显示成功），这里不重复处理。
     */
    private void handleDetectorEvent(String msg) {
        if (debugView == null || statusText == null) return;
        boolean fail = msg.contains("too short") || msg.contains("too slow")
                || msg.contains("overrun") || msg.contains("wrong dir")
                || msg.contains("lateral") || msg.contains("timeout");
        if (!fail || msg.contains("recognized")) return;
        // Extract the numeric value most relevant to the user, if present.
        String reason = failReason(msg);
        statusText.post(() -> {
            statusText.setText("✗ 未识别 — " + reason);
            debugView.mark(false, "未达标：" + reason);
        });
    }

    private static String failReason(String msg) {
        if (msg.contains("too short")) return "动作时间太短，请放慢甩腕速度";
        if (msg.contains("too slow"))  return "翻转太慢（>" + WristFlipDetector.MAX_FLIP_MS_PUBLIC + " ms），请加快";
        if (msg.contains("overrun"))   return "按压时间太长，请加快甩腕";
        if (msg.contains("wrong dir")) return "方向反了，注意来回方向要交替";
        if (msg.contains("lateral"))   return "横向分量过大，请保持竖直甩腕";
        if (msg.contains("gap timeout")) return "两下晃动间隔太长，请加快节奏";
        if (msg.contains("sequence timeout")) return "整体动作太慢，请在 3.5 秒内完成";
        if (msg.contains("transition timeout")) return "翻转中途停顿，请一气呵成";
        return msg;
    }

    private String successLabel(Gesture g) {
        float peak = debugView != null ? debugView.peakValue() : 0f;
        String thr = "";
        int sens = prefs.getInt(WristGestureService.SENSITIVITY, 1);
        if (g == Gesture.FLICK_DOWN) thr = " 阈值=" + fmt(WristMotion.flickThreshold(sens));
        else if (g == Gesture.DOUBLE_SHAKE) thr = " 阈值=" + fmt(WristMotion.shakeThreshold(sens));
        return "✓ 识别成功  峰值=" + fmt(peak) + thr;
    }

    private static String fmt(float v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    // ── 练习区 ────────────────────────────────────────────────────────────────

    private void startPractice() {
        count = 0;
        if (debugView != null) debugView.resetPeak();
        int sens = sensitivity != null ? sensitivity.getSelectedItemPosition()
                : prefs.getInt(WristGestureService.SENSITIVITY, 1);
        configureDebugView();
        if (!motion.start(sens)) {
            statusText.setText("传感器无法启动");
            return;
        }
        armed = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        practiceBtn.setText("停止练习");
        statusText.setText("请做手势…");
        WristGestureService.setPractice(true);
    }

    private void stopPractice(String msg) {
        armed = false;
        motion.stop();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (practiceBtn != null) practiceBtn.setText("开始练习");
        statusText.setText(msg);
        WristGestureService.setPractice(false);
    }

    @Override protected void onResume() {
        super.onResume();
        refreshTargetHints();
    }

    private void refreshTargetHints() {
        // No-op unless page needs live hints; kept for future use.
    }

    @Override protected void onPause() {
        if (armed) stopPractice("已退出练习");
        WristGestureService.setPractice(false);
        super.onPause();
    }

    // ── 工具方法 ──────────────────────────────────────────────────────────────

    private String gestureDesc() {
        switch (suffix) {
            case WristGestureRules.GESTURE_FLICK:
                return "手腕向下快速甩动一次，像甩掉水滴。仅亮屏时生效。";
            case WristGestureRules.GESTURE_FLIP:
                return "掌心朝上快速翻转到朝下（或反向），类似翻转静音。翻腕后 2 秒内不再触发。";
            default:
                return "手腕沿左右方向快速来回晃动两次。建议绑定「返回」，所有页面均生效。";
        }
    }

    private String actionLabelFor(int action) {
        int idx = WristGestureRules.appIndex(action);
        return WristGestureRules.APP_ACTION_LABELS[idx];
    }

    private void chooseApp(String title, Consumer<String> cb) {
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, String> map = new LinkedHashMap<>();
        for (android.content.pm.ResolveInfo app :
                getPackageManager().queryIntentActivities(launcher, 0)) {
            String pkg = app.activityInfo.packageName;
            if (!pkg.equals(getPackageName())
                    && WristGestureRules.APPS.equals(WristGestureRules.location(pkg)))
                map.putIfAbsent(pkg, app.loadLabel(getPackageManager()).toString());
        }
        List<Map.Entry<String, String>> apps = new ArrayList<>(map.entrySet());
        apps.sort(Comparator.comparing(Map.Entry::getValue, String.CASE_INSENSITIVE_ORDER));
        if (apps.isEmpty()) {
            Toast.makeText(this, "没有可选应用", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[apps.size()];
        for (int i = 0; i < apps.size(); i++) labels[i] = apps.get(i).getValue();
        new AlertDialog.Builder(this).setTitle(title)
                .setItems(labels, (d, i) -> cb.accept(apps.get(i).getKey())).show();
    }

    private String appLabel(String pkg) {
        try {
            return getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException e) { return pkg; }
    }

    // ── 视图工厂 ──────────────────────────────────────────────────────────────

    private void heading(LinearLayout parent, String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(22);
        v.setTypeface(null, Typeface.BOLD);
        v.setTextColor(0xFFFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(4));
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

    private TextView body(LinearLayout parent, String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(13);
        v.setTextColor(0xFFCCCCCC);
        v.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(2), 0, dp(4));
        v.setLayoutParams(lp);
        parent.addView(v);
        return v;
    }

    private void label(LinearLayout parent, String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(13);
        v.setTextColor(0xFF99AACC);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(10), 0, dp(2));
        v.setLayoutParams(lp);
        parent.addView(v);
    }

    private void card(LinearLayout parent, Consumer<LinearLayout> build) {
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

    private void divider(LinearLayout parent) {
        View v = new View(this);
        v.setBackgroundColor(0xFF2A2F38);
        parent.addView(v, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
    }

    private Spinner spinnerView(LinearLayout parent, String[] options) {
        Spinner v = new Spinner(this);
        v.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, options));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        v.setLayoutParams(lp);
        parent.addView(v);
        return v;
    }

    private static void select(Spinner sp, Consumer<Integer> cb) {
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { cb.accept(i); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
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

    private TextView actionRowText(LinearLayout parent, String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(13);
        v.setTextColor(0xFF4EA8FF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(4));
        v.setLayoutParams(lp);
        parent.addView(v);
        return v;
    }
}
