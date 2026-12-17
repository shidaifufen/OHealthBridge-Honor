package dev.ohealth.watchlocal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Practice-page live meter for one gesture's key numeric signal.
 *
 * <p>Draws a horizontal amplitude bar for the current sample, a solid tick at the
 * detection threshold, and a translucent band from the threshold upward marking the
 * judgement region. Below the bar it prints the live value, the rolling peak since
 * the last attempt, and the threshold, then the last success / failure verdict.
 */
final class GestureDebugView extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint band  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint verdict = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private float threshold = 1f, scaleMax = 2f, value, peak;
    private String verdictText = "";
    private int verdictColor = 0xFF8899AA;

    GestureDebugView(Context context) {
        super(context);
        setBackgroundColor(0xFF10141A);
        track.setColor(0xFF2A2F38);
        fill.setColor(0xFF4EA8FF);
        tick.setColor(0xFFFFFFFF);
        tick.setStrokeWidth(Math.max(2f, dp(1)));
        band.setColor(0x264CAF50);
        text.setColor(0xFF99AACC);
        text.setTextSize(sp(10));
        verdict.setTextSize(sp(11));
        verdict.setFakeBoldText(true);
    }

    /** threshold = detection start point; scaleMax = full-scale of the bar. */
    void configure(float threshold, float scaleMax) {
        this.threshold = threshold > 0 ? threshold : 1f;
        this.scaleMax = scaleMax > this.threshold ? scaleMax : this.threshold * 2f;
        value = 0; peak = 0;
        invalidate();
    }

    /** Live magnitude for the configured gesture (always >= 0). */
    void update(float v) {
        value = v;
        if (v > peak) peak = v;
        postInvalidate();
    }

    void resetPeak() { peak = 0; postInvalidate(); }

    float peakValue() { return peak; }

    void mark(boolean success, String label) {
        verdictColor = success ? 0xFF4CAF50 : 0xFFFF9800;
        verdictText = label;
        postInvalidate();
    }

    private float dp(int v) { return v * getResources().getDisplayMetrics().density; }
    private float sp(int v) { return v * getResources().getDisplayMetrics().scaledDensity; }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        int pad = (int) dp(8);
        float barW = w - pad * 2f;
        float barH = dp(10);
        float barTop = pad + dp(6);

        // Judgement band: from threshold to full scale — the region a real gesture
        // should reach into for the detector to fire.
        float bandLeft = pad + barW * Math.min(1f, threshold / scaleMax);
        rect.set(bandLeft, barTop - dp(2), pad + barW, barTop + barH + dp(2));
        canvas.drawRoundRect(rect, dp(3), dp(3), band);

        rect.set(pad, barTop, pad + barW, barTop + barH);
        canvas.drawRoundRect(rect, dp(3), dp(3), track);

        float frac = Math.max(0f, Math.min(1f, value / scaleMax));
        if (frac > 0.01f) {
            rect.set(pad, barTop, pad + barW * frac, barTop + barH);
            canvas.drawRoundRect(rect, dp(3), dp(3), fill);
        }

        // Threshold tick + label.
        float tickX = pad + barW * Math.min(1f, threshold / scaleMax);
        canvas.drawLine(tickX, barTop - dp(4), tickX, barTop + barH + dp(4), tick);
        float labelX = Math.min(tickX + dp(4), w - dp(80));
        canvas.drawText("阈值 " + fmt(threshold), labelX, barTop - dp(6), text);

        // Live numbers row.
        float rowY = barTop + barH + dp(18);
        canvas.drawText("实时 " + fmt(value) + "   峰值 " + fmt(peak)
                + "   判定区间 ≥" + fmt(threshold), pad, rowY, text);

        // Verdict row.
        verdict.setColor(verdictColor);
        canvas.drawText(verdictText.isEmpty() ? "尚未复现手势" : verdictText,
                pad, Math.min(rowY + dp(16), h - dp(4)), verdict);
    }

    private static String fmt(float v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }
}
