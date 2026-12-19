package dev.ohealth.bridge.mijia;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import org.json.*;
import android.util.Log;

/** Signature-protected local entry point for the paired watch companion. Never exports credentials. */
public final class WatchVoiceProvider extends ContentProvider {
    private static final String CALLER="dev.ohealth.watchlocal";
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
        if(!id.matches("[a-zA-Z0-9-]{16,64}") || query.length()>256 || !(mode.equals("match")||mode.equals("execute")||mode.equals("probe")||mode.equals("call_answer")||mode.equals("call_decline")))return result(false,false,"请求格式错误");
        if(mode.equals("call_answer")||mode.equals("call_decline")){
            long token2=Binder.clearCallingIdentity();
            try{
                boolean accept=mode.equals("call_answer");
                // Drive the Telecom connection: this sends a control broadcast to the WeChat
                // process, which answers/declines the VoIP session there.
                android.os.Bundle request=new android.os.Bundle();
                request.putBoolean("answer",accept);
                if (!query.isEmpty()) request.putString("call_id", query);
                android.os.Bundle response=ctx.getContentResolver().call(
                        android.net.Uri.parse("content://dev.ohealth.watchlocal.relay"),"call_control",null,request);
                boolean ok=response!=null&&response.getBoolean("ok",false);
                return result(ok,ok,ok?(accept?"已发送接听指令":"已发送拒接指令"):"当前没有可操作的微信来电");
            }finally{Binder.restoreCallingIdentity(token2);}
        }
        String stage="provider";
        long token=Binder.clearCallingIdentity();
        try (ContentProviderClient client=MijiaDirect.connect(ctx)) {
            if(client==null){
                diagnose(ctx,stage,"Unavailable");
                return result(false,false,"手机已收到手表指令。" + MijiaDirect.unavailable(ctx));
            }
            if(mode.equals("probe")){
                stage="roster";
                Bundle roster=client.call("honor_controls_roster",null,null);
                if(roster==null||!roster.getBoolean("ok",false)){
                    diagnose(ctx,stage,"NotReady");
                    return result(false,false,"已连接手机和米家直连，设备清单未就绪，请检查米家直连作用域和家庭设置");
                }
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
                    Bundle checked=query(client,"打开"+name,true);
                    if(checked!=null && checked.getBoolean("matched",false))return result(true,true,"蓝牙和米家匹配通过，未执行设备指令");
                }
                return result(false,true,"蓝牙和米家接口已连接，抽查设备未匹配开关指令；未执行");
            }
            if(query.isEmpty())return result(false,false,"请说出设备或场景指令");
            stage="matcher";
            Bundle match=query(client,query,true);
            if(match==null || match.containsKey("error") || !match.containsKey("matched")){
                diagnose(ctx,stage,"NotReady");
                return result(false,false,"已连接手机和米家直连。匹配接口未就绪，请检查登录与 LSPosed 作用域");
            }
            boolean matched=match.getBoolean("matched",false);
            Log.i("WatchVoiceProvider","matcher returned matched="+matched+" mode="+mode);
            if(!mode.equals("execute"))return result(matched,true,matched?"蓝牙和米家匹配通过，未执行设备指令":"已连接手机，米家未匹配到该指令；未执行");
            if(!matched)return result(false,false,"米家未匹配到设备或场景，请使用米家直连中的名称");
            // The local companion authenticates the bonded watch and each request.
            // Phone screen state must not block this explicitly selected watch path.
            final String command=query;
            stage="execute";
            return ExecutionJournal.execute(ctx.getSharedPreferences("watch_voice_journal",0),id,command,()->query(client,command,false));
        }catch(SecurityException e){
            diagnose(ctx,stage,e.getClass().getSimpleName());
            return result(false,false,"手机米家直连拒绝访问，请核对原应用版本和 LSPosed 作用域");
        }catch(Exception e){
            diagnose(ctx,stage,e.getClass().getSimpleName());
            return result(false,false,"米家接口暂时不可用，请检查登录和网络；不会自动重试");
        }
        finally{Binder.restoreCallingIdentity(token);}
    }
    private static void diagnose(Context context,String stage,String failure) {
        context.getSharedPreferences("watch_voice_diagnostics",0).edit().putString("stage",stage)
                .putString("failure",failure).apply();
        Log.w("WatchVoiceProvider","stage="+stage+" failure="+failure);
    }
    private static Bundle query(ContentProviderClient client,String q,boolean dry) throws RemoteException {
        Bundle b=new Bundle();b.putString("query",q);b.putBoolean("matchOnly",dry);
        return client.call("mijia_voice",q,b);
    }

    private static Bundle result(boolean matched,boolean ok,String text){Bundle b=new Bundle();b.putBoolean("matched",matched);b.putBoolean("ok",ok);b.putString("message",text);return b;}
    public Cursor query(Uri u,String[]p,String s,String[]a,String o){return null;}public String getType(Uri u){return null;}public Uri insert(Uri u,ContentValues v){return null;}public int delete(Uri u,String s,String[]a){return 0;}public int update(Uri u,ContentValues v,String s,String[]a){return 0;}
}
