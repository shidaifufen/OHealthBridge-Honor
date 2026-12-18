package dev.ohealth.bridge.ui;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ContentProviderClient;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.mioppo.watchcam.bridge.CameraBackend;
import com.mioppo.watchcam.bridge.HonorCameraClient;
import dev.ohealth.bridge.fluid.StandardNotificationChecks;
import dev.ohealth.bridge.mijia.MijiaDirect;

/** Manual, local diagnostics. It does not capture photographs, call, or send watch notifications. */
public final class LocalDiagnosticsActivity extends Activity implements CameraBackend.Listener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView status;
    private HonorCameraClient camera;
    private volatile boolean running;
    private Thread drain;
    private volatile int generation;
    private volatile long firstFrameAt, lastFrameAt;
    private volatile boolean previewFailed;
    private volatile long frames;
    private volatile long bytes;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        String shareImage=getIntent().getStringExtra("share_image");
        if(shareImage!=null&&shareImage.startsWith("content://")){
            android.net.Uri uri=android.net.Uri.parse(shareImage);
            android.content.Intent share=new android.content.Intent(android.content.Intent.ACTION_SEND).setType("image/png")
                    .putExtra(android.content.Intent.EXTRA_STREAM,uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            share.setClipData(android.content.ClipData.newRawUri("test image",uri));
            startActivity(android.content.Intent.createChooser(share,"分享图片"));finish();return;
        }
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(20 * getResources().getDisplayMetrics().density); root.setPadding(pad,pad,pad,pad);
        TextView intro = new TextView(this);
        intro.setText("本机适配自检\n" + Build.MANUFACTURER + " " + Build.MODEL + " · API " + Build.VERSION.SDK_INT
                + "\n相机检查持续 15 秒，仅统计取景编码帧，不保存画面或拍照。需要 LSPosed 启用荣耀相机作用域并重启相机。手表联动另行验收。");
        root.addView(intro);
        Button parser = new Button(this); parser.setText("检查通知、荣耀卡片与闹钟解析");
        parser.setOnClickListener(v -> {
            try { show(StandardNotificationChecks.run() + "\n" + dev.ohealth.bridge.fluid.HonorLiveChecks.run(this) + "\n" + dev.ohealth.bridge.alarm.AlarmChecks.run()
                    + "\n" + dev.ohealth.bridge.fluid.AmapTransitChecks.run()); }
            catch (Throwable t) { show("通知检查失败：" + t); }
        }); root.addView(parser);
        Button transit = new Button(this); transit.setText("检查荣耀公交显示（6秒示例，不推送手表）");
        transit.setOnClickListener(v -> dev.ohealth.bridge.fluid.AmapTransitChecks.showNativeExample(this));
        root.addView(transit);
        Button mijia = new Button(this); mijia.setText("检查 YOYO 米家接口（不执行设备指令）");
        mijia.setOnClickListener(v -> new Thread(() -> {
            try (ContentProviderClient client = MijiaDirect.connect(this)) {
                if (client == null) {
                    show(MijiaDirect.unavailable(this)); return;
                }
                Bundle options = new Bundle(); options.putString("query", "你好"); options.putBoolean("matchOnly", true);
                Bundle reply = client.call("mijia_voice", "你好", options);
                if (reply == null || reply.containsKey("error") || !reply.containsKey("matched")) {
                    show("米家匹配接口未通过，请检查米家直连登录、总开关与作用域"); return;
                }
                Bundle roster = client.call("honor_controls_roster", null, null);
                show(roster != null && roster.getBoolean("ok", false)
                        ? "米家匹配接口通过；已读取 " + roster.getInt("count") + " 台设备。未执行设备指令。YOYO 实际语音执行需另行验收。"
                        : "米家匹配接口通过，设备列表未就绪，请检查登录、家庭筛选和总开关。未执行设备指令。");
            } catch (SecurityException error) {
                show("米家直连拒绝访问。请核对当前用户下的原应用版本和 LSPosed 作用域。");
            } catch (IllegalArgumentException error) {
                show(MijiaDirect.unavailable(this));
            } catch (Exception error) {
                show("米家接口暂时不可用（" + error.getClass().getSimpleName() + "）。打开米家直连后重试。");
            }
        }, "MijiaMatchOnlyCheck").start()); root.addView(mijia);
        Button openMijia = new Button(this); openMijia.setText("打开米家直连");
        openMijia.setOnClickListener(v -> MijiaDirect.open(this)); root.addView(openMijia);
        Button preview = new Button(this); preview.setText("检查荣耀相机取景（15 秒）");
        preview.setOnClickListener(v -> startPreview()); root.addView(preview);
        Button stop = new Button(this); stop.setText("停止取景");
        stop.setOnClickListener(v -> stopPreview()); root.addView(stop);
        status = new TextView(this); root.addView(status); setContentView(root);
        show("尚未运行检查");
        if(getIntent().getBooleanExtra("check_haptics",false)){
            String strength=getIntent().getStringExtra("haptic_strength");
            final String selected="strong".equals(strength)?"strong":"gentle";
            String requested=getIntent().getStringExtra("haptic_event");
            final String eventKind=requested!=null&&requested.matches("state|start|end|pause|resume|turn|near|off_route")?requested:"test";
            new Thread(()->{try{
                String event=new org.json.JSONObject().put("kind",eventKind).put("key","manual").put("at",System.currentTimeMillis())
                    .put("enabled",true).put("active",!eventKind.equals("end")&&!eventKind.equals("test")).put("strength",selected).toString();
                Bundle request=new Bundle();request.putString("query",event);
                Bundle reply=getContentResolver().call(android.net.Uri.parse("content://dev.ohealth.bridge.watch.events"),"haptic",null,request);
                show("手表试振 "+selected+" "+eventKind+"："+(reply==null?"无返回":"ok="+reply.getBoolean("ok")+" "+reply.getString("message",reply.getString("error",""))));
            }catch(Exception e){show("手表试振失败："+e.getClass().getSimpleName()+" "+e.getMessage());}},"WatchHapticCheck").start();
            return;
        }
        if (getIntent().getBooleanExtra("check_widgets", false)) {
            android.appwidget.AppWidgetManager widgets=android.appwidget.AppWidgetManager.getInstance(this);
            StringBuilder report=new StringBuilder("桌面实际分配尺寸（dp）：");
            for(Class<?> provider:new Class<?>[]{dev.ohealth.bridge.earbuds.EarbudsWidget.class,dev.ohealth.bridge.commute.CommuteWidget.class}) {
                for(int id:widgets.getAppWidgetIds(new ComponentName(this,provider))) {
                    Bundle options=widgets.getAppWidgetOptions(id);
                    report.append("\n").append(provider.getSimpleName()).append(" #").append(id)
                        .append(" min=").append(options.getInt("appWidgetMinWidth")).append('x').append(options.getInt("appWidgetMinHeight"))
                        .append(" max=").append(options.getInt("appWidgetMaxWidth")).append('x').append(options.getInt("appWidgetMaxHeight"))
                        .append(" sizes=").append(String.valueOf(options.getParcelableArrayList("appWidgetSizes")));
                }
            }
            show(report.toString());finish();return;
        }
        if (getIntent().getBooleanExtra("check_transit_display", false)) {
            transit.performClick(); finish(); return;
        }
        if (getIntent().getBooleanExtra("check_parsers", false)) {
            parser.performClick();
            // Automated checks must not leave an ActivityRecord input sink above the launcher.
            // The result remains available in local_checks after this activity is removed.
            finish();
            return;
        }
        // Internal, unexported regression check: submit the exact existing brightness, never a new level.
        if (getIntent().getBooleanExtra("check_bedside_brightness", false)) new Thread(this::checkBedsideBrightness,"BrightnessSameValueCheck").start();
    }
    private void show(String value) { getSharedPreferences("local_checks", MODE_PRIVATE).edit().putString("last_result", value).apply(); main.post(() -> { status.setText(value); android.util.Log.i("OHealthLocalCheck", value); }); }
    private void checkBedsideBrightness() {
        try {
            android.app.KeyguardManager lock=(android.app.KeyguardManager)getSystemService(KEYGUARD_SERVICE);
            if(lock==null||lock.isDeviceLocked()){show("亮度写入检查未执行：请先解锁手机");return;}
            android.net.Uri uri=android.net.Uri.parse("content://io.github.mangi.mijiadirect.provider");
            Bundle roster=getContentResolver().call(uri,"honor_controls_roster",null,null);
            if(roster==null||!roster.getBoolean("ok",false))throw new IllegalStateException("设备清单不可用");
            org.json.JSONArray devices=new org.json.JSONArray(roster.getString("devicesJson","[]"));
            org.json.JSONObject lamp=null;
            for(int i=0;i<devices.length();i++)if("床头灯".equals(devices.getJSONObject(i).optString("name"))){
                if(lamp!=null)throw new IllegalStateException("有多个同名床头灯，已停止");lamp=devices.getJSONObject(i);
            }
            if(lamp==null||!lamp.optBoolean("online"))throw new IllegalStateException("床头灯未在线");
            String did=lamp.getString("did");Bundle request=new Bundle();request.putString("did",did);request.putBoolean("rich",true);
            Bundle tuner=getContentResolver().call(uri,"get_device_tuner",did,request);
            if(tuner==null||!tuner.getBoolean("ok",false))throw new IllegalStateException("参数读取失败");
            org.json.JSONArray sliders=new org.json.JSONArray(tuner.getString("slidersJson","[]"));
            org.json.JSONObject brightness=null;
            for(int i=0;i<sliders.length();i++){
                org.json.JSONObject prop=sliders.getJSONObject(i);
                String label=prop.optString("label",prop.optString("name",""));
                if("亮度".equals(label)||"brightness".equalsIgnoreCase(label)){brightness=prop;break;}
            }
            if(brightness==null)throw new IllegalStateException("没有可用亮度参数");
            double value=brightness.optDouble("current",brightness.optDouble("value",Double.NaN));
            if(!Double.isFinite(value)||brightness.optInt("siid",-1)<=0||brightness.optInt("piid",-1)<=0)
                throw new IllegalStateException("当前亮度未知，已停止");
            boolean floating=brightness.optString("format").contains("float");
            if(!floating&&value!=Math.rint(value))throw new IllegalStateException("亮度类型不符，已停止");
            request.putInt("siid",brightness.getInt("siid"));request.putInt("piid",brightness.getInt("piid"));
            request.putBoolean("isFloat",floating);request.putDouble("doubleValue",value);request.putInt("intValue",(int)value);
            Bundle result=getContentResolver().call(uri,"set_device_prop",null,request);
            if(result==null||!result.getBoolean("ok",false))throw new IllegalStateException(result==null?"米家未返回结果":result.getString("message","原接口拒绝写入"));
            show("床头灯亮度原值写入通过："+value+"；原接口确认成功，未更改亮度");
        }catch(Throwable e){show("亮度写入检查未通过："+e.getMessage());}
        finally { main.post(this::finish); }
    }
    private void startPreview() {
        if (running) return;
        try { getPackageManager().getServiceInfo(new ComponentName(HonorCameraClient.PACKAGE, HonorCameraClient.SERVICE),0); }
        catch (Exception e) { show("未找到此版本的荣耀相机取景服务"); return; }
        frames = 0; bytes = 0; firstFrameAt = 0; lastFrameAt = 0; previewFailed = false; running = true;
        camera = new HonorCameraClient(this, this);
        final HonorCameraClient session = camera;
        final int epoch = ++generation;
        drain = new Thread(() -> {
            MediaCodec codec = null; Surface surface = null;
            try {
                MediaFormat format = MediaFormat.createVideoFormat("video/avc", 640, 480);
                format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                format.setInteger(MediaFormat.KEY_BIT_RATE, 1000000); format.setInteger(MediaFormat.KEY_FRAME_RATE, 20);
                format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
                codec = MediaCodec.createEncoderByType("video/avc");
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                surface = codec.createInputSurface(); codec.start();
                if (epoch != generation) return;
                session.connectAndStartStreaming(surface, 640, 480, 20);
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                while (running && epoch == generation) {
                    int index = codec.dequeueOutputBuffer(info, 100000);
                    if (index >= 0) {
                        if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            java.nio.ByteBuffer output = codec.getOutputBuffer(index);
                            if (output == null) throw new IllegalStateException("encoder output missing");
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (firstFrameAt == 0) firstFrameAt = now;
                            lastFrameAt = now; frames++; bytes += info.size;
                            session.onFrameProduced();
                            if (frames % 20 == 0) show("已收到 " + frames + " 帧 / " + bytes + " 字节；等待 15 秒检查结束");
                        }
                        codec.releaseOutputBuffer(index, false);
                    }
                }
            } catch (Throwable t) { previewFailed = true; show("取景检查失败：" + t); }
            finally {
                if (epoch == generation) running = false;
                if (codec != null) { try { codec.stop(); } catch (Throwable ignored) {} codec.release(); }
                if (surface != null) surface.release();
            }
        }, "HonorPreviewCheck");
        drain.start();
        show("正在连接荣耀相机……");
        main.postDelayed(this::stopPreview, 15000);
    }
    private void stopPreview() {
        generation++;
        main.removeCallbacksAndMessages(null);
        if (camera != null) camera.stopAndDisconnect(); camera = null;
        running = false;
        long duration = firstFrameAt == 0 ? 0 : lastFrameAt - firstFrameAt;
        boolean passed = !previewFailed && frames >= 60 && duration >= 10000
                && android.os.SystemClock.elapsedRealtime() - lastFrameAt < 3000;
        show("检查结束：" + frames + " 帧 / " + bytes + " 字节 / " + duration / 1000 + " 秒"
                + (passed ? "，持续取景通过；手表显示和快门需另行验收" : "，持续取景未通过或提前结束"));
    }
    @Override protected void onDestroy() { if (camera != null || running) stopPreview(); super.onDestroy(); }
    @Override public void onCameraReady() { show("已收到荣耀相机画面"); }
    @Override public void onCameraDisconnected() { running = false; }
    @Override public void onZoomRatioChanged(float value) {}
    @Override public void onCameraFacingChanged(int value) {}
    @Override public void onCapturingModeChanged(int value) {}
    @Override public void onRecordingStateChanged(int value) {}
    @Override public void onError(String message) { previewFailed = true; show(message); }
}
