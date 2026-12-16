package dev.ohealth.watchlocal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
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

public final class WristGestureActivity extends Activity {
    private static final String[] LOCATIONS = {WristGestureRules.WATCH_FACE, WristGestureRules.SYSTEM_UI,
            WristGestureRules.APPS};
    private static final String[] ACTIONS = {"不生效", "返回", "打开应用", "回表盘"};
    private static final String[] APP_ACTIONS = {"不生效", "返回", "打开应用", "回表盘", "沿用其他应用"};
    private SharedPreferences prefs;
    private WristMotion motion;
    private TextView status, serviceStatus;
    private Spinner location, action, sensitivity;
    private Button source, target, practice;
    private String selection = "", selectedSource = "";
    private boolean armed;
    private int count;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences(WristMotion.PREFS, MODE_PRIVATE);
        selectedSource = prefs.getString("last_source", "");
        motion = new WristMotion(this, () -> {
            WristGestureService.vibrate(this);
            status.setText("识别 " + (++count) + " 次");
        });
        ScrollView scroll = new ScrollView(this);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        panel.setPadding(pad, pad, pad, pad);
        scroll.addView(panel);
        setContentView(scroll);

        label(panel, "双翻腕");
        label(panel, "表盘朝上，稍停。翻腕、回正，连续两次。");
        Switch enabled = new Switch(this);
        enabled.setText("启用双翻腕控制");
        enabled.setChecked(prefs.getBoolean(WristGestureService.ENABLED, false));
        enabled.setOnCheckedChangeListener((v,on) -> {
            prefs.edit().putBoolean(WristGestureService.ENABLED, on).apply();
            updateServiceStatus();
            if (on && !WristGestureService.ready()) openAccessibility();
        });
        panel.addView(enabled);
        serviceStatus = label(panel, "");
        button(panel, "无障碍设置", this::openAccessibility);

        label(panel, "生效位置");
        location = spinner(panel, "生效位置", new String[]{"表盘和桌面", "通知与控制中心", "其他应用", "指定应用"});
        location.setSelection(2);
        source = button(panel, "选择应用", () -> chooseApp("选择生效应用", pkg -> {
            selectedSource = pkg;
            prefs.edit().putString("last_source", pkg).apply();
            displayRule();
        }));
        label(panel, "触发动作");
        action = spinner(panel, "触发动作", ACTIONS);
        target = button(panel, "选择要打开的应用", () -> {
            String rule = selection;
            if (!rule.isEmpty()) chooseApp("选择要打开的应用", pkg -> {
                prefs.edit().putString(WristGestureRules.targetKey(rule), pkg).apply();
                displayTarget();
            });
        });
        button(panel, "试一下当前动作", () -> {
            int selected = configuredAction();
            String pkg = prefs.getString(WristGestureRules.targetKey(selection), "");
            if (!WristGestureService.tryAction(selected, pkg))
                Toast.makeText(this, "当前动作不可用，检查设置和目标应用", Toast.LENGTH_SHORT).show();
        });
        label(panel, "灵敏度");
        sensitivity = spinner(panel, "翻腕灵敏度", new String[]{"灵敏", "标准", "稳健"});
        sensitivity.setSelection(prefs.getInt(WristGestureService.SENSITIVITY, 1));
        select(sensitivity, index -> prefs.edit().putInt(WristGestureService.SENSITIVITY, index).apply());
        status = label(panel, "");
        practice = button(panel, "开始练习", () -> {
            if (armed) stopPractice("练习已结束"); else startPractice();
        });
        button(panel, "原生手势设置", () -> {
            try { startActivity(new Intent().setClassName("com.android.settings",
                    "com.android.settings.heytap.gesture.GestureMainActivity")); }
            catch (ActivityNotFoundException e) {
                Toast.makeText(this, "请从手表设置打开手势", Toast.LENGTH_SHORT).show();
            }
        });
        select(location, index -> displayRule());
        select(action, index -> {
            if (selection.isEmpty() || index > WristGestureRules.INHERIT) return;
            prefs.edit().putInt(WristGestureRules.actionKey(selection), index).apply();
            displayTarget();
        });
        displayRule();
    }

    private static TextView label(LinearLayout panel, String text) {
        TextView view = new TextView(panel.getContext());
        view.setText(text);
        panel.addView(view);
        return view;
    }

    private static Button button(LinearLayout panel, String text, Runnable click) {
        Button view = new Button(panel.getContext());
        view.setText(text);
        view.setOnClickListener(v -> click.run());
        panel.addView(view);
        return view;
    }

    private Spinner spinner(LinearLayout panel, String description, String[] options) {
        Spinner view = new Spinner(this);
        view.setAdapter(adapter(options));
        view.setContentDescription(description);
        panel.addView(view);
        return view;
    }

    private ArrayAdapter<String> adapter(String[] options) {
        return new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options);
    }

    private static void select(Spinner spinner, Consumer<Integer> changed) {
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> list, View view, int index, long id) {
                changed.accept(index);
            }
            @Override public void onNothingSelected(AdapterView<?> list) {}
        });
    }

    private void displayRule() {
        int index = location.getSelectedItemPosition();
        if (index < 0) return;
        boolean specificApp = index >= LOCATIONS.length;
        source.setVisibility(specificApp ? View.VISIBLE : View.GONE);
        source.setText(selectedSource.isEmpty() ? "选择生效应用" : appLabel(selectedSource));
        String rule = specificApp ? selectedSource.isEmpty() ? "" : WristGestureRules.APP_PREFIX + selectedSource
                : LOCATIONS[index];
        if (!rule.equals(selection)) {
            selection = rule;
            if (action.getCount() != (specificApp ? APP_ACTIONS.length : ACTIONS.length))
                action.setAdapter(adapter(specificApp ? APP_ACTIONS : ACTIONS));
            action.setSelection(configuredAction());
        }
        action.setEnabled(!selection.isEmpty());
        displayTarget();
    }

    private int configuredAction() {
        if (selection.isEmpty()) return WristGestureRules.NONE;
        return prefs.getInt(WristGestureRules.actionKey(selection), WristGestureRules.defaultAction(selection));
    }

    private void displayTarget() {
        boolean show = configuredAction() == WristGestureRules.OPEN_APP;
        target.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            String pkg = prefs.getString(WristGestureRules.targetKey(selection), "");
            target.setText(pkg.isEmpty() ? "选择要打开的应用" : appLabel(pkg));
        }
    }

    private String appLabel(String pkg) {
        try { return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString(); }
        catch (android.content.pm.PackageManager.NameNotFoundException ignored) { return pkg; }
    }

    private void chooseApp(String title, Consumer<String> selected) {
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, String> unique = new LinkedHashMap<>();
        for (ResolveInfo app : getPackageManager().queryIntentActivities(launcher, 0)) {
            String pkg = app.activityInfo.packageName;
            if (!pkg.equals(getPackageName()) && WristGestureRules.APPS.equals(WristGestureRules.location(pkg)))
                unique.putIfAbsent(pkg, app.loadLabel(getPackageManager()).toString());
        }
        List<Map.Entry<String, String>> apps = new ArrayList<>(unique.entrySet());
        apps.sort(Comparator.comparing(Map.Entry::getValue, String.CASE_INSENSITIVE_ORDER));
        if (apps.isEmpty()) {
            Toast.makeText(this, "没有可选应用", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[apps.size()];
        for (int i = 0; i < apps.size(); i++) labels[i] = apps.get(i).getValue();
        new AlertDialog.Builder(this).setTitle(title).setItems(labels,
                (dialog, index) -> selected.accept(apps.get(index).getKey())).show();
    }

    private void openAccessibility() {
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    private void updateServiceStatus() {
        if (serviceStatus == null) return;
        serviceStatus.setText(WristGestureService.ready() ? "双翻腕服务已连接" : "在无障碍设置中启用“双翻腕控制”");
    }

    private void startPractice() {
        count = 0;
        if (!motion.start(sensitivity.getSelectedItemPosition())) {
            status.setText("传感器无法启动");
            return;
        }
        armed = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        practice.setText("停止练习");
        sensitivity.setEnabled(false);
        status.setText("识别 0 次");
    }

    private void stopPractice(String message) {
        armed = false;
        motion.stop();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status.setText(message);
        practice.setText("开始练习");
        sensitivity.setEnabled(true);
    }

    @Override protected void onResume() {
        super.onResume();
        WristGestureService.setPractice(true);
        updateServiceStatus();
    }

    @Override protected void onPause() {
        if (armed) stopPractice("已退出识别");
        WristGestureService.setPractice(false);
        super.onPause();
    }
}
