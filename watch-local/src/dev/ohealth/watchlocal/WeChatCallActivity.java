package dev.ohealth.watchlocal;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.ohealth.transfer.CallLabel;
import java.lang.ref.WeakReference;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** The watch acknowledges delivery only after the paired invitation has a focused window. */
public final class WeChatCallActivity extends WatchPage {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeakReference<WeChatCallActivity> current = new WeakReference<>(null);
    private static Invitation active;

    private static final class Invitation {
        final String id, name;
        final boolean video;
        final long deadline;
        final CountDownLatch visible = new CountDownLatch(1);
        volatile boolean expired;
        boolean restored;

        Invitation(JSONObject event, String id) {
            this.id = id;
            name = CallLabel.display(event.optString(CallLabel.EXTRA, ""));
            video = event.optBoolean("video");
            long remaining = event.optLong("expires") - System.currentTimeMillis();
            deadline = SystemClock.elapsedRealtime() + Math.min(45_000, remaining);
        }

        boolean valid() { return !expired && SystemClock.elapsedRealtime() < deadline; }
    }

    /** Called on the paired relay worker, not the UI thread. */
    static Bundle receive(Context context, JSONObject event) throws Exception {
        Bundle result = new Bundle();
        if (!CompanionFeatures.has(context, CompanionFeatures.VOICE)
                || !CompanionFeatures.has(context, CompanionFeatures.NAVIGATION)) return result;
        String id = event.getString("call_id");
        if (!UUID.fromString(id).toString().equals(id)) return result;
        if (!event.getBoolean("ringing")) {
            MAIN.post(() -> {
                if (active != null && id.equals(active.id)) dismiss(active);
            });
            result.putBoolean("ok", true);
            result.putString("message", "call_closed");
            return result;
        }
        Invitation next = new Invitation(event, id);
        if (!next.valid()) return result;
        MAIN.post(() -> {
            if (!next.valid()) return;
            if (active != null && !active.id.equals(next.id)) active.expired = true;
            active = next;
            try {
                context.startActivity(new Intent(context, WeChatCallActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra("call_id", id));
            } catch (RuntimeException unavailable) {
                next.expired = true;
                next.visible.countDown();
                dismiss(next);
            }
        });
        boolean shown = next.visible.await(1500, TimeUnit.MILLISECONDS) && next.valid();
        if (!shown) {
            next.expired = true;
            MAIN.post(() -> dismiss(next));
        }
        result.putBoolean("ok", shown);
        result.putString("message", shown ? "call_visible" : "call_unavailable");
        return result;
    }

    private static void dismiss(Invitation call) {
        if (call != active) return;
        active = null;
        call.expired = true;
        WeChatCallActivity page = current.get();
        if (page != null && (page.call == call || page.call != null && page.call.expired)) {
            page.clearDialogListener();
            page.finish();
        }
    }

    private Invitation call;
    private TextView title, detail, answer, reject;
    private final Runnable timeout = () -> dismiss(call);
    private boolean dispatching;
    private final Runnable dialogListener = this::onDuplicateDialog;
    private final WristGestureService.CallControls controls = this::pressCallButton;

    private boolean pressCallButton(boolean accept) {
        if (call == null || call != active || !call.valid() || dispatching
                || !hasWindowFocus() || isFinishing() || isDestroyed()) return false;
        TextView button = accept ? answer : reject;
        return button.isEnabled() && button.isShown() && button.performClick();
    }

    private void onDuplicateDialog() {
        Invitation selected = call;
        if (selected == null || selected != active || selected.restored || !selected.valid()
                || isFinishing() || isDestroyed() || dispatching || hasWindowFocus()) return;
        selected.restored = true;
        try {
            startActivity(new Intent(this, WeChatCallActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("call_id", selected.id));
            android.util.Log.i("WatchVoiceCall", "restored card after system WeChat dialog");
        } catch (RuntimeException error) {
            android.util.Log.w("WatchVoiceCall", "call window restore failed " + error.getClass().getSimpleName());
        }
    }

    private void clearDialogListener() {
        WristGestureService.setCallFocus(controls, false);
        if (WristGestureService.onWeChatDialog == dialogListener) WristGestureService.onWeChatDialog = null;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        current = new WeakReference<>(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFF090B0E);
        root.setPadding(dp(31), dp(12), dp(31), dp(12));
        title = text(root, "", 19, 0xFFFFFFFF);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        detail = text(root, "", 13, 0xFFBFC8D5);
        detail.setGravity(Gravity.CENTER);
        detail.setPadding(0, dp(3), 0, dp(14));
        LinearLayout actions = new LinearLayout(this);
        root.addView(actions, new LinearLayout.LayoutParams(-1, dp(48)));
        reject = button(actions, false);
        answer = button(actions, true);
        setContentView(root);
        bind(getIntent());
    }

    private TextView button(LinearLayout row, boolean accept) {
        TextView view = text(row, accept ? "接听" : "拒接", 15, 0xFFFFFFFF);
        view.setContentDescription(accept ? "接听微信来电" : "拒接微信来电");
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
        params.setMargins(dp(4), 0, dp(4), 0);
        view.setLayoutParams(params);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(accept ? 0xFF118552 : 0xFFC63841);
        bg.setCornerRadius(dp(24));
        view.setBackground(bg);
        view.setGravity(Gravity.CENTER);
        view.setOnClickListener(v -> dispatch(accept));
        return view;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        bind(intent);
    }

    private void bind(Intent intent) {
        if (active == null || !active.valid() || !active.id.equals(intent.getStringExtra("call_id"))) {
            finish();
            return;
        }
        call = active;
        WristGestureService.onWeChatDialog = dialogListener;
        title.setText(call.name);
        detail.setText(call.video ? "微信视频来电" : "微信语音来电");
        busy(false);
        MAIN.removeCallbacks(timeout);
        MAIN.postDelayed(timeout, call.deadline - SystemClock.elapsedRealtime());
        if (hasWindowFocus()) {
            call.visible.countDown();
            WristGestureService.setCallFocus(controls, true);
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        WristGestureService.setCallFocus(controls, focused && call != null && call == active);
        if (focused && call != null && call == active) call.visible.countDown();
    }

    private void busy(boolean value) {
        dispatching = value;
        answer.setEnabled(!value);
        reject.setEnabled(!value);
    }

    private void dispatch(boolean accept) {
        Invitation selected = call;
        if (dispatching || selected == null || selected != active || !selected.valid()) return;
        busy(true);
        detail.setText(accept ? "正在接听…" : "正在拒接…");
        new Thread(() -> {
            boolean sent = false;
            try {
                JSONObject reply = RelayClient.request(getApplicationContext(), selected.id,
                        accept ? "call_answer" : "call_decline", UUID.randomUUID().toString());
                sent = reply.optBoolean("ok");
            } catch (Exception unavailable) {
                android.util.Log.w("WatchVoiceCall", "watch_control_failed " + unavailable.getClass().getSimpleName());
            }
            final boolean ok = sent;
            MAIN.post(() -> {
                if (selected != active || selected != call || isDestroyed()) return;
                if (ok) dismiss(selected);
                else {
                    busy(false);
                    detail.setText("操作未确认，请在手机查看");
                }
            });
        }, "WeChatCallControl").start();
    }

    @Override protected void onDestroy() {
        clearDialogListener();
        MAIN.removeCallbacks(timeout);
        if (current.get() == this) current.clear();
        if (isFinishing() && active == call) active = null;
        super.onDestroy();
    }
}
