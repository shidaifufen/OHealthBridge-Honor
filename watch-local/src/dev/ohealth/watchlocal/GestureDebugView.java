package dev.ohealth.watchlocal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import java.util.Locale;

/** Shows the live magnitude and the active recognition threshold. */
final class GestureDebugView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bar = new RectF();
    private float threshold = 1f, scaleMax = 2f, magnitude;

    GestureDebugView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void configure(float threshold, float scaleMax) {
        this.threshold = threshold;
        this.scaleMax = scaleMax;
        magnitude = 0;
        paint.setTextSize(11 * getResources().getDisplayMetrics().scaledDensity);
        invalidate();
    }

    void update(float value) {
        magnitude = value;
        postInvalidateOnAnimation();
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float top = h * .55f;
        float bottom = h * .77f;
        paint.setColor(0xFFB2C3D8);
        canvas.drawText(String.format(Locale.ROOT, "%.1f / %.1f m/s²", magnitude, threshold),
                0, h * .4f, paint);
        paint.setColor(0xFF354055);
        bar.set(0, top, w, bottom);
        canvas.drawRoundRect(bar, 4, 4, paint);
        paint.setColor(0xFF68B6FF);
        bar.right = w * Math.min(1f, magnitude / scaleMax);
        canvas.drawRoundRect(bar, 4, 4, paint);
        paint.setColor(0xFFFFFFFF);
        paint.setStrokeWidth(2);
        float tick = w * threshold / scaleMax;
        canvas.drawLine(tick, top - 3, tick, bottom + 3, paint);
    }
}
