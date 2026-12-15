package dev.ohealth.bridge.commute;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import org.json.*;
/** Receives only a bounded route catalogue from the installed Trackr UID. No location or credentials. */
public final class CommuteProvider extends ContentProvider {
    public boolean onCreate(){return true;}
    public Bundle call(String method,String arg,Bundle extras){
        if(!"catalog".equals(method)||extras==null)return Bundle.EMPTY;
        try{
            int uid=getContext().getPackageManager().getPackageUid("com.github.u5151561.trackr",0);
            if(Binder.getCallingUid()!=uid)throw new SecurityException("Trackr UID required");
            String raw=extras.getString("routes","");if(raw.length()>32768)return Bundle.EMPTY;
            JSONArray routes=new JSONArray(raw);if(routes.length()>64)return Bundle.EMPTY;
            for(int i=0;i<routes.length();i++){JSONObject o=routes.getJSONObject(i);if(o.getString("id").length()>160||o.getString("name").length()>100)return Bundle.EMPTY;}
            getContext().getSharedPreferences("commute_routes",0).edit().putString("routes",raw).apply();
            CommuteWidget.refresh(getContext());return Bundle.EMPTY;
        }catch(SecurityException e){throw e;}catch(Exception e){return Bundle.EMPTY;}
    }
    public Cursor query(Uri u,String[] p,String s,String[] a,String o){return null;}
    public String getType(Uri u){return null;}
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}
