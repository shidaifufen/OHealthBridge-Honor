package dev.ohealth.watchlocal.routingcheck;

import android.app.Instrumentation;
import android.content.*;
import android.os.Bundle;
import java.lang.reflect.*;
import java.util.UUID;
import org.json.JSONObject;
import android.app.Activity;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

/** Exercises the service in a detached fixture and optionally renders an isolated test invitation. */
public final class WatchRoutingCheck extends Instrumentation {
    private boolean preview;
    public void onCreate(Bundle args){super.onCreate(args);preview="true".equals(args.getString("preview"));start();}
    public void onStart(){
        Bundle result=new Bundle();StringBuilder report=new StringBuilder();int[] failures={0};
        runOnMainSync(()->{
            try{
                Context context=getTargetContext();ClassLoader loader=context.getClassLoader();
                Class<?> service=Class.forName("dev.ohealth.watchlocal.WristGestureService",true,loader);
                Object fixture=service.getConstructor().newInstance();
                ContextWrapper guarded=new ContextWrapper(context){
                    public void startActivity(Intent intent){throw new AssertionError("card routing attempted navigation");}
                    public void startActivity(Intent intent,Bundle options){throw new AssertionError("card routing attempted navigation");}
                };
                Method attach=ContextWrapper.class.getDeclaredMethod("attachBaseContext",Context.class);attach.setAccessible(true);attach.invoke(fixture,guarded);
                SharedPreferences prefs=(SharedPreferences)Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                        new Class<?>[]{SharedPreferences.class},(self,method,args)->{
                            switch(method.getName()){
                                case "getBoolean":return "hands_free".equals(args[0])||"enabled".equals(args[0]);
                                case "contains":return false;
                                case "getAll":return java.util.Collections.emptyMap();
                                case "getString":case "getInt":case "getLong":case "getFloat":case "getStringSet":return args[1];
                                case "registerOnSharedPreferenceChangeListener":case "unregisterOnSharedPreferenceChangeListener":return null;
                                default:throw new AssertionError("unexpected preference mutation: "+method.getName());
                            }
                        });
                set(service,fixture,"prefs",prefs);set(service,fixture,"foreground","com.heytap.wearable.healthcenter");
                set(service,fixture,"facePaging",true);
                Method toggle=method(service,"toggleFaceDirection"),card=method(service,"isFaceCard");
                if(!Boolean.TRUE.equals(toggle.invoke(fixture))||!Boolean.TRUE.equals(card.invoke(fixture)))throw new AssertionError("card lost while switching to vertical");
                if(!Boolean.FALSE.equals(get(service,fixture,"facePaging")))throw new AssertionError("vertical mode not selected");
                if(!Boolean.TRUE.equals(toggle.invoke(fixture))||!Boolean.TRUE.equals(get(service,fixture,"facePaging")))throw new AssertionError("horizontal mode not restored in place");
                report.append("PASS card axis toggles in place in both directions; navigation is forbidden\n");
                Class<?> gesture=Class.forName("dev.ohealth.watchlocal.Gesture",true,loader);
                Object pinch=Enum.valueOf((Class)gesture,"PINCH");
                Method bound=method(service,"boundAction",gesture,String.class,String.class);
                if(!Integer.valueOf(16).equals(bound.invoke(fixture,pinch,"apps",".pinch")))throw new AssertionError("missing vertical upward card gesture");
                set(service,fixture,"focusMode",true);
                if(!Integer.valueOf(9).equals(bound.invoke(fixture,pinch,"apps",".pinch")))throw new AssertionError("focused card pinch is not CONFIRM");
                set(service,fixture,"focusMode",false);
                if(!Boolean.FALSE.equals(method(service,"swipeDown").invoke(fixture)))throw new AssertionError("unscrollable card should stay put");
                if(!Boolean.FALSE.equals(method(service,"scrollCard",boolean.class).invoke(fixture,true)))throw new AssertionError("empty card moved");
                report.append("PASS default card pinch scrolls up; focus confirms; unscrollable content stays put\n");
            }catch(Throwable error){failures[0]++;report.append("FAIL ").append(android.util.Log.getStackTraceString(error));}
        });
        if (preview) {
            try {
                checkScroll(report);
                checkCard(report);
            } catch (Throwable error) {
                failures[0]++;
                report.append("FAIL preview ").append(android.util.Log.getStackTraceString(error));
            }
        }
        result.putString("stream",report.toString());finish(failures[0]==0?-1:0,result);
    }

    private Activity showTestList() {
        Context context = getTargetContext();
        return startActivitySync(new Intent().setClassName(context, "dev.ohealth.watchlocal.WristGestureActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void checkScroll(StringBuilder report) throws Exception {
        Activity activity = showTestList();
        try {
            waitForIdleSync();
            ScrollView scroll = (ScrollView) ((ViewGroup)activity.findViewById(android.R.id.content)).getChildAt(0);
            Class<?> direction = Class.forName("dev.ohealth.watchlocal.WristGestureRules$SwipeDirection",
                    true, activity.getClassLoader());
            Object up = method(direction, "page", boolean.class, boolean.class).invoke(null, false, true);
            int height = scroll.getHeight();
            if (height == 0 || !scroll.canScrollVertically(1)) throw new AssertionError("empty test list");
            float start = (Float)method(direction, "start", float.class, float.class).invoke(up, height*.1f, height*.8f);
            float end = (Float)method(direction, "end", float.class, float.class).invoke(up, height*.1f, height*.8f);
            if (end >= start) throw new AssertionError("inverted upward stroke");
            long down = SystemClock.uptimeMillis();
            for (int i = 0; i <= 14; i++) {
                int phase = i == 0 ? MotionEvent.ACTION_DOWN : i == 14 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
                MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), phase,
                        scroll.getWidth()*.5f, start + (end - start)*i/14f, 0);
                runOnMainSync(() -> scroll.dispatchTouchEvent(event));
                event.recycle();
                Thread.sleep(20);
            }
            int offset = scroll.getScrollY();
            if (offset < height/4) throw new AssertionError("did not advance content: " + offset);
            report.append("PASS watch ScrollView y=").append(start).append(" to ").append(end)
                    .append(", content offset=").append(offset).append('\n');
        } finally {
            runOnMainSync(activity::finish);
            waitForIdleSync();
        }
    }

    private void checkShortcuts(Activity call, Class<?> page, String id, StringBuilder report) throws Exception {
        ClassLoader loader = getTargetContext().getClassLoader();
        Class<?> service = Class.forName("dev.ohealth.watchlocal.WristGestureService", true, loader);
        Class<?> gesture = Class.forName("dev.ohealth.watchlocal.Gesture", true, loader);
        Object pinch = Enum.valueOf((Class)gesture, "PINCH");
        Object shake = Enum.valueOf((Class)gesture, "DOUBLE_SHAKE");
        Method route = method(service, "routeCallGesture", gesture);
        Throwable[] errors = {null};
        runOnMainSync(() -> {
            try {
                if (!call.hasWindowFocus() || !id.equals(get(page.getDeclaredField("active").getType(),
                        get(page, null, "active"), "id"))) throw new AssertionError("synthetic card no longer active");
                Object fixture = service.getConstructor().newInstance();
                method(ContextWrapper.class, "attachBaseContext", Context.class).invoke(fixture, getTargetContext());
                SharedPreferences prefs = getTargetContext().getSharedPreferences("gesture_test_only", 0);
                set(service, fixture, "prefs", prefs);
                int[] clicks = {0, 0};
                ((TextView)get(page, call, "answer")).setOnClickListener(v -> clicks[0]++);
                ((TextView)get(page, call, "reject")).setOnClickListener(v -> clicks[1]++);
                prefs.edit().putBoolean("enabled", true).putBoolean("wechat_call_shortcuts", false).apply();
                route.invoke(fixture, pinch);
                route.invoke(fixture, shake);
                if (clicks[0] != 0 || clicks[1] != 0) throw new AssertionError("disabled shortcut fired");
                prefs.edit().putBoolean("wechat_call_shortcuts", true).apply();
                set(service, fixture, "focusMode", true);
                route.invoke(fixture, pinch);
                if (clicks[0] != 1 || clicks[1] != 0) throw new AssertionError("pinch did not answer");
                route.invoke(fixture, shake);
                if (clicks[0] != 1 || clicks[1] != 1) throw new AssertionError("shake did not decline");
                method(page, "busy", boolean.class).invoke(call, true);
                route.invoke(fixture, shake);
                if (clicks[1] != 1) throw new AssertionError("duplicate click while waiting");
                method(page, "busy", boolean.class).invoke(call, false);
                getTargetContext().deleteSharedPreferences("gesture_test_only");
                report.append("PASS call switch off/on, pinch answer, shake reject, busy protection\n");
            } catch (Throwable failure) {
                errors[0] = failure;
            }
        });
        if (errors[0] != null) throw new AssertionError(errors[0]);
    }

    private void checkCard(StringBuilder report) throws Exception {
        Context context = getTargetContext();
        Class<?> receiver = Class.forName("dev.ohealth.watchlocal.WatchHaptics", true, context.getClassLoader());
        Method accept = method(receiver, "accept", Context.class, String.class, String.class);
        Class<?> page = Class.forName("dev.ohealth.watchlocal.WeChatCallActivity", true, context.getClassLoader());
        SharedPreferences nav = context.getSharedPreferences("navigation_haptics", 0);
        java.util.Map<String,?> original = nav.getAll();
        for (String name : new String[]{"模拟来电", ""}) {
            String id = UUID.randomUUID().toString();
            JSONObject message = new JSONObject().put("kind", "call").put("call_id", id)
                    .put("at", System.currentTimeMillis()).put("expires", System.currentTimeMillis() + 12000)
                    .put("call_display_name", name).put("ringing", true);
            try {
                String payload = message.toString();
                java.util.concurrent.FutureTask<Bundle> delivery = new java.util.concurrent.FutureTask<>(
                        () -> (Bundle) accept.invoke(null, context, payload, id));
                new Thread(delivery, "TestIncomingCard").start();
                long until = android.os.SystemClock.uptimeMillis() + 1200;
                Activity shown;
                do {
                    Thread.sleep(40);
                    shown = (Activity) ((java.lang.ref.WeakReference<?>) get(page, null, "current")).get();
                } while ((shown == null || shown.isFinishing() || !shown.getWindow().getDecorView().isAttachedToWindow())
                        && android.os.SystemClock.uptimeMillis() < until);
                waitForIdleSync();
                if (shown == null || shown.isFinishing()) throw new AssertionError("missing call page");
                TextView title = (TextView) get(page, shown, "title");
                String expected = name.isEmpty() ? "微信通话" : name;
                if (!expected.contentEquals(title.getText())) throw new AssertionError("caller not shown");
                for (String field : new String[]{"answer", "reject"}) {
                    TextView button = (TextView) get(page, shown, field);
                    if (button.getVisibility() != android.view.View.VISIBLE || !button.isEnabled() || !button.hasOnClickListeners()
                            || shown.hasWindowFocus() && (!button.isShown() || button.getWidth() == 0))
                        throw new AssertionError("missing control " + field);
                }
                if (!id.equals(get(page.getDeclaredField("active").getType(), get(page, null, "active"), "id")))
                    throw new AssertionError("incorrect call id");
                message.put("ringing", false).put("call_id", UUID.randomUUID().toString());
                accept.invoke(null, context, message.toString(), id);
                waitForIdleSync();
                if (shown.isFinishing()) throw new AssertionError("old withdrawal closed a new call");
                Bundle reply = delivery.get(2, java.util.concurrent.TimeUnit.SECONDS);
                if (!reply.getBoolean("ok")) {
                    if (context.getPackageManager().hasSystemFeature("android.hardware.type.watch"))
                        throw new AssertionError("watch card did not get focus");
                    report.append("Phone preview was covered, negative delivery acknowledgement received\n");
                }
                if (reply.getBoolean("ok") && !name.isEmpty()) {
                    checkShortcuts(shown, page, id, report);
                    Activity cover = showTestList();
                    try {
                        Thread.sleep(400);
                        if (shown.hasWindowFocus()) throw new AssertionError("fixture failed to cover call");
                        Class<?> service = Class.forName("dev.ohealth.watchlocal.WristGestureService",
                                true, context.getClassLoader());
                        Runnable duplicate = (Runnable)get(service, null, "onWeChatDialog");
                        runOnMainSync(duplicate);
                        long deadline = SystemClock.uptimeMillis() + 1500;
                        while (!shown.hasWindowFocus() && SystemClock.uptimeMillis() < deadline) Thread.sleep(40);
                        if (!shown.hasWindowFocus()) throw new AssertionError("call card stayed covered");
                        report.append("PASS focus restored after simulated duplicate dialog callback\n");
                    } finally {
                        runOnMainSync(cover::finish);
                    }
                }
            } finally {
                message.put("ringing", false).put("call_id", id);
                accept.invoke(null, context, message.toString(), id);
                waitForIdleSync();
            }
            if (get(page, null, "active") != null) throw new AssertionError("active call after close");
        }
        if (!original.equals(nav.getAll())) throw new AssertionError("navigation settings changed");
        report.append("PASS named and unnamed cards, both controls, stale and matching withdrawal, navigation settings\n");
    }
    private static Method method(Class<?> type,String name,Class<?>...args)throws Exception{Method m=type.getDeclaredMethod(name,args);m.setAccessible(true);return m;}
    private static void set(Class<?> type,Object target,String name,Object value)throws Exception{Field f=type.getDeclaredField(name);f.setAccessible(true);f.set(target,value);}
    private static Object get(Class<?> type,Object target,String name)throws Exception{Field f=type.getDeclaredField(name);f.setAccessible(true);return f.get(target);}
}
