package dev.ohealth.bridge.commute;
import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.drawable.Icon;
import android.view.View;
import android.widget.RemoteViews;
import java.util.*;
import org.json.*;
public final class CommuteWidget extends AppWidgetProvider {
    static Intent route(Context c,String id){return new Intent(c,CommuteRoutesActivity.class).setAction("route").putExtra("id",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);}
    static JSONArray routes(Context c){try{return new JSONArray(c.getSharedPreferences("commute_routes",0).getString("routes","[]"));}catch(Exception e){return new JSONArray();}}
    static int res(Context c,String type,String name){return c.getResources().getIdentifier(name,type,c.getPackageName());}
    public void onUpdate(Context c,AppWidgetManager manager,int[] ids){refresh(c);}
    public void onAppWidgetOptionsChanged(Context c,AppWidgetManager m,int widgetId,android.os.Bundle options){updateWidget(c,m,widgetId,options);}
    private static void updateWidget(Context c,AppWidgetManager m,int widgetId,android.os.Bundle options){
        m.updateAppWidget(widgetId,dev.ohealth.bridge.widget.ResponsiveWidget.render(c,options,
                (w,h)->view(c,dev.ohealth.bridge.widget.ResponsiveWidget.commuteRows(w,h))));
    }
    private static RemoteViews view(Context c,int limit){
        JSONArray routes=routes(c);Set<String> selected=c.getSharedPreferences("commute_routes",0).getStringSet("widget",Collections.emptySet());
        RemoteViews views=new RemoteViews(c.getPackageName(),res(c,"layout","commute_widget"));
        PendingIntent manage=PendingIntent.getActivity(c,0,new Intent(c,CommuteRoutesActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(res(c,"id","commute_manage"),manage);views.setOnClickPendingIntent(res(c,"id","commute_hint"),manage);
        int count=0,row=0;
        for(int i=0;i<routes.length();i++){
            JSONObject item=routes.optJSONObject(i);if(item==null||!selected.contains(item.optString("id")))continue;count++;
            if(row>=limit)continue;
            String id=item.optString("id"),name=item.optString("name","路线");int viewId=res(c,"id","commute_route"+row++);
            views.setTextViewText(viewId,name+"  ›");views.setViewVisibility(viewId,View.VISIBLE);
            views.setOnClickPendingIntent(viewId,PendingIntent.getActivity(c,id.hashCode(),route(c,id).setData(android.net.Uri.parse("ohealth://route/"+android.net.Uri.encode(id))),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
        }
        for(int i=row;i<6;i++)views.setViewVisibility(res(c,"id","commute_route"+i),View.GONE);
        views.setTextViewText(res(c,"id","commute_hint"),count==0?"添加路线并选择桌面显示内容":count>limit?"另有 "+(count-limit)+" 条 · 查看全部":"");
        views.setViewVisibility(res(c,"id","commute_hint"),count>0&&count<=limit?View.GONE:View.VISIBLE);
        return views;
    }
    static void refresh(Context c){
        SharedPreferences prefs=c.getSharedPreferences("commute_routes",0);JSONArray routes=routes(c);
        Set<String> selected=prefs.getStringSet("widget",Collections.emptySet());
        Set<String> shortcuts=prefs.getStringSet("shortcuts",Collections.emptySet());
        List<ShortcutInfo> pins=new ArrayList<>();ShortcutManager sm=c.getSystemService(ShortcutManager.class);
        int max=sm==null?0:Math.max(0,sm.getMaxShortcutCountPerActivity()-1);
        for(int i=0;i<routes.length();i++){
            JSONObject item=routes.optJSONObject(i);if(item==null)continue;String id=item.optString("id"),name=item.optString("name","路线");
            if(shortcuts.contains(id)&&pins.size()<max)pins.add(new ShortcutInfo.Builder(c,"commute_"+id).setShortLabel(name.isEmpty()?"通勤路线":name).setIcon(Icon.createWithResource(c,res(c,"drawable","icon_commute"))).setIntent(route(c,id)).setRank(pins.size()).build());
        }
        AppWidgetManager manager=AppWidgetManager.getInstance(c);
        for(int widgetId:manager.getAppWidgetIds(new ComponentName(c,CommuteWidget.class)))updateWidget(c,manager,widgetId,manager.getAppWidgetOptions(widgetId));
        if(sm!=null)try{sm.removeDynamicShortcuts(new ArrayList<>(prefs.getStringSet("shortcut_ids",Collections.emptySet())));sm.addDynamicShortcuts(pins);
            Set<String> ids=new HashSet<>();for(ShortcutInfo p:pins)ids.add(p.getId());prefs.edit().putStringSet("shortcut_ids",ids).apply();}catch(RuntimeException ignored){}
    }
}
