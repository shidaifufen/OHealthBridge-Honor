package dev.ohealth.bridge.rendercheck;

import android.app.Instrumentation;
import android.app.BroadcastOptions;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import android.widget.RemoteViews;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Real RemoteViews parcel/apply checks; optional signed, network-free call transport simulation. */
public final class RenderCheck extends Instrumentation {
    private final StringBuilder report=new StringBuilder();
    private int failures;
    private boolean calls;
    private boolean watchButtons;
    private boolean deliveryTests;
    public void onCreate(Bundle args){
        super.onCreate(args);
        calls = "true".equals(args.getString("calls"));
        watchButtons = "true".equals(args.getString("watchButtons"));
        deliveryTests = "true".equals(args.getString("deliveryTests"));
        start();
    }
    public void onStart(){
        runOnMainSync(()->{
            try {
                Context c=getTargetContext();
                Class<?> widget=Class.forName("dev.ohealth.bridge.earbuds.EarbudsWidget",true,c.getClassLoader());
                Method render=widget.getDeclaredMethod("view",Context.class,boolean.class,boolean.class,String.class);
                render.setAccessible(true);
                for(String layout:new String[]{"earbuds_widget","earbuds_widget_wide","earbuds_widget_square",
                        "earbuds_widget_strip","earbuds_widget_tiny","earbuds_collapsed"}){
                    try{apply(c,(RemoteViews)render.invoke(null,c,layout.equals("earbuds_collapsed"),true,layout));
                        report.append("PASS ").append(layout).append('\n');}
                    catch(Throwable error){fail(layout,error);}
                }
                AppWidgetManager manager=c.getSystemService(AppWidgetManager.class);
                Class<?> responsive=Class.forName("dev.ohealth.bridge.widget.ResponsiveWidget",true,c.getClassLoader());
                Class<?> factory=Class.forName("dev.ohealth.bridge.widget.ResponsiveWidget$Factory",true,c.getClassLoader());
                Method pick=responsive.getDeclaredMethod("earbudLayout",float.class,float.class);
                Object proxy=java.lang.reflect.Proxy.newProxyInstance(factory.getClassLoader(),new Class<?>[]{factory},
                        (self,method,args)->render.invoke(null,c,false,true,(String)pick.invoke(null,args[0],args[1])));
                for(int id:manager.getAppWidgetIds(new ComponentName(c,widget))){
                    Bundle options=manager.getAppWidgetOptions(id);
                    RemoteViews views=(RemoteViews)responsive.getMethod("render",Context.class,Bundle.class,factory).invoke(null,c,options,proxy);
                    apply(c,views);manager.updateAppWidget(id,views);
                    report.append("PASS launcher options #").append(id).append(' ').append(options).append('\n');
                }
            }catch(Throwable error){fail("render setup",error);}
        });
        if(calls){
            checkCaller();
            rejectUncontrollableCall();
            simulateCall(true, false);
            simulateCall(false, false);
            if (deliveryTests && !watchButtons) simulateCall(false, true);
        }
        Bundle out=new Bundle();out.putString("stream",report.toString());finish(failures==0?-1:0,out);
    }
    private void apply(Context context,RemoteViews views){
        Parcel parcel=Parcel.obtain();
        try{views.writeToParcel(parcel,0);parcel.setDataPosition(0);RemoteViews.CREATOR.createFromParcel(parcel).apply(context,null);}
        finally{parcel.recycle();}
    }
    private void checkCaller() {
        runOnMainSync(() -> {
            try {
                Context c = getTargetContext();
                Class<?> parser = Class.forName("dev.ohealth.bridge.wechat.WeChatInvitation", true, c.getClassLoader());
                Method read = parser.getDeclaredMethod("caller", Context.class, android.app.Notification.class);
                read.setAccessible(true);
                android.app.Notification note = new android.app.Notification();
                if (!"微信通话".equals(read.invoke(null, c, note))) throw new AssertionError("missing fallback");
                note.contentView = new RemoteViews("com.tencent.mm", 0x7f0e1d9d);
                note.contentView.setTextViewText(0x7f0a4e12, "模拟来电");
                if (!"模拟来电".equals(read.invoke(null, c, note))) throw new AssertionError("name missing from #41");
                note.contentView.setTextViewText(0x7f0a4e12, "000000000000");
                if (!"微信通话".equals(read.invoke(null, c, note))) throw new AssertionError("number leaked");
                report.append("PASS WeChat #41 layout name and missing/placeholder fallback\n");
            } catch (Throwable error) { fail("WeChat caller",error); }
        });
    }
    private void simulateCall(boolean answer, boolean recoverSnapshot){
        try{
            Context c=getTargetContext();
            CountDownLatch ready=new CountDownLatch(1),executed=new CountDownLatch(1),stale=new CountDownLatch(1);
            AtomicInteger phase=new AtomicInteger(),action=new AtomicInteger(),staleCode=new AtomicInteger();
            java.util.concurrent.atomic.AtomicReference<String> invitation = new java.util.concurrent.atomic.AtomicReference<>();
            ResultReceiver callback=new ResultReceiver(new Handler(Looper.getMainLooper())){
                protected void onReceiveResult(int code,Bundle data){
                    if(code==1||code==-1){if(code==1)invitation.set(data.getString("call_id"));phase.set(code);ready.countDown();}
                    else{action.set(code);executed.countDown();}
                }
            };
            c.sendBroadcast(new Intent("dev.ohealth.bridge.WECHAT_CONTROL_SELFTEST").setPackage("com.tencent.mm")
                    .putExtra("simulate_missing_inbox", deliveryTests && !answer)
                    .putExtra("named", watchButtons || answer)
                    .putExtra("at",SystemClock.elapsedRealtime()).putExtra("reply",portable(callback)),null,
                    BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
            if(!ready.await(3,TimeUnit.SECONDS)||phase.get()!=1)throw new AssertionError("patched WeChat simulation unavailable (or real call active)");
            if (recoverSnapshot) {
                Class<?> receiver = Class.forName("dev.ohealth.bridge.wechat.WeChatCallStateReceiver", true, c.getClassLoader());
                Method check = receiver.getDeclaredMethod("checkInvitation", Context.class);
                check.setAccessible(true);
                check.invoke(null, c);
            }
            ResultReceiver invalidReply=new ResultReceiver(new Handler(Looper.getMainLooper())){
                protected void onReceiveResult(int code,Bundle data){staleCode.set(code);stale.countDown();}
            };
            c.sendBroadcast(new Intent("dev.ohealth.bridge.WECHAT_CALL_CONTROL").setPackage("com.tencent.mm")
                    .putExtra("call_id",java.util.UUID.randomUUID().toString()).putExtra("accept",answer)
                    .putExtra("control_result",portable(invalidReply)));
            if(!stale.await(2,TimeUnit.SECONDS)||staleCode.get()!=-1)throw new AssertionError("stale call ID was not rejected");
            Thread.sleep(deliveryTests ? 1800 : 700);
            Bundle query=new Bundle();query.putBoolean("answer",answer);
            Uri relay = Uri.parse("content://dev.ohealth.watchlocal.relay");
            query.putString("call_id", java.util.UUID.randomUUID().toString());
            if (c.getContentResolver().call(relay, "call_control", null, query).getBoolean("ok"))
                throw new AssertionError("stale watch request accepted");
            query.putString("call_id", invitation.get());
            if (!watchButtons) {
                Bundle response = c.getContentResolver().call(relay, "call_control", null, query);
                if (response == null || !response.getBoolean("ok")) throw new AssertionError("control rejected");
            }
            if(!executed.await(watchButtons ? 15 : 2,TimeUnit.SECONDS)
                    ||action.get()!=(answer?2:3))throw new AssertionError("control acknowledgement missing");
            Thread.sleep(300);
            Bundle repeated=c.getContentResolver().call(Uri.parse("content://dev.ohealth.watchlocal.relay"),"call_control",null,query);
            if(repeated!=null&&repeated.getBoolean("ok"))throw new AssertionError("ended call accepted a second control");
            if (deliveryTests) {
                Bundle late = new Bundle();
                late.putString("call_id", invitation.get());
                late.putLong("call_expires", SystemClock.elapsedRealtime() + 3000);
                late.putBoolean("direct", true);
                late.putBoolean("ringing", true);
                c.getContentResolver().call(relay, "call_state", null, late);
                Thread.sleep(200);
                if (c.getContentResolver().call(relay, "call_control", null, query).getBoolean("ok"))
                    throw new AssertionError("late invitation revived");
            }
            if (recoverSnapshot) report.append("Snapshot requested. ");
            report.append(watchButtons ? "PASS watch button " : "PASS simulated ").append(answer?"answer":"decline")
                    .append(" + stale ID + ended-call rejection (no network)\n");
            Thread.sleep(500);
        }catch(Throwable error){fail(answer?"simulated answer":"simulated decline",error);}
    }
    private void rejectUncontrollableCall(){
        try{
            Context c=getTargetContext();Bundle call=new Bundle();
            call.putString("call_id",java.util.UUID.randomUUID().toString());
            call.putLong("call_expires",SystemClock.elapsedRealtime()+5000);
            call.putBoolean("ringing",true);call.putBoolean("direct",false);
            Bundle out=c.getContentResolver().call(Uri.parse("content://dev.ohealth.watchlocal.relay"),"call_state",null,call);
            if(out==null||out.getBoolean("ok")||!"call_controls_unavailable".equals(out.getString("error")))
                throw new AssertionError("uncontrollable invitation was not rejected before Telecom");
            report.append("PASS invitation with no controls rejected before Telecom\n");
        }catch(Throwable error){fail("no-controls invitation",error);}
    }
    private void fail(String name,Throwable error){failures++;report.append("FAIL ").append(name).append(':')
            .append(android.util.Log.getStackTraceString(error)).append('\n');}
    private static ResultReceiver portable(ResultReceiver receiver){
        Parcel parcel=Parcel.obtain();
        try{receiver.writeToParcel(parcel,0);parcel.setDataPosition(0);return ResultReceiver.CREATOR.createFromParcel(parcel);}
        finally{parcel.recycle();}
    }
}
