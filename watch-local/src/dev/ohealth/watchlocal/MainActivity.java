package dev.ohealth.watchlocal;
import android.app.AlertDialog;import android.os.*;import android.content.*;import android.content.pm.PackageManager;import android.provider.Settings;import android.view.View;import android.widget.*;import org.json.*;import java.io.*;import java.nio.charset.StandardCharsets;
public final class MainActivity extends WatchPage {
 private TextView relayStatus;
 private final android.content.SharedPreferences.OnSharedPreferenceChangeListener traceChanged =
         (prefs,key) -> { if ("listener".equals(key)||"phone".equals(key)||"startup".equals(key)) updateRelayStatus(); };
 private void updateRelayStatus(){
  if(relayStatus==null)return;
  String state=hasPairing(watch?"watch":"phone")?RelayService.status(this,watch):"待配对";
  SharedPreferences trace=getSharedPreferences("relay_trace",MODE_PRIVATE);
  long at=trace.getLong("phoneTime",0);
  String phase=trace.getString("phone","");
  String event=phase.startsWith("reply:")?(phase.endsWith(":true")?"已应答":"未成功")
        :phase.startsWith("error:")?"通信失败":phase.startsWith("provider:")?"已收到请求"
        :"hello-sent".equals(phase)?"已发握手":"已连接";
  relayStatus.setText((watch?"导航接收 · ":"语音接收 · ")+state+
    (at==0?"":"\n最近通信 · "+android.text.format.DateFormat.format("MM-dd HH:mm",at)+" · "+event));
 }
 private TextView info;private boolean watch;
 @Override public void onCreate(Bundle state) {
  super.onCreate(state);
  watch = CompanionFeatures.isWatch(this);
  boolean voice = CompanionFeatures.has(this, CompanionFeatures.VOICE);
  boolean navigationEnabled = CompanionFeatures.has(this, CompanionFeatures.NAVIGATION);
  boolean gestures = CompanionFeatures.has(this, CompanionFeatures.GESTURES);
  boolean endpoint = CompanionFeatures.has(this, CompanionFeatures.INSTALL_ENDPOINT);
  if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
          != PackageManager.PERMISSION_GRANTED) {
   requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 4);
  }
  Pairing.inventory(this);
  LinearLayout root = page(voice ? (watch ? "手表语音桥" : "米家转接") : "导航提醒");
  SharedPreferences relay = getSharedPreferences("relay", MODE_PRIVATE);

  if (watch) {
   if (voice || gestures) AccessibilityGuard.ensure(this);
   if (endpoint) WatchEndpointSync.start(this);
   LinearLayout features = card(root);
   if (gestures) action(features, "手腕手势 ›", () -> startActivity(new Intent(this, WristGestureActivity.class)));
   if (endpoint) action(features, "接收 APK ›", () -> startActivity(new Intent(this, ReceiveApkActivity.class)));
   if (endpoint) musicCompatibility(features);
   if (navigationEnabled) {
   Switch navigation = new Switch(this);
   navigation.setText("导航提醒");
   navigation.setTextSize(14);
   navigation.setMinHeight(dp(44));
   navigation.setChecked(relay.getBoolean("navigation_enabled", true));
   features.addView(navigation);
   navigation.setOnCheckedChangeListener((button, enabled) -> {
    relay.edit().putBoolean("navigation_enabled", enabled).apply();
    if (enabled && !startNavigation()) {
     button.setChecked(false);
     return;
    }
    updateRelayStatus();
    if (!enabled) {
     getSharedPreferences("navigation_haptics", MODE_PRIVATE).edit()
             .putBoolean("active", false).apply();
     stopService(new Intent(this, RelayService.class));
    }
   });
   }
  } else if (voice) {
   LinearLayout features = card(root);
   action(features, "启用蓝牙转接", this::enable);
   action(features, "打开米家直连 ›", () -> {
    Intent open = getPackageManager().getLaunchIntentForPackage("io.github.mangi.mijiadirect");
    if (open != null) startActivity(open);
    else showStatus("手机找不到米家直连");
   });
   action(features, "停用蓝牙转接", () -> {
    relay.edit().putBoolean("enabled", false).apply();
    stopService(new Intent(this, RelayService.class));
    updateRelayStatus();
    showStatus("蓝牙转接已停用");
   });
  }
  LinearLayout diagnostics = card(root);
  if(watch?navigationEnabled:voice){
   relayStatus=body(diagnostics,"");
   action(diagnostics,"刷新联动状态",()->{
    if(!RelayService.listening())BootReceiver.restore(this,null);
    updateRelayStatus();
   });
  }
  action(diagnostics, "蓝牙联动配对 ›", () -> startActivityForResult(new Intent(this, PairingActivity.class), 5));
  if (voice) action(diagnostics, "检查连接 ›", this::check);
  info = body(diagnostics, "");
  info.setVisibility(View.GONE);
  if (voice) action(diagnostics, "最近结果 ›", () -> startActivity(new Intent(this, ResultActivity.class)));
  if (watch && endpoint) action(diagnostics, "同步无线安装地址", () -> WatchEndpointSync.start(this));
  if (watch && (voice || gestures)) action(diagnostics, "无障碍设置 ›",
           () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
  if (voice) body(card(root), watch ? "对小布说「米家，打开台灯」，或说「米家，连接测试」。"
           : "通过已配对手表转接米家直连。");
  if (navigationEnabled && !voice) {
   body(card(root), watch ? "接收已配对手机的转向、到站和换乘提醒。震动遵循手表勿扰。"
           : "向已配对手表发送导航震动。请在 OPPO 健康的流体云设置中启用提醒。");
   if (watch && gestures) body(card(root), "在手腕手势中打开功能并启用专用无障碍服务。");
  }
  if (voice && getIntent().getBooleanExtra("check_only", false)) check();
  if (getIntent().getBooleanExtra("protocol_check", false)) publishProtocolCheck();
 }

 @Override protected void onResume() {
  super.onResume();
  getSharedPreferences("relay_trace",MODE_PRIVATE).registerOnSharedPreferenceChangeListener(traceChanged);
  SharedPreferences relay = getSharedPreferences("relay", MODE_PRIVATE);
  if (watch && CompanionFeatures.has(this, CompanionFeatures.NAVIGATION)
          && relay.getBoolean("navigation_enabled", true) && hasPairing("watch")) startNavigation();
  if (!watch && CompanionFeatures.has(this, CompanionFeatures.VOICE)
          && relay.getBoolean("enabled", true) && hasPairing("phone")) BootReceiver.restore(this,null);
  updateRelayStatus();
 }

 @Override protected void onPause(){
  getSharedPreferences("relay_trace",MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(traceChanged);
  super.onPause();
 }

 private void showStatus(String message) {
  info.setText(message);
  info.setVisibility(View.VISIBLE);
 }

 private boolean startNavigation() {
  if (!hasPairing("watch")) {
   Toast.makeText(this, "请先完成蓝牙联动配对", Toast.LENGTH_SHORT).show();
   return false;
  }
  try {
   startForegroundService(new Intent(this, RelayService.class));
   return true;
  } catch (RuntimeException unavailable) {
   Toast.makeText(this, "无法启动导航提醒", Toast.LENGTH_SHORT).show();
   return false;
  }
 }

 private boolean hasPairing(String role) {
  try { return role.equals(Pairing.load(this).role); }
  catch (Exception missing) { return false; }
 }

 private void musicCompatibility(LinearLayout features) {
  if (!"OWW261".equals(Build.DEVICE)) return;
  action(features, "手机音乐兼容 ›", () -> {
   String flag = "heytap_scene_sense_enable";
   boolean smart = Settings.Global.getInt(getContentResolver(), flag, 0) == 1;
   new AlertDialog.Builder(this)
           .setTitle("手机音乐兼容")
           .setMessage(smart ? "表盘智能执行已开启，固件会忽略手机音乐事件。切换后表盘双指快捷方式可能恢复为原先的设置。"
                   : "已选原生手机音乐。播放后若表端仍为空，请重新打开手机健康并等手表连接。")
           .setNegativeButton("返回", null)
           .setPositiveButton(smart ? "启用手机音乐" : "系统手势设置", (dialog, which) -> {
            if (smart) {
             boolean saved = false;
             try {
              saved = Settings.Global.putInt(getContentResolver(), flag, 0);
             } catch (SecurityException ignored) {}
             Toast.makeText(this, saved ? "请播放音乐后在表端检查" : "缺少修改系统设置的权限",
                     Toast.LENGTH_SHORT).show();
            } else {
             try {
              startActivity(new Intent().setClassName("com.android.settings",
                      "com.android.settings.heytap.gesture.GestureMainActivity"));
             } catch (ActivityNotFoundException missing) {
              startActivity(new Intent(Settings.ACTION_SETTINGS));
             }
            }
           }).show();
  });
 }

 private void publishProtocolCheck() {
  try {
   String checks = "{\"wireChecks\":" + WireChecks.run() + "}";
   try (FileOutputStream out = openFileOutput("protocol-check.json", MODE_PRIVATE)) {
    out.write(checks.getBytes(StandardCharsets.UTF_8));
   }
   showStatus(checks);
  } catch (Exception error) {
   showStatus(error.getClass().getSimpleName());
  }
 }
 protected void onNewIntent(Intent i){
  super.onNewIntent(i);setIntent(i);
  if(watch&&CompanionFeatures.has(this,CompanionFeatures.INSTALL_ENDPOINT))WatchEndpointSync.start(this);
  if(CompanionFeatures.has(this,CompanionFeatures.VOICE)&&i.getBooleanExtra("check_only",false))check();
 }
 @Override protected void onActivityResult(int request, int result, Intent data) {
  super.onActivityResult(request,result,data);
  if (request != 5 || result != RESULT_OK) return;
  boolean listen = watch ? CompanionFeatures.has(this, CompanionFeatures.NAVIGATION)
          && getSharedPreferences("relay", MODE_PRIVATE).getBoolean("navigation_enabled", true)
          : CompanionFeatures.has(this, CompanionFeatures.VOICE)
          && getSharedPreferences("relay", MODE_PRIVATE).getBoolean("enabled", true);
  if (listen) {
   stopService(new Intent(this, RelayService.class));
   if (watch) startNavigation(); else enable();
  }
 }
 private void enable(){try{Pairing p=Pairing.load(this);if(!p.role.equals("phone"))throw new IOException();getSharedPreferences("relay",0).edit().putBoolean("enabled",true).apply();startForegroundService(new Intent(this,RelayService.class));updateRelayStatus();showStatus("已请求启用蓝牙转接");}catch(Exception e){showStatus(hasPairing("phone")?"启动失败，请检查蓝牙与后台运行权限":"尚未完成本机配对初始化");}}
 private void check(){showStatus("检查中…");new Thread(()->{JSONObject result;try{String id=java.util.UUID.randomUUID().toString();if(watch)result=RelayClient.request(this,"","probe",id);else{Bundle b=new Bundle();b.putString("mode","probe");b.putString("id",id);b.putString("query","");Bundle r=getContentResolver().call(android.net.Uri.parse("content://dev.ohealth.bridge.watch.voice"),"voice",null,b);result=new JSONObject().put("ok",r!=null&&r.getBoolean("ok",false)).put("matched",r!=null&&r.getBoolean("matched",false)).put("message",r==null?"无结果":r.getString("message"));}result.put("wireChecks",WireChecks.run());if(!watch){Bundle checks=getContentResolver().call(android.net.Uri.parse("content://dev.ohealth.bridge.watch.voice"),"check_internal",null,null);result.put("journalChecks",checks==null?0:checks.getInt("journalChecks",0));}}catch(Exception e){try(PrintWriter out=new PrintWriter(openFileOutput("check-error.txt",MODE_PRIVATE))){e.printStackTrace(out);}catch(Exception ignored){}result=new JSONObject();try{result.put("ok",false).put("message","检查失败："+e.getClass().getSimpleName());}catch(Exception ignored){}}
  final String status=result.toString();final String display=result.optString("message","检查结束");try(FileOutputStream f=openFileOutput("last-check.json",MODE_PRIVATE)){f.write(status.getBytes(StandardCharsets.UTF_8));}catch(Exception ignored){}runOnUiThread(()->showStatus(watch?display:display.replace("蓝牙和米家","手机米家")));},"WatchVoiceCheck").start();}
}
