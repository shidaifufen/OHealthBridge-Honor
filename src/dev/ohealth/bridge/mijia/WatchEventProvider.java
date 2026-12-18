package dev.ohealth.bridge.mijia;
import android.app.AppOpsManager;import android.content.*;import android.database.Cursor;import android.net.Uri;import android.os.*;
/** Narrow authenticated bridge from the Health hook to the same-signed companion. */
public final class WatchEventProvider extends ContentProvider {
 public boolean onCreate(){return true;}
 public Bundle call(String method,String arg,Bundle extras){
  Context c=getContext();String caller=getCallingPackage();
  if(c==null||!("com.heytap.health".equals(caller)||"com.tencent.mm".equals(caller)||c.getPackageName().equals(caller)))throw new SecurityException("Health caller required");
  ((AppOpsManager)c.getSystemService(Context.APP_OPS_SERVICE)).checkPackage(Binder.getCallingUid(),caller);
  if(!"haptic".equals(method)||extras==null||extras.getString("query","").length()>1024)throw new IllegalArgumentException("Invalid event");
  long token=Binder.clearCallingIdentity();
  try{return c.getContentResolver().call(Uri.parse("content://dev.ohealth.watchlocal.relay"),"haptic",null,extras);}
  catch(IllegalArgumentException unavailable){
   Bundle result=new Bundle();result.putBoolean("ok",false);
   boolean stopped=false;
   try{stopped=(c.getPackageManager().getApplicationInfo("dev.ohealth.watchlocal",0).flags
           & android.content.pm.ApplicationInfo.FLAG_STOPPED)!=0;}
   catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
   result.putString("error",stopped?"phone_companion_stopped":"phone_companion_unavailable");
   result.putString("message",stopped?"手机联动桥已停止，请打开一次后重试":"手机联动桥不可用，请确认已安装支持导航的版本");return result;
  }
  finally{Binder.restoreCallingIdentity(token);}
 }
 public Cursor query(Uri u,String[]p,String s,String[]a,String o){return null;}public String getType(Uri u){return null;}public Uri insert(Uri u,ContentValues v){return null;}public int delete(Uri u,String s,String[]a){return 0;}public int update(Uri u,ContentValues v,String s,String[]a){return 0;}
}
