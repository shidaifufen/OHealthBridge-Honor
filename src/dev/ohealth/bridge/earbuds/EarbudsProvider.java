package dev.ohealth.bridge.earbuds;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import org.json.*;
public final class EarbudsProvider extends ContentProvider {
    public boolean onCreate(){return true;}
    public Bundle call(String method,String arg,Bundle data){
        try{
            if(data==null)return Bundle.EMPTY;
            if("device_center_art".equals(method)){
                if(Binder.getCallingUid()!=getContext().getPackageManager().getPackageUid("com.hihonor.controlcenter",0))throw new SecurityException("Device Center UID required");
                byte[] art=data.getByteArray("artwork");String mac=data.getString("target","");
                if(art==null||art.length>65536||!mac.matches("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}"))return Bundle.EMPTY;
                android.content.SharedPreferences prefs=getContext().getSharedPreferences("native_earbuds",0);
                prefs.edit().putString("center_art_"+mac,android.util.Base64.encodeToString(art,android.util.Base64.NO_WRAP)).apply();EarbudsWidget.refresh(getContext());return Bundle.EMPTY;
            }
            if("disconnected".equals(method)){
                if(Binder.getCallingUid()!=getContext().getPackageManager().getPackageUid("com.android.systemui",0))throw new SecurityException("SystemUI UID required");
                android.content.SharedPreferences p=getContext().getSharedPreferences("native_earbuds",0);JSONObject old=new JSONObject(p.getString("state","{}"));
                if(data.getString("target","").equals(old.optString("target"))){old.put("connected",false);p.edit().putString("state",old.toString()).apply();EarbudsWidget.refresh(getContext());}
                return Bundle.EMPTY;
            }
            if(Binder.getCallingUid()!=getContext().getPackageManager().getPackageUid(HonorEarbudsSource.PACKAGE,0))throw new SecurityException("Native accessory UID required");
            android.content.SharedPreferences prefs=getContext().getSharedPreferences("native_earbuds",0);
            if("ready".equals(method)){prefs.edit().putLong("backend_ready",SystemClock.elapsedRealtime()).apply();return Bundle.EMPTY;}
            if("link_status".equals(method)){
                prefs.edit().putBoolean("connecting",data.getBoolean("connecting")).putString("link_message",data.getString("message","")).apply();
                EarbudsWidget.refresh(getContext());return Bundle.EMPTY;
            }
            if(!"state".equals(method))return Bundle.EMPTY;
            String name=data.getString("name","AirPods"),mac=data.getString("target","");if(name.length()>100||!mac.matches("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}"))return Bundle.EMPTY;
            JSONObject state=new JSONObject().put("name",name).put("target",mac).put("at",SystemClock.elapsedRealtime()).put("connected",data.getBoolean("connected"))
                .put("mode",data.getInt("mode",-1)).put("mode_mask",data.getInt("mode_mask",15)&15).put("ear_detection",data.getInt("ear_detection",-1)).put("dialogue_awareness",data.getInt("dialogue_awareness",-1));
            JSONArray batteries=new JSONArray();int[] values=data.getIntArray("battery");if(values!=null)for(int i=0;i<Math.min(3,values.length);i++)batteries.put(values[i]);state.put("battery",batteries);JSONArray charging=new JSONArray();int[] charged=data.getIntArray("charging");if(charged!=null)for(int i=0;i<Math.min(3,charged.length);i++)charging.put(charged[i]);state.put("charging",charging);
            state.put("model",data.getString("model",""));byte[] art=data.getByteArray("artwork");if(art!=null&&art.length<65536)state.put("artwork",android.util.Base64.encodeToString(art,android.util.Base64.NO_WRAP));
            else {JSONObject previous=new JSONObject(prefs.getString("state","{}"));if(mac.equals(previous.optString("target"))&&previous.has("artwork"))state.put("artwork",previous.getString("artwork"));}
            android.content.SharedPreferences.Editor edit=prefs.edit().putString("state",state.toString());
            if(data.getBoolean("connected"))edit.putString("last_state",state.toString()).putBoolean("connecting",false).putString("link_message","");
            edit.apply();EarbudsWidget.refresh(getContext());return Bundle.EMPTY;
        }catch(SecurityException e){throw e;}catch(Exception e){return Bundle.EMPTY;}
    }
    public Cursor query(Uri u,String[]p,String s,String[]a,String o){return null;} public String getType(Uri u){return null;}
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}public int delete(Uri u,String s,String[]a){throw new UnsupportedOperationException();}public int update(Uri u,ContentValues v,String s,String[]a){throw new UnsupportedOperationException();}
}
