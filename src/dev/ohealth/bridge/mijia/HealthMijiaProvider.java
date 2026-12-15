package dev.ohealth.bridge.mijia;

import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;

/** Narrow relay for Health, whose manifest does not declare visibility of MijiaDirect. */
public final class HealthMijiaProvider extends ContentProvider {
    public boolean onCreate(){return true;}
    @Override public Bundle call(String method,String arg,Bundle extras){
        Context context=getContext();
        if(context==null||!"com.heytap.health".equals(getCallingPackage()))throw new SecurityException("Health caller required");
        ((AppOpsManager)context.getSystemService(Context.APP_OPS_SERVICE)).checkPackage(Binder.getCallingUid(),"com.heytap.health");
        if(!"voice".equals(method)||extras==null)throw new IllegalArgumentException("Unsupported relay operation");
        String query=extras.getString("query","").trim();boolean matchOnly=extras.getBoolean("matchOnly",true);
        if(query.isEmpty()||query.length()>256)throw new IllegalArgumentException("Invalid query");
        Bundle failure=new Bundle();failure.putBoolean("matched",false);failure.putBoolean("ok",false);
        if(!context.getSharedPreferences("applied_camera_settings",0).getBoolean("enabled",true)){
            failure.putString("error","BRIDGE_DISABLED");return failure;
        }
        KeyguardManager lock=context.getSystemService(KeyguardManager.class);
        if(!matchOnly&&(lock==null||lock.isDeviceLocked())){
            failure.putString("error","PHONE_LOCKED");return failure;
        }
        long token=Binder.clearCallingIdentity();
        try{
            Bundle request=new Bundle();request.putString("query",query);request.putBoolean("matchOnly",matchOnly);
            return context.getContentResolver().call(Uri.parse("content://io.github.mangi.mijiadirect.provider"),"mijia_voice",query,request);
        }finally{Binder.restoreCallingIdentity(token);}
    }
    public Cursor query(Uri u,String[] p,String s,String[] a,String o){return null;}
    public String getType(Uri u){return null;}
    public Uri insert(Uri u,ContentValues v){return null;}
    public int delete(Uri u,String s,String[] a){return 0;}
    public int update(Uri u,ContentValues v,String s,String[] a){return 0;}
}
