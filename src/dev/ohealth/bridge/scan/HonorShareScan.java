package dev.ohealth.bridge.scan;

import android.content.*;
import android.content.pm.*;
import java.lang.reflect.*;
import java.util.*;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Adds one child to WeChat's existing chooser group, retaining every original target. */
public final class HonorShareScan {
    public static final String PACKAGE="com.hihonor.android.internal.app";
    public static void install(XposedInterface xp,ClassLoader cl){try{
        Class<?> helper=Class.forName(PACKAGE+".PopupWindowUtil",false,cl);
        Class<?> itemType=Class.forName(PACKAGE+".HwResolverActivity$DisplayResolveInfo",false,cl);
        for(Method method:helper.getDeclaredMethods())if(method.getName().equals("initPopupWindowView"))xp.hook(method).intercept(chain->{
            try{
                Context c=(Context)chain.getArg(0);List list=(List)chain.getArg(2);boolean wechat=false;
                Intent source=null;
                for(Object item:list){
                    ResolveInfo ri=(ResolveInfo)Xp.getObjectField(item,"mResolveInfo");
                    if(ri==null||ri.activityInfo==null)continue;
                    if("dev.ohealth.bridge.scan.ScanShareActivity".equals(ri.activityInfo.name))return chain.proceed();
                    if("com.tencent.mm".equals(ri.activityInfo.packageName))wechat=true;
                    Object own=Xp.getObjectField(item,"mOrigIntent");if(own instanceof Intent)source=(Intent)own;
                }
                if(!wechat)return chain.proceed();
                if(source==null){Class<?> resolver=Class.forName(PACKAGE+".HwResolverActivity",false,cl);Object current=Xp.getStaticObjectField(resolver,"sInstance");if(current==null)current=Xp.callStaticMethod(resolver,"getInstanceForWholeAppList");Object target=Xp.getObjectField(current,"mTargetIntent");if(target instanceof Intent)source=(Intent)target;}
                if(source==null&&c instanceof android.app.Activity){Intent outer=((android.app.Activity)c).getIntent();source=outer.getParcelableExtra(Intent.EXTRA_INTENT);}
                if(source==null||source.getType()==null||!source.getType().startsWith("image/"))return chain.proceed();
                ComponentName component=new ComponentName("dev.ohealth.bridge","dev.ohealth.bridge.scan.ScanShareActivity");
                ActivityInfo ai=c.getPackageManager().getActivityInfo(component,0);ResolveInfo ri=new ResolveInfo();ri.activityInfo=ai;ri.nonLocalizedLabel="微信扫一扫";
                Constructor<?> ctor=itemType.getDeclaredConstructor(ResolveInfo.class,CharSequence.class,CharSequence.class,Intent.class,java.util.concurrent.ConcurrentHashMap.class);ctor.setAccessible(true);
                Intent target=new Intent(source).setComponent(component).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Object added=ctor.newInstance(ri,"微信扫一扫","",target,new java.util.concurrent.ConcurrentHashMap<>());
                Xp.setObjectField(added,"mDisplayIcon",c.getPackageManager().getApplicationIcon("com.tencent.mm"));
                list.add(added);Xp.log("OHealthBridge.Scan","chooser_scan_appended");
            }catch(Throwable e){Xp.log("OHealthBridge.Scan","chooser_scan_unavailable "+e.getClass().getSimpleName());}
            return chain.proceed();
        });
        Xp.log("OHealthBridge.Scan","chooser_scan_hook_ready");
    }catch(Throwable e){Xp.log("OHealthBridge.Scan","chooser_version_unsupported "+e.getClass().getSimpleName());}}
}
