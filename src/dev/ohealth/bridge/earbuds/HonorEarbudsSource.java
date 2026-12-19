package dev.ohealth.bridge.earbuds;
import android.content.*;
import android.media.AudioManager;
import android.net.Uri;
import android.os.*;
import java.lang.reflect.*;
import java.util.*;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Reads and controls Honor's existing AirPods manager; creates no Bluetooth socket/client. */
public final class HonorEarbudsSource {
    public static final String PACKAGE="com.hihonor.audioaccessorymanager", ACTION="dev.ohealth.bridge.action.EARBUDS";
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final Map<String,Object> managers=new HashMap<>();
    private static final Map<String,byte[]> artwork=new HashMap<>();
    private static Context context;private static long lastRequest;
    private static final java.util.Set<String> disconnected=new java.util.HashSet<>();
    private static String reconnectTarget;private static int reconnectMode;private static long reconnectDeadline,lastQuery;
    private static ClassLoader backendLoader;
    private static void linkStatus(String target,boolean connecting,String message){
        try{Bundle b=new Bundle();b.putString("target",target);b.putBoolean("connecting",connecting);b.putString("message",message);
            context.getContentResolver().call(Uri.parse("content://dev.ohealth.bridge.earbuds"),"link_status",null,b);
        }catch(Exception ignored){}
    }
    private static void reconnect(String target,int mode,ClassLoader cl)throws Exception{
        AudioManager audio=context.getSystemService(AudioManager.class);
        if(audio!=null&&audio.getMode()!=AudioManager.MODE_NORMAL){
            linkStatus(target,false,"通话期间请通过系统切换音频");return;
        }
        android.bluetooth.BluetoothAdapter adapter=android.bluetooth.BluetoothAdapter.getDefaultAdapter();
        if(adapter==null||!adapter.isEnabled()){linkStatus(target,false,"请先开启蓝牙");return;}
        android.bluetooth.BluetoothDevice device=adapter.getRemoteDevice(target);
        if(device.getBondState()!=android.bluetooth.BluetoothDevice.BOND_BONDED){linkStatus(target,false,"请先在系统中配对耳机");return;}
        reconnectMode=mode;backendLoader=cl;
        if(target.equals(reconnectTarget))return;
        reconnectTarget=target;reconnectDeadline=SystemClock.elapsedRealtime()+20_000;
        linkStatus(target,true,"正在连接");
        Class<?> helper=Class.forName("u0.d",false,cl);Object nativeConnection=helper.getMethod("o").invoke(null);
        try{
            helper.getMethod("u",Context.class,String.class).invoke(nativeConnection,context,target);
            MAIN.postDelayed(HonorEarbudsSource::finishReconnect,700);
        }catch(Exception failure){reconnectTarget=null;linkStatus(target,false,"系统耳机连接接口不可用");throw failure;}
    }
    private static void finishReconnect(){
        String target=reconnectTarget;if(target==null)return;
        try{
            Class<?> connector=Class.forName("u0.d",false,backendLoader);Object connection=connector.getMethod("o").invoke(null);
            android.bluetooth.BluetoothDevice remote=android.bluetooth.BluetoothAdapter.getDefaultAdapter().getRemoteDevice(target);
            boolean systemConnected=Boolean.TRUE.equals(connector.getMethod("q",android.bluetooth.BluetoothDevice.class).invoke(connection,remote));
            if(!systemConnected){retryReconnect(target);return;}
            Object nativeHelper=Class.forName("b2.a",false,backendLoader).getMethod("g",String.class).invoke(null,target);
            if(nativeHelper!=null&&Integer.valueOf(1).equals(Xp.callMethod(nativeHelper,"i"))&&!disconnected.contains(target)){
                remember(nativeHelper);
                long now=SystemClock.elapsedRealtime();if(now-lastQuery>2500){lastQuery=now;Xp.callMethod(nativeHelper,"Y");}
                Class<?> modeClass=Class.forName("y1.b",false,backendLoader),enumClass=Class.forName("y1.b$a",false,backendLoader);
                Object choice=enumClass.getMethod("fromIndex",int.class).invoke(null,reconnectMode);
                if(!Boolean.TRUE.equals(Xp.callMethod(nativeHelper,"o",choice))){
                    if(SystemClock.elapsedRealtime()<reconnectDeadline){MAIN.postDelayed(HonorEarbudsSource::finishReconnect,700);return;}
                    linkStatus(target,false,"连接成功，请佩戴耳机后切换模式");reconnectTarget=null;return;
                }
                Object command=modeClass.getConstructor().newInstance();Xp.callMethod(command,"e",reconnectMode);
                nativeHelper.getClass().getMethod("C",modeClass,Class.forName("d3.f",false,backendLoader)).invoke(nativeHelper,command,null);
                reconnectTarget=null;linkStatus(target,false,"");MAIN.postDelayed(()->publish(nativeHelper),500);
                Xp.log("OHealthBridge.Earbuds","reconnected_mode_dispatched");return;
            }
        }catch(Exception ignored){}
        retryReconnect(target);
    }
    private static void retryReconnect(String target){
        if(!target.equals(reconnectTarget))return;
        if(SystemClock.elapsedRealtime()<reconnectDeadline)MAIN.postDelayed(HonorEarbudsSource::finishReconnect,700);
        else{reconnectTarget=null;linkStatus(target,false,"连接超时，请检查耳机是否可连接");}
    }
    public static void install(XposedInterface xp,ClassLoader loader){
        try{
            Class<?> profileCallback=Class.forName("u0.d$a",false,loader);
            xp.hook(profileCallback.getDeclaredMethod("onServiceConnected",int.class,android.bluetooth.BluetoothProfile.class)).intercept(chain->{
                Object result=chain.proceed();String target=reconnectTarget;
                if(target==null||context==null||SystemClock.elapsedRealtime()>reconnectDeadline)return result;
                AudioManager audio=context.getSystemService(AudioManager.class);if(audio!=null&&audio.getMode()!=AudioManager.MODE_NORMAL)return result;
                // This recovery is for missing media audio only. Re-requesting HFP can
                // compete with the watch/VoIP route; the system owns headset routing.
                if(!Integer.valueOf(android.bluetooth.BluetoothProfile.A2DP).equals(chain.getArg(0)))return result;
                android.bluetooth.BluetoothProfile profile=(android.bluetooth.BluetoothProfile)chain.getArg(1);
                android.bluetooth.BluetoothDevice remote=android.bluetooth.BluetoothAdapter.getDefaultAdapter().getRemoteDevice(target);
                // Honor's callback exits on any ACL link, even when the audio profiles are still disconnected.
                if(profile.getConnectionState(remote)==android.bluetooth.BluetoothProfile.STATE_DISCONNECTED){
                    try{Method connect=profile.getClass().getMethod("connect",android.bluetooth.BluetoothDevice.class);connect.invoke(profile,remote);Xp.log("OHealthBridge.Earbuds","requested_missing_audio_profile "+chain.getArg(0));}catch(Exception e){Xp.log("OHealthBridge.Earbuds","profile_request_failed "+e.getClass().getSimpleName());}
                }
                MAIN.post(HonorEarbudsSource::finishReconnect);return result;
            });
            Class<?> type=Class.forName("f2.c",false,loader),base=Class.forName("e2.f",false,loader);
            for(Constructor<?> c:type.getDeclaredConstructors())xp.hook(c).intercept(chain->{Object r=chain.proceed();Object m=chain.getThisObject();context=((Context)chain.getArg(0)).getApplicationContext();register(context,loader);remember(m);return r;});
            for(Method m:base.getDeclaredMethods())if(Arrays.asList("t","u","v","w","y").contains(m.getName()))
                xp.hook(m).intercept(chain->{Object r=chain.proceed();if(type.isInstance(chain.getThisObject()))remember(chain.getThisObject());return r;});
            Class<?> app=Class.forName("com.hihonor.audioaccessorymanager.MyApplication",false,loader);
            xp.hook(app.getDeclaredMethod("onCreate")).intercept(chain->{Object r=chain.proceed();context=(Context)chain.getThisObject();register(context,loader);return r;});
            xp.hook(android.app.Activity.class.getDeclaredMethod("onPostResume")).intercept(chain->{
                Object r=chain.proceed();android.app.Activity a=(android.app.Activity)chain.getThisObject();
                if(a.getClass().getName().equals("com.hihonor.earphone.homepage.EarphoneDetailsActivity"))
                    MAIN.postDelayed(()->captureArtwork(a),1500);
                return r;
            });
            Xp.log("OHealthBridge.Earbuds","native_manager_hooks_ready");
        }catch(Throwable e){Xp.log("OHealthBridge.Earbuds","native_interface_unavailable "+e.getClass().getSimpleName());}
    }
    private static boolean registered;
    private static synchronized void register(Context ctx,ClassLoader cl){if(registered)return;registered=true;
        IntentFilter bluetooth=new IntentFilter(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED);bluetooth.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED);
        ctx.registerReceiver(new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
            android.bluetooth.BluetoothDevice device=i.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE);if(device==null)return;
            String address=device.getAddress();if(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(i.getAction()))disconnected.add(address);else disconnected.remove(address);
            Object manager=managers.get(address);if(manager!=null)publish(manager);
            if(address.equals(reconnectTarget)&&android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED.equals(i.getAction()))MAIN.post(HonorEarbudsSource::finishReconnect);
        }},bluetooth,Context.RECEIVER_EXPORTED);
        ctx.registerReceiver(new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
            try{
                if(!"dev.ohealth.bridge".equals(getSentFromPackage())||getSentFromUid()!=c.getPackageManager().getPackageUid("dev.ohealth.bridge",0)){Xp.log("OHealthBridge.Earbuds","request_sender_rejected");return;}
                long at=i.getLongExtra("at",0),age=SystemClock.elapsedRealtime()-at;if(age<0||age>10000||at<=lastRequest)return;lastRequest=at;
                Object existing=Xp.getStaticObjectField(Class.forName("b2.a",false,cl),"c");
                if(existing instanceof Map)for(Object m:((Map<?,?>)existing).values())if(m.getClass().getName().equals("f2.c"))remember(m);
                String mac=i.getStringExtra("target"),op=i.getStringExtra("op");Object manager=managers.get(mac);
                if("probe".equals(op)){context.getContentResolver().call(Uri.parse("content://dev.ohealth.bridge.earbuds"),"ready",null,Bundle.EMPTY);return;}
                if("refresh".equals(op)){for(Object m:managers.values())publish(m);return;}
                if(manager==null||disconnected.contains(mac)||!Integer.valueOf(1).equals(Xp.callMethod(manager,"i"))){
                    if("mode".equals(op)&&i.getBooleanExtra("reconnect",false)){
                        int desired=i.getIntExtra("mode",-1);if(desired>=0&&desired<4)reconnect(mac,desired,cl);
                    }else Xp.log("OHealthBridge.Earbuds","request_device_unavailable");return;
                }
                if("mode".equals(op)){
                    int mode=i.getIntExtra("mode",-1);if(mode<0||mode>3)return;
                    Class<?> modeType=Class.forName("y1.b$a",false,cl);Object choice=modeType.getMethod("fromIndex",int.class).invoke(null,mode);
                    if(!Boolean.TRUE.equals(Xp.callMethod(manager,"o",choice))){Xp.log("OHealthBridge.Earbuds","request_mode_not_available");return;}
                    Object value=Class.forName("y1.b",false,cl).getConstructor().newInstance();Xp.callMethod(value,"e",mode);
                    manager.getClass().getMethod("C",value.getClass(),Class.forName("d3.f",false,cl)).invoke(manager,value,null);
                }else if("ear_detection".equals(op)||"dialogue_awareness".equals(op)){
                    int v=i.getIntExtra("value",-1);if(v!=0&&v!=1)return;manager.getClass().getMethod("D",String.class,int.class).invoke(manager,op,v);
                }
                Xp.log("OHealthBridge.Earbuds","request_dispatched op="+op);
                MAIN.postDelayed(()->publish(manager),500);
            }catch(Throwable e){Xp.log("OHealthBridge.Earbuds","request_rejected "+e.getClass().getSimpleName());}
        }},new IntentFilter(ACTION),Context.RECEIVER_EXPORTED);
    }
    private static void captureArtwork(android.app.Activity a){
        if(a.isDestroyed())return;
        try{
            int id=a.getResources().getIdentifier("device_image","id",PACKAGE);
            android.widget.ImageView image=a.findViewById(id);if(image==null||image.getDrawable()==null)return;
            String mac=String.valueOf(Xp.getObjectField(a,"y"));if(!managers.containsKey(mac))return;
            android.graphics.drawable.Drawable drawable=image.getDrawable();
            int width=160,height=120;android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(width,height,android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas=new android.graphics.Canvas(bitmap);
            int iw=Math.max(1,drawable.getIntrinsicWidth()),ih=Math.max(1,drawable.getIntrinsicHeight());float scale=Math.min(width/(float)iw,height/(float)ih);
            int w=Math.round(iw*scale),h=Math.round(ih*scale);android.graphics.Rect old=new android.graphics.Rect(drawable.getBounds());
            drawable.setBounds((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2);drawable.draw(canvas);drawable.setBounds(old);
            java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);bitmap.recycle();
            if(out.size()<65536){artwork.put(mac,out.toByteArray());publish(managers.get(mac));}
        }catch(Exception e){Xp.log("OHealthBridge.Earbuds","artwork_unavailable");}
    }
    private static void remember(Object m){Object info=Xp.getObjectField(m,"b");Object mac=Xp.callMethod(info,"d");if(mac instanceof String){managers.put((String)mac,m);publish(m);}}
    private static void publish(Object m){if(context==null)return;try{
        Object info=Xp.getObjectField(m,"b");String mac=String.valueOf(Xp.callMethod(info,"d"));
        Bundle state=new Bundle();state.putString("target",mac);state.putString("model",String.valueOf(Xp.callMethod(info,"e")));
        if(artwork.containsKey(mac))state.putByteArray("artwork",artwork.get(mac));
        String name=String.valueOf(Xp.callMethod(info,"a"));
        if(name.trim().isEmpty()||"null".equals(name)){try{name=android.bluetooth.BluetoothAdapter.getDefaultAdapter().getRemoteDevice(mac).getName();}catch(Exception ignored){}}
        state.putString("name",name==null||name.trim().isEmpty()?"AirPods":name);
        Class<?> helper=Class.forName("u0.d",false,m.getClass().getClassLoader());Object nativeConnection=helper.getMethod("o").invoke(null);
        android.bluetooth.BluetoothDevice remote=android.bluetooth.BluetoothAdapter.getDefaultAdapter().getRemoteDevice(mac);
        boolean linked=Boolean.TRUE.equals(helper.getMethod("q",android.bluetooth.BluetoothDevice.class).invoke(nativeConnection,remote));
        state.putBoolean("connected",linked&&!disconnected.contains(mac)&&Integer.valueOf(1).equals(Xp.callMethod(m,"i")));
        Object battery=Xp.callMethod(m,"h"),values=Xp.callMethod(battery,"a");if(values instanceof int[])state.putIntArray("battery",(int[])values);
        Object charging=Xp.callMethod(battery,"b");if(charging instanceof int[])state.putIntArray("charging",(int[])charging);
        Object noise=Xp.callMethod(m,"j"),mode=Xp.callMethod(noise,"b");Object index=Xp.callMethod(mode,"getIndex");if(index instanceof Number)state.putInt("mode",((Number)index).intValue());
        int mask=0;Class<?> modeClass=Class.forName("y1.b$a",false,m.getClass().getClassLoader());
        for(int modeIndex=0;modeIndex<4;modeIndex++){Object candidate=modeClass.getMethod("fromIndex",int.class).invoke(null,modeIndex);if(Boolean.TRUE.equals(Xp.callMethod(m,"o",candidate)))mask|=1<<modeIndex;}
        state.putInt("mode_mask",mask);
        for(String key:new String[]{"ear_detection","dialogue_awareness"}){Object v=Xp.callMethod(m,"k",key);if(v instanceof Number)state.putInt(key,((Number)v).intValue());}
        context.getContentResolver().call(Uri.parse("content://dev.ohealth.bridge.earbuds"),"state",null,state);
    }catch(Throwable e){Xp.log("OHealthBridge.Earbuds","state_publish_failed "+e.getClass().getSimpleName());}}
}
