package dev.ohealth.bridge.scan;
import android.content.Context;
import java.util.*;
import java.lang.reflect.Method;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;
/** Append local actions after native filtering. Never replace user-configured services. */
public final class HonorPortalScan {
    private static java.lang.ref.WeakReference<Context> context=new java.lang.ref.WeakReference<>(null);
    public static void install(XposedInterface xp,ClassLoader cl){try{
        Class<?> type=Class.forName("com.hihonor.hntransgate.serviceload.i",false,cl);
        Class<?> catalog=Class.forName("z3.d",false,cl),record=Class.forName("a4.a",false,cl);
        for(String methodName:new String[]{"j","k"})xp.hook(catalog.getDeclaredMethod(methodName,Context.class)).intercept(chain->{
            Object result=chain.proceed();if(!(result instanceof List))return result;
            Context ctx=(Context)chain.getArg(0);context=new java.lang.ref.WeakReference<>(ctx);ArrayList copy=new ArrayList((List)result);
            for(Object item:copy)hydrate(ctx,item);
            if(methodName.equals("j")){
                addRecord(ctx,copy,record,"dev.ohealth.bridge","dev.ohealth.bridge.scan.ScanShareActivity","微信扫一扫","dev.ohealth.bridge.wechat.scan","com.tencent.mm");
                addRecord(ctx,copy,record,"com.shidaifufen.todocard","com.shidaifufen.todocard.MainActivity","土豆片","dev.ohealth.bridge.todocard.share","com.shidaifufen.todocard");
            }
            return copy;
        });
        xp.hook(type.getDeclaredMethod("g",record)).intercept(chain->{
            Object item=chain.getArg(0);String id=String.valueOf(Xp.callMethod(item,"j"));
            if(!id.startsWith("dev.ohealth.bridge."))return chain.proceed();
            Context ctx=context.get();if(ctx==null)return chain.proceed();
            Object out=Xp.callMethod(chain.getThisObject(),"e",Xp.callMethod(item,"h"),Xp.callMethod(item,"b"),Xp.callMethod(item,"k"),Xp.callMethod(item,"c"),0);
            if(out!=null)Xp.setObjectField(Xp.getObjectField(out,"g"),"appClipId",id);
            return out==null?chain.proceed():out;
        });
        for(Method method:type.getDeclaredMethods()){
            if(!(method.getName().equals("m")||method.getName().equals("k")||method.getName().equals("r")))continue;
            if(!List.class.isAssignableFrom(method.getReturnType()))continue;
            xp.hook(method).intercept(chain->{
                for(Object arg:chain.getArgs())if(arg instanceof Context)context=new java.lang.ref.WeakReference<>((Context)arg);
                Object result=chain.proceed();Context ctx=context.get();
                if(ctx==null||!(result instanceof List))return result;
                try{
                    Object owner=chain.getThisObject();Object mime=Xp.getObjectField(owner,"q");
                    if(!(mime instanceof String)||!((String)mime).startsWith("image/"))return result;
                    ArrayList copy=new ArrayList((List)result);
                    append(owner,ctx,copy,"dev.ohealth.bridge","dev.ohealth.bridge.scan.ScanShareActivity","微信扫一扫","dev.ohealth.bridge.wechat.scan","com.tencent.mm");
                    append(owner,ctx,copy,"com.shidaifufen.todocard","com.shidaifufen.todocard.MainActivity","土豆片","dev.ohealth.bridge.todocard.share","com.shidaifufen.todocard");
                    Object chosen=Xp.callStaticMethod(catalog,"k",ctx);
                    if(chosen instanceof List){Map<String,Integer> ranks=new HashMap<>();int i=0;for(Object saved:(List)chosen)ranks.put(String.valueOf(Xp.callMethod(saved,"d")),i++);
                        copy.sort((a,b)->Integer.compare(ranks.getOrDefault(String.valueOf(Xp.callMethod(a,"a")),Integer.MAX_VALUE),ranks.getOrDefault(String.valueOf(Xp.callMethod(b,"a")),Integer.MAX_VALUE)));}
                    if(copy.size()!=((List)result).size())Xp.log("OHealthBridge.Scan","portal_appended method="+method.getName()+" count="+copy.size());
                    return copy;
                }catch(Throwable e){Xp.log("OHealthBridge.Scan","portal_item_unavailable "+e.getClass().getSimpleName());return result;}
            });
        }
        Xp.log("OHealthBridge.Scan","portal_scan_entry_ready");
    }catch(Throwable e){Xp.log("OHealthBridge.Scan","portal_version_unsupported");}}
    private static void hydrate(Context c,Object record){
        String id=String.valueOf(Xp.callMethod(record,"j"));if(!id.startsWith("dev.ohealth.bridge."))return;
        String icon=id.endsWith("wechat.scan")?"com.tencent.mm":"com.shidaifufen.todocard";
        try{Xp.callMethod(record,"p",c.getPackageManager().getApplicationIcon(icon));Xp.callMethod(record,"x",true);}catch(Exception ignored){}
    }
    private static void addRecord(Context c,List records,Class<?> type,String pkg,String activity,String title,String id,String icon)throws Exception{
        for(Object record:records)if(id.equals(Xp.callMethod(record,"j"))||activity.equals(Xp.callMethod(record,"b")))return;
        try{c.getPackageManager().getApplicationInfo(pkg,0);}catch(Exception e){return;}
        Object record=type.getConstructor().newInstance();Xp.callMethod(record,"v",id);Xp.callMethod(record,"w",title);Xp.callMethod(record,"t",pkg);Xp.callMethod(record,"n",activity);
        Xp.callMethod(record,"q","android.intent.action.SEND");Xp.callMethod(record,"r","zh-CN");Xp.callMethod(record,"s","");Xp.callMethod(record,"u","");Xp.callMethod(record,"x",true);Xp.callMethod(record,"p",c.getPackageManager().getApplicationIcon(icon));records.add(record);
    }
    private static void append(Object owner,Context c,List items,String pkg,String activity,String label,String id,String iconPkg)throws Exception{
        for(Object item:items){Object clip=Xp.getObjectField(item,"g");if(clip==null)continue;
            if(id.equals(Xp.getObjectField(clip,"appClipId")))return;
            Object deep=Xp.getObjectField(clip,"deepLinkInfo"),nativeActivity=Xp.getObjectField(deep,"nativeAppActivity");
            if(nativeActivity!=null&&activity.equals(Xp.getObjectField(nativeActivity,"activityName")))return;
        }
        try{c.getPackageManager().getApplicationInfo(pkg,0);}catch(android.content.pm.PackageManager.NameNotFoundException e){return;}
        Object item=Xp.callMethod(owner,"e",pkg,activity,label,c.getPackageManager().getApplicationIcon(iconPkg),0);
        if(item==null)return;Object clip=Xp.getObjectField(item,"g");if(clip!=null)Xp.setObjectField(clip,"appClipId",id);items.add(0,item);
    }
}
