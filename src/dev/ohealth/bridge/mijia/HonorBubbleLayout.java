package dev.ohealth.bridge.mijia;

import java.lang.reflect.Method;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Native rendering and gestures, with closer spacing and reachable overflow devices. */
public final class HonorBubbleLayout {
    private HonorBubbleLayout() {}
    // Only extend the downward range. Upward overscroll keeps the native limit and bounce.
    private static final ThreadLocal<Float> downLimit = new ThreadLocal<>();

    public static void install(ClassLoader loader,XposedInterface xp)throws Exception{
        Class<?> config=Class.forName("com.hihonor.controlviewnew.utils.TrajectoryConfig$YamlConfig",false,loader);
        Class<?> trajectory=Class.forName("com.hihonor.controlviewnew.utils.BallTrajectory",false,loader);
        for(String name:new String[]{"intraGroupEdgeGap","interGroupEdgeGap"}){
            Method method=config.getDeclaredMethod(name);method.setAccessible(true);
            xp.hook(method).intercept(chain->{
                Object original=chain.proceed();
                if(!(original instanceof Float))return original;
                float gap=(Float)original;
                return gap>0&&Float.isFinite(gap)?Math.min(gap,Math.max(6f,gap*.35f)):gap;
            });
        }
        Method stop=config.getDeclaredMethod("scrollStopThresholdY");stop.setAccessible(true);
        xp.hook(stop).intercept(chain->{
            Object original=chain.proceed();Float limit=downLimit.get();
            return limit!=null&&original instanceof Float?Math.min((Float)original,limit):original;
        });
        for(String name:new String[]{"moveWithDamping","move"}){
            Method method=trajectory.getDeclaredMethod(name,float.class);method.setAccessible(true);
            xp.hook(method).intercept(chain->{
                Float previous=downLimit.get();
                try{
                    Object target=chain.getThisObject();
                    int count=((Number)Xp.callMethod(target,"count")).intValue();
                    if(((Number)chain.getArg(0)).floatValue()>0&&count>7){
                        float height=((Number)Xp.getObjectField(target,"heightDp")).floatValue();
                        float radius=((Number)Xp.callMethod(target,"getBaseRadiusDp")).floatValue();
                        downLimit.set(-Math.max(height,count*radius*2f));
                    }
                    return chain.proceed();
                }finally{if(previous==null)downLimit.remove();else downLimit.set(previous);}
            });
        }
        Method threshold=trajectory.getDeclaredMethod("getTopThresholdY");threshold.setAccessible(true);
        xp.hook(threshold).intercept(chain->{
            Object original=chain.proceed(),target=chain.getThisObject();
            if(!(original instanceof Float)||((Number)Xp.callMethod(target,"count")).intValue()<=7)return original;
            float height=((Number)Xp.getObjectField(target,"heightDp")).floatValue();
            float offset=((Number)Xp.getObjectField(target,"hOffset")).floatValue();
            Object cfg=Xp.getObjectField(target,"config");
            float center=((Number)Xp.callMethod(cfg,"ellipseCenterY")).floatValue();
            float radius=((Number)Xp.callMethod(target,"getBaseRadiusDp")).floatValue();
            // The last row can stay near the middle instead of snapping back under the toolbar.
            return Math.max((Float)original,Math.min(height*.52f-offset,center-2f*radius));
        });
        Method end=Class.forName("com.hihonor.controlviewnew.widget.ScrollBounceController",false,loader).getDeclaredMethod("handleScrollEnd");
        xp.hook(end).intercept(chain->{
            Object target=Xp.callStaticMethod(trajectory,"getInstance");
            Xp.log("OHealthBridge.MijiaCenter","native scroll end count="+Xp.callMethod(target,"count")
                +" bottom="+Xp.callMethod(target,"getBottomGroupY")+" top="+Xp.callMethod(target,"getTopBallEdge")
                +" stop="+Xp.callMethod(target,"getTopThresholdY"));
            return chain.proceed();
        });
        Xp.log("OHealthBridge.MijiaCenter","native bubble appearance retained; gaps reduced 65%; overflow can scroll into reach");
    }
}
