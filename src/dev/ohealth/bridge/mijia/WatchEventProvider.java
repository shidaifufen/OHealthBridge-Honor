package dev.ohealth.bridge.mijia;
import android.app.AppOpsManager;import android.content.*;import android.database.Cursor;import android.net.Uri;import android.os.*;
/** Narrow authenticated bridge from the Health hook to the same-signed companion. */
public final class WatchEventProvider extends ContentProvider {
 public boolean onCreate(){return true;}
 public Bundle call(String method,String arg,Bundle extras){
  Context c=getContext();String caller=getCallingPackage();
  if(c==null||!("com.heytap.health".equals(caller)||c.getPackageName().equals(caller)))throw new SecurityException("Health caller required");
  ((AppOpsManager)c.getSystemService(Context.APP_OPS_SERVICE)).checkPackage(Binder.getCallingUid(),caller);
  if(!"haptic".equals(method)||extras==null||extras.getString("query","").length()>1024)throw new IllegalArgumentException("Invalid event");
  long token=Binder.clearCallingIdentity();
  try{return c.getContentResolver().call(Uri.parse("content://dev.ohealth.watchlocal.relay"),"haptic",null,extras);}
  catch(IllegalArgumentException unavailable){
   Bundle result=new Bundle();result.putBoolean("ok",false);result.putString("error","phone_companion_unavailable");
   result.putString("message","手机联动桥不可用，请打开联动桥后重试");return result;
  }
  finally{Binder.restoreCallingIdentity(token);}
 }
 public Cursor query(Uri u,String[]p,String s,String[]a,String o){return null;}public String getType(Uri u){return null;}public Uri insert(Uri u,ContentValues v){return null;}public int delete(Uri u,String s,String[]a){return 0;}public int update(Uri u,ContentValues v,String s,String[]a){return 0;}
}
