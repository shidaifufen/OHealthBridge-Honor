package dev.ohealth.watchlocal;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Consumer;

/** Runs the configured detectors against one accelerometer stream. */
final class WristMotion implements SensorEventListener {
    static final String PREFS = "wrist_gesture";
    static final String PROFILE_PREFIX = "profile.";
    private static final float ALPHA = .8f;

    interface Telemetry {
        void sample(float magnitude);
        void event(String message);
        void flipPosition(WristFlipDetector.Position position, float degrees);
        void recordingState(WristFlipRecording.State state);
        void recorded(WristFlipRecording.Sample sample);
        void recognized(float strength, long timing, WristFlickDetector.Direction flickDirection);
    }

    private final SensorManager sensors;
    private final SharedPreferences prefs;
    private final Consumer<Gesture> onGesture;
    private final Telemetry telemetry;
    private final Consumer<Boolean> downFlipGuard;
    private final WristMotionGate motionGate;
    private boolean motionArmed;
    private WristWorkoutProfile workout = WristWorkoutProfile.NORMAL;
    private boolean downFlipGuardActive;
    private WristTurnDetector shake;
    private WristFlickDetector flick;
    private final EnumMap<Gesture, WristFlipDetector> flips = new EnumMap<>(Gesture.class);
    private final EnumMap<Gesture, WristFlipRecording> recordings = new EnumMap<>(Gesture.class);
    private boolean recordingOnly;
    private float gx, gy, gz;
    private long readyAt, lastAccelAt, lastGyroAt;

    boolean armed() { return motionArmed; }

    boolean hasFreshSample() {
        long now = android.os.SystemClock.elapsedRealtime();
        return lastAccelAt != 0 && now - lastAccelAt < 500
                && (recordings.isEmpty() || lastGyroAt != 0 && now - lastGyroAt < 500);
    }
    private long lastRejectedAt, lastFlipAt = -1;

    WristMotion(Context context, Consumer<Gesture> onGesture, Telemetry telemetry) {
        this(context, onGesture, telemetry, null);
    }

    WristMotion(Context context, Consumer<Gesture> onGesture, Telemetry telemetry,
                Consumer<Boolean> downFlipGuard) {
        sensors = context.getSystemService(SensorManager.class);
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.onGesture = onGesture;
        this.telemetry = telemetry;
        this.downFlipGuard = downFlipGuard;
        motionGate = downFlipGuard == null ? null : new WristMotionGate();
    }

    static WristGestureProfile profile(SharedPreferences prefs, Gesture gesture) {
        String key = profileKey(gesture);
        WristGestureProfile defaults = defaults(prefs, gesture);
        if (gesture.isFlip()) {
            if (gesture == Gesture.FLIP && (prefs.contains(key + ".threshold") || prefs.contains(key + ".window"))) {
                defaults = WristGestureProfile.fromLegacyFlip(prefs.getInt(key + ".threshold", 50),
                        prefs.getInt(key + ".window", 600));
            }
            boolean oldGravityThreshold = !prefs.contains(key + ".angle") && prefs.contains(key + ".threshold");
            int angle = oldGravityThreshold ? WristGestureProfile.previousThreshold(defaults.thresholdTenths)
                    : storedThreshold(prefs, key, ".angle", defaults.thresholdTenths);
            return new WristGestureProfile(gesture, angle, prefs.getInt(key + ".return_window", defaults.windowMs));
        }
        return new WristGestureProfile(gesture, storedThreshold(prefs, key, ".threshold", defaults.thresholdTenths),
                prefs.getInt(key + ".window", defaults.windowMs),
                gesture == Gesture.FLICK_DOWN ? WristFlickDetector.Direction.from(prefs.getFloat(key + ".x", 0),
                        prefs.getFloat(key + ".y", 0), prefs.getFloat(key + ".z", -1)) : null);
    }

    private static int storedThreshold(SharedPreferences prefs, String key, String suffix, int fallback) {
        if (!prefs.contains(key + suffix)) return fallback;
        int value = prefs.getInt(key + suffix, fallback);
        return prefs.getBoolean(key + ".threshold_v26", false) ? value : WristGestureProfile.previousThreshold(value);
    }

    static WristGestureProfile defaults(SharedPreferences prefs, Gesture gesture) {
        return WristGestureProfile.defaults(gesture, prefs.getInt(WristGestureService.SENSITIVITY, 1));
    }

    static void save(SharedPreferences prefs, Gesture gesture, WristGestureProfile profile) {
        String key = profileKey(gesture);
        SharedPreferences.Editor edit = prefs.edit().putBoolean(key + ".threshold_v26", true);
        if (gesture.isFlip()) {
            edit.putInt(key + ".angle", profile.thresholdTenths).putInt(key + ".return_window", profile.windowMs)
                    .remove(key + ".threshold").remove(key + ".window");
        } else {
            edit.putInt(key + ".threshold", profile.thresholdTenths).putInt(key + ".window", profile.windowMs);
        }
        if (gesture == Gesture.FLICK_DOWN) {
            edit.putFloat(key + ".x", profile.flickDirection.x).putFloat(key + ".y", profile.flickDirection.y)
                    .putFloat(key + ".z", profile.flickDirection.z);
        }
        edit.apply();
    }

    static void reset(SharedPreferences prefs, Gesture gesture) {
        String key = profileKey(gesture);
        SharedPreferences.Editor edit = prefs.edit().remove(key + ".threshold_v26").remove(key + ".threshold").remove(key + ".window")
                .remove(key + ".angle").remove(key + ".return_window")
                .remove(key + ".x").remove(key + ".y").remove(key + ".z");
        if (gesture.isFlip()) clearRecording(edit, gesture);
        edit.apply();
    }

    private static String recordingKey(Gesture gesture) {
        return gesture == Gesture.FLIP ? "profile.flip_record." : "profile.flip_down_record.";
    }

    static WristFlipRecording.Sample recordedFlip(SharedPreferences prefs, Gesture gesture) {
        String key = recordingKey(gesture);
        WristFlipRecording.Sample sample = new WristFlipRecording.Sample(
                prefs.getFloat(key + "x", 0), prefs.getFloat(key + "y", 0),
                prefs.getFloat(key + "z", 0), prefs.getInt(key + "time", 0));
        return sample.valid() ? sample : null;
    }

    static void saveRecording(SharedPreferences prefs, Gesture gesture, WristFlipRecording.Sample sample) {
        String key = recordingKey(gesture);
        prefs.edit().putFloat(key + "x", sample.x * sample.degrees)
                .putFloat(key + "y", sample.y * sample.degrees)
                .putFloat(key + "z", sample.z * sample.degrees)
                .putInt(key + "time", (int)sample.durationMs)
                .putInt(profileKey(gesture) + ".angle", (int)Math.max(100, sample.degrees * 6f))
                .putBoolean(profileKey(gesture) + ".threshold_v26", true)
                .putInt(profileKey(gesture) + ".return_window",
                        (int)Math.max(850, Math.min(2200, sample.durationMs * 1.5f + 150)))
                .apply();
    }

    static void clearRecording(SharedPreferences.Editor edit, Gesture gesture) {
        String key = recordingKey(gesture);
        edit.remove(key + "x").remove(key + "y")
                .remove(key + "z").remove(key + "time");
    }

    boolean startFlipRecording(Gesture gesture) {
        stop();
        Sensor gyro = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (gyro == null) return false;
        recordings.put(gesture, new WristFlipRecording(null, true, 12, WristFlipRecording.MAX_MS));
        recordingOnly = true;
        if (sensors.registerListener(this, gyro, 20_000, 0)) return true;
        stop();
        return false;
    }

    private static String profileKey(Gesture gesture) { return PROFILE_PREFIX + gesture.name(); }

    boolean start(Map<Gesture, WristGestureProfile> profiles) { return start(profiles, false, false); }

    boolean start(Map<Gesture, WristGestureProfile> profiles, boolean calibrating, boolean singleShake) {
        return start(profiles, calibrating, singleShake, WristWorkoutProfile.NORMAL);
    }

    boolean start(Map<Gesture, WristGestureProfile> profiles, boolean calibrating, boolean singleShake,
                  WristWorkoutProfile profile) {
        workout = profile;
        if (motionGate != null) {
            motionGate.workout(workout);
            motionGate.wornOnly(prefs.getBoolean(WristGestureService.WORN_ONLY, true));
        }
        stop();
        Sensor accel = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accel == null || profiles.isEmpty()) return false;
        WristGestureProfile p = profiles.get(Gesture.DOUBLE_SHAKE);
        if (p != null) shake = new WristTurnDetector(Math.max(workout.shakeFloor, p.threshold()),
                p.windowMs, this::detectorEvent, singleShake);
        p = profiles.get(Gesture.FLICK_DOWN);
        if (p != null) flick = new WristFlickDetector(Math.max(workout.flickFloor, p.threshold()),
                p.windowMs, p.flickDirection,
                calibrating, this::detectorEvent);
        boolean gyroReady = false;
        for (Gesture gesture : new Gesture[]{Gesture.FLIP, Gesture.FLIP_DOWN}) {
            p = profiles.get(gesture);
            if (p == null) continue;
            WristFlipRecording.Sample sample = recordedFlip(prefs, gesture);
            if (sample != null && !gyroReady) {
                Sensor gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
                gyroReady = gyro != null && sensors.registerListener(this, gyro, 20_000, 0);
            }
            if (sample != null && gyroReady) {
                recordings.put(gesture, new WristFlipRecording(sample, false, p.threshold(), p.windowMs));
            } else {
                flips.put(gesture, new WristFlipDetector(p.threshold(), p.windowMs,
                        this::detectorEvent, gesture == Gesture.FLIP_DOWN));
            }
        }
        readyAt = lastAccelAt = lastGyroAt = 0;
        lastFlipAt = -1;
        if (motionGate != null) {
            Sensor offBody = sensors.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true);
            if (offBody == null) offBody = sensors.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, false);
            boolean listening = offBody != null && sensors.registerListener(this, offBody, SensorManager.SENSOR_DELAY_NORMAL);
            android.util.Log.i("WatchWristGesture", "off-body sensor registered=" + listening);
        }
        if (sensors.registerListener(this, accel, 20_000, 0)) return true;
        stop();
        return false;
    }

    private void detectorEvent(String message) {
        if (telemetry != null) telemetry.event(message);
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastRejectedAt >= 3000) {
            lastRejectedAt = now;
            android.util.Log.d("WatchWristGesture", "detector rejected: " + message);
        }
    }

    boolean flipInProgress() {
        for (WristFlipDetector detector : flips.values()) {
            if (detector.inProgress()) return true;
        }
        for (WristFlipRecording detector : recordings.values()) {
            if (detector.inProgress()) return true;
        }
        return false;
    }

    void stop() {
        if (sensors != null) sensors.unregisterListener(this);
        shake = null;
        flick = null;
        flips.clear();
        recordings.clear();
        recordingOnly = false;
        if (motionGate != null) motionGate.reset();
        motionArmed = false;
        updateDownFlipGuard(false);
    }

    void authoritativeWearingChanged(boolean worn){
        if(motionGate!=null)motionGate.authoritativeWearingChanged(worn,android.os.SystemClock.elapsedRealtime());
    }

    boolean permitsPinch(){
        return motionGate==null||motionGate.permitsPinch(android.os.SystemClock.elapsedRealtime());
    }

    private void disarmMotion() {
        if (!motionArmed) return;
        motionArmed = false;
        if (shake != null) shake.discardSequence();
        if (flick != null) flick.discardSequence();
        for (WristFlipDetector detector : flips.values()) detector.discardSequence();
        for (WristFlipRecording detector : recordings.values()) detector.discardSequence();
        updateDownFlipGuard(false);
    }

    @Override public void onSensorChanged(SensorEvent event) {
        long now = event.timestamp / 1_000_000;
        if (event.sensor.getType() == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) {
            if (motionGate != null) {
                motionGate.wearingChanged(event.values[0] >= .5f, now);
                if (!motionGate.permitsPinch(now)) disarmMotion();
                android.util.Log.d("WatchWristGesture", "off-body sensor worn=" + (event.values[0] >= .5f));
            }
            return;
        }
        float x = event.values[0], y = event.values[1], z = event.values[2];
        if (event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            lastGyroAt = now;
            if (motionGate != null && !motionArmed) {
                // Let the gyro learn rest while the accelerometer settles. Never
                // carry a rotation from the lift itself into the first gesture.
                for (WristFlipRecording detector : recordings.values()) detector.observeRest(now, x, y, z);
                return;
            }
            for (Map.Entry<Gesture, WristFlipRecording> item : recordings.entrySet()) {
                WristFlipRecording detector = item.getValue();
                boolean hit = detector.update(now, x, y, z);
                if (telemetry != null) telemetry.recordingState(detector.state);
                if (hit) {
                    if (recordingOnly) telemetry.recorded(detector.recognized);
                    else {
                        lastFlipAt = now;
                        if (shake != null) shake.discardSequence();
                        if (flick != null) flick.discardSequence();
                        recognized(item.getKey(), detector.recognized.degrees, detector.recognized.durationMs, null);
                    }
                    return;
                }
            }
            return;
        }
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        lastAccelAt = now;
        if (readyAt == 0) {
            gx = x;
            gy = y;
            gz = z;
            readyAt = now + 120;
        }
        gx = ALPHA * gx + (1 - ALPHA) * x;
        gy = ALPHA * gy + (1 - ALPHA) * y;
        gz = ALPHA * gz + (1 - ALPHA) * z;
        float lx = x - gx, ly = y - gy, lz = z - gz;
        if (motionGate != null) {
            if (!motionGate.sample(now, lx, ly, lz)) {
                disarmMotion();
                return;
            }
            if (now < readyAt) return;
            if (!motionArmed) android.util.Log.d("WatchWristGesture", "motion armed");
            motionArmed = true;
        }
        if (now < readyAt) return;
        if (telemetry != null) {
            float magnitude = !flips.isEmpty() ? Math.abs(z)
                    : flick != null ? flick.signal(lx, ly, lz) : Math.max(Math.abs(lx), Math.abs(ly));
            telemetry.sample(magnitude);
        }
        boolean flipInProgress = false;
        for (Map.Entry<Gesture, WristFlipDetector> item : flips.entrySet()) {
            WristFlipDetector detector = item.getValue();
            // The existing gravity estimate rejects short vibration without another sensor.
            boolean hit = workout == WristWorkoutProfile.NORMAL ? detector.update(now, x, y, z)
                    : detector.update(now, gx, gy, gz);
            if (telemetry != null) telemetry.flipPosition(detector.position(now), detector.excursion());
            if (item.getKey() == Gesture.FLIP_DOWN) updateDownFlipGuard(detector.rotationStarted());
            if (hit) {
                lastFlipAt = now;
                if (shake != null) shake.discardSequence();
                if (flick != null) flick.discardSequence();
                recognized(item.getKey(), detector.recognizedStrength, detector.recognizedTiming, null);
                return;
            }
            flipInProgress |= detector.inProgress();
        }
        for (WristFlipRecording detector : recordings.values()) flipInProgress |= detector.inProgress();
        if (flipInProgress) {
            if (shake != null) shake.discardSequence();
            if (flick != null) flick.discardSequence();
            return;
        }
        if (flick != null && flick.update(now, lx, ly, lz)) {
            if (shake != null) shake.discardSequence();
            recognized(Gesture.FLICK_DOWN, flick.recognizedStrength, flick.recognizedTiming, flick.recognizedDirection);
        } else if (shake != null && shake.update(now, lx, ly, lz, 0, 0)) {
            if (lastFlipAt >= 0 && WristGestureRules.flipAfterMotion(now - lastFlipAt, shake.recognizedStrength)) {
                detectorEvent("weak lateral motion after flip strength=" + shake.recognizedStrength);
                return;
            }
            recognized(Gesture.DOUBLE_SHAKE, shake.recognizedStrength, shake.recognizedTiming, null);
        }
    }

    private void updateDownFlipGuard(boolean active) {
        if (downFlipGuardActive == active) return;
        downFlipGuardActive = active;
        if (downFlipGuard != null) downFlipGuard.accept(active);
    }

    private void recognized(Gesture gesture, float strength, long timing, WristFlickDetector.Direction direction) {
        android.util.Log.d("WatchWristGesture", "recognized=" + gesture + " strength=" + strength + " durationMs=" + timing);
        if (telemetry != null) telemetry.recognized(strength, timing, direction);
        onGesture.accept(gesture);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
