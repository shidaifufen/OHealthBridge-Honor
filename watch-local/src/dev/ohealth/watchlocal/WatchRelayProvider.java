package dev.ohealth.watchlocal;
import android.app.AppOpsManager;import android.content.*;import android.database.Cursor;import android.net.Uri;import android.os.*;import org.json.JSONObject;
/** Only the same-signed phone module may send an authenticated navigation event to its paired watch. */
public final class WatchRelayProvider extends ContentProvider {
 public boolean onCreate(){return true;}
 public Bundle call(String method,String arg,Bundle extras){
  Context c=getContext();String caller=getCallingPackage();
  if(c==null||!"dev.ohealth.bridge".equals(caller)||c.getPackageManager().checkSignatures(c.getPackageName(),caller)!=0)throw new SecurityException("Module caller required");
  ((AppOpsManager)c.getSystemService(Context.APP_OPS_SERVICE)).checkPackage(Binder.getCallingUid(),caller);
  if(!"haptic".equals(method)||extras==null)throw new IllegalArgumentException("Unsupported relay");
  String query=extras.getString("query","");if(query.length()>1024)throw new IllegalArgumentException("Event too large");
  Bundle result=new Bundle();long token=Binder.clearCallingIdentity();
  try{String id=java.util.UUID.randomUUID().toString();JSONObject response;
   try{response=RelayClient.request(c,query,"haptic",id);}
   catch(java.io.IOException first){response=RelayClient.request(c,query,"haptic",id);}
   result.putBoolean("ok",response.optBoolean("ok"));result.putString("message",response.optString("message"));}
  catch(Exception e){result.putBoolean("ok",false);result.putString("error",e.getClass().getSimpleName());}
  finally{Binder.restoreCallingIdentity(token);}return result;
 }
 public Cursor query(Uri u,String[]p,String s,String[]a,String o){return null;}public String getType(Uri u){return null;}public Uri insert(Uri u,ContentValues v){return null;}public int delete(Uri u,String s,String[]a){return 0;}public int update(Uri u,ContentValues v,String s,String[]a){return 0;}
}
