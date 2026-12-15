package dev.ohealth.bridge.installer;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import dadb.*;
import dev.ohealth.bridge.ui.Miuix;

/** User-driven LAN installs. No root, background scanner, or persistent client connection. */
public final class WatchInstallerActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final List<Uri> selected=new ArrayList<>();
    private final List<Button> actions=new ArrayList<>();
    private EditText address;private TextView files,status;private ProgressBar progress;
    private TextView syncedAddress;
    private String lastSyncedAddress="";
    private volatile Dadb connection;private volatile boolean canceled;
    private int generation;private boolean busy;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);setTitle("安装到手表");
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(1);int p=Miuix.dp(this,20);root.setPadding(p,p,p,p);scroll.addView(root);root.setBackgroundColor(Miuix.pageBg(this));setContentView(scroll);
        root.addView(Miuix.sectionTitle(this,"从手机安装手表应用"));
        root.addView(Miuix.noteRow(this,"手机和手表连接同一 Wi-Fi。首次连接请在手表允许 USB/网络调试；只在你点击时连接，退出即断开。"));
        LinearLayout target=Miuix.card(this);root.addView(target);
        address=Miuix.edit(this,getPreferences(0).getString("address",""));address.setSingleLine(true);address.setHint("手表地址，例如 192.168.1.20:5555");target.addView(address);
        CheckBox sync=new CheckBox(this);sync.setText("使用蓝牙桥自动同步的手表地址");sync.setChecked(getPreferences(0).getBoolean("auto_endpoint",true));
        sync.setOnCheckedChangeListener((v,on)->{getPreferences(0).edit().putBoolean("auto_endpoint",on).apply();lastSyncedAddress="";applySyncedAddress();});target.addView(sync);
        syncedAddress=Miuix.noteRow(this,"");target.addView(syncedAddress);
        CheckBox restore=new CheckBox(this);restore.setText("连接后恢复 Shizuku（已配置的手表）");restore.setChecked(getPreferences(0).getBoolean("restore_shizuku",true));
        restore.setOnCheckedChangeListener((v,on)->getPreferences(0).edit().putBoolean("restore_shizuku",on).apply());target.addView(restore);
        Button check=action("检查连接",()->runTask(false,false));
        Button select=action("选择 APK",()->{
            Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
            startActivityForResult(pick,70);
        });target.addView(Miuix.actionGrid(this,check,select));
        files=Miuix.noteRow(this,"尚未选择 APK");target.addView(files);
        Button install=action("安装所选应用",()->runTask(true,false));target.addView(Miuix.actionGrid(this,install));
        progress=new ProgressBar(this);progress.setVisibility(android.view.View.GONE);root.addView(progress);
        status=Miuix.noteRow(this,"准备就绪。首次输入网络调试地址；重启手表后可能需要重新开启网络调试。");root.addView(status);
        Button cancel=Miuix.button(this,"取消 / 断开");cancel.setOnClickListener(v->cancel());
        Button disable=action("关闭网络调试",()->runTask(false,true));root.addView(Miuix.actionGrid(this,cancel,disable));
        root.addView(Miuix.noteRow(this,"安装按所选顺序进行，保留已有应用数据。签名冲突、版本降级或不兼容会显示具体原因；不会自动卸载旧应用。支持单个 APK，不支持 APKS/XAPK 分包。"));
        root.addView(Miuix.noteRow(this,"手机与手表安装语音桥 0.5 后，可通过已配对蓝牙桥同步 Wi-Fi 地址。需要手机蓝牙接收端运行、手表本地应用桥启用；同步 IP 不会自动开启网络调试。无 Root 手表重启后，调试端口仍可能需要重新开启。"));
        if(getIntent().hasExtra("address"))address.setText(getIntent().getStringExtra("address"));
        readShare(getIntent());
        getSharedPreferences("watch_install_endpoint",0).registerOnSharedPreferenceChangeListener(this);applySyncedAddress();
    }
    private void button(LinearLayout layout,String label,Runnable run){Button b=Miuix.button(this,label);b.setOnClickListener(v->run.run());layout.addView(b);actions.add(b);}
    private Button action(String label,Runnable run){Button b=Miuix.button(this,label);b.setOnClickListener(v->run.run());actions.add(b);return b;}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);if(!busy){selected.clear();readShare(intent);if(intent.hasExtra("address"))address.setText(intent.getStringExtra("address"));}}
    private void readShare(Intent intent){
        if(Intent.ACTION_SEND.equals(intent.getAction())){Uri uri=intent.getParcelableExtra(Intent.EXTRA_STREAM);if(uri!=null)selected.add(uri);}
        else if(Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())){ArrayList<Uri> list=intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);if(list!=null)selected.addAll(list);}
        if(selected.size()>20)selected.subList(20,selected.size()).clear();showFiles();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request!=70||result!=RESULT_OK||data==null)return;
        selected.clear();if(data.getClipData()!=null){for(int i=0;i<Math.min(20,data.getClipData().getItemCount());i++)selected.add(data.getClipData().getItemAt(i).getUri());}
        else if(data.getData()!=null)selected.add(data.getData());showFiles();
    }
    private String name(Uri u){try(Cursor c=getContentResolver().query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())return c.getString(0);}catch(Exception ignored){}return "APK";}
    private void showFiles(){StringBuilder text=new StringBuilder();for(Uri u:selected)text.append(name(u)).append('\n');files.setText(selected.isEmpty()?"尚未选择 APK":text.toString().trim());}
    private void busy(boolean value){busy=value;if(value)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);for(Button b:actions)b.setEnabled(!value);address.setEnabled(!value);progress.setVisibility(value?android.view.View.VISIBLE:android.view.View.GONE);}
    private synchronized AdbKeyPair keys()throws Exception{
        File privateFile=new File(getFilesDir(),"watch-adb-key"),publicFile=new File(getFilesDir(),"watch-adb-key.pub");
        if(!privateFile.exists()||!publicFile.exists())AdbKeyPair.generate(privateFile,publicFile);
        privateFile.setReadable(false,false);privateFile.setReadable(true,true);privateFile.setWritable(false,false);privateFile.setWritable(true,true);
        return AdbKeyPair.read(privateFile,publicFile);
    }
    private Dadb connect(InstallTarget target)throws Exception{
        Dadb adb=Dadb.create(target.host,target.port,keys(),6000,60000,false);connection=adb;
        String model=adb.shell("getprop ro.product.model").getOutput().trim();
        String features=adb.shell("pm list features").getOutput();
        if(!features.contains("android.hardware.type.watch")&&!model.startsWith("OWW")&&!model.toLowerCase(Locale.ROOT).contains("watch"))throw new IOException("连接对象不是可识别的手表："+model);
        return adb;
    }
    private File copy(Uri uri)throws Exception{
        if(!"content".equals(uri.getScheme()))throw new IOException("请通过系统文件选择器选择 APK");
        File file=File.createTempFile("watch-install-",".apk",getCacheDir());
        try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(file)){
            if(in==null)throw new IOException("无法读取文件");byte[] buffer=new byte[65536];int n;long length=0;
            while((n=in.read(buffer))!=-1){if(canceled||Thread.currentThread().isInterrupted())throw new InterruptedIOException("已取消");length+=n;if(length>512L*1024*1024)throw new IOException("单个 APK 超过 512 MB");out.write(buffer,0,n);}
            return file;
        }catch(Exception e){file.delete();throw e;}
    }
    private void runTask(boolean install,boolean closePort){
        if(busy)return;final InstallTarget target;
        try{target=InstallTarget.parse(address.getText().toString());}catch(Exception e){status.setText(e.getMessage());return;}
        if(install&&selected.isEmpty()){status.setText("请先选择 APK");return;}
        getPreferences(0).edit().putString("address",target.host+":"+target.port).apply();
        final List<Uri> batch=new ArrayList<>(selected);final int token=++generation;canceled=false;busy(true);status.setText("正在连接，请留意手表上的调试授权提示…");
        executor.execute(()->{
            StringBuilder log=new StringBuilder();
            try(Dadb adb=connect(target)){
                log.append("已连接：").append(adb.shell("getprop ro.product.model").getOutput().trim()).append('\n');update(token,log.toString());
                if(!closePort&&!install&&getPreferences(0).getBoolean("restore_shizuku",true)){
                    String pid=adb.shell("pidof shizuku_server").getOutput().trim();
                    if(pid.isEmpty()){
                        String output=adb.shell("if [ -x /data/local/tmp/shizuku_starter ] && [ -r /data/local/tmp/ohealth-shizuku-server.apk ]; then /data/local/tmp/shizuku_starter --apk=/data/local/tmp/ohealth-shizuku-server.apk; else echo SHIZUKU_NOT_PREPARED; fi").getAllOutput();
                        if(output.contains("SHIZUKU_NOT_PREPARED"))log.append("Shizuku 尚未配置，安装功能不受影响。\n");
                        else log.append("已请求恢复 Shizuku。\n");
                    }else log.append("Shizuku 已在运行。\n");
                    update(token,log.toString());
                }
                if(closePort){try(AdbStream stream=adb.open("usb:")){stream.getSource().readUtf8();}log.append("已请求关闭网络调试，下次使用请在手表重新开启。\n");}
                else if(install)for(Uri uri:batch){
                    if(canceled)break;String label=name(uri);File file=null;
                    try{
                        update(token,log+"准备："+label);file=copy(uri);
                        PackageInfo info=getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(),0);
                        if(info==null||!info.packageName.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))throw new IOException("不是可安装的完整 APK");
                        update(token,log+"正在安装："+label);long start=SystemClock.elapsedRealtime();
                        adb.install(file,"-r","-t");
                        String result=adb.shell("pm path "+info.packageName).getOutput();if(!result.startsWith("package:"))throw new IOException("安装后的包校验失败");
                        log.append("✓ ").append(label).append("（").append((SystemClock.elapsedRealtime()-start)/1000).append("秒）\n");
                    }catch(Exception e){log.append("× ").append(label).append("：").append(message(e)).append('\n');if(canceled)break;}
                    finally{if(file!=null)file.delete();}update(token,log.toString());
                }
            }catch(Exception e){log.append(message(e)).append("\n请检查同一 Wi-Fi、端口及手表授权。");}
            finally{connection=null;final String result=log.toString();main.post(()->{if(token!=generation||isDestroyed())return;busy(false);
                String ending=install?"\n本次安装结束，连接已释放。":closePort?"\n连接已释放。":result.startsWith("已连接")?"\n连接检查通过，连接已释放；安装时会自动重连。":"\n本次连接已结束。";
                status.setText(canceled?result+"\n已取消并断开":result+ending);applySyncedAddress();});}
        });
    }
    private String message(Exception e){
        if(e instanceof java.net.ConnectException)return "手表拒绝连接：请确认手表已连 Wi-Fi 并开启网络调试，重启后端口可能已关闭";
        if(e instanceof java.net.SocketTimeoutException)return "连接超时：确认两端同一 Wi-Fi、手表 IP 正确，并在手表允许调试；蓝牙代理网络不能用于直连安装";
        if(e instanceof SecurityException)return "图片/文件访问授权已失效，请点“选择 APK”重新选择";
        String s=e.getMessage();if(s==null)s=e.getClass().getSimpleName();return s.length()>1000?s.substring(0,1000):s;
    }
    private void update(int token,String text){main.post(()->{if(token==generation&&!isDestroyed())status.setText(text);});}
    private void cancel(){canceled=true;Dadb adb=connection;if(adb!=null)new Thread(()->{try{adb.close();}catch(Exception ignored){}},"OHealthInstallCancel").start();status.setText("正在取消并断开…");}
    private void applySyncedAddress(){
        if(syncedAddress==null||busy)return;SharedPreferences state=getSharedPreferences("watch_install_endpoint",0);
        long at=state.getLong("received",0),age=SystemClock.elapsedRealtime()-at;
        if(at<=0||age<0||age>12*60*60_000L){syncedAddress.setText("尚无近期蓝牙地址同步，可先手填地址或打开手表语音桥点同步。");return;}
        if(!state.getBoolean("wifi",false)){syncedAddress.setText("蓝牙桥报告：手表未连接 Wi-Fi，当前不能直连安装。");return;}
        String host=state.getString("host","");int port=state.getInt("port",0);String next=host+":"+(port>0?port:5555);
        syncedAddress.setText(state.getBoolean("ready",false)?"蓝牙桥已同步地址："+next:"蓝牙桥已同步 IP："+host+"；手表网络调试未开启。");
        if(getPreferences(0).getBoolean("auto_endpoint",true)&&!next.equals(lastSyncedAddress)){
            address.setText(next);lastSyncedAddress=next;getPreferences(0).edit().putString("address",next).apply();
        }
    }
    public void onSharedPreferenceChanged(SharedPreferences p,String key){main.post(this::applySyncedAddress);}
    @Override protected void onResume(){super.onResume();applySyncedAddress();}
    @Override protected void onDestroy(){getSharedPreferences("watch_install_endpoint",0).unregisterOnSharedPreferenceChangeListener(this);cancel();generation++;executor.shutdownNow();super.onDestroy();}
}
