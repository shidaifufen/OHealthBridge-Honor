package dev.ohealth.bridge.mijia;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.util.LruCache;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Adds local Mijia controls inside the existing phone/headset device center. */
public final class HonorDeviceCenter {
    public static final String PACKAGE = "com.hihonor.controlcenter";
    private static final String TAG = "OHealthBridge.MijiaCenter";
    private static final Uri PROVIDER = Uri.parse("content://io.github.mangi.mijiadirect.provider");
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final ExecutorService ICON_IO = Executors.newSingleThreadExecutor();
    private static final LruCache<String, Bitmap> icons = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    private static final Map<Activity, Panel> panels = new IdentityHashMap<>();
    private static boolean installed;
    private static ClassLoader loader;
    private static Panel active;
    public static final String BUBBLE_PREFIX = "ohealth-local-mijia-";

    public static synchronized void install(ClassLoader cl) {
        if (installed) return;
        try {
            loader = cl;
            Class<?> home = Class.forName("com.hihonor.controlviewnew.NewControlHomeActivity", false, cl);
            Xp.hookMethod(home, "onCreate", new Class<?>[]{Bundle.class}, new Xp.MethodHook() {
                @Override protected Object after(XposedInterface.Chain c, Object result) {
                    try { Activity activity = (Activity)c.getThisObject(); panels.put(activity, new Panel(activity)); }
                    catch (Throwable e) { Xp.log(TAG, "panel unavailable", e); }
                    return result;
                }
            });
            for (String method : new String[]{"onResume", "onPause", "onDestroy"}) {
                Xp.hookMethod(home, method, new Class<?>[0], new Xp.MethodHook() {
                    @Override protected Object after(XposedInterface.Chain c, Object result) {
                        Panel panel = panels.get((Activity)c.getThisObject());
                        if (panel != null) {
                            if (method.equals("onResume")) panel.resume(); else panel.pause();
                            if (method.equals("onDestroy")) { panel.dispose(); panels.remove((Activity)c.getThisObject()); if(active==panel)active=null; }
                        }
                        return result;
                    }
                });
            }
            Class<?> basic=Class.forName("com.hihonor.controlviewnew.widget.BasicDeviceBallView",false,cl);
            Xp.hookMethod(basic,"initIcon",new Class<?>[0],new Xp.MethodHook(){
                @Override protected Object after(XposedInterface.Chain chain,Object result){
                    Object key=Xp.callMethod(chain.getThisObject(),"getDeviceId");
                    if(active!=null&&key instanceof String&&((String)key).startsWith(BUBBLE_PREFIX))
                        active.bind((View)chain.getThisObject(),((String)key).substring(BUBBLE_PREFIX.length()));
                    return result;
                }
            });
            installed = true; Xp.log(TAG, "phone/headset device center hooks installed");
        } catch (Throwable e) { Xp.log(TAG, "unsupported device center", e); }
    }
    /** Local display projection only; never returned to native JSON/account serializers. */
    public static List<Object> appendBubbles(List<?> nativeList) {
        Panel p = active;
        List<Object> result = new ArrayList<>();
        if (p != null && p.alive()) result.addAll(p.infos.values());
        List<Object> rest = new ArrayList<>(nativeList);
        rest.sort((a,b) -> Integer.compare(index(a),index(b)));
        // Keep the requested iPhone beside the mosquito device, using native slots only.
        // Resolve by the visible model name; no account/device identifier is persisted or exported.
        Object preferred=null;
        for(Object item:rest){
            String name=String.valueOf(Xp.callMethod(item,"getName")).replaceAll("\\s+","");
            if("iPhone12mini".equalsIgnoreCase(name)){if(preferred!=null){preferred=null;break;}preferred=item;}
        }
        int anchor=-1;
        if(p!=null)for(int i=0;i<result.size();i++){
            Object item=result.get(i);String key=String.valueOf(Xp.callMethod(item,"getId"));
            JSONObject row=p.roster.get(key.startsWith(BUBBLE_PREFIX)?key.substring(BUBBLE_PREFIX.length()):"");
            if(row!=null&&"蚊香液".equals(row.optString("name")))anchor=i;
        }
        if(preferred!=null&&anchor>=0){rest.remove(preferred);result.add(anchor+1,preferred);}
        result.addAll(rest);
        // Native index 0 is nearest the phone, at the bottom and at the largest scale.
        // Stable partition keeps manual order inside each connectivity group.
        result.sort((a,b) -> Boolean.compare(online(b), online(a)));
        for(int i=0;i<result.size();i++) Xp.callMethod(result.get(i),"setIndex",i);
        return result;
    }
    private static boolean online(Object info) { return Boolean.TRUE.equals(Xp.callMethod(info,"isOnline")); }
    private static String connectivity(java.util.Collection<?> list) {
        StringBuilder s=new StringBuilder();for(Object item:list)s.append(Xp.callMethod(item,"getId")).append(':').append(online(item)).append(';');return s.toString();
    }
    private static int index(Object info) {
        Object n=Xp.callMethod(info,"getIndex");return n instanceof Integer?(Integer)n:Integer.MAX_VALUE;
    }
    public static Object findBubble(String id) { return active==null?null:active.infos.get(id); }
    public static boolean controlBubble(String id) {
        Panel p=active;
        if(p==null||!p.infos.containsKey(id))return false;
        String did=id.substring(BUBBLE_PREFIX.length());
        JSONObject row=p.roster.get(did);
        if(row!=null)p.details(did);
        return true;
    }
    public static void bindAdapter(Object info, Object adapter) {
        if(active==null||adapter==null)return;
        String id=String.valueOf(Xp.callMethod(info,"getId"));
        if(!id.startsWith(BUBBLE_PREFIX))return;
        Object view=Xp.callMethod(adapter,"getBasicDeviceBallView");
        if(view instanceof View)active.bind((View)view,id.substring(BUBBLE_PREFIX.length()));
    }
    private static void field(Object target,String name,Object value) throws Exception {
        java.lang.reflect.Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);
    }
    private static final class Panel {
        final Activity ctx;
        final Handler main = new Handler(Looper.getMainLooper());
        final SharedPreferences prefs;
        final LinearLayout root;
        final TextView summary;
        final LinkedHashMap<String, JSONObject> roster = new LinkedHashMap<>();
        final LinkedHashMap<String, Object> infos = new LinkedHashMap<>();
        final Set<String> pending = new HashSet<>();
        final Set<String> pendingIcons = new HashSet<>();
        final Map<String, Long> failedIcons = new HashMap<>();
        boolean visible, loading;
        HonorMijiaServiceCard detail;
        final Runnable poll = new Runnable() {
            @Override public void run() { if (visible) { refresh(true); main.postDelayed(this, 15000); } }
        };
        Panel(Activity activity) {
            ctx = activity; prefs = ctx.getSharedPreferences("ohealth_mijia_center", Context.MODE_PRIVATE);
            RelativeLayout host = (RelativeLayout)ctx.findViewById(id("root_layout"));
            if (host == null || ctx.findViewById(id("toolbar_container_layout")) == null)
                throw new IllegalStateException("Unexpected native layout");
            root = new LinearLayout(ctx); root.setId(View.generateViewId());
            TextView choose = HonorDeviceStyle.text(ctx,"选择设备",12,0.9f);
            choose.setGravity(Gravity.CENTER); choose.setPadding(dp(14),0,dp(14),0);
            HonorDeviceStyle.button(choose);
            choose.setContentDescription("选择添加到设备中心的米家设备");choose.setOnClickListener(v->select());
            root.addView(choose,new LinearLayout.LayoutParams(-2,dp(32)));
            summary = new TextView(ctx); // Diagnostics only; no tall header above device bubbles.
            RelativeLayout.LayoutParams layout = new RelativeLayout.LayoutParams(-2,dp(32));
            layout.addRule(RelativeLayout.BELOW,id("toolbar_container_layout"));
            layout.addRule(RelativeLayout.ALIGN_PARENT_END);layout.setMarginEnd(dp(24));layout.topMargin=dp(4);
            host.addView(root,layout);root.setElevation(dp(3));active=this;
            refresh(false);
            Xp.log(TAG,"panel attached; selected=" + selected().size());
        }
        int id(String name) { return ctx.getResources().getIdentifier(name,"id",PACKAGE); }
        int dp(int n) { return Math.round(n*ctx.getResources().getDisplayMetrics().density); }
        boolean alive() { return !ctx.isFinishing() && !ctx.isDestroyed(); }
        void resume() { active=this; visible=true; main.removeCallbacks(poll); main.post(poll); }
        void pause() { visible=false; main.removeCallbacksAndMessages(null); }
        void dispose(){if(detail!=null){detail.close();detail=null;}}
        Bundle call(String method,String arg,Bundle options) {
            Bundle b = ctx.getContentResolver().call(PROVIDER,method,arg,options);
            if (b == null) throw new IllegalStateException("米家未返回结果，请检查连接");
            if (!b.getBoolean("ok",false)) {
                String message=b.getString("message","");
                if(message==null||message.trim().isEmpty())message=b.getString("error","");
                if(message==null||message.trim().isEmpty())message="原米家接口未允许此操作，请检查设备权限和登录状态";
                Xp.log(TAG,"provider rejected method="+method+" hasMessage="+b.containsKey("message"));
                throw new IllegalStateException(message);
            }
            return b;
        }
        List<String> selected() {
            List<String> result = new ArrayList<>();
            try { JSONArray array = new JSONArray(prefs.getString("selected","[]")); for(int i=0;i<array.length();i++) result.add(array.getString(i)); } catch(Exception ignored){}
            return result;
        }
        void refresh(boolean states) {
            if (loading || !alive()) return; loading=true;
            ArrayList<String> chosen = new ArrayList<>(selected());
            IO.execute(() -> {
                try {
                    if (states && !chosen.isEmpty()) {
                        Bundle options=new Bundle(); options.putStringArrayList("dids",chosen);
                        try { call("refresh_power_states",null,options); } catch(Exception ignored){}
                    }
                    Bundle b=call("honor_controls_roster",null,null);
                    JSONArray rows=new JSONArray(b.getString("devicesJson","[]"));
                    main.post(() -> { loading=false; if(!alive())return; roster.clear();
                        for(int i=0;i<rows.length();i++){ JSONObject row=rows.optJSONObject(i); if(row!=null)roster.put(row.optString("did"),row); }
                        render(); Xp.log(TAG,"roster loaded count="+roster.size()); });
                } catch(Throwable e) { main.post(() -> { loading=false; if(alive())summary.setText("米家未就绪，请检查登录、总开关与模块作用域"); }); Xp.log(TAG,"roster unavailable: "+e.getClass().getSimpleName()); }
            });
        }
        void render() {
            LinkedHashMap<String,Object> next=new LinkedHashMap<>();
            String before=infos.keySet().toString();String beforeConnectivity=connectivity(infos.values());
            for(String did:selected()) {
                JSONObject row=roster.get(did);if(row==null)continue;
                String key=BUBBLE_PREFIX+did;
                try {
                    Object info=infos.get(key);
                    if(info==null){
                        info=Class.forName("com.hihonor.controlviewnew.info.DeviceInfo",false,loader).getConstructor().newInstance();
                        field(info,"id",key);field(info,"isSelf",false);field(info,"isShow",true);field(info,"shapeFeature",0);
                        field(info,"hnDeviceType",Class.forName("com.hihonor.controlcenter_aar.bean.HnDeviceProductType",false,loader).getField("Unknown").get(null));
                    }
                    field(info,"name",row.optString("name","米家设备"));field(info,"isOnline",row.optBoolean("online"));
                    next.put(key,info);
                }catch(Throwable e){Xp.log(TAG,"native appliance unavailable",e);}
            }
            infos.clear();infos.putAll(next);
            if(detail==null||!detail.showing()||!before.equals(infos.keySet().toString()))
                Xp.callMethod(ctx,"refreshLayout",before.equals(infos.keySet().toString())&&beforeConnectivity.equals(connectivity(infos.values()))?9:2);
            updateDetail();bindAll();main.postDelayed(()->{if(alive())bindAll();},250);
            summary.setText("已添加 "+infos.size()+" 台米家设备");
        }
        void bindAll(){for(Object info:infos.values())bindAdapter(info,Xp.callMethod(info,"getBasicDeviceBallViewAdapter"));}
        void bind(View view,String did){
            JSONObject row=roster.get(did);if(row==null)return;
            boolean online=row.optBoolean("online");Object power=row.opt("knownPowerState");
            String state=pending.contains(did)?"处理中…":!online?"离线":power instanceof Boolean?((Boolean)power?"已开启":"已关闭"):"状态未知";
            TextView status=view.findViewById(id("device_ball_info"));
            if(status!=null){status.setText(state);status.setVisibility(View.VISIBLE);status.setTextColor(Boolean.TRUE.equals(power)?0xffa9caff:0x99ffffff);}
            View battery=view.findViewById(id("device_battery_in_ball"));if(battery!=null)battery.setVisibility(View.GONE);
            view.setContentDescription(row.optString("name")+"，"+row.optString("roomName")+"，"+state+"，点按查看控制");
            // Retain native touch/scroll recognition; route completed clicks to local controls.
            view.setOnClickListener(v->details(did));

            ImageView image=HonorDeviceStyle.image(view);
            if(image!=null&&image.getDrawable()==null){image.setImageResource(android.R.drawable.ic_lock_power_off);image.setImageTintList(android.content.res.ColorStateList.valueOf(0xffdddddd));}
            loadIcon(view,row.optString("iconUrl"));
        }
        void loadIcon(View tile, String url) {
            if (url.isEmpty()) return;
            ImageView image = HonorDeviceStyle.image(tile);
            if (image == null) return;
            image.setTag(url);
            Bitmap cached = icons.get(url);
            if (cached != null) { image.setImageTintList(null); image.setImageBitmap(cached); return; }
            Long failed = failedIcons.get(url);
            if ((failed != null && SystemClock.elapsedRealtime() - failed < 60000) || !pendingIcons.add(url)) return;
            ICON_IO.execute(() -> {
                Bitmap loaded = null;
                try {
                    if (!alive()) return;
                    Bundle result = call("get_device_icon", url, null);
                    byte[] png = result.getByteArray("png");
                    if (png == null || png.length > 512 * 1024) return;
                    BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(png, 0, png.length, bounds);
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 1024 || bounds.outHeight > 1024) return;
                    loaded = BitmapFactory.decodeByteArray(png, 0, png.length);
                    if (loaded != null) icons.put(url, loaded);
                } catch (Throwable ignored) { /* Keep the neutral power icon while the image is unavailable. */ }
                finally {
                    Bitmap bitmap = loaded;
                    main.post(() -> {
                        pendingIcons.remove(url);
                        if (bitmap == null) failedIcons.put(url, SystemClock.elapsedRealtime());
                        if (!alive() || bitmap == null) return;
                        bindAll();
                    });
                }
            });
        }
        void select() {
            if(roster.isEmpty()){refresh(false);Toast.makeText(ctx,"请先在米家直连登录并同步设备",Toast.LENGTH_LONG).show();return;}
            List<String> ids=new ArrayList<>(roster.keySet());List<String> old=selected();
            CharSequence[] labels=new CharSequence[ids.size()];boolean[] checked=new boolean[ids.size()];
            for(int i=0;i<ids.size();i++){JSONObject r=roster.get(ids.get(i));labels[i]=r.optString("name")+" · "+r.optString("roomName")+(r.optBoolean("online")?"":"（离线）");checked[i]=old.contains(ids.get(i));}
            new AlertDialog.Builder(ctx).setTitle("选择米家设备")
                .setMultiChoiceItems(labels,checked,(dialog,index,value)->checked[index]=value)
                .setNegativeButton("取消",null).setPositiveButton("保存",(dialog,which)->{
                    LinkedHashSet<String> next=new LinkedHashSet<>();
                    for(String did:old){int index=ids.indexOf(did);if(index<0||checked[index])next.add(did);}
                    for(int i=0;i<ids.size();i++)if(checked[i])next.add(ids.get(i));
                    prefs.edit().putString("selected",new JSONArray(next).toString()).apply();render();refresh(true);
                }).show();
        }
        void details(String did){
            JSONObject row=roster.get(did);if(row==null||!unlocked())return;
            try{
                if(detail!=null&&detail.showing()&&detail.did.equals(did)){updateDetail();return;}
                if(detail!=null)detail.close();
                detail=new HonorMijiaServiceCard(ctx,loader,did,row.optString("name","米家设备"),
                    new HonorMijiaServiceCard.Actions(){
                        public void toggle(){JSONObject latest=roster.get(did);if(latest!=null&&latest.optBoolean("online")&&latest.opt("knownPowerState") instanceof Boolean)Panel.this.toggle(did);}
                        public void tune(){tuner(did);}
                        public void set(JSONObject prop,Object value,View control,TextView status,Runnable success){setParameter(did,prop,value,control,status,success);}
                    });
                updateDetail();detail.show();main.post(()->{if(detail!=null&&detail.showing()&&detail.did.equals(did))tuner(did);});
                Xp.log(TAG,"native appliance service card opened");
            }catch(Throwable e){Xp.log(TAG,"native service card unavailable",e);feedback("原生控制面板暂不可用，请重新打开设备中心");}
        }
        void updateDetail(){
            if(detail==null)return;JSONObject row=roster.get(detail.did);if(row==null)return;
            Object power=row.opt("knownPowerState");boolean online=row.optBoolean("online");
            String state=!online?"离线":power instanceof Boolean?((Boolean)power?"已开启":"已关闭"):"状态未知";
            try{detail.controls(row.optString("roomName")+" · "+state,power instanceof Boolean?(Boolean)power:null,online,pending.contains(detail.did),icons.get(row.optString("iconUrl")));}
            catch(Throwable e){Xp.log(TAG,"native service card refresh failed",e);}
        }
        boolean unlocked(){KeyguardManager k=(KeyguardManager)ctx.getSystemService(Context.KEYGUARD_SERVICE);return k!=null&&!k.isKeyguardLocked();}
        void toggle(String did) {
            if(!unlocked()||!pending.add(did))return;
            render(); IO.execute(()->{try{Bundle b=new Bundle();b.putString("did",did);call("toggle_device",did,b);feedback("设备开关已更新");}
                catch(Throwable e){feedback("控制失败："+e.getMessage());}
                finally{main.post(()->{pending.remove(did);if(alive())refresh(false);});}});
        }
        void feedback(String s){main.post(()->{if(alive())Toast.makeText(ctx,s,Toast.LENGTH_LONG).show();});}
        void tuner(String did) {
            if(!unlocked())return;
            if(detail==null||!detail.showing()||!detail.did.equals(did)){details(did);return;}
            final HonorMijiaServiceCard target=detail;
            JSONObject row=roster.get(did);if(row==null||!row.optBoolean("online")||pending.contains(did))return;
            final int request=target.beginRead();
            IO.execute(()->{try{
                Bundle options=new Bundle();options.putString("did",did);options.putBoolean("rich",true);
                Bundle b=call("get_device_tuner",did,options);
                main.post(()->{if(alive())target.received(b,request);});
            }catch(Throwable e){Xp.log(TAG,"tuner read failed: "+e.getClass().getSimpleName());main.post(()->{if(alive())target.failure("读取失败："+e.getMessage(),request);});}});
        }
        void setParameter(String did,JSONObject prop,Object value,View control,TextView status,Runnable success){
            if(!unlocked()||!pending.add(did))return;
            parameterEnabled(control,false);status.setText("正在应用…");
            IO.execute(()->{try{
                Bundle options=new Bundle();options.putString("did",did);options.putInt("siid",prop.optInt("siid",-1));
                if(value==null){options.putInt("aiid",prop.optInt("aiid",-1));call("call_devicespace_action",null,options);}
                else{
                    options.putInt("piid",prop.optInt("piid",-1));
                    if(value instanceof Boolean){options.putString("propType","bool");options.putBoolean("boolValue",(Boolean)value);}
                    else if(value instanceof String&&prop.optString("format").contains("string")){options.putString("propType","string");options.putString("stringValue",(String)value);}
                    else{
                        double number=Double.parseDouble(String.valueOf(value));if(!Double.isFinite(number))throw new IllegalArgumentException("无效参数");
                        options.putBoolean("isFloat",prop.optString("format").contains("float"));options.putString("propType",prop.optString("format").contains("float")?"float":"int");options.putDouble("doubleValue",number);options.putInt("intValue",(int)Math.round(number));
                    }
                    // get_device_tuner's numeric properties use the original ordinary setter.
                    // The separate device-space endpoint has its own authorization and may reject them.
                    boolean numeric=!(value instanceof Boolean)&&!(value instanceof String&&prop.optString("format").contains("string"));
                    String method=numeric?"set_device_prop":"set_devicespace_prop";
                    call(method,null,options);
                    Xp.log(TAG,"property write acknowledged method="+method);
                }
                main.post(()->{pending.remove(did);if(alive()){success.run();parameterEnabled(control,true);refresh(false);}});
            }catch(Throwable e){main.post(()->{pending.remove(did);if(alive()){status.setText("调节失败，正在重新读取…");parameterEnabled(control,false);feedback("调节失败："+e.getMessage());
                    if(detail!=null&&detail.showing()&&detail.did.equals(did))tuner(did);}});}});
        }
        void parameterEnabled(View view,boolean enabled){view.setEnabled(enabled);if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)parameterEnabled(((ViewGroup)view).getChildAt(i),enabled);}
    }
}
