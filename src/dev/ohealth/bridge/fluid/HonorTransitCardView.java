package dev.ohealth.bridge.fluid;

import android.content.Context;
import android.content.Intent;
import android.app.KeyguardManager;
import android.net.Uri;
import android.graphics.Canvas;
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
    private final TextView station, heading, line, detail, eta;
    private final Progress progress;
    private final LinearLayout chips;
    private final HorizontalScrollView itinerary;
    private final TextView overview;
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
        station = text(23, 0xfff3f5fa, true);
        station.setSingleLine();
        top.addView(station, new LayoutParams(0, dp(32), 1));
        ImageView app = new ImageView(context);
        app.setContentDescription("高德地图");
        try { app.setImageDrawable(context.getPackageManager().getApplicationIcon("com.autonavi.minimap")); }
        catch (Exception ignored) { }
        LayoutParams icon = new LayoutParams(dp(24), dp(24)); icon.leftMargin = dp(12);
        top.addView(app, icon); addView(top);
        heading = text(14, 0xffa8afbc, false); heading.setSingleLine(); add(heading, 3);
        line = text(12, 0xfff6f8fc, true); line.setSingleLine();
        line.setPadding(dp(7), dp(3), dp(7), dp(3));
        LinearLayout actions = new LinearLayout(context); actions.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams actionsLayout = new LayoutParams(LayoutParams.MATCH_PARENT, dp(29)); actionsLayout.topMargin = dp(6);
        addView(actions, actionsLayout);
        line.setMaxWidth(dp(235)); actions.addView(line, new LayoutParams(LayoutParams.WRAP_CONTENT, dp(25)));
        actions.addView(new View(context), new LayoutParams(0, 1, 1));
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
            actions.addView(code, new LayoutParams(LayoutParams.WRAP_CONTENT, dp(29)));
        }
        detail = text(13, 0xffb8beca, false); detail.setMaxLines(2); add(detail, 6);
        progress = new Progress(context); LayoutParams bar = new LayoutParams(LayoutParams.MATCH_PARENT, dp(49));
        bar.topMargin = dp(9); addView(progress, bar);
        eta = text(12, 0xffa8afbc, false); eta.setSingleLine(); add(eta, 1);
        overview=text(10,0xff929eae,false);add(overview,8);
        itinerary = new HorizontalScrollView(context); itinerary.setHorizontalScrollBarEnabled(false);
        itinerary.setFillViewport(true); itinerary.setOverScrollMode(OVER_SCROLL_NEVER);
        chips = new LinearLayout(context); chips.setGravity(Gravity.CENTER_VERTICAL);
        itinerary.addView(chips, new HorizontalScrollView.LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)));
        itinerary.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->centerCurrentLeg());
        LayoutParams route = new LayoutParams(LayoutParams.MATCH_PARENT, dp(32)); route.topMargin = dp(4);
        addView(itinerary, route); update(model);
    }
    void update(JSONObject model) {
        String name = model.optString("station"), instruction = model.optString("heading");
        station.setText(name.isEmpty() ? instruction : name);
        heading.setText(name.isEmpty() ? "公交导航" : instruction);
        String route = model.optString("line"); line.setText(route); line.setVisibility(route.isEmpty() ? GONE : VISIBLE);
        GradientDrawable badge = rounded(model.optInt("color", 0xff2692ee), 5); line.setBackground(badge);
        String info = model.optString("detail"); detail.setText(info); detail.setVisibility(info.isEmpty() ? GONE : VISIBLE);
        eta.setText(model.optString("eta")); progress.model = model; progress.invalidate();
        JSONArray legs = model.optJSONArray("legs"); int selected = model.optInt("index", -1);
        selectedLeg=selected;
        overview.setText("全程概览"+(legs!=null&&selected>=0?"  ·  第 "+(selected+1)+" / "+legs.length()+" 段":""));
        overview.setVisibility(legs!=null&&legs.length()>0?VISIBLE:GONE);itinerary.setVisibility(overview.getVisibility());
        String nextItinerary = String.valueOf(legs) + "|" + selected+"|"+model.optInt("color",0xff2692ee);
        if (!nextItinerary.equals(itinerarySignature)) {
        itinerarySignature = nextItinerary;
        chips.removeAllViews();
        if (legs != null) for (int i = 0; i < legs.length(); i++) {
            JSONObject leg = legs.optJSONObject(i); if (leg == null) continue;
            String label = leg.optString("label").replaceAll("[（(].*", "").replace("步行至终点", "步行");
            int routeColor=leg.optInt("color",model.optInt("color",0xff2692ee));
            if(label.contains("号线")&&(routeColor==0xff8b919a||routeColor==0xff848b94))routeColor=model.optInt("color",0xff2692ee);
            int rgb=routeColor&0x00ffffff;
            boolean bright=android.graphics.Color.red(routeColor)*.299+android.graphics.Color.green(routeColor)*.587+android.graphics.Color.blue(routeColor)*.114>170;
            TextView chip = text(10,i==selected?(bright?0xff111923:0xfff8fbff):0xffe0e6ed,i==selected);
            chip.setText((i<selected?"✓  ":(i+1)+"  ")+label); chip.setSingleLine(); chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(4), 0, dp(4), 0);
            GradientDrawable shape = rounded(i==selected?(0xff000000|rgb):i<selected?(0x88000000|rgb):0x00000000,8);
            shape.setStroke(dp(1),i==selected?0xffe5edfa:(0xff000000|rgb));chip.setBackground(shape);
            int available=Math.max(dp(230),getResources().getDisplayMetrics().widthPixels-dp(70));
            int visible=Math.min(5,legs.length());int width=(available-dp(4)*(visible-1))/visible;
            LayoutParams cell = new LayoutParams(Math.max(dp(56),width), dp(30));
            if(i > 0) cell.leftMargin = dp(4); chips.addView(chip, cell);
        }
        itinerary.post(this::centerCurrentLeg);
        }
        setContentDescription(instruction + "，" + name + "，" + info + "，" + model.optString("eta"));
    }
    private void centerCurrentLeg(){
        if(selectedLeg<0||selectedLeg>=chips.getChildCount()||itinerary.getWidth()==0)return;
        View active=chips.getChildAt(selectedLeg);
        int side=chips.getChildCount()>5?Math.max(0,(itinerary.getWidth()-active.getWidth())/2):0;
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
