package dev.ohealth.watchlocal;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.widget.TextView;

public final class ResultActivity extends WatchPage {
    private static final String RESULT = "dev.ohealth.watchlocal.RESULT";
    private TextView text;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refresh(); }
    };

    static void publish(Context context, String message) {
        context.getSharedPreferences("result", MODE_PRIVATE).edit().putString("message", message).apply();
        context.sendBroadcast(new Intent(RESULT).setPackage(context.getPackageName()));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        text = body(card(page("米家结果")), "");
        IntentFilter filter = new IntentFilter(RESULT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, filter);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        refresh();
    }

    private void refresh() {
        text.setText(getSharedPreferences("result", MODE_PRIVATE).getString("message", "等待指令"));
    }

    @Override protected void onDestroy() {
        unregisterReceiver(receiver);
        super.onDestroy();
    }
}
