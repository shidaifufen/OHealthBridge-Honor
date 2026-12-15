package dev.ohealth.bridge.sleep;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.lang.reflect.Method;
import java.util.UUID;
import android.util.AtomicFile;
import org.json.JSONObject;
import dev.ohealth.bridge.*;
import io.github.libxposed.api.XposedInterface;

/** Watch sleep-mode linkage using Health's own visible microphone foreground service. */
public final class SleepSnoreBridge {
    private static final String ACTIVITY="com.heytap.health.sleep.SleepHistoryActivity";
    private static final String SERVICE="com.heytap.health.sleep.audio.service.AudioRecordService2";
    private static final String EXTRA="dev.ohealth.bridge.SNORE_TOKEN", CHANNEL="ohealth_auto_snore";
    private static final int NOTICE=0x4f48534e;
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static boolean installed;
    private static volatile Service recorderService;
    private static Intent command(Context c,int code){return new Intent().setClassName(c,SERVICE).putExtra("AUDIO_RECORD_KEY",code);}
    private static File pending(Context c){return new File(c.getFilesDir(),"ohealth-snore-pending.json");}
    private static File ownership(Context c){return new File(c.getFilesDir(),"ohealth-snore-owner.json");}
    private static JSONObject read(File file){try{return new JSONObject(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));}catch(Exception e){return new JSONObject();}}
    private static void write(File file,JSONObject state)throws Exception{
        AtomicFile atomic=new AtomicFile(file);java.io.FileOutputStream out=atomic.startWrite();
        try{out.write(state.toString().getBytes(StandardCharsets.UTF_8));atomic.finishWrite(out);}catch(Exception e){atomic.failWrite(out);throw e;}
    }
    private static boolean nativeRecording(Object service){
        try{Object recorder=Xp.getObjectField(service,"i");return recorder!=null&&Boolean.TRUE.equals(Xp.callMethod(recorder,"b"));}catch(Throwable e){return false;}
    }
    private static boolean sameOwner(Context c,String token){return SnoreSession.owns(read(ownership(c)).optString("token"),token,false);}
    private static void clearOwner(Context c,String token){if(sameOwner(c,token))ownership(c).delete();}
    private static boolean enabled(){Config.reload();return Config.get().enabled&&Config.isAutoSnoreEnabled();}
    public static synchronized void install(XposedInterface xp,ClassLoader loader){
        if(installed)return; installed=true;
        try {
            Class<?> settings=Class.forName("com.heytap.databaseengine.model.SleepModelSettings",false,loader);
            Method merge=HealthInterfaceResolver.method("sleep_mode");if(merge==null)merge=Class.forName(Targets.gen()==Targets.GEN_613?"com.heytap.device.sleep.p":"com.heytap.device.sleep.o",false,loader).getDeclaredMethod("c",settings);
            xp.hook(merge).intercept(chain->{
                Object result=chain.proceed();Object value=chain.getArg(0);
                boolean start=Boolean.TRUE.equals(Xp.callMethod(value,"isStartNow"));
                Object ts=Xp.callMethod(value,"getTimestamp");
                Xp.log("OHealthBridge.Snore","sleep_signal start="+start+" enabled="+enabled()+" timestamp="+ts+" now="+System.currentTimeMillis()/1000);
                if(start&&ts instanceof Number&&"mode".equals(Config.autoSnoreTrigger()))signal(((Number)ts).longValue());
                else if(SnoreSession.stopFromMode(start,Config.autoSnoreTrigger())){Context c=Targets.appContext();if(c!=null)stopOwned(c);}
                return result;
            });
            if(Targets.gen()==Targets.GEN_613){
                Class<?> event=Class.forName("com.oplus.wearable.linkservice.sdk.common.MessageEvent",false,loader);
                Class<?> proto=Class.forName("com.heytap.health.protocol.fitness.FitnessProto$SleepStateChangeNotify",false,loader);
                Method parse=proto.getDeclaredMethod("parseFrom",byte[].class);
                Method stateReceiver=HealthInterfaceResolver.method("sleep_state");if(stateReceiver==null)stateReceiver=Class.forName("com.heytap.device.data.sporthealth.receive.z1",false,loader).getDeclaredMethod("onMessageReceived",String.class,event);
                xp.hook(stateReceiver).intercept(chain->{
                    try{
                        if(enabled()&&"asleep".equals(Config.autoSnoreTrigger())&&Targets.isCurrentConnected()){
                            String from=(String)chain.getArg(0);Object managerApi=Targets.managerApi();
                            Object node=Xp.callMethod(managerApi,"getCurrentConnectId"),mac=Xp.callMethod(managerApi,"getCurrActiveMac");
                            if(from!=null&&(from.equals(node)||from.equals(mac))){
                                Object message=chain.getArg(1);Object parsed=parse.invoke(null,(byte[])Xp.callMethod(message,"getData"));
                                int state=((Number)Xp.callMethod(parsed,"getState")).intValue();
                                long at=SnoreSession.signalSeconds(((Number)Xp.callMethod(parsed,"getStartTime")).longValue());
                                long end=SnoreSession.signalSeconds(((Number)Xp.callMethod(parsed,"getEndTime")).longValue());
                                long now=System.currentTimeMillis()/1000;
                                Xp.log("OHealthBridge.Snore","actual_sleep_state="+state+" startAge="+(at==0?-1:now-at)+" hasEnd="+(end>0));
                                Context c=Targets.appContext();
                                if(c!=null&&SnoreSession.actualSleepStart(state,at,end,System.currentTimeMillis()/1000)){
                                    File known=new File(c.getFilesDir(),"ohealth-snore-detected.json");JSONObject previous=read(known);
                                    long session=at>0?at:previous.optBoolean("asleep")?previous.optLong("session"):System.currentTimeMillis()/1000;
                                    write(known,new JSONObject().put("asleep",true).put("session",session));signal(session);
                                }else if(state==0&&c!=null){new File(c.getFilesDir(),"ohealth-snore-detected.json").delete();stopOwned(c);}
                                else if(state==1)Xp.log("OHealthBridge.Snore","actual_sleep_ignored_invalid_start_time");
                            }else{
                                Xp.log("OHealthBridge.Snore","actual_sleep_ignored_unpaired_source");
                            }
                        }
                    }catch(Exception e){Xp.log("OHealthBridge.Snore","actual_sleep_signal_rejected "+e.getClass().getSimpleName());}
                    return chain.proceed();
                });
                Xp.log("OHealthBridge.Snore","actual_sleep_hook_ready transition_policy=live-v2");
            }
            Class<?> service=Class.forName(SERVICE,false,loader);
            xp.hook(service.getDeclaredMethod("onStartCommand",Intent.class,int.class,int.class)).intercept(chain->{
                Service instance=(Service)chain.getThisObject();recorderService=instance;Intent intent=(Intent)chain.getArg(0);
                int code=intent==null?-100:intent.getIntExtra("AUDIO_RECORD_KEY",-100);
                String token=intent==null?null:intent.getStringExtra(EXTRA);
                if((code==1||code==0)&&token!=null&&(!sameOwner(instance,token)||code==0&&read(ownership(instance)).optBoolean("stopping"))){
                    if(!nativeRecording(instance))instance.stopSelfResult((Integer)chain.getArg(2));
                    return Service.START_NOT_STICKY;
                }
                boolean wasRecording=nativeRecording(instance);
                // A manual recording never becomes owned by the sleep automation.
                if(code==0&&(token==null||wasRecording))ownership(instance).delete();
                if(code==0&&token!=null&&wasRecording)return Service.START_NOT_STICKY;
                Object result=chain.proceed();
                if(code==0&&token!=null&&sameOwner(instance,token))confirm(instance,token,0);
                if(code==1)ownership(instance).delete();
                return result;
            });
            xp.hook(service.getDeclaredMethod("onDestroy")).intercept(chain->{
                Service instance=(Service)chain.getThisObject();ownership(instance).delete();
                if(recorderService==instance)recorderService=null;return chain.proceed();
            });
            Class<?> screen=Class.forName(ACTIVITY,false,loader);
            xp.hook(screen.getDeclaredMethod("onCreate",Bundle.class)).intercept(chain->{
                Activity a=(Activity)chain.getThisObject();String token=a.getIntent().getStringExtra(EXTRA);
                if(token!=null&&valid(a,token,false))a.setShowWhenLocked(true);
                return chain.proceed();
            });
            // onResume may be inherited; hook Activity once and narrow by concrete class.
            xp.hook(Activity.class.getDeclaredMethod("onResume")).intercept(chain->{
                Object result=chain.proceed();Activity a=(Activity)chain.getThisObject();
                if(a.getClass().getName().equals(ACTIVITY)){String token=a.getIntent().getStringExtra(EXTRA);
                    if(token!=null)MAIN.postDelayed(()->start(a,token),350);}
                return result;
            });
            xp.hook(Activity.class.getDeclaredMethod("onNewIntent",Intent.class)).intercept(chain->{
                Activity a=(Activity)chain.getThisObject();Intent intent=(Intent)chain.getArg(0);
                if(a.getClass().getName().equals(ACTIVITY)&&intent!=null&&intent.hasExtra(EXTRA)){
                    a.setIntent(intent);String token=intent.getStringExtra(EXTRA);MAIN.postDelayed(()->start(a,token),350);
                }
                return chain.proceed();
            });
            Xp.log("OHealthBridge.Snore","sleep_mode_hooks_ready");
        }catch(Throwable e){Xp.log("OHealthBridge.Snore","unsupported_health_version "+e.getClass().getSimpleName());}
    }
    private static void signal(long timestamp){
        if(!enabled())return;Context ctx=Targets.appContext();if(ctx==null)return;
        Service service=recorderService;if(service!=null&&nativeRecording(service))return;
        AudioManager audio=ctx.getSystemService(AudioManager.class);
        if(audio==null||audio.getMode()!=AudioManager.MODE_NORMAL||ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            Xp.log("OHealthBridge.Snore","not_started_call_or_microphone_permission");return;
        }
        try {
            String token=reserve(ctx,timestamp);if(token==null)return;
            Intent launch=new Intent().setClassName(ctx,ACTIVITY).putExtra(EXTRA,token).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            NotificationManager nm=ctx.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"睡眠鼾声联动",NotificationManager.IMPORTANCE_LOW));
            nm.notify(NOTICE,new Notification.Builder(ctx,CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle("asleep".equals(Config.autoSnoreTrigger())?"手表已确认入睡":"手表已开启睡眠模式").setContentText("若未自动开始，点按启动健康鼾声监测")
                    .setContentIntent(PendingIntent.getActivity(ctx,NOTICE,launch,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build());
            ctx.startActivity(launch);
            Xp.log("OHealthBridge.Snore","recording_screen_requested");
            MAIN.postDelayed(()->{
                if(valid(ctx,token,false))Xp.log("OHealthBridge.Snore","recording_screen_not_resumed; notification_action_available");
            },6000);
        }catch(Exception e){Xp.log("OHealthBridge.Snore","launch_rejected "+e.getClass().getSimpleName());}
    }
    private static String reserve(Context ctx,long timestamp)throws Exception{
        File lock=new File(ctx.getFilesDir(),"ohealth-snore.lock");
        try(java.io.RandomAccessFile file=new java.io.RandomAccessFile(lock,"rw");
            java.nio.channels.FileLock ignored=file.getChannel().lock()){
            long now=SystemClock.elapsedRealtime();JSONObject waiting=read(pending(ctx)),owner=read(ownership(ctx));
            File previous=new File(ctx.getFilesDir(),"ohealth-snore-signal-"+Config.autoSnoreTrigger()+".json");long seen=read(previous).optLong("signal");
            boolean reserved=SnoreSession.fresh(waiting.optLong("at"),now,60_000);
            boolean owned=SnoreSession.fresh(owner.optLong("at"),now,10_000)
                    ||SnoreSession.fresh(owner.optLong("at"),now,12*60*60_000L)&&running(ctx);
            if(!SnoreSession.reserveAllowed(timestamp,System.currentTimeMillis()/1000,seen,reserved,owned)){
                Xp.log("OHealthBridge.Snore","start_guard age="+(System.currentTimeMillis()/1000-timestamp)+" seen="+(timestamp<=seen)+" pending="+reserved+" owned="+owned);return null;
            }
            String token=UUID.randomUUID().toString();write(pending(ctx),new JSONObject().put("token",token).put("at",now).put("trigger",Config.autoSnoreTrigger()).put("signal",timestamp));
            return token;
        }
    }
    private static boolean running(Context ctx){
        try{for(ActivityManager.RunningServiceInfo s:ctx.getSystemService(ActivityManager.class).getRunningServices(100))if(SERVICE.equals(s.service.getClassName()))return true;}
        catch(RuntimeException ignored){}return false;
    }
    private static boolean valid(Context c,String token,boolean consume){
        try{File f=pending(c);JSONObject o=new JSONObject(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8));
            long age=SystemClock.elapsedRealtime()-o.getLong("at");boolean ok=age>=0&&age<60_000&&token.equals(o.getString("token"))&&Config.autoSnoreTrigger().equals(o.optString("trigger","mode"));
            if(consume||!ok)f.delete();return ok;
        }catch(Exception e){return false;}
    }
    private static void start(Activity a,String token){
        if(a.isFinishing()||!enabled()||!valid(a,token,false))return;
        AudioManager audio=a.getSystemService(AudioManager.class);
        if(audio==null||audio.getMode()!=AudioManager.MODE_NORMAL)return;
        if(a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)return;
        try(java.io.RandomAccessFile lock=new java.io.RandomAccessFile(new File(a.getFilesDir(),"ohealth-snore.lock"),"rw");
            java.nio.channels.FileLock ignored=lock.getChannel().lock()){
            if(!valid(a,token,false))return;
            JSONObject request=read(pending(a));
            write(ownership(a),new JSONObject().put("token",token).put("at",SystemClock.elapsedRealtime()).put("confirmed",false)
                    .put("trigger",request.optString("trigger","mode")).put("signal",request.optLong("signal")));
            pending(a).delete();a.startForegroundService(command(a,0).putExtra(EXTRA,token));
            a.getSystemService(NotificationManager.class).cancel(NOTICE);
            a.getIntent().removeExtra(EXTRA);MAIN.postDelayed(a::finish,1500);
            Xp.log("OHealthBridge.Snore","native_recording_requested");
        }catch(Exception e){clearOwner(a,token);Xp.log("OHealthBridge.Snore","recording_rejected "+e.getClass().getSimpleName());}
    }
    private static void confirm(Service service,String token,int attempt){MAIN.postDelayed(()->{
        if(!sameOwner(service,token))return;
        if(nativeRecording(service)){
            try{JSONObject o=read(ownership(service));o.put("confirmed",true);write(ownership(service),o);
                write(new File(service.getFilesDir(),"ohealth-snore-signal-"+o.optString("trigger","mode")+".json"),new JSONObject().put("signal",o.optLong("signal")));
                Xp.log("OHealthBridge.Snore","native_recording_confirmed");}catch(Exception e){Xp.log("OHealthBridge.Snore","confirmation_store_failed");}
        }else if(attempt<9)confirm(service,token,attempt+1);
        else{clearOwner(service,token);Xp.log("OHealthBridge.Snore","native_recording_not_started");}
    },500);}
    private static void stopOwned(Context ctx){
        try(java.io.RandomAccessFile lock=new java.io.RandomAccessFile(new File(ctx.getFilesDir(),"ohealth-snore.lock"),"rw");
            java.nio.channels.FileLock ignored=lock.getChannel().lock()){
            pending(ctx).delete();JSONObject owner=read(ownership(ctx));String token=owner.optString("token");
            if(token.isEmpty())return;
            if(!SnoreSession.fresh(owner.optLong("at"),SystemClock.elapsedRealtime(),12*60*60_000L)){clearOwner(ctx,token);return;}
            owner.put("stopping",true);write(ownership(ctx),owner);ctx.startService(command(ctx,1).putExtra(EXTRA,token));Xp.log("OHealthBridge.Snore","owned_stop_requested");
        }
        catch(Exception e){Xp.log("OHealthBridge.Snore","owned_stop_rejected "+e.getClass().getSimpleName());}
    }
}
