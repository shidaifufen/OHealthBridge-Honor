package dev.ohealth.watchlocal;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Shared round-screen layout and left-edge back behavior. */
abstract class WatchPage extends Activity {
    private float startX, startY;
    private boolean edge;

    final int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    final LinearLayout page(String title) {
        getWindow().setStatusBarColor(0xFF0A0A0A);
        getWindow().setNavigationBarColor(0xFF0A0A0A);
        boolean round = getResources().getConfiguration().isScreenRound();
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0A0A0A);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int inset = dp(round ? 30 : 16);
        root.setPadding(inset, dp(round ? 28 : 16), inset, dp(round ? 42 : 20));
        scroll.addView(root);
        setContentView(scroll);
        TextView heading = text(root, title, 20, 0xFFFFFFFF);
        heading.setGravity(Gravity.CENTER);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setPadding(0, 0, 0, dp(10));
        return root;
    }

    final LinearLayout card(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xFF181C22);
        background.setCornerRadius(dp(16));
        card.setBackground(background);
        card.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(8);
        parent.addView(card, params);
        return card;
    }

    final TextView text(LinearLayout parent, String label, int size, int color) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor(color);
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    final TextView body(LinearLayout parent, String label) {
        TextView view = text(parent, label, 13, 0xFFCCD2DB);
        view.setPadding(0, dp(4), 0, dp(6));
        return view;
    }

    final TextView action(LinearLayout parent, String label, Runnable run) {
        TextView view = text(parent, label, 14, 0xFF8AC5FF);
        view.setMinHeight(dp(44));
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setFocusable(true);
        view.setBackgroundResource(android.R.drawable.list_selector_background);
        view.setOnClickListener(v -> run.run());
        return view;
    }

    final void section(LinearLayout parent, String label) {
        TextView view = text(parent, label, 13, 0xFFAAC4E0);
        view.setPadding(dp(4), dp(5), dp(4), dp(4));
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = event.getX();
                startY = event.getY();
                View decor = getWindow().getDecorView();
                float relativeY = startY / Math.max(1f, decor.getHeight());
                edge = startX <= dp(24) && relativeY >= .25f && relativeY <= .75f;
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(event.getY() - startY) > dp(16)
                        && Math.abs(event.getY() - startY) > event.getX() - startX) edge = false;
                break;
            case MotionEvent.ACTION_UP:
                float dx = event.getX() - startX;
                float dy = Math.abs(event.getY() - startY);
                boolean back = edge && dx >= dp(44) && dx >= 1.8f * dy
                        && event.getEventTime() - event.getDownTime() <= 900;
                edge = false;
                if (back) {
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    onBackPressed();
                    return true;
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                edge = false;
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(event);
    }
}
