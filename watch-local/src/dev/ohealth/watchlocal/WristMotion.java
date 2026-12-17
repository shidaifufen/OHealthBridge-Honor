package dev.ohealth.watchlocal;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

/**
 * Feeds accelerometer samples to all active gesture detectors.
 *
 * <p>Three gestures are recognised independently from the same sensor stream:
 * <ul>
 *   <li>{@link Gesture#DOUBLE_SHAKE} — two alternating lateral wrist shakes</li>
 *   <li>{@link Gesture#FLICK_DOWN}   — single sharp downward wrist flick</li>
 *   <li>{@link Gesture#FLIP}         — palm reversal (face-up ↔ face-down)</li>
 * </ul>
 *
 * <p>Gravity is removed with an EMA low-pass filter (α=0.8) before feeding the
 * lateral-shake and flick detectors. The flip detector receives raw samples because
 * it needs the gravity component to determine face orientation.
 *
 * <p>An optional {@link Telemetry} sink receives every sample's live magnitudes and
 * the detectors' numeric progress messages, which the practice page visualises.
 */
final class WristMotion implements SensorEventListener {
    static final String PREFS = "wrist_gesture";
    // Start thresholds in m/s^2 per sensitivity level (0 sensitive, 1 standard, 2 steady).
    private static final float[] THRESHOLDS       = {2.0f, 2.6f, 3.4f};
    // Flick thresholds — intentionally higher to avoid walking / step artefacts.
    private static final float[] FLICK_THRESHOLDS = {5.5f, 7.0f, 9.0f};
    // EMA coefficient for low-pass gravity estimate. 0.8 converges in ~200 ms at 50 Hz.
    private static final float ALPHA = 0.8f;

    /** Practice-page visualization sink; null disables. */
    interface Telemetry {
        /** Live magnitudes: lateral linear accel, downward linear Z, raw Z (gravity incl.). */
        void sample(float shakeLateral, float flickDown, float flipRawZ);
        /** Detector progress / result message (same strings logged for adb). */
        void event(String message);
    }

    private final SensorManager sensors;
    private final java.util.function.Consumer<Gesture> onGesture;
    private final Telemetry telemetry;
    private WristTurnDetector shakeDetector;
    private WristFlickDetector flickDetector;
    private WristFlipDetector flipDetector;
    // Gravity estimate maintained by low-pass filter; reset on each start().
    private float gx, gy, gz;

    WristMotion(Context context, java.util.function.Consumer<Gesture> onGesture) {
        this(context, onGesture, null);
    }

    WristMotion(Context context, java.util.function.Consumer<Gesture> onGesture,
                Telemetry telemetry) {
        sensors = context.getSystemService(SensorManager.class);
        this.onGesture = onGesture;
        this.telemetry = telemetry;
    }

    static float shakeThreshold(int sensitivity) {
        return THRESHOLDS[clamp(sensitivity)];
    }

    static float flickThreshold(int sensitivity) {
        return FLICK_THRESHOLDS[clamp(sensitivity)];
    }

    private static int clamp(int s) {
        return Math.max(0, Math.min(THRESHOLDS.length - 1, s));
    }

    boolean start(int sensitivity) {
        stop();
        Sensor accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accel == null) return false;
        int index = clamp(sensitivity);
        shakeDetector = new WristTurnDetector(THRESHOLDS[index], 0, this::detectorEvent);
        flickDetector = new WristFlickDetector(FLICK_THRESHOLDS[index], this::detectorEvent);
        flipDetector  = new WristFlipDetector(this::detectorEvent);
        gx = 0; gy = 0; gz = 0;
        if (sensors.registerListener(this, accel, 20_000, 0)) return true;
        stop();
        return false;
    }

    private void detectorEvent(String message) {
        android.util.Log.i("WatchWristGesture", message);
        if (telemetry != null) telemetry.event(message);
    }

    void stop() {
        shakeDetector = null;
        flickDetector = null;
        flipDetector  = null;
        if (sensors != null) sensors.unregisterListener(this);
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        long now = event.timestamp / 1_000_000;
        float x = event.values[0], y = event.values[1], z = event.values[2];

        // Flip detector needs raw (gravity-included) values.
        if (flipDetector != null && flipDetector.update(now, x, y, z))
            onGesture.accept(Gesture.FLIP);

        // EMA low-pass extracts gravity; subtract for linear acceleration.
        gx = ALPHA * gx + (1 - ALPHA) * x;
        gy = ALPHA * gy + (1 - ALPHA) * y;
        gz = ALPHA * gz + (1 - ALPHA) * z;
        float lx = x - gx, ly = y - gy, lz = z - gz;

        if (telemetry != null)
            telemetry.sample(Math.max(Math.abs(lx), Math.abs(ly)),
                    Math.max(0f, -lz), Math.abs(z));

        if (shakeDetector != null && shakeDetector.update(now, lx, ly, lz, 0, 0))
            onGesture.accept(Gesture.DOUBLE_SHAKE);

        if (flickDetector != null && flickDetector.update(now, lx, ly, lz))
            onGesture.accept(Gesture.FLICK_DOWN);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
