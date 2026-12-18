package dev.ohealth.watchlocal;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Full-screen incoming-call card shown on the watch face when a WeChat call arrives.
 * Triggered by {@link WristGestureService} whenever the accessibility overlay contains
 * the WeChat call answer/decline buttons.  Dismissed automatically when the call
 * disappears or after 30 seconds.
 */
public final class WeChatCallActivity extends WatchPage {

    private static volatile boolean wantVisible;
    private static java.lang.ref.WeakReference<WeChatCallActivity> current;

    /**
     * Called from the main thread by {@link WristGestureService#checkPanel()} whenever
     * the call state changes.
     *
     * @param ctx     service context (used to start the activity)
     * @param ringing true when a WeChat incoming-call overlay is visible
     */
    static void notifyCallState(Context ctx, boolean ringing) {
        notifyCallState(ctx, ringing, false);
    }

    static void notifyCallState(Context ctx, boolean ringing, boolean video) {
        wantVisible = ringing;
        if (ringing) {
            ctx.startActivity(new Intent(ctx, WeChatCallActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("video", video));
        } else {
            WeChatCallActivity a = current != null ? current.get() : null;
            if (a != null) a.finish();
        }
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable autoFinish = this::finish;
    private boolean dispatching;
    private int generation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED |
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        current = new java.lang.ref.WeakReference<>(this);

        boolean round = getResources().getConfiguration().isScreenRound();
        int inset = dp(round ? 32 : 16);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A0A0A);
        root.setPadding(inset, dp(round ? 36 : 20), inset, dp(round ? 48 : 24));
        setContentView(root);

        // Caller label
        TextView title = text(root, "微信来电", 20, 0xFFFFFFFF);
        title.setGravity(android.view.Gravity.CENTER);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(16));

        // Answer button — green
        TextView answerBtn = text(root, "✆  接听", 16, 0xFF000000);
        styleCallButton(answerBtn, 0xFF4CAF50);
        answerBtn.setOnClickListener(v -> dispatch(true));

        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, dp(12));
        root.addView(new android.view.View(this), gap);

        // Decline button — red
        TextView declineBtn = text(root, "✕  拒接", 16, 0xFFFFFFFF);
        styleCallButton(declineBtn, 0xFFE53935);
        declineBtn.setOnClickListener(v -> dispatch(false));
    }

    private void styleCallButton(TextView tv, int bgColor) {
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(24));
        tv.setBackground(bg);
        tv.setGravity(android.view.Gravity.CENTER);
        tv.setMinHeight(dp(48));
        tv.setPadding(0, dp(4), 0, dp(4));
    }

    private void dispatch(boolean accept) {
        if (dispatching) return;
        dispatching = true;
        final int myGeneration = ++generation;
        String mode = accept ? "call_answer" : "call_decline";
        new Thread(() -> {
            String msg;
            try {
                String id = java.util.UUID.randomUUID().toString();
                org.json.JSONObject result = RelayClient.request(
                        WeChatCallActivity.this, "", mode, id);
                msg = result.optString("message", accept ? "来电已接听" : "来电已拒接");
            } catch (RelayClient.NotSubmittedException e) {
                msg = "指令未能提交，请检查蓝牙连接";
            } catch (Exception e) {
                msg = accept ? "接听失败" : "拒接失败";
            }
            final String finalMsg = msg;
            ui.post(() -> {
                if (myGeneration != generation) return;
                ResultActivity.publish(WeChatCallActivity.this, finalMsg);
                finish();
            });
        }, "wechat-call-relay").start();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!wantVisible) finish();
        else ui.postDelayed(autoFinish, 30_000);
    }

    @Override protected void onPause() {
        super.onPause();
        ui.removeCallbacks(autoFinish);
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(autoFinish);
        WeChatCallActivity a = current != null ? current.get() : null;
        if (a == this) current = null;
        super.onDestroy();
    }
}
