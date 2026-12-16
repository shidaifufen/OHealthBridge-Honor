package dev.ohealth.watchlocal;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

final class WristMotion implements SensorEventListener {
    static final String PREFS = "wrist_gesture";
    private static final float[] RATES = {0.9f, 1.15f, 1.4f};
    private static final float[] ANGLES = {0.20f, 0.27f, 0.35f};
    private final SensorManager sensors;
    private final Runnable recognized;
    private WristTurnDetector detector;
    private long accelerationAt;
    private float acceleration, faceUp;

    WristMotion(Context context, Runnable recognized) {
        sensors = context.getSystemService(SensorManager.class);
        this.recognized = recognized;
    }

    boolean start(int sensitivity) {
        stop();
        Sensor gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        Sensor accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (gyro == null || accel == null) return false;
        int index = Math.max(0, Math.min(RATES.length - 1, sensitivity));
        accelerationAt = 0;
        detector = new WristTurnDetector(RATES[index], ANGLES[index]);
        if (sensors.registerListener(this, accel, 30_000, 0)
                && sensors.registerListener(this, gyro, 20_000, 0)) return true;
        stop();
        return false;
    }

    void stop() {
        detector = null;
        if (sensors != null) sensors.unregisterListener(this);
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (detector == null) return;
        long now = event.timestamp / 1_000_000;
        float x = event.values[0], y = event.values[1], z = event.values[2];
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            acceleration = Math.abs((float) Math.sqrt(x*x + y*y + z*z) - SensorManager.GRAVITY_EARTH);
            faceUp = z;
            accelerationAt = now;
        } else if (Math.abs(now - accelerationAt) <= 150
                && detector.update(now, x, y, z, acceleration, faceUp)) recognized.run();
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
