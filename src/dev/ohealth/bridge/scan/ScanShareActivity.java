package dev.ohealth.bridge.scan;
import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
/** The share chooser / Magic Portal entry. No message is sent to a contact. */
public final class ScanShareActivity extends Activity {
    protected void onCreate(Bundle b){super.onCreate(b);
        Intent input=getIntent();Uri image=input.getParcelableExtra(Intent.EXTRA_STREAM);
        if(image==null&&input.getClipData()!=null&&input.getClipData().getItemCount()==1)image=input.getClipData().getItemAt(0).getUri();
        if(image==null){String raw=input.getStringExtra("content");if(raw!=null&&raw.length()<4096){raw=raw.trim();if(raw.startsWith("[")&&raw.endsWith("]"))raw=raw.substring(1,raw.length()-1).replace("\"","").trim();if(raw.startsWith("content://"))image=Uri.parse(raw);}}
        if(image==null){openScanner();return;}
        final Uri selected=image;if(!"content".equals(selected.getScheme())){fail("不支持的图片来源");return;}
        new Thread(()->{try{ScanShareProvider.prepare(this,selected);runOnUiThread(this::openScanner);}catch(Exception e){runOnUiThread(()->fail("无法读取这张图片，请重新分享；单张图片需小于 15MB"));}},"OHealthScanShare").start();
    }
    private void openScanner(){try{startActivity(new Intent().setClassName("com.tencent.mm","com.tencent.mm.ui.LauncherUI").putExtra("LauncherUI.From.Scaner.Shortcut",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));finish();}catch(RuntimeException e){fail("微信扫一扫入口暂不可用");}}
    private void fail(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();finish();}
}
