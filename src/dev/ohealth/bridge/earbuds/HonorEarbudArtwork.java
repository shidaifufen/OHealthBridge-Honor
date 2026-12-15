package dev.ohealth.bridge.earbuds;
import android.view.View;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.net.Uri;
import java.util.*;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;
/** Capture the same paired-earbuds artwork used by Honor's device bubbles. */
public final class HonorEarbudArtwork {
    private static final Set<String> sent=new HashSet<>();
    public static void install(XposedInterface xp,ClassLoader cl){try{
        Class<?> ball=Class.forName("com.hihonor.controlviewnew.widget.BasicDeviceBallView",false,cl);
        xp.hook(ball.getDeclaredMethod("initIcon")).intercept(chain->{Object result=chain.proceed();View view=(View)chain.getThisObject();view.post(()->capture(view,cl));return result;});
    }catch(Throwable e){Xp.log("OHealthBridge.Earbuds","device_center_artwork_unavailable");}}
    private static void capture(View view,ClassLoader cl){try{
        Object type=Xp.callMethod(view,"getDeviceType");if(type==null||!type.toString().contains("EarPhone"))return;
        String id=String.valueOf(Xp.callMethod(view,"getDeviceId"));
        Object manager=Xp.callStaticMethod(Class.forName("com.hihonor.controlviewnew.manager.DeviceBallManager",false,cl),"getInstance");
        Object info=Xp.callMethod(manager,"getDeviceInfoById",id);String mac=String.valueOf(Xp.callMethod(info,"getBtMacAddress"));
        if(!mac.matches("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}"))return;
        Drawable image=(Drawable)Xp.callMethod(view,"getIconDrawable");if(image==null)return;
        String key=mac+":"+image.getIntrinsicWidth()+":"+image.getIntrinsicHeight();if(sent.contains(key))return;
        Bitmap bitmap=Bitmap.createBitmap(160,120,Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(bitmap);
        Rect old=new Rect(image.getBounds());float scale=Math.min(160f/Math.max(1,image.getIntrinsicWidth()),120f/Math.max(1,image.getIntrinsicHeight()));
        int w=Math.round(image.getIntrinsicWidth()*scale),h=Math.round(image.getIntrinsicHeight()*scale);
        image.setBounds((160-w)/2,(120-h)/2,(160+w)/2,(120+h)/2);image.draw(canvas);image.setBounds(old);
        java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();bitmap.compress(Bitmap.CompressFormat.PNG,100,out);bitmap.recycle();
        Bundle b=new Bundle();b.putString("target",mac);b.putByteArray("artwork",out.toByteArray());
        view.getContext().getContentResolver().call(Uri.parse("content://dev.ohealth.bridge.earbuds"),"device_center_art",null,b);sent.add(key);
    }catch(Exception e){Xp.log("OHealthBridge.Earbuds","device_center_artwork_capture_failed "+e.getClass().getSimpleName());}}
}
