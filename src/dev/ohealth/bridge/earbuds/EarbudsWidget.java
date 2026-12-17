package dev.ohealth.bridge.earbuds;
import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.os.*;
import android.widget.RemoteViews;
import org.json.*;
public final class EarbudsWidget extends AppWidgetProvider {
    static final int ID=0x45415242;
    private static final String ACTION_CYCLE = "dev.ohealth.bridge.EARBUD_CYCLE";
    private static final String ACTION_EXPAND = "dev.ohealth.bridge.EARBUD_EXPAND";
    static final String CYCLE_MASK = "notification_cycle_mask";
    static final String[] MODES = {"降噪", "关闭", "通透", "自适应"};
    static int cycleMask(Context context) {
        return context.getSharedPreferences("native_earbuds", 0).getInt(CYCLE_MASK, EarbudCycle.DEFAULT_MASK);
    }
    static JSONObject state(Context c){try{
        android.content.SharedPreferences p=c.getSharedPreferences("native_earbuds",0);JSONObject current=new JSONObject(p.getString("state","{}"));
        if(!current.optBoolean("connected")){String last=p.getString("last_state","");if(!last.isEmpty())current=new JSONObject(last).put("connected",false);}
        String artwork=p.getString("center_art_"+current.optString("target"),"");if(!artwork.isEmpty())current.put("artwork",artwork);
        return current;
    }catch(Exception e){return new JSONObject();}}
    static int res(Context c,String type,String n){return c.getResources().getIdentifier(n,type,c.getPackageName());}
    static int id(Context c,String n){return res(c,"id",n);}
    public void onUpdate(Context c,AppWidgetManager m,int[]ids){refresh(c);request(c,"refresh",-1);}
    private static long lastOptionsChangeMs;
    public void onAppWidgetOptionsChanged(Context c,AppWidgetManager m,int widgetId,Bundle options){
        // The launcher fires this repeatedly during slide-to-home animations; debounce to avoid
        // flickering from rapid RemoteViews rebuilds while the transition is in flight.
        long now=android.os.SystemClock.uptimeMillis();
        if(now-lastOptionsChangeMs<120){lastOptionsChangeMs=now;return;}
        lastOptionsChangeMs=now;
        updateWidget(c,m,widgetId,options);
    }
    private static void updateWidget(Context c,AppWidgetManager m,int widgetId,Bundle options){
        m.updateAppWidget(widgetId,dev.ohealth.bridge.widget.ResponsiveWidget.render(c,options,
                (w,h)->view(c,false,true,dev.ohealth.bridge.widget.ResponsiveWidget.earbudLayout(w,h))));
    }
    public void onReceive(Context c,Intent i){super.onReceive(c,i);
        if (ACTION_CYCLE.equals(i.getAction())) {
            JSONObject current = state(c);
            if (connected(current)) {
                int next = EarbudCycle.next(current.optInt("mode", -1), cycleMask(c) & current.optInt("mode_mask", 0));
                if (next >= 0) request(c, "mode", next);
            }
            return;
        }
        // Expand the notification row when the user taps the collapsed content area.
        // The SystemUI hook handles MagicOS; this fallback opens the settings page instead.
        if (ACTION_EXPAND.equals(i.getAction())) {
            try {
                c.startActivity(new android.content.Intent(c, EarbudsActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException ignored) {}
            return;
        }
        if("dev.ohealth.bridge.EARBUD_MODE".equals(i.getAction())){
        boolean reconnect=i.getBooleanExtra("reconnect",false);
        if(reconnect&&!connected(state(c))){
            boolean needsConnection=!connected(state(c));
            long generation=SystemClock.elapsedRealtime();android.content.SharedPreferences prefs=c.getSharedPreferences("native_earbuds",0);
            if(needsConnection){prefs.edit().putBoolean("connecting",true).putLong("connect_request",generation).apply();refresh(c);}
            new Handler(Looper.getMainLooper()).postDelayed(()->{if(prefs.getLong("connect_request",0)==generation&&prefs.getBoolean("connecting",false)){prefs.edit().putBoolean("connecting",false).putString("link_message","连接超时").apply();refresh(c);}},25_000);
            PendingResult pending=goAsync();new Thread(()->{
            try{
                long start=SystemClock.elapsedRealtime();
                request(c,"probe",-1,false);Thread.sleep(200);
                if(prefs.getLong("backend_ready",0)<start){
                    // The native service is private on current MagicOS; wake it with the module's
                    // existing root capability instead of retrying a denied cross-UID start.
                    dev.ohealth.bridge.util.SuShell.exec("am startservice --user "+(android.os.Process.myUid()/100000)+" -n com.hihonor.audioaccessorymanager/com.hihonor.productfeature.capsule.CapsuleService",4L);
                }
                for(int attempt=0;attempt<12&&prefs.getLong("backend_ready",0)<start;attempt++){request(c,"probe",-1,false);Thread.sleep(250);}
                if(prefs.getLong("backend_ready",0)>=start)request(c,"mode",i.getIntExtra("mode",-1),true);
                else{prefs.edit().putBoolean("connecting",false).putString("link_message","原生耳机服务未就绪").apply();refresh(c);}
            }
            catch(InterruptedException e){Thread.currentThread().interrupt();}finally{pending.finish();}
        },"OHealthEarbudReconnect").start();}else request(c,"mode",i.getIntExtra("mode",-1),reconnect);
    }}
    static void request(Context c,String op,int mode){request(c,op,mode,false);}
    static void request(Context c,String op,int mode,boolean reconnect){JSONObject s=state(c);Intent intent=new Intent(HonorEarbudsSource.ACTION).setPackage(HonorEarbudsSource.PACKAGE).putExtra("target",s.optString("target")).putExtra("op",op).putExtra("mode",mode).putExtra("value",mode).putExtra("reconnect",reconnect).putExtra("at",SystemClock.elapsedRealtime());c.sendBroadcast(intent,null,BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());}
    static boolean connected(JSONObject s){long age=SystemClock.elapsedRealtime()-s.optLong("at",0);return s.optBoolean("connected")&&age>=0&&age<30*60_000L;}
    static RemoteViews view(Context c,boolean collapsed){return view(c,collapsed,false);}
    static RemoteViews view(Context c,boolean collapsed,boolean fromWidget){return view(c,collapsed,fromWidget,collapsed?"earbuds_collapsed":"earbuds_widget");}
    private static RemoteViews view(Context c,boolean collapsed,boolean fromWidget,String layout){
        boolean tiles=layout.equals("earbuds_widget")||layout.equals("earbuds_widget_wide");
        JSONObject s=state(c);boolean connected=connected(s);int selected=connected?s.optInt("mode",-1):-1;
        String[] modes=MODES,icons={"anc","off","transparency","adaptive"};
        RemoteViews v=new RemoteViews(c.getPackageName(),res(c,"layout",layout));
        try{String art=s.optString("artwork","");if(!art.isEmpty()){byte[] bytes=android.util.Base64.decode(art,android.util.Base64.DEFAULT);android.graphics.Bitmap bitmap=android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length);if(bitmap!=null)v.setImageViewBitmap(id(c,"earbuds_product"),bitmap);}}catch(Exception ignored){}
        v.setTextViewText(id(c,"earbuds_name"),s.optString("name","AirPods"));v.setTextViewText(id(c,"earbuds_current_mode"),!connected?(c.getSharedPreferences("native_earbuds",0).getBoolean("connecting",false)?"连接中":"未连接"):selected>=0&&selected<4?modes[selected]:"已连接");
        JSONArray batteries=s.optJSONArray("battery");JSONArray charging=s.optJSONArray("charging");String[] names={"左耳","右耳","充电盒"};StringBuilder summary=new StringBuilder();
        for(int i=0;i<3;i++){
            int p=connected&&batteries!=null?batteries.optInt(i,-1):-1;boolean known=p>=0&&p<=100;String value=known?p+"%":"—";
            if(i>0)summary.append("  ");summary.append(names[i]).append(' ').append(value);
            if(tiles){v.setTextViewText(id(c,"earbuds_value"+i),value);v.setTextViewText(id(c,"earbuds_label"+i),names[i]+(known&&charging!=null&&charging.optInt(i)==1?" ϟ":""));v.setProgressBar(id(c,"earbuds_bar"+i),100,known?p:0,false);}
        }
        if(!tiles)v.setTextViewText(id(c,"earbuds_summary"),connected?summary:fromWidget?"点模式连接上次耳机":"点击查看耳机设置");
        if (collapsed) {
            int next = connected ? EarbudCycle.next(selected, cycleMask(c) & s.optInt("mode_mask", 0)) : -1;
            int badge = id(c, "earbuds_current_mode");
            v.setBoolean(badge, "setEnabled", next >= 0);
            v.setContentDescription(badge, next >= 0 ? "切换为" + MODES[next] : "没有其他可切换模式");
            Intent cycle = new Intent(c, EarbudsWidget.class).setAction(ACTION_CYCLE);
            v.setOnClickPendingIntent(badge, next >= 0 ? PendingIntent.getBroadcast(c, 25, cycle,
                    PendingIntent.FLAG_IMMUTABLE) : null);
        }
        if(!collapsed)for(int i=0;i<4;i++){
            boolean on=i==selected, available=(connected&&(s.optInt("mode_mask",15)&(1<<i))!=0)||(!connected&&fromWidget&&!s.optString("target").isEmpty());int root=id(c,"earbuds_mode"+i);
            v.setInt(root,"setBackgroundResource",res(c,"drawable",on?"earbuds_segment_selected":"earbuds_segment"));
            v.setTextColor(id(c,"earbuds_mode_text"+i),on?0xff1b2533:available?0xffd8e0eb:0xff78818d);
            v.setImageViewResource(id(c,"earbuds_mode_icon"+i),res(c,"drawable","earbuds_mode_"+icons[i]+(on?"_dark":"")));
            v.setBoolean(root,"setEnabled",available);
            v.setContentDescription(root,!connected&&fromWidget?"连接上次耳机并切换为"+modes[i]:modes[i]+(available?"":"，当前佩戴状态不可用"));
            Intent action=new Intent(c,EarbudsWidget.class).setAction("dev.ohealth.bridge.EARBUD_MODE").putExtra("mode",i).putExtra("reconnect",fromWidget);
            v.setOnClickPendingIntent(root,PendingIntent.getBroadcast(c,i+(fromWidget?10:0),action,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
        }
        if (!collapsed) v.setOnClickPendingIntent(id(c,"earbuds_name"),PendingIntent.getActivity(c,0,new Intent(c,EarbudsActivity.class),PendingIntent.FLAG_IMMUTABLE));
        return v;
    }
    static void refresh(Context c){
        RemoteViews expanded=view(c,false,false);JSONObject s=state(c);
        AppWidgetManager widgets=AppWidgetManager.getInstance(c);
        for(int widgetId:widgets.getAppWidgetIds(new ComponentName(c,EarbudsWidget.class)))updateWidget(c,widgets,widgetId,widgets.getAppWidgetOptions(widgetId));
        NotificationManager nm=c.getSystemService(NotificationManager.class);
        if(!connected(s)||!c.getSharedPreferences("native_earbuds",0).getBoolean("notification",false)){nm.cancel(ID);return;}
        nm.createNotificationChannel(new NotificationChannel("native_earbuds","耳机控制",NotificationManager.IMPORTANCE_LOW));
        Intent expand = new Intent(c, EarbudsWidget.class).setAction(ACTION_EXPAND);
        try{nm.notify(ID,new Notification.Builder(c,"native_earbuds").setSmallIcon(android.R.drawable.ic_lock_silent_mode_off).setContentTitle(s.optString("name","AirPods")).setOnlyAlertOnce(true).setOngoing(true)
                .setCustomContentView(view(c,true)).setCustomBigContentView(expanded)
                .setContentIntent(PendingIntent.getBroadcast(c, 26, expand, PendingIntent.FLAG_IMMUTABLE)).build());}catch(RuntimeException ignored){}
    }
}
