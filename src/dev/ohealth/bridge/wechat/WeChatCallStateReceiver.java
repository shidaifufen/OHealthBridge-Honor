package dev.ohealth.bridge.wechat;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.app.BroadcastOptions;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import dev.ohealth.transfer.CallDelivery;
import dev.ohealth.transfer.CallLabel;

/** Authenticates WeChat/Health event and immediately forwards it to the resident phone companion. */
public final class WeChatCallStateReceiver extends BroadcastReceiver {
 private static final String TAG="OHealthBridge.WeChatCall";
 private static final Uri RELAY=Uri.parse("content://dev.ohealth.watchlocal.relay");
 @Override public void onReceive(Context context,Intent intent){
  if(Build.VERSION.SDK_INT<34||!WeChatCallHook.ACTION_STATE.equals(intent.getAction()))return;
  int uid=getSentFromUid();String sender=getSentFromPackage();
  boolean direct=WeChatCallHook.PACKAGE.equals(sender);
  if(uid<0||!direct&&!"com.heytap.health".equals(sender))return;
  String id=intent.getStringExtra(WeChatCallHook.CALL_ID);
  if(id==null||id.length()!=36||!intent.hasExtra("ringing"))return;
  Bundle payload=new Bundle();
  payload.putString(WeChatCallHook.CALL_ID,id);
  payload.putLong(WeChatCallHook.CALL_EXPIRES,intent.getLongExtra(WeChatCallHook.CALL_EXPIRES,0));
  payload.putBoolean("ringing",intent.getBooleanExtra("ringing",false));
  payload.putBoolean("direct",direct);
  payload.putBoolean("video",intent.getBooleanExtra("video",false));
  payload.putString(CallLabel.EXTRA, CallLabel.display(intent.getStringExtra(CallLabel.EXTRA)));
  if (!direct && payload.getBoolean("ringing") && intent.getBooleanExtra("check_invitation", false)) {
   checkInvitation(context.getApplicationContext());
  }
  PendingIntent answer=intent.getParcelableExtra("answer_intent",PendingIntent.class);
  PendingIntent decline=intent.getParcelableExtra("decline_intent",PendingIntent.class);
  ResultReceiver callback=intent.getParcelableExtra("telecom_result",ResultReceiver.class);
  payload.putParcelable("answer_intent",answer);
  payload.putParcelable("decline_intent",decline);
  payload.putParcelable("telecom_result",direct?null:callback);
  if (forward(context, payload, callback) && direct) {
   try { CallDelivery.acknowledge(intent.getExtras()); }
   catch (RuntimeException badReceipt) { Log.w(TAG, "invalid_receipt"); }
  }
 }

 private static void checkInvitation(Context context) {
  long at = SystemClock.elapsedRealtime();
  ResultReceiver snapshot = new ResultReceiver(new Handler(Looper.getMainLooper())) {
   private boolean used;
   @Override protected void onReceiveResult(int result, Bundle state) {
    if (used || result != 1 || state == null || SystemClock.elapsedRealtime() - at > 1500) return;
    used = true;
    try {
     if (!state.getBoolean("ringing")) return;
     String id = state.getString(WeChatCallHook.CALL_ID, "");
     if (id.length() != 36) return;
     Bundle payload = new Bundle();
     payload.putString(WeChatCallHook.CALL_ID, id);
     payload.putLong(WeChatCallHook.CALL_EXPIRES, state.getLong(WeChatCallHook.CALL_EXPIRES));
     payload.putBoolean("ringing", true);
     payload.putBoolean("direct", true);
     payload.putBoolean("video", state.getBoolean("video"));
     payload.putString(CallLabel.EXTRA, CallLabel.display(state.getString(CallLabel.EXTRA)));
     if (forward(context, payload, null)) CallDelivery.acknowledge(state);
    } catch (RuntimeException badSnapshot) {
     Log.w(TAG, "invalid_call_snapshot");
    }
   }
  };
  Intent check = new Intent(WeChatCallHook.ACTION_CHECK).setPackage(WeChatCallHook.PACKAGE)
          .putExtra("at", at).putExtra(CallDelivery.SNAPSHOT, CallDelivery.portable(snapshot));
  try {
   context.sendBroadcast(check, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
  } catch (RuntimeException failure) {
   Log.w(TAG, "call_check_unavailable");
  }
 }

 private static boolean forward(Context context, Bundle payload, ResultReceiver callback) {
  long token=Binder.clearCallingIdentity();
  try{
   Bundle result=context.getContentResolver().call(RELAY,"call_state",null,payload);
   boolean accepted=result!=null&&result.getBoolean("ok",false);
   if(!accepted&&callback!=null)callback.send(WeChatNotificationBridge.TELECOM_FAILED,new Bundle());
   Log.i(TAG,"companion_call_handoff ringing="+payload.getBoolean("ringing")+" accepted="+accepted);
   return accepted;
  }catch(RuntimeException unavailable){
   if(callback!=null)callback.send(WeChatNotificationBridge.TELECOM_FAILED,new Bundle());
   Log.w(TAG,"companion_call_unavailable "+unavailable.getClass().getSimpleName());
   return false;
  }finally{Binder.restoreCallingIdentity(token);}
 }
}
