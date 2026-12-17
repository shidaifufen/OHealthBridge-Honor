package dev.ohealth.watchlocal;

import android.content.Intent;
import android.os.Bundle;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Round-screen picker for a binding's action or launch target. */
public final class WristBindingPickerActivity extends WatchPage {
    static final String TITLE = "title", RULE = "rule", ACTION = "action", PACKAGE = "package";
    private static final String CHOOSING_TARGET = "choosing_target";
    private boolean choosingTarget;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        choosingTarget = state != null && state.getBoolean(CHOOSING_TARGET);
        if (choosingTarget || !getIntent().hasExtra(RULE)) showApps();
        else showActions();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(CHOOSING_TARGET, choosingTarget);
    }

    @Override public void onBackPressed() {
        if (choosingTarget) {
            choosingTarget = false;
            showActions();
        } else {
            super.onBackPressed();
        }
    }

    private void showActions() {
        String rule = getIntent().getStringExtra(RULE);
        int selected = getIntent().getIntExtra(ACTION, WristGestureRules.NONE);
        LinearLayout options = picker(getIntent().getStringExtra(TITLE));
        for (int value : WristGestureRules.actions(rule)) {
            String label = WristGestureRules.actionLabel(rule, value);
            TextView row = option(options, label, () -> {
                if (value == WristGestureRules.OPEN_APP) {
                    choosingTarget = true;
                    showApps();
                } else {
                    returnSelection(value, null);
                }
            });
            if (selected == value) {
                row.setSelected(true);
                row.setText("✓ " + label);
            }
        }
    }

    private void showApps() {
        String title = choosingTarget ? "选择要打开的应用" : getIntent().getStringExtra(TITLE);
        LinearLayout options = picker(title);
        Map<String, String> apps = new LinkedHashMap<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (android.content.pm.ResolveInfo app : getPackageManager().queryIntentActivities(launcher, 0)) {
            String pkg = app.activityInfo.packageName;
            if (!pkg.equals(getPackageName()) && WristGestureRules.APPS.equals(WristGestureRules.location(pkg))) {
                apps.putIfAbsent(pkg, app.loadLabel(getPackageManager()).toString());
            }
        }
        ArrayList<String> packages = new ArrayList<>(apps.keySet());
        packages.sort(Comparator.comparing(apps::get, String.CASE_INSENSITIVE_ORDER));
        for (String pkg : packages) {
            option(options, apps.get(pkg), () -> returnSelection(WristGestureRules.OPEN_APP, pkg));
        }
        if (packages.isEmpty()) body(options, "没有可选应用");
    }

    private LinearLayout picker(String title) {
        boolean round = getResources().getConfiguration().isScreenRound();
        LinearLayout frame = new LinearLayout(this);
        frame.setOrientation(LinearLayout.VERTICAL);
        frame.setBackgroundColor(0xFF0A0A0A);
        int inset = dp(round ? 30 : 16);
        frame.setPadding(inset, dp(round ? 28 : 16), inset, dp(round ? 24 : 12));

        TextView heading = text(frame, title, 19, 0xFFFFFFFF);
        heading.setGravity(Gravity.CENTER);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setPadding(0, 0, 0, dp(8));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        frame.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        setContentView(frame);
        return card(list);
    }

    private TextView option(LinearLayout parent, String label, Runnable callback) {
        TextView row = action(parent, label, callback);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(8), dp(7), dp(8), dp(7));
        return row;
    }

    private void returnSelection(int action, String pkg) {
        setResult(RESULT_OK, new Intent().putExtra(ACTION, action).putExtra(PACKAGE, pkg)
                .putExtra(RULE, getIntent().getStringExtra(RULE)));
        finish();
    }
}
