package dev.ohealth.bridge.mijia;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import org.json.*;
import java.security.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Signature-protected local entry point for the paired watch companion. Never exports credentials. */
public final class WatchVoiceProvider extends ContentProvider {
    private static final String CALLER="dev.ohealth.watchlocal";
    private static final Uri MIJIA=Uri.parse("content://io.github.mangi.mijiadirect.provider");
    public boolean onCreate(){return true;}
    @Override public synchronized Bundle call(String method,String arg,Bundle extras){
        Context ctx=getContext();
        try {
            if(ctx==null || !CALLER.equals(getCallingPackage()))throw new SecurityException();
            ((AppOpsManager)ctx.getSystemService(Context.APP_OPS_SERVICE)).checkPackage(Binder.getCallingUid(),CALLER);
            if(ctx.getPackageManager().checkSignatures(ctx.getPackageName(),CALLER)!=android.content.pm.PackageManager.SIGNATURE_MATCH)throw new SecurityException();
        }catch(Exception e){throw new SecurityException("Caller not authorized");}
        if("endpoint".equals(method)){
            try{
                String text=extras==null?"":extras.getString("query","");if(text.length()>256)throw new IllegalArgumentException();
                JSONObject endpoint=new JSONObject(text);String host=endpoint.optString("host","");int port=endpoint.optInt("port",0);
                if(port<0||port>65535)throw new IllegalArgumentException();
                if(!host.isEmpty())dev.ohealth.bridge.installer.InstallTarget.parse(host+":"+(port>0?port:5555));
                boolean wifi=endpoint.optBoolean("wifi")&&!host.isEmpty(),ready=wifi&&port>0&&endpoint.optBoolean("debugReady");
                long identity=Binder.clearCallingIdentity();
                try{
                    ctx.getSharedPreferences("watch_install_endpoint",0).edit().putString("host",wifi?host:"").putInt("port",port)
                            .putBoolean("wifi",wifi).putBoolean("ready",ready).putLong("received",SystemClock.elapsedRealtime()).commit();
                }finally{Binder.restoreCallingIdentity(identity);}
                return result(false,true,ready?"无线安装地址已同步":wifi?"手表地址已同步，网络调试尚未开启":"手表 Wi-Fi 已断开");
            }catch(Exception e){return result(false,false,"无线安装地址格式不正确");}
        }
        if("check_internal".equals(method)){try{Bundle checked=result(false,true,"去重检查通过，未调用真实执行接口");checked.putInt("journalChecks",ExecutionJournalChecks.run(ctx));return checked;}catch(Exception e){return result(false,false,"去重检查未通过");}}
        if(!"voice".equals(method)||extras==null)return result(false,false,"不支持的请求");
        if(!ctx.getSharedPreferences("applied_camera_settings",0).getBoolean("enabled",true))return result(false,false,"OHealthBridge 总开关已关闭");
        String mode=extras.getString("mode","");
        String query=extras.getString("query","").trim();
        String id=extras.getString("id","");
        if(!id.matches("[a-zA-Z0-9-]{16,64}") || query.length()>256 || !(mode.equals("match")||mode.equals("execute")||mode.equals("probe")))return result(false,false,"请求格式错误");
        String stage="roster";
        long token=Binder.clearCallingIdentity();
        try {
            if(mode.equals("probe")){
                Bundle roster=ctx.getContentResolver().call(MIJIA,"honor_controls_roster",null,null);
                if(roster==null||!roster.getBoolean("ok",false))return result(false,false,"米家设备清单未就绪，请打开米家直连");
                JSONArray rows=new JSONArray(roster.getString("devicesJson","[]"));
                if(rows.length()==0)return result(false,false,"米家直连没有可用设备，请检查家庭筛选");
                // A roster can begin with a sensor or gateway which has no power command.
                // Probe only the original matcher; never submit any device operation.
                long deadline=SystemClock.elapsedRealtime()+6000;
                for(int n=0;n<Math.min(rows.length(),24) && SystemClock.elapsedRealtime()<deadline;n++){
                    JSONObject device=rows.getJSONObject(n);
                    String name=device.optString("name","").trim();
                    if(name.isEmpty()||name.length()>250)continue;
                    stage="probe matcher";
                    Bundle checked=query(ctx,"打开"+name,true);
                    if(checked!=null && checked.getBoolean("matched",false))return result(true,true,"蓝牙和米家匹配通过，未执行设备指令");
                }
                return result(false,true,"蓝牙和米家接口已连接，抽查设备未匹配开关指令；未执行");
            }
            if(query.isEmpty())return result(false,false,"请说出设备或场景指令");
            stage="matcher";
            Bundle match=query(ctx,query,true);
            if(match==null || match.containsKey("error") || !match.containsKey("matched"))return result(false,false,"米家接口未就绪，请在手机打开米家直连");
            boolean matched=match.getBoolean("matched",false);
            if(!mode.equals("execute"))return result(matched,true,matched?"蓝牙和米家匹配通过，未执行设备指令":"已连接手机，米家未匹配到该指令；未执行");
            if(!matched)return result(false,false,"米家未匹配到设备或场景，请使用米家直连中的名称");
            // The local companion authenticates the bonded watch and each request.
            // Phone screen state must not block this explicitly selected watch path.
            final String command=query;
            return ExecutionJournal.execute(ctx.getSharedPreferences("watch_voice_journal",0),id,command,()->query(ctx,command,false));
        }catch(Exception e){
            // Private structural diagnosis only: never store the query, devices, credentials or exception message.
            ctx.getSharedPreferences("watch_voice_diagnostics",0).edit().putString("stage",stage)
                    .putString("failure",e.getClass().getSimpleName()).apply();
            return result(false,false,"米家接口暂时不可用，请检查登录和网络；不会自动重试");
        }
        finally{Binder.restoreCallingIdentity(token);}
    }
    private static Bundle query(Context ctx,String q,boolean dry){Bundle b=new Bundle();b.putString("query",q);b.putBoolean("matchOnly",dry);return ctx.getContentResolver().call(MIJIA,"mijia_voice",q,b);}

    private static Bundle result(boolean matched,boolean ok,String text){Bundle b=new Bundle();b.putBoolean("matched",matched);b.putBoolean("ok",ok);b.putString("message",text);return b;}
    public Cursor query(Uri u,String[]p,String s,String[]a,String o){return null;}public String getType(Uri u){return null;}public Uri insert(Uri u,ContentValues v){return null;}public int delete(Uri u,String s,String[]a){return 0;}public int update(Uri u,ContentValues v,String s,String[]a){return 0;}
}
