package dev.ohealth.bridge.mijia;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import dev.ohealth.bridge.Xp;

/** Host glass material and typography, with a compact appliance layout. */
final class HonorDeviceStyle {
    private static int resource(Context ctx, String name, String type) {
        return ctx.getResources().getIdentifier(name, type, HonorDeviceCenter.PACKAGE);
    }
    static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }
    static TextView text(Context ctx, String value, int size, float alpha) {
        TextView view = new TextView(ctx);
        view.setText(value); view.setTextSize(size); view.setTextColor(Color.WHITE);
        view.setAlpha(alpha); view.setIncludeFontPadding(false);
        return view;
    }
    static GradientDrawable round(int color, int radius) {
        GradientDrawable result = new GradientDrawable(); result.setColor(color); result.setCornerRadius(radius);
        return result;
    }
    static void button(View view) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x28ffffff),
                round(0x1affffff, dp(view.getContext(), 20)), null));
    }
    static View card(Context ctx, String name, String state, boolean add, boolean active) {
        FrameLayout view = new FrameLayout(ctx);
        LinearLayout content = new LinearLayout(ctx);
        ImageView icon = new ImageView(ctx);
        TextView label = text(ctx, name, 12, .92f), info = text(ctx, state, 10, .6f);
        try {
            // Reuse only native views/material; never register a fake phone/Bluetooth device.
            View nativeLayout = LayoutInflater.from(ctx).inflate(resource(ctx, "device_ball_view", "layout"), null, false);
            LinearLayout nativeContent = nativeLayout.findViewById(resource(ctx, "content_layout", "id"));
            TextView nativeLabel = nativeLayout.findViewById(resource(ctx, "device_ball_name", "id"));
            TextView nativeInfo = nativeLayout.findViewById(resource(ctx, "device_ball_info", "id"));
            ImageView nativeIcon = nativeLayout.findViewById(resource(ctx, "icon_image_view", "id"));
            View material = nativeLayout.findViewById(resource(ctx, "container_frosted", "id"));
            if (nativeContent == null || nativeLabel == null || nativeInfo == null || nativeIcon == null || material == null)
                throw new IllegalStateException("Native device layout changed");
            // The native material chooses rounded rectangles whenever width != height.
            Xp.callMethod(material, "setCornerRadius", (float)dp(ctx, 18));
            ((ViewGroup)nativeIcon.getParent()).removeView(nativeIcon);
            ((ViewGroup)nativeLabel.getParent()).removeView(nativeLabel);
            ((ViewGroup)nativeInfo.getParent()).removeView(nativeInfo);
            nativeContent.removeAllViews();
            content = nativeContent; icon = nativeIcon; label = nativeLabel; info = nativeInfo;
            view.addView(nativeLayout, new FrameLayout.LayoutParams(-1, -1));
        } catch (Throwable e) {
            Xp.log("OHealthBridge.MijiaCenter", "native card visual fallback: " + e.getClass().getSimpleName());
            view.setBackground(round(0x22ffffff, dp(ctx, 18)));
            view.addView(content, new FrameLayout.LayoutParams(-1, -1));
        }
        content.setOrientation(LinearLayout.HORIZONTAL); content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(ctx, 11), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));
        icon.setId(resource(ctx, "icon_image_view", "id"));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER); icon.setAdjustViewBounds(false); icon.setAlpha(1f);
        if (add) {
            int plus = resource(ctx, "ic_menu_add_device", "drawable");
            icon.setImageResource(plus != 0 ? plus : android.R.drawable.ic_input_add);
        } else {
            icon.setImageResource(android.R.drawable.ic_lock_power_off);
            icon.setImageTintList(ColorStateList.valueOf(0xffdddddd));
        }
        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32));
        imageParams.setMarginEnd(dp(ctx, 9)); content.addView(icon, imageParams);
        LinearLayout copy = new LinearLayout(ctx); copy.setOrientation(1); copy.setGravity(Gravity.CENTER_VERTICAL);
        label.setText(name); label.setTextSize(12); label.setMaxLines(2); label.setMinLines(1);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setTextColor(Color.WHITE); label.setAlpha(.92f); label.setIncludeFontPadding(false);
        label.setPadding(0, 0, 0, 0); label.setGravity(Gravity.START); label.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(label, new LinearLayout.LayoutParams(-1, -2));
        info.setText(state); info.setTextSize(10); info.setMaxLines(1); info.setMinLines(1);
        info.setGravity(Gravity.START); info.setEllipsize(TextUtils.TruncateAt.END);
        info.setTextColor(active ? 0xffa9caff : 0x99ffffff); info.setIncludeFontPadding(false);
        info.setVisibility(state.isEmpty() ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams stateParams = new LinearLayout.LayoutParams(-1, -2); stateParams.topMargin = dp(ctx, 3);
        copy.addView(info, stateParams); content.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        GradientDrawable rim = round(Color.TRANSPARENT, dp(ctx, 18));
        rim.setStroke(dp(ctx, 1), active ? 0x6685adf5 : 0x18ffffff);
        view.setForeground(new RippleDrawable(ColorStateList.valueOf(0x28ffffff), rim, round(Color.WHITE, dp(ctx, 18))));
        view.setFocusable(true); return view;
    }
    static ImageView image(View card) {
        return card.findViewById(resource(card.getContext(), "icon_image_view", "id"));
    }
}
