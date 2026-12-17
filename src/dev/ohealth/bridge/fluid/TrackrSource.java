package dev.ohealth.bridge.fluid;

import android.app.Application;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.*;
import java.lang.reflect.Method;
import org.json.*;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Consumes Trackr's own live tracking model; never starts Amap or invents arrivals. */
public final class TrackrSource {
    public static final String PACKAGE="com.github.u5151561.trackr";
    public static final String CATALOG_REQUEST="dev.ohealth.bridge.action.TRACKR_CATALOG";
    public static final String ENDED="dev.ohealth.bridge.action.TRACKR_ENDED";
    public static final String CHECK="dev.ohealth.bridge.action.TRACKR_CHECK";
    public static final String CHANNEL="bus_live_progress";
    private static final Handler lifecycle=new Handler(Looper.getMainLooper());
    private static final Runnable reconcile=()->reconcileOwnNotifications();
    private static boolean active;
    private static final java.util.Map<Integer,android.app.Notification> notices=new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String,MetroSnapshot> metro=new java.util.concurrent.ConcurrentHashMap<>();
    private static final class MetroSnapshot {
        final JSONObject data;final long time;
        MetroSnapshot(JSONObject d){data=d;time=SystemClock.elapsedRealtime();}
    }
    public static void metroUpdate(JSONObject payload){
        try{
            JSONObject line=payload.getJSONObject("line");JSONArray stops=payload.getJSONArray("stops");
            String station=stops.getJSONObject(payload.getInt("targetOrder")-1).getString("name");
            if(metro.size()>32)metro.clear();metro.put(line.getString("lineId")+":"+station,new MetroSnapshot(payload));
            for(android.app.Notification n:notices.values())publishNotification(n);
        }catch(Exception e){Xp.log("OHealthBridge.Metro","presentation_rejected "+e.getClass().getSimpleName());}
    }
    public static void install(XposedInterface xp, ClassLoader loader) {
        try {
            for(Method method:android.app.NotificationManager.class.getDeclaredMethods()) {
                if(method.getName().equals("notify")) xp.hook(method).intercept(chain->{
                    Object result=chain.proceed();android.app.Notification n=null;int id=-1;
                    for(Object arg:chain.getArgs()){if(arg instanceof android.app.Notification)n=(android.app.Notification)arg;else if(arg instanceof Integer)id=(Integer)arg;}
                    if(n!=null&&CHANNEL.equals(n.getChannelId())) { notices.put(id,n); publishNotification(n); }
                    return result;
                });
                if(method.getName().equals("cancel")||method.getName().equals("cancelAll")) xp.hook(method).intercept(chain->{
                    Object result=chain.proceed();scheduleReconcile();return result;
                });
            }
            for(Method method:android.app.Service.class.getDeclaredMethods())if(method.getName().equals("stopForeground"))
                xp.hook(method).intercept(chain->{Object result=chain.proceed();if(chain.getThisObject().getClass().getName().equals("com.trackr.service.BusTrackingService"))scheduleReconcile();return result;});
            Class<?> service=Class.forName("com.trackr.service.BusTrackingService",false,loader);
            for(Method method:service.getDeclaredMethods()) if(method.getName().equals("onDestroy"))
                xp.hook(method).intercept(chain->{Object result=chain.proceed();scheduleReconcile();return result;});
            Class<?> app=Class.forName("com.trackr.TrackrApp",false,loader);
            xp.hook(app.getDeclaredMethod("onCreate")).intercept(chain->{
                Object result=chain.proceed();Context ctx=(Application)chain.getThisObject();
                ctx.registerReceiver(new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
                    if(CATALOG_REQUEST.equals(i.getAction()) && HonorCapsuleSource.trusted(this,c,"dev.ohealth.bridge"))catalog(c);
                }},new IntentFilter(CATALOG_REQUEST),Context.RECEIVER_EXPORTED);
                catalog(ctx);scheduleReconcile();return result;
            });
            Xp.log("OHealthBridge.Trackr","tracking_hooks_ready");
        }catch(Throwable e){Xp.log("OHealthBridge.Trackr","unsupported_version "+e.getClass().getSimpleName());}
    }
    private static void scheduleReconcile(){lifecycle.removeCallbacks(reconcile);lifecycle.postDelayed(reconcile,500);}
    private static void reconcileOwnNotifications(){
        try{
            Context ctx=TargetsContext.current();if(ctx==null)return;
            android.app.NotificationManager nm=ctx.getSystemService(android.app.NotificationManager.class);
            notices.clear();
            for(android.service.notification.StatusBarNotification n:nm.getActiveNotifications())
                if(CHANNEL.equals(n.getNotification().getChannelId()))notices.put(n.getId(),n.getNotification());
            if(notices.isEmpty()){active=false;metro.clear();AmapSceneSource.send(AmapSceneData.end(103));}
        }catch(Exception e){Xp.log("OHealthBridge.Trackr","reconcile_unavailable "+e.getClass().getSimpleName());}
    }
    private static final class TargetsContext{static Context current()throws Exception{return (Context)Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);}}
    private static void publishNotification(android.app.Notification notice) {
        try {
            Bundle ex=notice.extras;String title=String.valueOf(ex.getCharSequence(android.app.Notification.EXTRA_TITLE, ""));
            String body=String.valueOf(ex.getCharSequence(android.app.Notification.EXTRA_TEXT, ""));
            String sub=String.valueOf(ex.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT, ""));
            if(title.isEmpty()||HonorCardFilter.placeholder(title,body))return;
            boolean riding=sub.contains("乘车")||title.contains("下车");
            String state=riding?(title.contains("准备下车")||title.contains("请下车")?"alight":"ride"):"wait";
            if(publishMetro(title,body,sub,state))return;
            String station="",line="";
            java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?:在 |到 |下一站 )(.+?)(?: 下车|，准备下车| 了，请下车|$)").matcher(title);
            if(m.find())station=m.group(1);
            if(station.isEmpty()&&title.contains(" · "))station=title.substring(title.lastIndexOf(" · ")+3);
            java.util.regex.Matcher route=java.util.regex.Pattern.compile("(?:地铁)?[A-Za-z0-9]+(?:号线|路)").matcher(title);
            if(route.find())line=route.group();
            JSONArray legs=new JSONArray().put(new JSONObject().put("label",sub.isEmpty()?"当前行程":sub).put("color",0xff2692ee).put("weight",1));
            AmapSceneData trip=new AmapSceneData(103,false,title,body+" · "+sub,-1,-1,-1,null,line,0);
            trip.transitPresentation=TransitPresentation.build(title,line,station,"",body,sub,state,0xff2692ee,-1,legs,0);
            active=true;AmapSceneSource.send(trip);
        }catch(Exception e){Xp.log("OHealthBridge.Trackr","notification_rejected "+e.getClass().getSimpleName());}
    }
    private static boolean publishMetro(String title,String body,String sub,String state)throws Exception{
        String combined=title+" "+body+" "+sub;
        for(MetroSnapshot snapshot:metro.values()){
            long age=SystemClock.elapsedRealtime()-snapshot.time;if(age<0||age>60000)continue;
            JSONObject d=snapshot.data;String line=d.getJSONObject("line").getString("name");
            String station=d.getJSONArray("stops").getJSONObject(d.getInt("targetOrder")-1).getString("name");
            // Browsing a different station must never replace the active commute card.
            if(!combined.contains(line)||!combined.contains(station))continue;
            JSONArray trains=d.optJSONArray("buses");String text=d.optString("statusDescription","暂无实时到站");
            if(trains!=null&&trains.length()>0){
                int seconds=Math.max(0,trains.getJSONObject(0).optInt("etaSeconds",-1)-(int)(age/1000));
                text=(seconds==0?"即将到站":(int)Math.ceil(seconds/60.0)+"分钟后到站");
                if(trains.length()>1){int next=Math.max(0,trains.getJSONObject(1).optInt("etaSeconds",-1)-(int)(age/1000));text+=" · 下一班"+(int)Math.ceil(next/60.0)+"分钟";}
            }
            String heading=line+" · "+station;
            JSONArray legs=new JSONArray().put(new JSONObject().put("label",sub.isEmpty()?"地铁实时到站":sub).put("color",0xff2692ee).put("weight",1));
            AmapSceneData trip=new AmapSceneData(103,false,heading,text,-1,-1,-1,null,line,0);
            trip.transitPresentation=TransitPresentation.build(heading,line,station,"",text,sub,state,0xff2692ee,-1,legs,0);
            active=true;AmapSceneSource.send(trip);return true;
        }return false;
    }
    private static void end() throws Exception {metro.clear();if(active){active=false;AmapSceneSource.send(AmapSceneData.end(103));}}
    private static void catalog(Context ctx){new Thread(()->{
        try {
            java.io.File file=ctx.getDatabasePath("trackr.db");if(!file.isFile())return;
            JSONArray routes=new JSONArray();
            try(SQLiteDatabase db=SQLiteDatabase.openDatabase(file.getPath(),null,SQLiteDatabase.OPEN_READONLY);
                Cursor cursor=db.rawQuery("SELECT id, name FROM route WHERE isTemporary=0 ORDER BY sortOrder, position LIMIT 64",null)){
                while(cursor.moveToNext())routes.put(new JSONObject().put("id",cursor.getString(0)).put("name",cursor.getString(1)));
            }
            Bundle data=new Bundle();data.putString("routes",routes.toString());
            ctx.getContentResolver().call(Uri.parse("content://dev.ohealth.bridge.commute"),"catalog",null,data);
        }catch(Exception e){Xp.log("OHealthBridge.Trackr","catalog_unavailable "+e.getClass().getSimpleName());}
    },"OHealthTrackrCatalog").start();}
}
