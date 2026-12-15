package dev.ohealth.bridge.watchcard;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.reflect.*;
import java.util.*;
import dev.ohealth.bridge.Xp;

/** Uses the installed Device Center's own service card and rows. */
final class HonorWatchServicePanel {
    private static final String NS = "com.hihonor.controlviewnew.deviceservicecard.";
    private final Activity activity;
    private final View card;
    private final List<View> rows = new ArrayList<>();
    private TextView statusText;
    private final Runnable start, stop;
    private String battery, message="";
    private boolean connected=true, busy;
    final String deviceId;
    HonorWatchServicePanel(Activity activity, ClassLoader loader, String id, String name,
                           int percent, android.graphics.drawable.Drawable icon, Runnable start, Runnable stop, Runnable health) throws Exception {
        this.activity=activity;this.start=start;this.stop=stop;this.deviceId=id;this.battery="已连接 · 电量 " + percent + "%";
        Class<?> infoType=Class.forName(NS+"DeviceServiceInfo",false,loader);
        Object info=infoType.getConstructor(String.class,String.class).newInstance(id,name);
        int iconId=activity.getResources().getIdentifier("icon_device_round_watch_online","drawable","com.hihonor.controlcenter");
        Xp.callMethod(info,"setDeviceIconResId",iconId==0?android.R.drawable.ic_menu_recent_history:iconId);
        Xp.callMethod(info,"setBatteryLevel",percent);Xp.callMethod(info,"setOnline",true);
        Class<?> sectionType=Class.forName(NS+"ServiceSection",false,loader);
        Object section=sectionType.getConstructor().newInstance();
        Xp.callMethod(section,"setLayoutMode",Class.forName(NS+"ServiceSection$LayoutMode",false,loader).getField("FULL_WIDTH").get(null));
        Xp.callMethod(section,"setScrollable",true);
        Class<?> rowType=Class.forName(NS+"ServiceCardInfo",false,loader);
        Constructor<?> constructor=rowType.getConstructor(String.class,String.class,int.class);
        Xp.callMethod(section,"addSectionData",constructor.newInstance("find","查找手表",android.R.drawable.ic_lock_idle_alarm));
        Xp.callMethod(section,"addSectionData",constructor.newInstance("stop","停止查找",android.R.drawable.ic_media_pause));
        Xp.callMethod(section,"addSectionData",constructor.newInstance("health","打开 OPPO 健康",android.R.drawable.ic_menu_manage));
        Xp.callMethod(info,"addServiceSection",section);
        Class<?> listener=Class.forName(NS+"OnServiceClickListener",false,loader);
        Object callback=Proxy.newProxyInstance(loader,new Class<?>[]{listener},(p,m,args)->{
            if(m.getName().equals("hashCode"))return System.identityHashCode(p);
            if(m.getName().equals("equals"))return args!=null&&args.length==1&&p==args[0];
            if(m.getName().equals("toString"))return "OHealthWatchActions";
            return null;
        });
        card=(View)Class.forName(NS+"DeviceServiceCardView",false,loader)
                .getConstructor(Activity.class,infoType,listener).newInstance(activity,info,callback);
        Field f=card.getClass().getDeclaredField("deviceServiceInfo");f.setAccessible(true);f.set(card,info);
        Xp.callMethod(card,"setSkipExitAnimation",true);
        Xp.findMethodExact(card.getClass(),"setDeviceServiceInfo",infoType).invoke(card,info);
        TextView deviceName=card.findViewById(id("device_name"));
        if(deviceName!=null&&deviceName.getParent() instanceof android.widget.LinearLayout){
            android.widget.LinearLayout column=(android.widget.LinearLayout)deviceName.getParent();column.setOrientation(android.widget.LinearLayout.VERTICAL);
            deviceName.setLayoutParams(new android.widget.LinearLayout.LayoutParams(-1,-2));
            statusText=card.findViewById(id("online_status"));
            if(statusText!=null&&statusText.getParent() instanceof ViewGroup)((ViewGroup)statusText.getParent()).removeView(statusText);
            if(statusText==null){statusText=new TextView(activity);statusText.setTextSize(13);statusText.setTextColor(0xffb8bec8);}
            column.addView(statusText,new android.widget.LinearLayout.LayoutParams(-1,-2));
        }
        ViewGroup grid=card.findViewById(id("service_cards_grid"));
        Runnable[] actions={start,stop,health};
        for(int i=0;i<grid.getChildCount()&&i<actions.length;i++){
            View row=grid.getChildAt(i);rows.add(row);Runnable action=actions[i];row.setOnClickListener(v->action.run());
        }
        android.view.ViewTreeObserver.OnGlobalLayoutListener guard=()->{
            View header=card.findViewById(id("device_info_layout"));
            if(header!=null){
                if(header.getVisibility()!=View.VISIBLE)header.setVisibility(View.VISIBLE);
                if(header.getAlpha()!=1f)header.setAlpha(1f);
                ViewGroup.LayoutParams hp=header.getLayoutParams();if(hp!=null&&hp.height==0){hp.height=ViewGroup.LayoutParams.WRAP_CONTENT;header.setLayoutParams(hp);}
            }
            TextView label=card.findViewById(id("device_name"));
            if(label!=null){if(!name.contentEquals(label.getText()))label.setText(name);if(label.getVisibility()!=View.VISIBLE)label.setVisibility(View.VISIBLE);if(label.getAlpha()!=1f)label.setAlpha(1f);}
            if(statusText!=null&&statusText.getVisibility()!=View.VISIBLE)statusText.setVisibility(View.VISIBLE);
        };
        card.getViewTreeObserver().addOnGlobalLayoutListener(guard);
        card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){}
            public void onViewDetachedFromWindow(View v){if(v.getViewTreeObserver().isAlive())v.getViewTreeObserver().removeOnGlobalLayoutListener(guard);}
        });
        Xp.callMethod(card,"show");
        card.post(()->{
            View header=card.findViewById(id("device_info_layout"));if(header!=null)header.setVisibility(View.VISIBLE);
            text("device_name",name);
            if(statusText!=null){statusText.setText(battery);statusText.setVisibility(View.VISIBLE);}
            android.widget.ImageView image=card.findViewById(id("device_icon"));
            if(image!=null){image.setImageTintList(null);if(iconId!=0)image.setImageResource(iconId);else if(icon!=null)image.setImageDrawable(icon.getConstantState()==null?icon:icon.getConstantState().newDrawable(activity.getResources()));}
            for(String key:new String[]{"local_device_tag","sharing_status_bars_container","battery_info_container","device_connection_indicator","device_battery_in_card"}){
                View view=card.findViewById(id(key));if(view!=null)view.setVisibility(View.GONE);
            }
        });
    }
    private int id(String key){return activity.getResources().getIdentifier(key,"id","com.hihonor.controlcenter");}
    private void text(String key,String value){TextView view=card.findViewById(id(key));if(view!=null){view.setText(value);view.setVisibility(View.VISIBLE);}}
    boolean isShowing(){return card.getParent()!=null&&!activity.isDestroyed();}
    void setMessage(String value){message=value==null?"":value;if(statusText!=null)statusText.setText(battery+(message.isEmpty()?"":"\n"+message));}
    void updateConnection(boolean online,int percent){
        connected=online;battery=online?"已连接 · 电量 "+percent+"%":"手表连接已断开或状态已过期";
        if(!online)message="";
        renderEnabled();
        setMessage(message);
    }
    void enable(boolean enabled){busy=!enabled;renderEnabled();}
    private void renderEnabled(){boolean can=!busy&&connected;for(int i=0;i<Math.min(2,rows.size());i++){rows.get(i).setEnabled(can);rows.get(i).setAlpha(can?1f:.5f);}}
}
