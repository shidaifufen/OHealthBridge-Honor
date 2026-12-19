package dev.ohealth.watchlocal;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class WristGestureDetailActivity extends WatchPage {
    private static final String[] LOCATIONS = {
            WristGestureRules.WECHAT_CALL, WristGestureRules.GLOBAL, WristGestureRules.WATCH_FACE,
            WristGestureRules.NOTIFICATIONS, WristGestureRules.SYSTEM_UI, WristGestureRules.APPS};
    private static final String[] LOCATION_LABELS = {"微信来电", "全局默认", "表盘和桌面", "通知中心", "控制中心与系统界面", "其他应用"};
    private SharedPreferences prefs;
    private String suffix;
    private static final int PICK_ACTION = 1, PICK_APP = 2;
    private LinearLayout contexts, overrides;
    private boolean testingPinch;
    private int pinchHits;
    private TextView pinchStatus, pinchTest;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Gesture gesture = WristGestureRules.gesture(getIntent().getStringExtra(WristGestureActivity.EXTRA_SUFFIX));
        suffix = WristGestureRules.suffix(gesture);
        prefs = getSharedPreferences(WristMotion.PREFS, MODE_PRIVATE);
        LinearLayout root = page(WristGestureActivity.gestureName(gesture));
        if (gesture == Gesture.PINCH) {
            LinearLayout test = card(root);
            body(test, "用戴表那只手的拇指和食指快速轻碰两下。免触屏模式下有蓝框时确认，无蓝框时翻页。系统已有双指动作的页面由系统处理。");
            pinchStatus = body(test, "");
            pinchTest = action(test, "测试双指轻点", this::togglePinchTest);
        } else {
            action(card(root), "校准、练习与参数 ›", () ->
                startActivity(new Intent(this, WristGestureTuningActivity.class)
                        .putExtra(WristGestureActivity.EXTRA_SUFFIX, suffix)));
        }

        section(root, "按场景设置");
        if (prefs.getBoolean(WristGestureService.HANDS_FREE, false)) {
            body(card(root), "免触屏模式已启用。微信来电绑定仍生效，其余场景使用免触屏动作。");
        }
        contexts = card(root);
        for (int i = 0; i < LOCATIONS.length; i++) {
            String rule = LOCATIONS[i];
            String label = LOCATION_LABELS[i];
            if (WristGestureRules.WECHAT_CALL.equals(rule)) {
                int shortcut = WristGestureRules.incomingShortcut(gesture,
                        prefs.getBoolean(WristGestureService.CALL_GESTURES, true), true);
                if (WristGestureRules.callAction(shortcut)) {
                    TextView row = body(contexts, label + " · " + WristGestureRules.actionLabel(rule, shortcut)
                            + "\n关闭微信来电快捷手势后可自定义");
                    row.setTag(rule);
                    continue;
                }
            }
            TextView row = action(contexts, ruleLabel(label, rule), () ->
                    chooseAction(label, rule));
            row.setTag(rule);
        }
        section(root, "指定应用");
        overrides = card(root);
        refreshOverrides();
    }

    private void togglePinchTest() {
        if (testingPinch) {
            stopPinchTest();
            return;
        }
        pinchHits = 0;
        testingPinch = WristGestureService.setPinchPractice(() -> {
            WristGestureService.vibrate(this);
            pinchStatus.setText("已收到手势 " + ++pinchHits + " 次");
        });
        if (testingPinch) {
            WristGestureService.setPractice(true);
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            pinchStatus.setText("等候双指轻点");
            pinchTest.setText("停止测试");
        } else {
            pinchStatus.setText("请先启用手腕手势控制无障碍服务");
        }
    }

    private void stopPinchTest() {
        if (!testingPinch) return;
        testingPinch = false;
        WristGestureService.setPinchPractice(null);
        WristGestureService.setPractice(false);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        pinchTest.setText("测试双指轻点");
        pinchStatus.setText("共收到手势 " + pinchHits + " 次");
    }

    @Override protected void onPause() {
        stopPinchTest();
        super.onPause();
    }

    private void refreshContexts() {
        for (int i = 0; i < LOCATIONS.length; i++) {
            TextView row = contexts.findViewWithTag(LOCATIONS[i]);
            if (row.isClickable()) row.setText(ruleLabel(LOCATION_LABELS[i], LOCATIONS[i]));
        }
    }

    private void refreshOverrides() {
        overrides.removeAllViews();
        String prefix = "action." + WristGestureRules.APP_PREFIX;
        List<String> packages = new ArrayList<>();
        for (String key : prefs.getAll().keySet()) {
            if (!key.startsWith(prefix) || !key.endsWith(suffix)) continue;
            if (suffix.isEmpty() && (key.endsWith(WristGestureRules.GESTURE_FLICK)
                    || key.endsWith(WristGestureRules.GESTURE_FLIP)
                    || key.endsWith(WristGestureRules.GESTURE_FLIP_DOWN)
                    || key.endsWith(WristGestureRules.GESTURE_PINCH))) continue;
            String pkg = key.substring(prefix.length(), key.length() - suffix.length());
            if (!pkg.isEmpty()) packages.add(pkg);
        }
        packages.sort(Comparator.comparing(this::appLabel, String.CASE_INSENSITIVE_ORDER));
        for (String pkg : packages) {
            String rule = WristGestureRules.APP_PREFIX + pkg;
            action(overrides, ruleLabel(appLabel(pkg), rule),
                    () -> chooseAction(appLabel(pkg), rule));
        }
        action(overrides, "添加应用 ›", () -> startActivityForResult(
                new Intent(this, WristBindingPickerActivity.class)
                        .putExtra(WristBindingPickerActivity.TITLE, "选择生效应用"), PICK_APP));
    }

    private String ruleLabel(String label, String rule) {
        int action = WristGestureService.configuredAction(prefs, rule, suffix);
        String target = prefs.getString(WristGestureRules.targetKey(rule, suffix), "");
        String description = WristGestureRules.actionLabel(rule, action);
        if (action == WristGestureRules.OPEN_APP) description = target.isEmpty() ? "选择要打开的应用" : appLabel(target);
        return label + "\n" + description;
    }

    private void chooseAction(String title, String rule) {
        int action = WristGestureService.configuredAction(prefs, rule, suffix);
        startActivityForResult(new Intent(this, WristBindingPickerActivity.class)
                .putExtra(WristBindingPickerActivity.TITLE, title)
                .putExtra(WristBindingPickerActivity.RULE, rule)
                .putExtra(WristBindingPickerActivity.ACTION, action), PICK_ACTION);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        String pkg = data.getStringExtra(WristBindingPickerActivity.PACKAGE);
        if (request == PICK_APP && pkg != null) {
            chooseAction(appLabel(pkg), WristGestureRules.APP_PREFIX + pkg);
        } else if (request == PICK_ACTION) {
            String rule = data.getStringExtra(WristBindingPickerActivity.RULE);
            if (rule == null) return;
            saveRule(rule, data.getIntExtra(WristBindingPickerActivity.ACTION, WristGestureRules.NONE), pkg);
            refreshContexts();
            refreshOverrides();
        }
    }

    private void saveRule(String rule, int action, String target) {
        String actionKey = WristGestureRules.actionKey(rule, suffix);
        String targetKey = WristGestureRules.targetKey(rule, suffix);
        SharedPreferences.Editor edit = prefs.edit();
        if (action == WristGestureRules.INHERIT && rule.startsWith(WristGestureRules.APP_PREFIX)) edit.remove(actionKey);
        else edit.putInt(actionKey, action);
        if (action == WristGestureRules.OPEN_APP) edit.putString(targetKey, target);
        else edit.remove(targetKey);
        edit.apply();
    }

    private String appLabel(String pkg) {
        PackageManager pm = getPackageManager();
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }
}
