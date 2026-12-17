package dev.ohealth.watchlocal;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/** A brief, non-interactive acknowledgement while the watch is already awake. */
final class WristGestureIndicator {
    private final Context context;
    private final Handler main;
    private final WindowManager windows;
    private final Runnable fade = this::fadeOut;
    private TextView label;

    WristGestureIndicator(Context context, Handler main) {
        this.context = context;
        this.main = main;
        windows = context.getSystemService(WindowManager.class);
    }

    void show(String text, boolean accepted) {
        if (windows == null) return;
        main.removeCallbacks(fade);
        try {
            boolean adding = label == null;
            if (adding) {
                label = new TextView(context);
                label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                label.setTextSize(10f);
                label.setSingleLine();
                label.setPadding(dp(8), dp(3), dp(8), dp(3));
                label.setGravity(Gravity.CENTER);
            }
            int accent = accepted ? 0xFFCCE1E4 : 0xFFE5CFA6;
            GradientDrawable background = new GradientDrawable();
            background.setColor(0xB822272A);
            background.setCornerRadius(dp(30));
            label.setBackground(background);
            label.setTextColor(accent);
            label.setText(text);
            label.animate().cancel();
            label.setAlpha(1f);
            if (adding) {
                WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
                params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                params.y = dp(30);
                windows.addView(label, params);
            }
            main.postDelayed(fade, 400);
        } catch (RuntimeException error) {
            clear();
            android.util.Log.d("WatchWristGesture", "indicator unavailable", error);
        }
    }

    private void fadeOut() {
        if (label != null) label.animate().alpha(0f).setDuration(120).withEndAction(this::clear).start();
    }

    void clear() {
        main.removeCallbacks(fade);
        if (label == null) return;
        TextView previous = label;
        label = null;
        previous.animate().cancel();
        if (previous.isAttachedToWindow()) windows.removeViewImmediate(previous);
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
