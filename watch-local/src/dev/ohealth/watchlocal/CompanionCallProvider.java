package dev.ohealth.watchlocal;

import android.app.PendingIntent;
import android.content.Context;
import android.os.Binder;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Log;

final class CompanionCallProvider {
 private CompanionCallProvider(){}
 static Bundle call(Context c,Bundle extras){
  Bundle out=new Bundle();
  if(extras==null||CompanionFeatures.isWatch(c)||!CompanionFeatures.has(c,CompanionFeatures.VOICE)){
   out.putBoolean("ok",false);return out;
  }
  long identity=Binder.clearCallingIdentity();
  try{
   if(!c.getSharedPreferences("relay",Context.MODE_PRIVATE).getBoolean("enabled",true)){
    out.putBoolean("ok",false);out.putString("error","voice_bridge_disabled");return out;
   }
   String id=extras.getString(CompanionCallState.CALL_ID,"");
   long expiry=extras.getLong(CompanionCallState.CALL_EXPIRES,0);
   boolean direct=extras.getBoolean("direct",false);
   if(id.length()!=36){out.putBoolean("ok",false);return out;}
   if(!extras.getBoolean("ringing",false)){
    CompanionCallService.endCurrentCall(id,direct);out.putBoolean("ok",true);return out;
   }
   long remaining=expiry-SystemClock.elapsedRealtime();
   if(remaining<=0||remaining>45_000){out.putBoolean("ok",false);return out;}
   PendingIntent answer=extras.getParcelable(CompanionCallState.ANSWER_INTENT,PendingIntent.class);
   PendingIntent decline=extras.getParcelable(CompanionCallState.DECLINE_INTENT,PendingIntent.class);
   ResultReceiver receiver=extras.getParcelable(CompanionCallState.TELECOM_RESULT,ResultReceiver.class);
   if(CompanionCallService.reserveIncomingCall(id,remaining,direct,
       answer!=null&&"com.tencent.mm".equals(answer.getCreatorPackage())?answer:null,
       decline!=null&&"com.tencent.mm".equals(decline.getCreatorPackage())?decline:null,receiver))
    CompanionCallService.startIncomingCall(c,id,extras.getBoolean("video",false));
   out.putBoolean("ok",true);
  }catch(RuntimeException failure){
   out.putBoolean("ok",false);out.putString("error",failure.getClass().getSimpleName());
   Log.w("WatchVoiceCall","state_forward_failed "+failure.getClass().getSimpleName());
  }finally{Binder.restoreCallingIdentity(identity);}
  return out;
 }
 static boolean control(Context c,boolean answer){return CompanionCallService.dispatchControl(c,answer);}
}
