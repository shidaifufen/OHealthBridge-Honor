package dev.ohealth.bridge.fluid;

import android.content.Context;
import android.content.Intent;
import android.app.KeyguardManager;
import android.net.Uri;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;

/** Transit content inside HONOR's card. The system owns the window and its animation. */
final class HonorTransitCardView extends LinearLayout {
    private final float density;
    private final TextView station, heading, line, detail, eta, overview;
    private final Progress progress;
    private final RouteTrack track;
    private final LinearLayout actions, chips;
    private final HorizontalScrollView itinerary;
    private String itinerarySignature = "";
    private int selectedLeg=-1;

    HonorTransitCardView(Context context, JSONObject model, Runnable openedExternal) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        setPadding(dp(17), dp(13), dp(17), dp(13));
        setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        heading = text(22, 0xfff3f5fa, true);
        heading.setMaxLines(2);
        top.addView(heading, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        ImageView app = new ImageView(context);
        app.setContentDescription("高德地图");
        try { app.setImageDrawable(context.getPackageManager().getApplicationIcon("com.autonavi.minimap")); }
        catch (Exception ignored) { }
        LayoutParams icon = new LayoutParams(dp(24), dp(24)); icon.leftMargin = dp(12);
        top.addView(app, icon); addView(top);
        station = text(15, 0xffe0e8f5, false); station.setMaxLines(2); add(station, 5);
        line = text(12, 0xfff6f8fc, true); line.setSingleLine();
        line.setPadding(dp(7), dp(3), dp(7), dp(3));
        actions = new LinearLayout(context); actions.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams actionsLayout = new LayoutParams(LayoutParams.MATCH_PARENT, dp(29)); actionsLayout.topMargin = dp(6);
        addView(actions, actionsLayout);
        line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout routeLabel = new LinearLayout(context);
        routeLabel.addView(line, new LayoutParams(LayoutParams.WRAP_CONTENT, dp(25)));
        actions.addView(routeLabel, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        Intent rideCode = new Intent(Intent.ACTION_VIEW, Uri.parse("alipays://platformapi/startapp?appId=200011235"))
                .setPackage("com.eg.android.AlipayGphone").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (rideCode.resolveActivity(context.getPackageManager()) != null) {
            TextView code = text(12, 0xffe0e8f5, false); code.setText("乘车码 ›");
            code.setGravity(Gravity.CENTER); code.setPadding(dp(10), 0, dp(10), 0);
            code.setBackground(rounded(0xff303a48, 8));
            code.setContentDescription("打开支付宝乘车码");
            code.setOnClickListener(v -> {
                KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
                if (keyguard != null && keyguard.isKeyguardLocked()) {
                    Toast.makeText(context, "请先解锁手机，再打开乘车码", Toast.LENGTH_SHORT).show(); return;
                }
                try { context.startActivity(rideCode);if(openedExternal!=null)openedExternal.run(); }
                catch (RuntimeException e) { Toast.makeText(context, "暂时无法打开支付宝乘车码", Toast.LENGTH_SHORT).show(); }
            });
            LayoutParams codeLayout = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(29));
            codeLayout.leftMargin = dp(8);
            actions.addView(code, codeLayout);
        }
        detail = text(13, 0xffb8beca, false); detail.setMaxLines(2); add(detail, 6);
        eta = text(12, 0xffb8c6db, false); eta.setMaxLines(2); add(eta, 5);
        progress = new Progress(context); LayoutParams bar = new LayoutParams(LayoutParams.MATCH_PARENT, dp(41));
        bar.topMargin = dp(9); addView(progress, bar);
        overview=text(11,0xffa8afbc,false);add(overview,9);
        track = new RouteTrack(context); LayoutParams trackLayout = new LayoutParams(LayoutParams.MATCH_PARENT, dp(8));
        trackLayout.topMargin = dp(4); addView(track, trackLayout);
        itinerary = new HorizontalScrollView(context); itinerary.setHorizontalScrollBarEnabled(false);
        itinerary.setFillViewport(true); itinerary.setOverScrollMode(OVER_SCROLL_NEVER);
        chips = new LinearLayout(context); chips.setGravity(Gravity.CENTER_VERTICAL);
        itinerary.addView(chips, new HorizontalScrollView.LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)));
        itinerary.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->centerCurrentLeg());
        LayoutParams route = new LayoutParams(LayoutParams.MATCH_PARENT, dp(32)); route.topMargin = dp(4);
        addView(itinerary, route); update(model);
    }
    void update(JSONObject model) {
        TransitPresentation.CardText card = TransitPresentation.cardText(model);
        heading.setText(card.action);
        show(station, card.station);
        show(line, card.line);
        int color = model.optInt("color", 0xff2692ee) | 0xff000000;
        line.setTextColor(Color.luminance(color) > .31 ? 0xff101722 : 0xffffffff);
        line.setBackground(rounded(color, 6));
        actions.setVisibility(card.line.isEmpty() && actions.getChildCount() == 1 ? GONE : VISIBLE);
        show(detail, card.detail);
        show(eta, card.timing);
        progress.model = model;
        boolean hasProgress = model.has("progress") && !model.optString("end").isEmpty();
        progress.setVisibility(hasProgress ? VISIBLE : GONE);
        progress.invalidate();
        JSONArray legs = model.optJSONArray("legs"); int selected = model.optInt("index", -1);
        if (legs == null || selected < 0 || selected >= legs.length()) selected = -1;
        selectedLeg=selected;
        overview.setText("全程概览"+(legs!=null&&selected>=0?"  ·  第 "+(selected+1)+" / "+legs.length()+" 段":""));
        overview.setVisibility(legs!=null&&legs.length()>1?VISIBLE:GONE);
        itinerary.setVisibility(overview.getVisibility());
        track.setVisibility(overview.getVisibility());
        track.legs = legs;
        track.selected = selected;
        track.invalidate();
        boolean waiting = "wait".equals(model.optString("state"));
        String nextItinerary = String.valueOf(legs) + "|" + selected + "|" + waiting;
        if (!nextItinerary.equals(itinerarySignature)) {
            itinerarySignature = nextItinerary;
            chips.removeAllViews();
            if (legs != null) for (int i = 0; i < legs.length(); i++) {
                JSONObject leg = legs.optJSONObject(i);
                if (leg == null) continue;
                String label = leg.optString("label").replaceAll("[（(].*", "").trim();
                int routeColor = leg.optInt("color", 0xff8b919a) | 0xff000000;
                boolean current = i == selected;
                if (current && waiting && ("步行".equals(label) || "换乘".equals(label))) label = "候车";
                int ink = current && Color.luminance(routeColor) > .31 ? 0xff111923 : 0xfff8fbff;
                TextView chip = text(11, ink, current);
                chip.setText(label);
                chip.setContentDescription((current ? "当前路段 " : i < selected ? "已完成 " : "") + label);
                chip.setMaxLines(1);
                chip.setHorizontallyScrolling(false);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(8), 0, dp(8), 0);
                chip.setMaxWidth(dp(136));
                GradientDrawable shape = rounded(current ? routeColor : 0xff26313e, 9);
                if (current) shape.setStroke(dp(1), 0xffd8e4f4);
                chip.setBackground(shape);
                LayoutParams cell = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(29));
                if (i > 0) cell.leftMargin = dp(5);
                chips.addView(chip, cell);
            }
            itinerary.post(this::centerCurrentLeg);
        }
    }
    private static void show(TextView view, String value) {
        view.setText(value);
        view.setVisibility(value.isEmpty() ? GONE : VISIBLE);
    }
    private void centerCurrentLeg(){
        if(selectedLeg<0||selectedLeg>=chips.getChildCount()||itinerary.getWidth()==0)return;
        View active=chips.getChildAt(selectedLeg);
        int contentWidth = chips.getWidth() - chips.getPaddingLeft() - chips.getPaddingRight();
        int side=contentWidth>itinerary.getWidth()?Math.max(0,(itinerary.getWidth()-active.getWidth())/2):0;
        if(chips.getPaddingLeft()!=side){chips.setPadding(side,0,side,0);itinerary.post(this::centerCurrentLeg);return;}
        itinerary.smoothScrollTo(Math.max(0,active.getLeft()-(itinerary.getWidth()-active.getWidth())/2),0);
    }
    private int dp(float n) { return Math.round(n * density); }
    private GradientDrawable rounded(int color, int radius) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d; }
    private TextView text(int size, int color, boolean bold) {
        TextView v = new TextView(getContext()); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        v.setIncludeFontPadding(false); v.setEllipsize(android.text.TextUtils.TruncateAt.END); return v;
    }
    private void add(View v, int top) { LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT); lp.topMargin = dp(top); addView(v, lp); }
    private static final class RouteTrack extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        JSONArray legs;
        int selected;
        RouteTrack(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            if (legs == null || legs.length() < 2 || getWidth() <= 0) return;
            int count = legs.length();
            float density = getResources().getDisplayMetrics().density;
            float gap = Math.min(3 * density, (float)getWidth() / (count * 3));
            float width = getWidth() - (count - 1) * gap;
            float guaranteed = Math.min(5 * density, width / count);
            int total = 0;
            for (int i = 0; i < count; i++) total += weight(legs.optJSONObject(i));
            float x = 0;
            for (int i = 0; i < count; i++) {
                JSONObject leg = legs.optJSONObject(i);
                float end = i == count - 1 ? getWidth()
                        : x + guaranteed + (width - guaranteed * count) * weight(leg) / total;
                int color = leg == null ? 0xff8b919a : leg.optInt("color", 0xff8b919a);
                paint.setColor(color);
                paint.setAlpha(i == selected ? 255 : selected >= 0 && i < selected ? 155 : 85);
                float barHeight = (i == selected ? 7 : 4) * density, y = (getHeight() - barHeight) / 2f;
                canvas.drawRoundRect(x, y, end, y + barHeight, 2 * density, 2 * density, paint);
                x = end + gap;
            }
        }
        private static int weight(JSONObject leg) {
            return leg == null ? 1 : Math.max(1, Math.min(7200, leg.optInt("weight", 1)));
        }
    }
    private static final class Progress extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG); final float d; JSONObject model;
        Progress(Context c) { super(c); d = getResources().getDisplayMetrics().density; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onDraw(Canvas canvas) {
            if (model == null || getWidth() <= 0) return;
            float left = 8*d, right = getWidth()-8*d, y = 11*d;
            int color = model.optInt("color", 0xff2692ee);
            float p = (float)Math.max(0, Math.min(1, model.optDouble("progress", 0)));
            float current = left + (right-left)*p;
            paint.setColor(color); paint.setAlpha(75); canvas.drawRoundRect(left, y-3*d, right, y+3*d, 3*d, 3*d, paint);
            paint.setAlpha(255); canvas.drawRoundRect(left, y-3*d, Math.max(left+2*d, current), y+3*d, 3*d, 3*d, paint);
            paint.setColor(0xffdbe6f9);
            for (float x=left+16*d; x<current-8*d; x+=16*d) { paint.setStrokeWidth(1.5f*d); canvas.drawLine(x-3*d,y-2*d,x,y,paint);canvas.drawLine(x,y,x-3*d,y+2*d,paint); }
            paint.setColor(0xffd5dce8); canvas.drawCircle(left,y,3*d,paint);canvas.drawCircle(right,y,3*d,paint);
            paint.setColor(0xfffafcff); canvas.drawCircle(current,y,6*d,paint);
            paint.setColor(color); canvas.drawCircle(current,y,4*d,paint);
            String start=model.optString("start","当前位置"), end=model.optString("end",model.optString("station"));
            paint.setColor(0xff9ca5b5);paint.setTextSize(11*d);paint.setTypeface(Typeface.DEFAULT);
            start=fit(start,(right-left)*.43f);end=fit(end,(right-left)*.43f);
            canvas.drawText(start,left,y+26*d,paint);canvas.drawText(end,right-paint.measureText(end),y+26*d,paint);
        }
        private String fit(String s,float width){if(paint.measureText(s)<=width)return s;while(s.length()>1&&paint.measureText(s+"…")>width)s=s.substring(0,s.length()-1);return s+"…";}
    }
}
