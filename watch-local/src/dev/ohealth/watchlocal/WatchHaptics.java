package dev.ohealth.watchlocal;

import android.app.NotificationManager;import android.bluetooth.*;import android.content.*;import android.media.AudioAttributes;import android.os.*;import org.json.JSONObject;

/** Event-driven watch haptics. Disconnection is detected locally; no polling or permanent wake lock. */
final class WatchHaptics {
 private static boolean registered;
 private static boolean checkingDisconnect;
 private static String lastEvent="",lastPulse="";
 private static long lastAt;
 private static long lastPulseAt;
 private static final java.util.Map<String,Long> received=new java.util.HashMap<>();
 static synchronized void start(Context context){
  if(registered)return;registered=true;Context c=context.getApplicationContext();
  c.registerReceiver(new BroadcastReceiver(){public void onReceive(Context context,Intent intent){
   try{BluetoothDevice d=intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
    if(d==null||!d.getAddress().equals(Pairing.load(c).peer))return;
    if(checkingDisconnect)return;checkingDisconnect=true;RequestWake awake=new RequestWake(c,"disconnect-check");
    new Handler(Looper.getMainLooper()).postDelayed(()->{try{
     try{if(Boolean.TRUE.equals(d.getClass().getMethod("isConnected").invoke(d)))return;}catch(Exception ignored){}
     SharedPreferences p=c.getSharedPreferences("navigation_haptics",0);
     if(p.getBoolean("active",false)&&System.currentTimeMillis()-p.getLong("updated",0)<180000){
      p.edit().putBoolean("active",false).apply();vibrate(c,"disconnect",p.getString("strength","gentle"),p.getBoolean("enabled",false));
     }
    }finally{checkingDisconnect=false;awake.close();}},600);
   }catch(Exception ignored){}
  }},new IntentFilter(BluetoothDevice.ACTION_ACL_DISCONNECTED));
 }
 static synchronized Bundle accept(Context c,String payload,String requestId)throws Exception{
  JSONObject event=new JSONObject(payload);String kind=event.optString("kind");
  if(!HapticPattern.isEvent(kind))throw new IllegalArgumentException("Unknown navigation event");
  if(!HapticPattern.fresh(event.optLong("at",0),System.currentTimeMillis()))throw new IllegalArgumentException("Expired event");
  String strength=event.optString("strength","gentle");if(!strength.matches("gentle|strong"))throw new IllegalArgumentException("Unknown strength");
  boolean enabled=event.optBoolean("enabled",false),active=event.optBoolean("active",false);
  SharedPreferences p=c.getSharedPreferences("navigation_haptics",0);
  if(!kind.equals("test")){
   SharedPreferences.Editor edit=p.edit().putBoolean("enabled",enabled).putString("strength",strength);
   if(!kind.equals("settings"))edit.putBoolean("active",active).putLong("updated",System.currentTimeMillis());
   edit.apply();
  }
  String fingerprint=kind+"|"+event.optString("key","");long now=SystemClock.elapsedRealtime();
  if (kind.equals("call")) {
   boolean ringing=event.optBoolean("ringing",false);
   android.os.Handler h=new android.os.Handler(android.os.Looper.getMainLooper());
   h.post(()->WeChatCallActivity.notifyCallState(c, ringing));
   Bundle callResult=new Bundle();callResult.putBoolean("ok",true);callResult.putString("message","call_delivered");return callResult;
  }
  received.entrySet().removeIf(e->now-e.getValue()>120000);
  boolean duplicate=received.containsKey(requestId)||(fingerprint.equals(lastEvent)&&now-lastAt<2500);
  received.put(requestId,now);if(received.size()>128){String oldest=null;long time=Long.MAX_VALUE;for(java.util.Map.Entry<String,Long> e:received.entrySet())if(e.getValue()<time){oldest=e.getKey();time=e.getValue();}received.remove(oldest);}
  if(!enabled){Vibrator vibrator=c.getSystemService(Vibrator.class);if(vibrator!=null)vibrator.cancel();}
  String outcome = duplicate ? "duplicate" : "state_applied";
  if(!duplicate){lastEvent=fingerprint;lastAt=now;
   boolean merged=(kind.equals("turn")||kind.equals("near"))&&now-lastPulseAt<1000&&(lastPulse.equals("start")||lastPulse.equals("pause")||lastPulse.equals("off_route"));
   if(HapticPattern.shouldPulse(kind)){
    outcome=merged?"merged":vibrate(c,kind,strength,enabled);
    if(outcome.equals("vibration_requested")){lastPulse=kind;lastPulseAt=now;}
   }
  }
  Bundle result=new Bundle();result.putBoolean("ok",true);result.putString("message",outcome);return result;
 }
 private static String vibrate(Context c,String kind,String strength,boolean enabled){
  if(!enabled||!c.getSharedPreferences("relay",0).getBoolean("navigation_enabled",true))return "disabled";
  NotificationManager n=c.getSystemService(NotificationManager.class);
  if(n!=null&&n.getCurrentInterruptionFilter()!=NotificationManager.INTERRUPTION_FILTER_ALL)return "dnd";
  Vibrator v=c.getSystemService(Vibrator.class);if(v==null||!v.hasVibrator())return "no_vibrator";
  long[] timing=HapticPattern.timings(strength);int[] amplitudes=HapticPattern.amplitudes(strength);
  VibrationEffect effect=v.hasAmplitudeControl()?VibrationEffect.createWaveform(timing,amplitudes,-1):VibrationEffect.createWaveform(timing,-1);
  v.vibrate(effect,new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build());
  android.util.Log.i("WatchNavigationHaptics","event="+kind+" strength="+strength+" amplitudeControl="+v.hasAmplitudeControl());
  return "vibration_requested";
 }
}
