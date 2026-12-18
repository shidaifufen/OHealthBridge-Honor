package dev.ohealth.watchlocal;

import android.accessibilityservice.AccessibilityService;
import android.content.*;
import android.os.*;
import android.util.Log;
import android.view.accessibility.*;
import java.util.*;

/** Reads Breeno final-result UI and routes explicitly owned commands over authenticated paired Bluetooth. */
public final class LocalVoiceService extends AccessibilityService {
    private static final String BREENO="com.heytap.wearable.breeno", PREFIX=BREENO+":id/";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Map<String,Long> handled=new HashMap<>();
    private String candidate="";
    private boolean enabled;
    private final java.util.concurrent.atomic.AtomicBoolean busy=new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.ExecutorService jobs=java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Runnable recheck = this::inspect;
    private String pending = "";
    private long pendingUntil;
    private static final class Snapshot {String query="";boolean answer;int window;}
    protected void onServiceConnected(){
        enabled=true;
        if (CompanionFeatures.has(this, CompanionFeatures.INSTALL_ENDPOINT)) WatchEndpointSync.start(this);
        if (CompanionFeatures.has(this, CompanionFeatures.NAVIGATION)
                && getSharedPreferences("relay",0).getBoolean("navigation_enabled",true)) {
            try {
                if ("watch".equals(Pairing.load(this).role)) startForegroundService(new Intent(this,RelayService.class));
            } catch (Exception e) { Log.d("WatchLocalVoice","navigation listener waiting for configuration or foreground setup"); }
        }
        Snapshot baseline=snapshot();
        if(baseline!=null)candidate=key(baseline); // Never replay an existing answer on enabling.
        Log.i("WatchLocalVoice","ready: Breeno app launcher and authenticated Mijia relay");
    }
    public void onAccessibilityEvent(AccessibilityEvent event){
        if(!enabled || event.getEventTime()<SystemClock.uptimeMillis()-5000)return;
        inspect();
    }

    private void inspect() {
        if (!enabled) return;
        Snapshot s=snapshot();
        if (s == null || component(s.query) == null && VoiceCommand.parse(s.query) == null) {
            candidate = pending = "";
            main.removeCallbacks(commit);
            main.removeCallbacks(recheck);
            return;
        }
        String next=key(s);
        if (!s.answer) {
            if (!next.equals(pending)) {
                pending = next;
                pendingUntil = SystemClock.uptimeMillis() + 1800;
                Log.d("WatchLocalVoice", "recognized relay prefix; awaiting final answer");
            }
            main.removeCallbacks(recheck);
            long remaining = pendingUntil - SystemClock.uptimeMillis();
            if (remaining > 0) main.postDelayed(recheck, Math.min(140, remaining));
            return;
        }
        main.removeCallbacks(recheck);
        pending = "";
        if(next.equals(candidate))return;
        candidate=next; main.removeCallbacks(commit);main.postDelayed(commit,300);
    }
    private final Runnable commit=()->{
        Snapshot s=snapshot();if(!enabled || s==null || !s.answer || !candidate.equals(key(s)))return;
        String target=component(s.query);VoiceCommand command=VoiceCommand.parse(s.query);if(target==null && command==null)return;
        long now=SystemClock.elapsedRealtime();
        handled.entrySet().removeIf(e->now-e.getValue()>8000);
        if(handled.containsKey(candidate))return;
        if(command!=null){
            if(!busy.compareAndSet(false,true)){
                ResultActivity.publish(this,"上一条米家请求还在处理，请稍后再说。");
                return;
            }
            handled.put(candidate,now);
            final String requestId=java.util.UUID.randomUUID().toString();
            Log.i("WatchLocalVoice", "final voice request mode=" + command.mode);
            performGlobalAction(GLOBAL_ACTION_BACK);
            main.postDelayed(()->{
                if(!enabled){busy.set(false);return;}
                ResultActivity.publish(this,command.mode.equals("execute")?"正在连接手机并执行…":"正在检查匹配，不执行设备指令…");
                jobs.execute(()->{
                    String message;
                    try{org.json.JSONObject result=RelayClient.request(this,command.query,command.mode,requestId);message=result.optString("message","手机未返回结果");Log.i("WatchLocalVoice","relay completed mode="+command.mode+" matched="+result.optBoolean("matched")+" ok="+result.optBoolean("ok"));}
                    catch(RelayClient.NotSubmittedException e){message="指令尚未提交，请检查手机蓝牙转接、配对和后台运行。";Log.w("WatchLocalVoice","relay not submitted");}
                    catch(Exception e){message="未收到手机执行结果。若是控制指令，请先核对设备状态再重说。";Log.w("WatchLocalVoice","relay ended: "+e.getClass().getSimpleName());}
                    ResultActivity.publish(this,message);busy.set(false);
                });
            },120);
            return;
        }
        handled.put(candidate,now);
        // Explicit safe activity: MiioGhostActivity's launcher can toggle a bound device.
        Intent intent=new Intent().setComponent(ComponentName.unflattenFromString(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        performGlobalAction(GLOBAL_ACTION_BACK);
        main.postDelayed(()->{if(enabled)try{startActivity(intent);Log.i("WatchLocalVoice","opened "+target);}catch(RuntimeException e){Log.w("WatchLocalVoice","launch failed "+e.getClass().getSimpleName());}},120);
    };
    static String component(String raw){
        if(raw==null || raw.length()>64)return null;
        String q=raw.replaceAll("[\\s，。！？,.!?]","");
        if(q.equals("打开米窝")||q.equals("启动米窝"))return "com.byun.miio.watch/.MainActivity";
        if(q.equals("打开米窝设置")||q.equals("打开米窝管理设备"))return "com.byun.miio.watch/.ConfigActivity";
        if(q.equals("打开微思应用商店")||q.equals("打开微思商店")||q.equals("启动微思应用商店"))return "com.qx.wysappmarket/.presentation.MainActivity";
        return null;
    }
    private static String key(Snapshot s){return s.window+"|"+s.query;}
    private Snapshot snapshot(){
        try{
            AccessibilityNodeInfo active = getRootInActiveWindow();
            if (active != null) try {
                Snapshot current = readAssistant(active);
                if (current != null) return current;
            } finally { active.recycle(); }
            // The assistant can become active before the firmware marks it focused.
            for(AccessibilityWindowInfo window:getWindows()){
                if(!window.isFocused() && !window.isActive())continue;
                AccessibilityNodeInfo root=window.getRoot();if(root==null)continue;
                try{
                    Snapshot current = readAssistant(root);
                    if (current != null) return current;
                }finally{root.recycle();}
            }
        }catch(RuntimeException e){Log.w("WatchLocalVoice","window temporarily unavailable");}
        return null;
    }
    private Snapshot readAssistant(AccessibilityNodeInfo root) {
        if (!BREENO.contentEquals(root.getPackageName())) return null;
        Snapshot result = null;
        for (AccessibilityNodeInfo list : root.findAccessibilityNodeInfosByViewId(PREFIX + "speech_recycler_view")) {
            try {
                if (list.isVisibleToUser()) {
                    Snapshot row = new Snapshot();
                    row.window = root.getWindowId();
                    scan(list, row, 0);
                    if (!row.query.isEmpty()) result = row;
                }
            } finally { list.recycle(); }
        }
        return result;
    }
    private void scan(AccessibilityNodeInfo node,Snapshot s,int depth){
        if(depth>14 || !node.isVisibleToUser())return;
        String id=node.getViewIdResourceName();
        if((PREFIX+"item_query_tv").equals(id)){s.query=node.getText()==null?"":node.getText().toString();s.answer=false;}
        // The current answer row appears only after ASR transitions to THINKING.
        if((PREFIX+"answer_item_root").equals(id) && !s.query.isEmpty())s.answer=true;
        for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo child=node.getChild(i);if(child!=null)try{scan(child,s,depth+1);}finally{child.recycle();}}
    }
    public void onInterrupt(){main.removeCallbacks(commit);main.removeCallbacks(recheck);candidate=pending="";}
    public boolean onUnbind(Intent i){enabled=false;onInterrupt();return super.onUnbind(i);}
}
