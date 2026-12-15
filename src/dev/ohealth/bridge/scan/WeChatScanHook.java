package dev.ohealth.bridge.scan;
import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.util.*;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;
public final class WeChatScanHook {
    public static void install(XposedInterface xp,ClassLoader cl){try{
        Class<?> scan=Class.forName("com.tencent.mm.plugin.scanner.ui.BaseScanUI",false,cl);
        xp.hook(Activity.class.getDeclaredMethod("onPostResume")).intercept(chain->{
            Object result=chain.proceed();Activity a=(Activity)chain.getThisObject();
            if(a.getClass().getName().equals("com.tencent.mm.plugin.scanner.ui.BaseScanUI"))
                new Thread(()->consume(a),"OHealthWeChatScan").start();
            return result;
        });
        Xp.log("OHealthBridge.Scan","wechat_scan_hook_ready");
    }catch(Throwable e){Xp.log("OHealthBridge.Scan","wechat_scan_unavailable "+e.getClass().getSimpleName());}}
    private static void consume(Activity a){try{
        Xp.log("OHealthBridge.Scan","scanner_resumed");
        Bundle pending=a.getContentResolver().call(Uri.parse("content://dev.ohealth.bridge.scan"),"pending",null,null);
        String value=pending==null?null:pending.getString("uri");if(value==null){Xp.log("OHealthBridge.Scan","no_shared_image");return;}
        File dir=new File(a.getCacheDir(),"ohealth_scan");dir.mkdirs();File[] old=dir.listFiles();if(old!=null)for(File f:old)f.delete();File file=new File(dir,UUID.randomUUID()+".jpg");
        try(InputStream in=a.getContentResolver().openInputStream(Uri.parse(value));OutputStream out=new FileOutputStream(file)){if(in==null)return;byte[] data=new byte[16384];int count,total=0;while((count=in.read(data))!=-1){total+=count;if(total>15*1024*1024)throw new IOException();out.write(data,0,count);}}
        a.runOnUiThread(()->{if(a.isFinishing()||a.isDestroyed()){file.delete();return;}
            Intent image=new Intent().setData(Uri.fromFile(file));
            Xp.callMethod(a,"onActivityResult",4660,Activity.RESULT_OK,image);
            new Handler(Looper.getMainLooper()).postDelayed(file::delete,120_000);
            Xp.log("OHealthBridge.Scan","shared_image_submitted_to_native_scanner");});
    }catch(Exception e){Xp.log("OHealthBridge.Scan","shared_image_failed "+e.getClass().getSimpleName());}}
}
