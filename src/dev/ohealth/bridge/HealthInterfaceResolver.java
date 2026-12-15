package dev.ohealth.bridge;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.*;
import org.luckypray.dexkit.query.matchers.*;
import org.luckypray.dexkit.result.*;

/** Version-stamped discovery of critical Health interfaces. No vendor method is invoked to probe it. */
public final class HealthInterfaceResolver {
    private static final Map<String,String> resolved=new HashMap<>();
    private static boolean scanned;
    private static final String PREFIX="OHealthBridge.Resolve";
    private static synchronized void ensure(){
        if(scanned)return;
        ApplicationInfo info=null;
        try{
            Object application=Xp.callStaticMethod(Class.forName("android.app.ActivityThread"),"currentApplication");
            if(application instanceof Context)info=((Context)application).getApplicationInfo();
            if(info==null){Object thread=Xp.callStaticMethod(Class.forName("android.app.ActivityThread"),"currentActivityThread");Object bound=Xp.getObjectField(thread,"mBoundApplication");info=(ApplicationInfo)Xp.getObjectField(bound,"appInfo");}
        }catch(Throwable ignored){}
        if(info==null||!"com.heytap.health".equals(info.packageName))return;
        scanned=true;File apk=new File(info.sourceDir),cache=new File(info.dataDir,"files/ohealth-adaptive-interfaces-v1.properties");
        String stamp="2:"+apk.lastModified()+":"+apk.length();
        cache.getParentFile().mkdirs();
        try(RandomAccessFile guard=new RandomAccessFile(cache.getPath()+".lock","rw");
            java.nio.channels.FileLock lock=guard.getChannel().lock()){
            Properties saved=new Properties();if(cache.isFile())try(InputStream in=new FileInputStream(cache)){saved.load(in);}
            if(stamp.equals(saved.getProperty("stamp"))){
                for(String key:saved.stringPropertyNames())if(!key.equals("stamp")&&!key.equals("scanned"))resolved.put(key,saved.getProperty(key));
                boolean valid=true;for(String key:new ArrayList<>(resolved.keySet()))if(!valid(key,resolved.get(key))){valid=false;break;}
                if(valid&&"true".equals(saved.getProperty("scanned"))){Xp.log(PREFIX,"validated_cache entries="+resolved.size());return;}
                resolved.clear();Xp.log(PREFIX,"cache_incomplete_or_invalid_rescanning");
            }
            ApplicationInfo module=Xp.getInterface().getModuleApplicationInfo();System.load(module.nativeLibraryDir+"/libdexkit.so");
            try(DexKitBridge dex=DexKitBridge.create(info.sourceDir)){
                ClassDataList holders=dex.findClass(FindClass.create().matcher(ClassMatcher.create().addFieldForName("managerApi").addFieldForName("devicePrimary")));
                if(holders.size()==1)resolved.put("dm_holder",holders.get(0).getName());
                discover(dex,"dnd_init",MethodMatcher.create().paramCount(0).returnType("void").usingStrings("Register phone dnd listener, uri="));
                discover(dex,"dnd_read",MethodMatcher.create().paramCount(0).returnType("com.heytap.health.protocol.dnd.DNDProto$DoNotDisturb").usingStrings("Read phone dnd success, status="));
                discover(dex,"dnd_change",MethodMatcher.create().paramCount(2).returnType("void").usingStrings("Change phone zenMode="));
                discover(dex,"dnd_receive",MethodMatcher.create().paramTypes("java.lang.String","com.oplus.wearable.linkservice.sdk.common.MessageEvent").returnType("void").usingStrings("Parse dnd msg error="));
                discover(dex,"dnd_device",MethodMatcher.create().paramTypes("int","boolean","boolean").returnType("void").usingStrings("syncDNDByDeviceData, enable="));
                discover(dex,"alarm_controller",MethodMatcher.create().paramTypes("boolean").returnType("void").usingStrings("[isBindAlarmClock] --> "));
                discover(dex,"sleep_mode",MethodMatcher.create().paramTypes("com.heytap.databaseengine.model.SleepModelSettings").returnType("void").usingStrings("Device and App sleep mode is same"));
                discover(dex,"sleep_state",MethodMatcher.create().paramTypes("java.lang.String","com.oplus.wearable.linkservice.sdk.common.MessageEvent").returnType("void").usingStrings("Device sleep state changed, state="));
            }
            for(String key:new ArrayList<>(resolved.keySet()))if(!valid(key,resolved.get(key)))resolved.remove(key);
            Properties savedOut=new Properties();savedOut.setProperty("stamp",stamp);savedOut.setProperty("scanned","true");savedOut.putAll(resolved);
            cache.getParentFile().mkdirs();File temporary=new File(cache.getPath()+"."+android.os.Process.myPid()+".tmp");
            try(OutputStream out=new FileOutputStream(temporary)){savedOut.store(out,"Validated interfaces; no account or runtime data");}
            if(!temporary.renameTo(cache))temporary.delete();
            Xp.log(PREFIX,"discovery_complete entries="+resolved.size());
        }catch(Throwable e){Xp.log(PREFIX,"discovery_unavailable "+e.getClass().getSimpleName());}
    }
    private static void discover(DexKitBridge dex,String key,MethodMatcher matcher){
        MethodDataList candidates=dex.findMethod(FindMethod.create().matcher(matcher));
        Set<String> validCandidates=new LinkedHashSet<>();
        for(MethodData m:candidates){String value=m.getDeclaredClassName()+"#"+m.getMethodName();if(valid(key,value))validCandidates.add(value);}
        if(validCandidates.size()==1)resolved.put(key,validCandidates.iterator().next());
        else Xp.log(PREFIX,"candidate_count key="+key+" raw="+candidates.size()+" valid="+validCandidates.size());
    }
    private static Method load(String key,String value)throws Exception{
        int i=value.indexOf('#');if(i<=0)return null;Class<?> cls=Xp.findClass(value.substring(0,i));Method found=null;
        for(Method method:cls.getDeclaredMethods())if(method.getName().equals(value.substring(i+1))&&matches(key,method)){
            if(found!=null)return null;found=method;
        }if(found!=null)found.setAccessible(true);return found;
    }
    private static boolean valid(String key,String value){try{
        if(key.equals("dm_holder")){Class<?> type=Xp.findClass(value);return Modifier.isStatic(type.getDeclaredField("managerApi").getModifiers())&&Modifier.isStatic(type.getDeclaredField("devicePrimary").getModifiers());}
        return load(key,value)!=null;
    }catch(Throwable e){return false;}}
    static boolean matches(String key,Method m){
        Class<?>[] p=m.getParameterTypes();boolean stat=Modifier.isStatic(m.getModifiers());
        if(key.equals("dnd_init"))return stat&&p.length==0&&m.getReturnType()==void.class;
        if(key.equals("dnd_read"))return stat&&p.length==0&&m.getReturnType().getName().equals("com.heytap.health.protocol.dnd.DNDProto$DoNotDisturb");
        if(key.equals("dnd_change"))return stat&&p.length==2&&p[0]==long.class&&p[1]==boolean.class&&m.getReturnType()==void.class;
        if(key.equals("dnd_device"))return stat&&p.length==3&&p[0]==int.class&&p[1]==boolean.class&&p[2]==boolean.class&&m.getReturnType()==void.class;
        if(key.equals("alarm_controller"))return !stat&&p.length==1&&p[0]==boolean.class&&m.getReturnType()==void.class;
        if(key.equals("dnd_receive"))return !stat&&p.length==2&&p[0]==String.class&&p[1].getName().equals("com.oplus.wearable.linkservice.sdk.common.MessageEvent")&&m.getReturnType()==void.class;
        if(key.equals("sleep_mode"))return !stat&&p.length==1&&p[0].getName().equals("com.heytap.databaseengine.model.SleepModelSettings")&&m.getReturnType()==void.class;
        if(key.equals("sleep_state"))return !stat&&p.length==2&&p[0]==String.class&&p[1].getName().equals("com.oplus.wearable.linkservice.sdk.common.MessageEvent")&&m.getReturnType()==void.class;
        return false;
    }
    public static Method method(String key){ensure();String value=resolved.get(key);if(value==null)return null;try{return load(key,value);}catch(Exception e){return null;}}
    public static Class<?> holder(){ensure();String name=resolved.get("dm_holder");try{return name==null?null:Xp.findClass(name);}catch(Exception e){return null;}}
}
