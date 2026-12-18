package dev.ohealth.watchlocal;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Low-power MCU wrist state, preferred over stale low-latency sensor snapshots. */
final class WristWearMonitor {
 interface Listener { void changed(boolean worn); }
 private static final String TAG="WatchWristGesture";
 private Object manager,callback;
 private Method unregister;
 boolean start(Context context,Listener listener){
  if(manager!=null)return true;
  try{
   Class<?> type=Class.forName("android.app.wear.McuManager");
   Class<?> api=Class.forName("android.app.wear.callbacks.WristDetectionCallback");
   type.getMethod("GlobalInit",Context.class,int.class).invoke(null,context.getApplicationContext(),1);
   Object instance=type.getMethod("getInstance").invoke(null);
   if(instance==null)return false;
   Handler main=new Handler(Looper.getMainLooper());
   Object proxy=Proxy.newProxyInstance(api.getClassLoader(),new Class<?>[]{api},(self,method,args)->{
    if("onWristDetectionResultResponse".equals(method.getName())&&args!=null&&args.length==1){
     int value=((Number)args[0]).intValue();
     main.post(()->listener.changed(value!=0));
    }else if("hashCode".equals(method.getName()))return System.identityHashCode(self);
    else if("equals".equals(method.getName()))return args!=null&&self==args[0];
    else if("toString".equals(method.getName()))return TAG+"WearState";
    return null;
   });
   Method register=type.getMethod("registerWristDetectionCallback",api);
   Method release=type.getMethod("unregisterWristDetectionCallback",api);
   if(!Boolean.TRUE.equals(register.invoke(instance,proxy)))return false;
   manager=instance;callback=proxy;unregister=release;
   type.getMethod("requestWristDetectionResult").invoke(instance);
   Log.i(TAG,"MCU wrist-state listener registered");
   return true;
  }catch(Throwable failure){Log.w(TAG,"MCU wrist-state listener unavailable "+failure.getClass().getSimpleName());return false;}
 }
 void stop(){
  if(manager==null)return;
  try{unregister.invoke(manager,callback);}
  catch(Throwable failure){Log.w(TAG,"MCU wrist-state listener close failed");}
  finally{manager=callback=null;unregister=null;}
 }
}
