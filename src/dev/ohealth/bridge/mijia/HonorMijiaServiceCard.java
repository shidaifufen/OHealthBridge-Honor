package dev.ohealth.bridge.mijia;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.lang.reflect.*;
import java.util.*;
import org.json.*;
import dev.ohealth.bridge.Xp;

/** Original Honor service-card material, header, action rows and more-action button. */
final class HonorMijiaServiceCard {
    private static final String NS="com.hihonor.controlviewnew.deviceservicecard.";
    interface Actions {
        void toggle(); void tune();
        void set(JSONObject property,Object value,View control,TextView status,Runnable success);
    }
    final String did;
    final Activity activity;
    final ClassLoader loader;
    final Actions actions;
    final View card;
    final Object info;
    private LinearLayout parameters;
    private View powerRow;
    private TextView moreButton;
    private Bundle capabilities;
    private boolean expanded, reading, online=true, busy;
    private int generation;
    private Bitmap productIcon;
    private String headerState="";

    HonorMijiaServiceCard(Activity activity,ClassLoader loader,String did,String name,Actions actions)throws Exception{
        this.activity=activity;this.loader=loader;this.did=did;this.actions=actions;
        info=type("DeviceServiceInfo").getConstructor(String.class,String.class).newInstance(HonorDeviceCenter.BUBBLE_PREFIX+did,name);
        Xp.callMethod(info,"setDeviceIconResId",android.R.drawable.ic_lock_power_off);
        Class<?> listener=type("OnServiceClickListener");
        Object callback=Proxy.newProxyInstance(loader,new Class<?>[]{listener},(proxy,method,args)->{
            if(method.getName().equals("onServiceClick"))actions.toggle();
            if(method.getName().equals("hashCode"))return System.identityHashCode(proxy);
            if(method.getName().equals("equals"))return args!=null&&args.length==1&&proxy==args[0];
            if(method.getName().equals("toString"))return "OHealthMijiaLocalActions";
            return null;
        });
        card=(View)type("DeviceServiceCardView").getConstructor(Activity.class,type("DeviceServiceInfo"),listener).newInstance(activity,info,callback);
        // The card is local UI, not a registered Honor cloud service. Use direct native display;
        // trajectory refreshes must not start a second native service-card animation.
        Field field=card.getClass().getDeclaredField("deviceServiceInfo");field.setAccessible(true);field.set(card,info);
        Xp.callMethod(card,"setSkipExitAnimation",true);
        Object section=type("ServiceSection").getConstructor().newInstance();
        Xp.callMethod(section,"setLayoutMode",type("ServiceSection$LayoutMode").getField("FULL_WIDTH").get(null));
        Xp.callMethod(section,"setScrollable",true);
        Object power=type("ServiceCardInfo").getConstructor(String.class,String.class,int.class)
                .newInstance("ohealth-mijia-power","开关",android.R.drawable.ic_lock_power_off);
        Xp.callMethod(section,"addSectionData",power);Xp.callMethod(info,"addServiceSection",section);
        Xp.findMethodExact(card.getClass(),"setDeviceServiceInfo",type("DeviceServiceInfo")).invoke(card,info);
        ViewGroup grid=card.findViewById(id("service_cards_grid"));powerRow=grid.getChildAt(0);
        // Same native row as Mac mini, with the power affordance at the right as on Honor IoT.
        LinearLayout powerRoot=(LinearLayout)powerRow;
        View iconContainer=powerRow.findViewById(id("service_icon_container"));
        TextView powerName=powerRow.findViewById(id("service_name"));
        View text=(View)powerName.getParent();text.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        powerRoot.removeView(iconContainer);powerRoot.addView(iconContainer);
        LinearLayout container=card.findViewById(id("scrollable_sections_container"));
        parameters=new LinearLayout(activity);parameters.setOrientation(1);container.addView(parameters,new LinearLayout.LayoutParams(-1,-2));
        View more=inflate("quick_action_section_layout",container);
        View title=more.findViewById(id("quick_action_section_title"));if(title!=null)title.setVisibility(View.GONE);
        moreButton=more.findViewById(id("quick_action_text"));moreButton.setText("更多操作");
        moreButton.setOnClickListener(v->{if(capabilities==null){actions.tune();return;}expanded=!expanded;renderParameters();});
        LinearLayout content=card.findViewById(id("card_content_wrapper"));
        LinearLayout.LayoutParams buttonParams=(LinearLayout.LayoutParams)moreButton.getLayoutParams();
        buttonParams.height=dp(48);buttonParams.topMargin=dp(10);moreButton.setLayoutParams(buttonParams);
        content.addView(more,new LinearLayout.LayoutParams(-1,dp(58)));
        LinearLayout titleColumn=(LinearLayout)card.findViewById(id("device_name")).getParent();
        titleColumn.setOrientation(LinearLayout.VERTICAL);
        card.findViewById(id("device_name")).setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
        View subtitle=card.findViewById(id("online_status"));
        ((ViewGroup)subtitle.getParent()).removeView(subtitle);
        LinearLayout.LayoutParams subtitleParams=new LinearLayout.LayoutParams(-1,-2);subtitleParams.topMargin=dp(3);
        titleColumn.addView(subtitle,subtitleParams);
    }
    private Class<?> type(String name)throws ClassNotFoundException{return Class.forName(NS+name,false,loader);}
    private int id(String name){return activity.getResources().getIdentifier(name,"id",HonorDeviceCenter.PACKAGE);}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private View inflate(String name,ViewGroup parent){return LayoutInflater.from(activity).inflate(activity.getResources().getIdentifier(name,"layout",HonorDeviceCenter.PACKAGE),parent,false);}
    void show(){Xp.callMethod(card,"show");card.post(this::header);}
    boolean showing(){return card.getParent()!=null;}
    void close(){generation++;Xp.callMethod(card,"dismiss");}
    private void header(){
        View header=card.findViewById(id("device_info_layout"));if(header!=null)header.setVisibility(View.VISIBLE);
        TextView name=card.findViewById(id("device_name"));if(name!=null)name.setText(String.valueOf(Xp.callMethod(info,"getDeviceName")));
        TextView state=card.findViewById(id("online_status"));if(state!=null){state.setText(headerState);state.setVisibility(View.VISIBLE);}
        for(String n:new String[]{"local_device_tag","battery_info_container","device_battery_in_card","device_connection_indicator","sharing_status_bars_container"}){
            View view=card.findViewById(id(n));if(view!=null)view.setVisibility(View.GONE);
        }
        ImageView image=card.findViewById(id("device_icon"));if(image!=null&&productIcon!=null){image.setImageTintList(null);image.setImageBitmap(productIcon);}
    }
    void controls(String state,Boolean power,boolean online,boolean busy,Bitmap icon){
        this.online=online;this.busy=busy;headerState=state;productIcon=icon;header();
        TextView label=powerRow.findViewById(id("service_name"));label.setText("开关");
        TextView status=powerRow.findViewById(id("service_status"));status.setVisibility(View.VISIBLE);status.setText(busy?"处理中…":power==null?"状态未知":power?"已开启":"已关闭");
        boolean enabled=online&&power!=null&&!busy;
        powerRow.setClickable(enabled);powerRow.setAlpha(enabled?1f:.55f);
        View iconView=powerRow.findViewById(id("service_icon_container"));iconView.setActivated(Boolean.TRUE.equals(power));
        ImageView image=powerRow.findViewById(id("service_icon"));image.setActivated(Boolean.TRUE.equals(power));
        powerRow.setContentDescription("开关，"+status.getText());setEnabled(parameters,online&&!busy);
        moreButton.setEnabled(online&&!busy&&!reading);
    }
    private static void setEnabled(View view,boolean enabled){view.setEnabled(enabled);if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)setEnabled(((ViewGroup)view).getChildAt(i),enabled);}
    int beginRead(){reading=true;moreButton.setEnabled(false);moreButton.setText("正在读取…");return ++generation;}
    boolean accepts(int request){return generation==request&&showing();}
    void received(Bundle result,int request){if(!accepts(request))return;reading=false;capabilities=result;renderParameters();moreButton.setEnabled(online&&!busy);}
    void failure(String message,int request){if(!accepts(request))return;reading=false;parameters.removeAllViews();TextView value=HonorDeviceStyle.text(activity,message,12,.65f);value.setPadding(dp(12),dp(12),dp(12),dp(12));parameters.addView(value);moreButton.setText("重试读取");moreButton.setEnabled(online&&!busy);}
    private JSONArray array(String name){try{return new JSONArray(capabilities.getString(name,"[]"));}catch(Exception ignored){return new JSONArray();}}
    private JSONArray primary(String key,String all){JSONArray result=array(key);return result.length()==0?array(all):result;}
    private final Set<String> rendered=new HashSet<>();
    private boolean property(JSONObject p){return p!=null&&p.optInt("siid",-1)>0&&p.optInt("piid",-1)>0;}
    private boolean addKey(JSONObject p){return rendered.add(p.optInt("siid")+":"+p.optInt("piid"));}
    private void renderParameters(){
        parameters.removeAllViews();rendered.clear();if(capabilities==null)return;int count=0;
        count+=sliders(primary("primarySlidersJson","slidersJson"));count+=enums(primary("primaryEnumsJson","enumsJson"));
        JSONArray switches=array("switchesJson");
        for(int i=0;i<switches.length();i++){JSONObject p=switches.optJSONObject(i);if(p!=null&&(expanded||p.optBoolean("isPrimary")))count+=toggle(p);}
        if(expanded){count+=sliders(array("slidersJson"));count+=enums(array("enumsJson"));count+=actionRows(array("actionsJson"));}
        if(expanded&&count==0){TextView empty=HonorDeviceStyle.text(activity,"此设备暂无更多可调参数",12,.65f);empty.setPadding(dp(12),dp(12),dp(12),dp(12));parameters.addView(empty);}
        moreButton.setText(expanded?"收起更多操作":"更多操作");setEnabled(parameters,online&&!busy);
        Xp.log("OHealthBridge.MijiaCenter","native inline controls rendered="+count+" expanded="+expanded);
    }
    private View tile(JSONObject property){
        View tile=inflate("service_card_item",parameters);
        TextView name=tile.findViewById(id("service_name"));name.setText(property.optString("label",property.optString("name","参数")));
        View icon=tile.findViewById(id("service_icon_container"));if(icon!=null)icon.setVisibility(View.GONE);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(8);parameters.addView(tile,params);return tile;
    }
    private int sliders(JSONArray array){int added=0;int firstChild=parameters.getChildCount();
        for(int i=0;i<array.length();i++){
            JSONObject p=array.optJSONObject(i);if(!property(p))continue;
            double min=p.optDouble("min",Double.NaN),max=p.optDouble("max",Double.NaN),step=p.optDouble("step",1),current=p.optDouble("current",p.optDouble("value",Double.NaN));
            if(!Double.isFinite(min)||!Double.isFinite(max)||!Double.isFinite(step)||!Double.isFinite(current)||max<=min||step<=0||!addKey(p))continue;
            View tile=tile(p);TextView name=tile.findViewById(id("service_name")),value=tile.findViewById(id("service_status"));value.setVisibility(View.VISIBLE);value.setText(display(current,p.optString("unit")));
            LinearLayout text=(LinearLayout)name.getParent();SeekBar seek=new SeekBar(activity);
            int steps=(int)Math.max(1,Math.min(1000,Math.ceil((max-min)/step)));seek.setMax(steps);seek.setProgress((int)Math.round(Math.max(0,Math.min(1,(current-min)/(max-min)))*steps));text.addView(seek,new LinearLayout.LayoutParams(-1,dp(32)));tile.setMinimumHeight(dp(92));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                double amount(int p){return Math.max(min,Math.min(max,min+Math.round((max-min)*p/steps/step)*step));}
                public void onProgressChanged(SeekBar s,int position,boolean user){if(user)value.setText(display(amount(position),p.optString("unit")));}
                public void onStartTrackingTouch(SeekBar s){}
                public void onStopTrackingTouch(SeekBar s){if(showing()&&online&&!busy){double requested=amount(s.getProgress());actions.set(p,requested,tile,value,()->{try{p.put("current",requested);}catch(Exception ignored){}value.setText(display(requested,p.optString("unit")));});}}
            });added++;
        }
        if(added>1 && activity.getResources().getConfiguration().screenWidthDp>=320
                && activity.getResources().getConfiguration().fontScale<=1.3f){
            java.util.List<View> tiles=new java.util.ArrayList<>();
            while(parameters.getChildCount()>firstChild){View item=parameters.getChildAt(firstChild);parameters.removeViewAt(firstChild);tiles.add(item);}
            for(int i=0;i<tiles.size();i+=2){
                if(i+1>=tiles.size()){parameters.addView(tiles.get(i),new LinearLayout.LayoutParams(-1,-2));break;}
                LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);
                for(int j=0;j<2;j++){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.topMargin=dp(8);if(j==0)lp.rightMargin=dp(6);row.addView(tiles.get(i+j),lp);}
                parameters.addView(row,new LinearLayout.LayoutParams(-1,-2));
            }
        }
        return added;
    }
    private int enums(JSONArray array){int added=0;
        for(int i=0;i<array.length();i++){
            JSONObject p=array.optJSONObject(i);if(!property(p))continue;JSONArray options=p.optJSONArray("options");if(options==null||options.length()==0||!addKey(p))continue;
            View tile=tile(p);TextView name=tile.findViewById(id("service_name")),status=tile.findViewById(id("service_status"));status.setVisibility(View.VISIBLE);
            GridLayout choices=new GridLayout(activity);choices.setColumnCount(Math.min(3,options.length()));
            ((LinearLayout)name.getParent()).addView(choices,new LinearLayout.LayoutParams(-1,-2));
            String current=p.optString("current","");status.setText(current.isEmpty()?"请选择":"当前："+current);if(current.isEmpty())status.setVisibility(View.GONE);
            for(int j=0;j<options.length();j++){
                JSONObject option=options.optJSONObject(j);if(option==null||!option.has("value"))continue;
                Object value=option.opt("value");String label=option.optString("label",String.valueOf(value));
                TextView choice=HonorDeviceStyle.text(activity,label,13,.9f);choice.setGravity(Gravity.CENTER);HonorDeviceStyle.button(choice);
                boolean selected=same(value,current);choice.setAlpha(selected?1f:.6f);if(selected)status.setText(label);
                GridLayout.LayoutParams params=new GridLayout.LayoutParams();params.width=0;params.height=dp(40);params.columnSpec=GridLayout.spec(GridLayout.UNDEFINED,1f);params.setMargins(dp(3),dp(5),dp(3),dp(2));choices.addView(choice,params);
                choice.setOnClickListener(v->{if(showing()&&online&&!busy)actions.set(p,value,tile,status,()->{try{p.put("current",value);}catch(Exception ignored){}status.setText(label);status.setVisibility(View.VISIBLE);for(int k=0;k<choices.getChildCount();k++)choices.getChildAt(k).setAlpha(choices.getChildAt(k)==choice?1f:.6f);});});
            }tile.setMinimumHeight(dp(108));added++;
        }return added;
    }
    private static boolean same(Object value,String current){if(String.valueOf(value).equals(current))return true;try{return Double.parseDouble(String.valueOf(value))==Double.parseDouble(current);}catch(Exception ignored){return false;}}
    private int toggle(JSONObject p){
        if(!property(p)||!(p.opt("current") instanceof Boolean)||!addKey(p))return 0;
        View tile=tile(p);TextView status=tile.findViewById(id("service_status"));status.setVisibility(View.VISIBLE);status.setText(p.optBoolean("current")?"已开启":"已关闭");
        Switch toggle=new Switch(activity);toggle.setChecked(p.optBoolean("current"));((LinearLayout)tile).addView(toggle,new LinearLayout.LayoutParams(-2,-2));
        toggle.setOnCheckedChangeListener((button,checked)->{if(showing()&&online&&!busy)actions.set(p,checked,tile,status,()->{try{p.put("current",checked);}catch(Exception ignored){}status.setText(checked?"已开启":"已关闭");});});return 1;
    }
    private int actionRows(JSONArray array){int added=0;
        for(int i=0;i<array.length();i++){JSONObject p=array.optJSONObject(i);if(p==null||p.optInt("siid",-1)<=0||p.optInt("aiid",-1)<=0)continue;
            View tile=tile(p);TextView status=tile.findViewById(id("service_status"));status.setVisibility(View.VISIBLE);status.setText("点按执行");tile.setOnClickListener(v->{if(showing()&&online&&!busy)actions.set(p,null,tile,status,()->status.setText("已执行"));});added++;
        }return added;
    }
    static String display(double value,String unit){return (value==Math.rint(value)?Long.toString((long)value):String.format(Locale.ROOT,"%.2f",value))+(unit.isEmpty()?"":" "+unit);}
}
