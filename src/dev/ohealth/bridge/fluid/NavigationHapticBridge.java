package dev.ohealth.bridge.fluid;

import android.content.Context;import android.net.Uri;import android.os.*;import java.util.*;import java.util.concurrent.*;import org.json.JSONObject;import dev.ohealth.bridge.Xp;

/** Bounded event delivery; no timers or network scan while navigation is idle. */
final class NavigationHapticBridge {
 private static final ThreadPoolExecutor jobs=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8),new ThreadPoolExecutor.AbortPolicy());
 private static final Map<String,Long> seen=new HashMap<>();
 private static boolean active;
 private static boolean restored;
 private static long lastState;
 static void emit(Context c,String kind,String key,boolean nextActive){
  enqueue(c,kind,key,nextActive,()->{});
 }
 static void emitTransit(Context c,String key,Runnable failed){
  enqueue(c,"transit",key,true,failed);
 }
 private static synchronized void enqueue(Context c,String kind,String key,boolean nextActive,Runnable failed){
  boolean queued=false;
  try {
  if(c==null||!"HONOR".equalsIgnoreCase(Build.MANUFACTURER))return;
  HonorFluidPolicy policy=HonorFluidPolicy.get(c);
  android.content.SharedPreferences session=c.getSharedPreferences("ohealth_navigation_haptic_session",0);
  if(!restored){restored=true;long age=System.currentTimeMillis()-session.getLong("at",0);active=age>=0&&age<12*60*60_000L&&session.getBoolean("active",false);}
  // Always persist active state changes so the next session start is reliable.
  boolean changed=active!=nextActive;active=nextActive;
  if(changed)session.edit().putBoolean("active",active).putLong("at",System.currentTimeMillis()).apply();
  if(kind.equals("end")&&!changed&&!nextActive)return; // already inactive, nothing to send
  if(!policy.navigationVibration()&&!kind.equals("settings")){return;}
  long now=SystemClock.elapsedRealtime();String fingerprint=kind+"|"+key+"|"+nextActive+"|"+policy.navigationStrength()+"|"+policy.navigationVibration();
  synchronized(seen){
   seen.entrySet().removeIf(e->now-e.getValue()>10000);
   if(!changed&&now-seen.getOrDefault(fingerprint,-10000L)<2000)return;
   // For "state" refreshes throttle to 30 s, but never throttle genuine state changes.
   if(kind.equals("state")&&!changed&&now-lastState<30000)return;
   seen.put(fingerprint,now);if(kind.equals("state"))lastState=now;
  }
  if(!changed)session.edit().putBoolean("active",active).putLong("at",System.currentTimeMillis()).apply();
  try{
   String payload=new JSONObject().put("kind",kind).put("key",key.length()>120?key.substring(0,120):key)
    .put("enabled",policy.enabled()&&policy.navigationVibration()).put("strength",policy.navigationStrength())
    .put("active",active).put("at",System.currentTimeMillis()).toString();
   jobs.execute(()->{
    if(System.currentTimeMillis()-newTime(payload)>15000){
     failed.run();
     Xp.log("OHealthBridge.NavHaptic","expired event="+kind);
     return;
    }
    Bundle data=new Bundle();data.putString("query",payload);
    try{Bundle result=c.getContentResolver().call(Uri.parse("content://dev.ohealth.bridge.watch.events"),"haptic",null,data);
     if(result==null||!result.getBoolean("ok"))failed.run();
     Xp.log("OHealthBridge.NavHaptic","event="+kind+" acknowledged="+(result!=null&&result.getBoolean("ok"))
             +" outcome="+(result==null?"no_result":result.getString("message",result.getString("error","unknown"))));
    }catch(Exception e){failed.run();Xp.log("OHealthBridge.NavHaptic","event="+kind+" unavailable="+e.getClass().getSimpleName());}
   });
   queued=true;
  }catch(Exception error){
   Xp.log("OHealthBridge.NavHaptic","enqueue_failed event="+kind+" "+error.getClass().getSimpleName());
  }
  }finally{if(!queued)failed.run();}
 }
 private static long newTime(String json){try{return new JSONObject(json).optLong("at");}catch(Exception e){return 0;}}
 static void settings(Context c){emit(c,"settings","settings",active);}
 static void test(Context c){emit(c,"test","manual",active);}
}
