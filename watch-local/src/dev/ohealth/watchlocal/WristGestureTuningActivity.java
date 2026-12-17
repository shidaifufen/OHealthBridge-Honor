package dev.ohealth.watchlocal;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Collections;
import java.util.Locale;

public final class WristGestureTuningActivity extends WatchPage implements WristMotion.Telemetry {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable timedOut = () -> stop("已超时，可重新开始");
    private Gesture gesture;
    private SharedPreferences prefs;
    private WristMotion motion;
    private WristGestureProfile profile;
    private WristGestureProfile.Calibration calibration;
    private TextView status, calibrate, practice, thresholdLabel, windowLabel, flipHint;
    private WristFlipDetector.Position lastFlipPosition;
    private int lastFlipAngle;
    private SeekBar threshold, window;
    private GestureDebugView meter;
    private LinearLayout parameters;
    private TextView directionLabel;
    private String windowName;
    private boolean running, recording;
    private WristFlipRecording.Sample firstRecording;
    private WristFlipRecording.State lastRecordingState;
    private TextView record;
    private int hits;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        gesture = WristGestureRules.gesture(getIntent().getStringExtra(WristGestureActivity.EXTRA_SUFFIX));
        prefs = getSharedPreferences(WristMotion.PREFS, MODE_PRIVATE);
        profile = WristMotion.profile(prefs, gesture);
        motion = new WristMotion(this, g -> {}, this);
        LinearLayout root = page(WristGestureActivity.gestureName(gesture));
        LinearLayout test = card(root);
        status = body(test, instruction());
        meter = new GestureDebugView(this);
        test.addView(meter, new LinearLayout.LayoutParams(-1, dp(42)));
        meter.setVisibility(View.GONE);
        if (gesture.isFlip()) {
            flipHint = body(test, "");
            flipHint.setVisibility(View.GONE);
        }
        if (gesture.isFlip()) {
            record = action(test, "录入我的翻腕", () -> {
                if (running) stop("录入已取消");
                else startRecording();
            });
        }
        calibrate = action(test, "开始校准（3 次）", () -> {
            if (running) stop("校准已取消");
            else start(true);
        });
        practice = action(test, "开始练习", () -> {
            if (running) stop("练习已结束");
            else start(false);
        });

        section(root, "手动调节");
        parameters = card(root);
        thresholdLabel = body(parameters, "");
        threshold = slider(parameters, "识别阈值", (WristGestureProfile.maxThreshold(gesture)
                - WristGestureProfile.minThreshold(gesture)) / thresholdStep(), 1);
        windowName = gesture == Gesture.DOUBLE_SHAKE ? "晃动间隔"
                : gesture.isFlip() ? "回正时限" : "甩腕时限";
        windowLabel = body(parameters, "");
        window = slider(parameters, windowName, (WristGestureProfile.maxWindow(gesture)
                - WristGestureProfile.minWindow(gesture)) / 10, 5);
        if (gesture == Gesture.FLICK_DOWN) directionLabel = body(parameters, "");
        action(parameters, "恢复初始参数", () -> {
            if (running) return;
            WristMotion.reset(prefs, gesture);
            profile = WristMotion.defaults(prefs, gesture);
            showProfile();
            status.setText("已恢复初始参数");
            if (record != null) record.setText("录入我的翻腕");
        });
        showProfile();
        if (record != null && WristMotion.recordedFlip(prefs, gesture) != null) record.setText("重新录入我的翻腕");
    }

    private SeekBar slider(LinearLayout parent, String name, int max, int step) {
        SeekBar bar = new SeekBar(this);
        bar.setContentDescription(name);
        bar.setMax(max);
        bar.setKeyProgressIncrement(step);
        bar.setMinHeight(dp(40));
        parent.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seek, int value, boolean user) {
                if (!user || running) return;
                profile = new WristGestureProfile(gesture,
                        seek == threshold ? WristGestureProfile.minThreshold(gesture) + value * thresholdStep() : profile.thresholdTenths,
                        seek == window ? WristGestureProfile.minWindow(gesture) + value * 10 : profile.windowMs, profile.flickDirection);
                WristMotion.save(prefs, gesture, profile);
                labels();
            }
            @Override public void onStartTrackingTouch(SeekBar seek) {}
            @Override public void onStopTrackingTouch(SeekBar seek) {}
        });
        return bar;
    }

    private String instruction() {
        switch (gesture) {
            case FLICK_DOWN: return "按平时的方向向下甩腕，带一点侧向也可以。";
            case FLIP:
            case FLIP_DOWN: return "手腕自然停稳。把屏幕" + turnDirection() + "一段，再回到起始角度。回正时识别。";
            default: return prefs.getBoolean(WristGestureService.HANDS_FREE, false)
                    ? "沿同一方向轴横晃一个来回。"
                    : "沿同一方向轴来回晃动两次。";
        }
    }

    private void showProfile() {
        threshold.setProgress((profile.thresholdTenths - WristGestureProfile.minThreshold(gesture)) / thresholdStep());
        window.setProgress(Math.round((profile.windowMs - WristGestureProfile.minWindow(gesture)) / 10f));
        labels();
    }

    private int thresholdStep() { return gesture.isFlip() ? 10 : 1; }

    private String thresholdValue(float value) {
        return gesture.isFlip() ? fmt("%.0f°", value) : fmt("%.1f m/s²", value);
    }

    private void labels() {
        thresholdLabel.setText((gesture.isFlip() ? turnDirection() + " " : "阈值 ") + thresholdValue(profile.threshold()));
        windowLabel.setText(windowName + " " + profile.windowMs + " ms");
        if (directionLabel != null) directionLabel.setText("方向偏移 " + profile.flickDirection.offsetDegrees() + "°");
        threshold.setContentDescription(thresholdLabel.getText());
        window.setContentDescription(windowLabel.getText());
    }

    private String turnDirection() { return gesture == Gesture.FLIP_DOWN ? "向下转" : "向上转"; }

    private void startRecording() {
        WristGestureService.setPractice(true);
        if (!motion.startFlipRecording(gesture)) {
            WristGestureService.setPractice(false);
            status.setText("陀螺仪不可用");
            return;
        }
        running = recording = true;
        firstRecording = null;
        lastRecordingState = null;
        flipHint.setVisibility(View.VISIBLE);
        status.setText("录入 0/2");
        recordingState(WristFlipRecording.State.WAITING);
        calibrate.setVisibility(View.GONE);
        practice.setVisibility(View.GONE);
        record.setText("取消录入");
        setParameterControls(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ui.postDelayed(timedOut, 45000);
    }

    @Override public void recordingState(WristFlipRecording.State state) {
        if (!running || flipHint == null || state == lastRecordingState) return;
        lastRecordingState = state;
        switch (state) {
            case READY: flipHint.setText("已停稳。把屏幕" + turnDirection() + "，再回正。"); break;
            case MOVE: flipHint.setText("继续翻腕，然后转回起始姿势。"); break;
            case RETURN: flipHint.setText("现在回到起始姿势，停一下。"); break;
            case DONE: flipHint.setText("已记录，停稳后再试。"); break;
            default: flipHint.setText("手腕自然放好，先停稳。");
        }
    }

    @Override public void recorded(WristFlipRecording.Sample sample) {
        if (!recording) return;
        if (firstRecording == null) {
            firstRecording = sample;
            WristGestureService.vibrate(this);
            status.setText("录入 1/2");
            return;
        }
        if (firstRecording.similarity(sample) < .82f) {
            status.setText("录入 1/2 · 请按第一次的方向做");
            return;
        }
        float amplitude = Math.min(firstRecording.degrees, sample.degrees);
        float x = firstRecording.x + sample.x, y = firstRecording.y + sample.y, z = firstRecording.z + sample.z;
        float magnitude = (float)Math.sqrt(x * x + y * y + z * z);
        WristFlipRecording.Sample template = new WristFlipRecording.Sample(x * amplitude / magnitude,
                y * amplitude / magnitude, z * amplitude / magnitude,
                Math.max(firstRecording.durationMs, sample.durationMs));
        WristMotion.saveRecording(prefs, gesture, template);
        profile = WristMotion.profile(prefs, gesture);
        showProfile();
        WristGestureService.vibrate(this);
        stop("翻腕已录入，使用此动作触发当前绑定");
    }

    private void start(boolean learning) {
        WristGestureProfile active = learning ? WristGestureProfile.probe(gesture, profile) : profile;
        WristGestureService.setPractice(true);
        if (!motion.start(Collections.singletonMap(gesture, active), learning,
                gesture == Gesture.DOUBLE_SHAKE && prefs.getBoolean(WristGestureService.HANDS_FREE, false))) {
            WristGestureService.setPractice(false);
            status.setText("加速度传感器不可用");
            return;
        }
        running = true;
        hits = 0;
        calibration = learning ? new WristGestureProfile.Calibration() : null;
        if (record != null) {
            lastRecordingState = null;
            record.setVisibility(View.GONE);
        }
        if (flipHint == null) {
            meter.configure(active.threshold(), Math.max(12f, active.threshold() * 2f));
            meter.setVisibility(View.VISIBLE);
        } else {
            lastFlipPosition = null;
            flipHint.setVisibility(View.VISIBLE);
            flipPosition(WristFlipDetector.Position.STEADY, 0f);
        }
        calibrate.setVisibility(learning ? View.VISIBLE : View.GONE);
        practice.setVisibility(learning ? View.GONE : View.VISIBLE);
        calibrate.setText("取消校准");
        practice.setText("停止练习");
        setParameterControls(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (flipHint != null) status.setText(learning ? "校准 0/3" : "练习中");
        else status.setText((learning ? "0/3 · " : "") + instruction());
        ui.postDelayed(timedOut, 45000);
    }

    private void stop(String message) {
        motion.stop();
        ui.removeCallbacks(timedOut);
        running = false;
        calibration = null;
        recording = false;
        firstRecording = null;
        if (record != null) {
            record.setVisibility(View.VISIBLE);
            record.setText(WristMotion.recordedFlip(prefs, gesture) == null ? "录入我的翻腕" : "重新录入我的翻腕");
        }
        meter.setVisibility(View.GONE);
        if (flipHint != null) flipHint.setVisibility(View.GONE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        calibrate.setText("开始校准（3 次）");
        calibrate.setVisibility(View.VISIBLE);
        practice.setText("开始练习");
        practice.setVisibility(View.VISIBLE);
        setParameterControls(true);
        status.setText(message);
        WristGestureService.setPractice(false);
    }

    private void setParameterControls(boolean enabled) {
        for (int i = 0; i < parameters.getChildCount(); i++) parameters.getChildAt(i).setEnabled(enabled);
    }

    @Override public void sample(float magnitude) {
        if (running && flipHint == null) meter.update(magnitude);
    }

    @Override public void flipPosition(WristFlipDetector.Position position, float degrees) {
        if (!running || flipHint == null) return;
        int angle = Math.round(degrees / 5f) * 5;
        if (position == lastFlipPosition && (position != WristFlipDetector.Position.LIFT || angle == lastFlipAngle))
            return;
        lastFlipPosition = position;
        lastFlipAngle = angle;
        switch (position) {
            case LOWER:
                flipHint.setText("当前角度转动空间不足。把手表稍微转向侧面，停稳。");
                break;
            case LIFT:
                flipHint.setText(angle == 0 ? "已记住起始角度。把屏幕快速" + turnDirection() + "。"
                        : "继续" + turnDirection() + "，当前约 " + angle + "°。");
                break;
            case RETURN:
                flipHint.setText("角度已够。现在转回起始姿势，停一下。");
                break;
            case COOLDOWN:
                flipHint.setText("回正成功。停一下，等下一次提示。");
                break;
            default:
                flipHint.setText("手腕自然放好，停一下，等起始角度确认。");
        }
    }

    @Override public void event(String message) {
        if (!running) return;
        String reason = message.contains("gap timeout") ? "间隔过长"
                : message.contains("overrun") ? "动作持续过久"
                : message.contains("wrong dir") ? "需要交替方向"
                : message.contains("too short") ? "动作太短"
                : message.contains("lateral") ? "甩腕偏离方向" : "回正超时";
        status.setText((calibration == null ? "" : calibration.count() + "/3 · ") + reason);
    }

    @Override public void recognized(float strength, long timing, WristFlickDetector.Direction direction) {
        if (!running) return;
        int beforeCount = calibration == null ? 0 : calibration.count();
        if (calibration == null) {
            WristGestureService.vibrate(this);
            status.setText(fmt("已识别 %d 次\n%s · %d ms", ++hits, thresholdValue(strength), timing));
        } else if (calibration.add(strength, timing, direction)) {
            WristGestureService.vibrate(this);
            WristGestureProfile before = profile;
            profile = calibration.result(gesture, before);
            WristMotion.save(prefs, gesture, profile);
            showProfile();
            android.util.Log.i("WatchWristGesture", "calibrated gesture=" + gesture
                    + " threshold=" + before.threshold() + "->" + profile.threshold()
                    + " window=" + before.windowMs + "->" + profile.windowMs);
            String thresholdChange = profile.thresholdTenths < before.thresholdTenths
                    ? "阈值 " + thresholdValue(before.threshold()) + " → " + thresholdValue(profile.threshold())
                    : "已到最低阈值 " + thresholdValue(profile.threshold());
            String timingChange = profile.windowMs == before.windowMs ? ""
                    : fmt("\n%d → %d ms", before.windowMs, profile.windowMs);
            String directionChange = gesture == Gesture.FLICK_DOWN
                    ? "\n方向偏移 " + profile.flickDirection.offsetDegrees() + "°" : "";
            stop("校准已保存\n" + thresholdChange + timingChange + directionChange);
        } else if (calibration.count() == beforeCount) {
            status.setText(beforeCount + "/3 · 方向偏差较大，请沿平时方向重做");
        } else {
            WristGestureService.vibrate(this);
            status.setText(flipHint == null ? calibration.count() + "/3 · 等振动结束后再做一次"
                    : "校准 " + calibration.count() + "/3");
        }
    }

    @Override protected void onPause() {
        if (running) stop("已结束，可重新开始");
        super.onPause();
    }

    private static String fmt(String pattern, Object... values) {
        return String.format(Locale.ROOT, pattern, values);
    }
}
