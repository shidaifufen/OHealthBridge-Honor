package dev.ohealth.bridge.scene;

import android.content.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.*;
import android.os.*;
import android.provider.Settings;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.*;
import java.util.*;
import dev.ohealth.bridge.Config;
import dev.ohealth.bridge.Targets;
import dev.ohealth.bridge.Xp;

/**
 * Publishes actual Android media sessions to the paired watch's native SceneSense service.
 *
 * <p><b>DISABLED in honor.32</b>: class=118 MCU packets with our current SceneWire envelope
 * cause the watch-side musiccontroller to crash immediately after receipt, taking down
 * Health's own SID=8 music channel with it. The correct SceneSense$SceneSyncMessage proto
 * framing must be reverse-engineered from dataengine DEX before re-enabling. Set
 * {@link #ENABLED} back to true once the proto layout is confirmed.
 */
public final class HonorSceneBridge {
    /** Set false to prevent class=118 packets that crash watch musiccontroller. */
    private static final boolean ENABLED = false;
    private static final String TAG = "OHealthBridge.Scene";
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context context;
    private static MediaSessionManager sessions;
    private static MediaController current;
    private static String peer = "", localId = "", lastIcon = "", signature = "";
    private static int scene, sequence;
    private static long lastSent;
    private static String diagnostic = "";
    private static Object listener, registeredApi;
    private static final LinkedHashSet<String> commands = new LinkedHashSet<>();
    private static final MediaController.Callback callback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) { publish(false); }
        @Override public void onMetadataChanged(MediaMetadata metadata) { publish(false); }
        @Override public void onSessionDestroyed() { select(); }
    };
    private static final Runnable tick = new Runnable() { public void run() {
        try { select(); } catch (Exception e) { Xp.log(TAG,"refresh_failed " + e.getClass().getSimpleName()); }
        main.postDelayed(this,5000);
    }};
    private HonorSceneBridge() {}
    public static synchronized void install(Context ctx) {
        if (!ENABLED) { Xp.log(TAG,"scene_bridge_disabled_watch_stability"); return; }
        if (context != null || ctx == null) return;
        context = ctx.getApplicationContext();
        sessions = context.getSystemService(MediaSessionManager.class);
        localId = Settings.Secure.getString(context.getContentResolver(),Settings.Secure.ANDROID_ID);
        if(localId==null || localId.isEmpty()) { context=null; return; }
        main.post(tick);
        try { sessions.addOnActiveSessionsChangedListener(controllers -> select(), component(), main); }
        catch (SecurityException e) { Xp.log(TAG,"media_access_requires_notification_listener"); }
        Xp.log(TAG,"native_scene_bridge_ready");
    }

    // Health 6.13.2 route facts confirmed from live OAF routing logs
    // ("find Olink to OAF route <sid> to urns:[oaf:<Agent>#<urn>#<cmd>]"):
    // SID=1 is wear:devicemanager2, whose McuDeviceManagerAgent carries every MCU-class
    // command (cmd suffixes 5/7/8/35/56/104/106/107/110/132...). The watch-side dataengine
    // demultiplexes by MCU class=118, so scene packets go as MessageEvent(1, 118, bytes).
    private static final int MCU_ROUTE_SID = 1;
    private static final int MCU_SCENE_CMD = 118;

    private static ComponentName component() { return new ComponentName("com.heytap.health","com.heytap.health.watch.commonnotification.HeytapNotificationListenerService"); }
    private static String connectedPeer() {
        if (!Targets.isCurrentConnected()) return "";
        Object id=Xp.callMethod(Targets.managerApi(),"getCurrentConnectId");
        return id instanceof String ? (String)id : "";
    }
    private static void select() {
        if(context==null) return;
        if(!Config.get().enabled || !Config.get().musicControl) { clear(); return; }
        String target=connectedPeer();
        if(!target.equals(peer)) { detach(); peer=target; signature=""; lastIcon=""; commands.clear(); scene=0; }
        if(peer.isEmpty()) return;
        register();
        List<MediaController> list;
        try { list=sessions.getActiveSessions(component()); } catch(SecurityException e) { Xp.log(TAG,"session_access_denied"); return; }
        String status = "sessions="+list.size(); if(!status.equals(diagnostic)){diagnostic=status; Xp.log(TAG,status);}
        MediaController chosen=null;
        for(MediaController c:list) { PlaybackState p=c.getPlaybackState(); if(p!=null && (p.getState()==PlaybackState.STATE_PLAYING || p.getState()==PlaybackState.STATE_BUFFERING)) { chosen=c; break; } }
        if(chosen==null && current!=null) for(MediaController c:list) if(c.getSessionToken().equals(current.getSessionToken())) { PlaybackState p=c.getPlaybackState(); if(p!=null && p.getState()==PlaybackState.STATE_PAUSED) chosen=c; break; }
        if(chosen==null) { clear(); return; }
        if(current==null || !current.getSessionToken().equals(chosen.getSessionToken())) {
            clear(); current=chosen; current.registerCallback(callback,main); signature="";
        }
        publish(false);
    }
    private static void detach() { if(current!=null) current.unregisterCallback(callback); current=null; }
    private static boolean video(String p) { return p.contains("aweme") || p.contains("bilibili") || p.contains("iqiyi") || p.contains("youku") || p.contains("qqlive") || p.contains("kuaishou"); }
    private static void publish(boolean force) {
        if(current==null || peer.isEmpty() || !peer.equals(connectedPeer())) return;
        PlaybackState state=current.getPlaybackState(); if(state==null)return;
        String pkg=current.getPackageName(); scene=video(pkg)?1:3;
        boolean playing=state.getState()==PlaybackState.STATE_PLAYING || state.getState()==PlaybackState.STATE_BUFFERING;
        MediaMetadata metadata=current.getMetadata();
        String title=metadata==null?"":str(metadata.getText(MediaMetadata.METADATA_KEY_TITLE));
        String subtitle=metadata==null?"":str(metadata.getText(MediaMetadata.METADATA_KEY_ARTIST));
        String app=pkg; try { app=context.getPackageManager().getApplicationLabel(context.getPackageManager().getApplicationInfo(pkg,0)).toString(); }catch(Exception ignored){}
        AudioManager audio=context.getSystemService(AudioManager.class);
        int volume=audio.getStreamVolume(AudioManager.STREAM_MUSIC),max=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        long actions=state.getActions(); SceneWire controls=new SceneWire();
        // ctrl_list is packed uint32; encode the packed varints independently of field tags.
        ByteArrayOutputStream ctrl=new ByteArrayOutputStream();
        if((actions&(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PLAY_PAUSE))!=0) ctrl.write(110);
        if((actions&(PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE))!=0) ctrl.write(111);
        if((actions&PlaybackState.ACTION_SKIP_TO_NEXT)!=0) ctrl.write(101);
        if((actions&PlaybackState.ACTION_SKIP_TO_PREVIOUS)!=0) ctrl.write(102);
        ctrl.write(103);
        String key=scene+"|"+pkg+"|"+title+"|"+subtitle+"|"+playing+"|"+volume+"|"+actions;
        long now=SystemClock.elapsedRealtime(); if(!force && key.equals(signature) && now-lastSent<30000)return;
        // Icon delivery must never block the scene payload; retry it on later ticks.
        if(!pkg.equals(lastIcon)) { icon(pkg,app); lastIcon=pkg; }
        SceneWire payload=new SceneWire().text(1,pkg).number(2,1).bytes(3,ctrl.toByteArray()).number(4,playing?1:0);
        if(scene==1) payload.number(5,1).number(6,0).number(7,volume).number(8,max).text(9,app).number(10,1);
        else payload.text(5,title).text(6,subtitle).number(7,metadata==null?0:Math.min(Integer.MAX_VALUE,Math.max(0,metadata.getLong(MediaMetadata.METADATA_KEY_DURATION))))
            .number(8,Math.min(Integer.MAX_VALUE,Math.max(0,state.getPosition()))).number(9,1).number(10,volume).number(11,max).text(12,app).number(13,1);
        if(send(10,scene,payload.build())) { signature=key; lastSent=now; Xp.log(TAG,"scene_sent id="+scene+" playing="+playing); }
    }
    private static String str(CharSequence text) { if(text==null)return ""; String s=text.toString(); return s.substring(0,Math.min(180,s.length())); }
    private static boolean icon(String pkg,String app) {
        try { Drawable d=context.getPackageManager().getApplicationIcon(pkg); Bitmap b=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888); Canvas canvas=new Canvas(b); d.setBounds(0,0,64,64); d.draw(canvas);
            ByteArrayOutputStream png=new ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG,100,png); b.recycle();
            return send(16,scene,new SceneWire().text(1,pkg).text(2,app).number(3,1).bytes(4,png.toByteArray()).build());
        }catch(Exception e) { Xp.log(TAG,"icon_failed"); return false; }
    }
    private static void clear() {
        if(current!=null && !peer.isEmpty()) send(10,scene,new SceneWire().text(1,current.getPackageName()).number(2,0).build());
        detach(); signature=""; scene=0;
    }
    private static boolean send(int type,int sceneId,byte[] payload) {
        if(peer.isEmpty() || !peer.equals(connectedPeer()))return false;
        try {
            byte[] device=new SceneWire().text(1,localId).text(2,peer).number(3,8).number(4,9).text(5,Build.MODEL).build();
            byte[] packet=new SceneWire().number(1,++sequence).bytes(2,device).number(3,type).number(4,sceneId).bytes(5,payload).number(6,1).build();
            Class<?> typeClass=null;
            for(String name:new String[]{"com.oplus.wearable.linkservice.sdk.common.MessageEvent","jt.c","vp.c","ng0.c"}){
                try{typeClass=Xp.findClass(name);break;}catch(Exception ignored){}
            }
            if(typeClass==null){Xp.log(TAG,"MessageEvent_class_not_found");return false;}
            // SID=1 (wear:devicemanager2) carries all MCU-class packets in Health 6.13.2;
            // the watch dataengine demultiplexes by MCU class=118.
            Object event=typeClass.getConstructor(int.class,int.class,byte[].class).newInstance(MCU_ROUTE_SID,MCU_SCENE_CMD,packet);
            try{Xp.callMethod(event,"setCacheOption",16);}catch(Exception ignored){}
            boolean sent=Targets.sendMessageToWatch(event); if(!sent)Xp.log(TAG,"transport_rejected type="+type); return sent;
        }catch(Exception e) { Xp.log(TAG,"send_failed "+e.getClass().getSimpleName()); return false; }
    }
    private static void register() {
        Object api=Targets.primaryMessageApi(); if(api==null || registeredApi==api)return;
        try {
            // Discover the receiver interface across Health generations: any method on the
            // message API taking (int, int, <callback>) where <callback> declares
            // onMessageReceived(String, MessageEvent).
            Method register=null; Class<?> callbackType=null;
            for (Method m:api.getClass().getMethods()) {
                Class<?>[] p=m.getParameterTypes();
                if (p.length!=3 || p[0]!=int.class || p[1]!=int.class || p[2].isPrimitive()) continue;
                for (Method cb:p[2].getMethods()) {
                    Class<?>[] cp=cb.getParameterTypes();
                    if (cb.getName().equals("onMessageReceived") && cp.length==2
                            && cp[0]==String.class && cp[1].getName().endsWith("MessageEvent")) {
                        register=m; callbackType=p[2]; break;
                    }
                }
                if (register!=null) break;
            }
            if (callbackType==null) { Xp.log(TAG,"receiver_interface_not_found"); return; }
            final Method target=register; final Class<?> type=callbackType;
            listener=Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(p,m,a)->{
                if(m.getName().equals("onMessageReceived") && a!=null && a.length==2) {
                    String node=(String)a[0]; Object evt=a[1]; byte[] bytes=(byte[])Xp.callMethod(evt,"getData");
                    if(bytes!=null && bytes.length<=65536) main.post(()->receive(node,bytes));
                } else if(m.getName().equals("hashCode")) return System.identityHashCode(p);
                else if(m.getName().equals("equals")) return p==a[0];
                return null;
            });
            target.setAccessible(true);
            target.invoke(api,MCU_SCENE_CMD,-1,listener);
            registeredApi=api; Xp.log(TAG,"scene_control_receiver_ready");
        }catch(Exception e) { Xp.log(TAG,"receiver_failed "+e.getClass().getSimpleName()); }
    }
    private static void receive(String node,byte[] bytes) {
        if(peer.isEmpty() || !peer.equals(connectedPeer()) || (!peer.equalsIgnoreCase(node) && !"CDI".equals(node)))return;
        try { Map<Integer,Object> frame=SceneWire.read(bytes); int type=SceneWire.n(frame,3), id=SceneWire.n(frame,1);
            String key=node+"|"+type+"|"+id; if(!commands.add(key))return; if(commands.size()>64)commands.remove(commands.iterator().next());
            if(type==12) { send(12,0,new SceneWire().number(1,10).build()); return; }
            if(type==18) { publish(true); return; }
            if(type!=11 || current==null || !Config.get().enabled || !Config.get().musicControl)return;
            Map<Integer,Object> device=SceneWire.read(SceneWire.b(frame,2));
            // The watch echoes the origin's identity; reject a stale/foreign phone target.
            if(!localId.equals(SceneWire.s(device,1)))return;
            Map<Integer,Object> control=SceneWire.read(SceneWire.b(frame,5)); if(SceneWire.n(control,1)!=scene)return;
            int cmd=SceneWire.n(control,2); MediaController.TransportControls transport=current.getTransportControls(); long actions=current.getPlaybackState().getActions();
            switch(cmd) {
                case 110: if((actions&(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PLAY_PAUSE))!=0)transport.play(); break;
                case 111: if((actions&(PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE))!=0)transport.pause(); break;
                case 101: if((actions&PlaybackState.ACTION_SKIP_TO_NEXT)!=0)transport.skipToNext(); break;
                case 102: if((actions&PlaybackState.ACTION_SKIP_TO_PREVIOUS)!=0)transport.skipToPrevious(); break;
                case 103: AudioManager audio=context.getSystemService(AudioManager.class); int volume=SceneWire.n(SceneWire.read(SceneWire.b(control,3)),1);
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC,Math.max(0,Math.min(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),volume)),0); break;
                default:return;
            }
            Xp.log(TAG,"control_applied cmd="+cmd); main.postDelayed(()->publish(true),350);
        }catch(Exception e) { Xp.log(TAG,"control_rejected "+e.getClass().getSimpleName()); }
    }
}
