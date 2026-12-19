package dev.ohealth.watchlocal;

import android.app.PendingIntent;
import android.content.Context;
import android.os.Binder;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Log;
import dev.ohealth.transfer.CallLabel;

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
   if(id.length()!=36 || !java.util.UUID.fromString(id).toString().equals(id)){
    out.putBoolean("ok",false);return out;
   }
   if(!extras.getBoolean("ringing",false)){
    CompanionCallService.endCurrentCall(id,direct);out.putBoolean("ok",true);return out;
   }
   long remaining=expiry-SystemClock.elapsedRealtime();
   if(remaining<=0||remaining>dev.ohealth.transfer.CallDelivery.VALID_MS){out.putBoolean("ok",false);return out;}
   PendingIntent answer=extras.getParcelable(CompanionCallState.ANSWER_INTENT,PendingIntent.class);
   PendingIntent decline=extras.getParcelable(CompanionCallState.DECLINE_INTENT,PendingIntent.class);
   ResultReceiver receiver=extras.getParcelable(CompanionCallState.TELECOM_RESULT,ResultReceiver.class);
   if(answer!=null&&!"com.tencent.mm".equals(answer.getCreatorPackage()))answer=null;
   if(decline!=null&&!"com.tencent.mm".equals(decline.getCreatorPackage()))decline=null;
   // Registering an uncontrollable self-managed call already lets Telecom select
   // an audio route, even before the later readiness callback rejects the UI.
   String name = CallLabel.display(extras.getString(CallLabel.EXTRA));
   if(!CallReadiness.hasControls(direct,answer!=null,decline!=null)){
    if (CompanionCallService.attachInvitation(id, name, receiver)) {
     out.putBoolean("ok", true);
     return out;
    }
    out.putBoolean("ok",false);out.putString("error","call_controls_unavailable");
    Log.i("WatchVoiceCall","kept_stock_call_no_controls");return out;
   }
   CompanionCallService.reserveIncomingCall(c, id, remaining, direct, answer, decline,
           receiver, name, extras.getBoolean("video", false));
   out.putBoolean("ok",true);
  }catch(RuntimeException failure){
   out.putBoolean("ok",false);out.putString("error",failure.getClass().getSimpleName());
   Log.w("WatchVoiceCall","state_forward_failed "+failure.getClass().getSimpleName());
  }finally{Binder.restoreCallingIdentity(identity);}
  return out;
 }
}
