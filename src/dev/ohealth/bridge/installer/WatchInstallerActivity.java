package dev.ohealth.bridge.installer;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import dadb.*;
import dev.ohealth.transfer.ApkTransfer;
import dev.ohealth.bridge.ui.Miuix;

/** User-driven LAN installs. No root, background scanner, or persistent client connection. */
public final class WatchInstallerActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final List<Uri> selected=new ArrayList<>();
    private final List<Button> actions=new ArrayList<>();
    private EditText address,lanAddress,lanCode;private TextView files,status;private ProgressBar progress;
    private TextView syncedAddress;
    private TextView backupHint;
    private CheckBox sync;
    private boolean settingAddress;
    private String lastSyncedAddress="";
    private volatile Dadb connection;private volatile boolean canceled;
    private volatile LanApkSender lanSender;
    private int generation;private boolean busy;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);setTitle("安装到手表");
        ScrollView scroll=new ScrollView(this);LinearLayout root=new LinearLayout(this);root.setOrientation(1);int p=Miuix.dp(this,20);root.setPadding(p,p,p,p);scroll.addView(root);root.setBackgroundColor(Miuix.pageBg(this));setContentView(scroll);
        root.addView(Miuix.sectionTitle(this,"从手机安装手表应用"));
        root.addView(Miuix.noteRow(this,"手机和手表连接同一 Wi-Fi。手表打开「联动桥 → 接收 APK」，手机投送后在手表确认安装。"));
        LinearLayout lan=Miuix.card(this);root.addView(lan);
        lan.addView(Miuix.sectionTitle(this,"局域网投送"));
        lanAddress=Miuix.edit(this,getPreferences(0).getString("lan_address",""));
        lanAddress.setSingleLine(true);lanAddress.setHint("手表的接收地址");lan.addView(lanAddress);
        lanCode=Miuix.edit(this,"");lanCode.setSingleLine(true);lanCode.setSaveEnabled(false);
        lanCode.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        lanCode.setHint("手表显示的投送码");lan.addView(lanCode);
        Button select=action("选择 APK",()->{
            Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
            startActivityForResult(pick,70);
        });
        lan.addView(Miuix.actionGrid(this,select,action("投送所选 APK",this::sendLan)));
        files=Miuix.noteRow(this,"尚未选择 APK");lan.addView(files);
        progress=new ProgressBar(this);progress.setVisibility(android.view.View.GONE);root.addView(progress);
        status=Miuix.noteRow(this,"准备就绪。");root.addView(status);
        Button cancel=Miuix.button(this,"取消 / 断开");cancel.setOnClickListener(v->cancel());root.addView(cancel);
        LinearLayout target=Miuix.card(this);root.addView(target);
        target.addView(Miuix.sectionTitle(this,"ADB 调试方式"));
        address=Miuix.edit(this,getPreferences(0).getString("address",""));address.setSingleLine(true);address.setHint("手表地址，例如 192.168.1.20:5555");target.addView(address);
        sync=new CheckBox(this);sync.setText("使用蓝牙桥自动同步的手表地址");sync.setChecked(getPreferences(0).getBoolean("auto_endpoint",true));
        sync.setOnCheckedChangeListener((v,on)->{getPreferences(0).edit().putBoolean("auto_endpoint",on).apply();lastSyncedAddress="";applySyncedAddress();});target.addView(sync);
        address.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence text,int start,int before,int count) {
                if (!settingAddress && sync.isChecked()) sync.setChecked(false);
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        syncedAddress=Miuix.noteRow(this,"");target.addView(syncedAddress);
        CheckBox restore=new CheckBox(this);restore.setText("连接后恢复 Shizuku（已配置的手表）");restore.setChecked(getPreferences(0).getBoolean("restore_shizuku",true));
        restore.setOnCheckedChangeListener((v,on)->getPreferences(0).edit().putBoolean("restore_shizuku",on).apply());target.addView(restore);
        Button check=action("检查连接",()->runTask(false,false));
        Button install=action("通过 ADB 安装",()->runTask(true,false));target.addView(Miuix.actionGrid(this,check,install));
        Button disable=action("关闭网络调试",()->runTask(false,true));target.addView(disable);
        LinearLayout fallback=Miuix.card(this);root.addView(fallback);
        fallback.addView(Miuix.sectionTitle(this,"连接不上"));
        backupHint=Miuix.noteRow(this,"可用当前调试地址手填重试，或改走电脑 USB，无需手表 Wi-Fi。");
        fallback.addView(backupHint);
        Button manual=action("手填地址",this::manualAddress);
        Button usb=action("电脑 USB 安装",this::usbHelp);
        fallback.addView(Miuix.actionGrid(this,manual,usb));
        button(fallback,"分享所选 APK 到电脑",this::shareSelected);
        root.addView(Miuix.noteRow(this,"安装按所选顺序进行，保留已有应用数据。签名冲突、版本降级或不兼容会显示具体原因；不会自动卸载旧应用。支持单个 APK，不支持 APKS/XAPK 分包。"));
        root.addView(Miuix.noteRow(this,"局域网投送合计最多 512 MB；收到后由手表系统安装器逐个确认。ADB 地址可通过已配对蓝牙桥同步。"));
        if(getIntent().hasExtra("address"))address.setText(getIntent().getStringExtra("address"));
        readShare(getIntent());
        getSharedPreferences("watch_install_endpoint",0).registerOnSharedPreferenceChangeListener(this);applySyncedAddress();
    }
    private void button(LinearLayout layout,String label,Runnable run){Button b=Miuix.button(this,label);b.setOnClickListener(v->run.run());layout.addView(b);actions.add(b);}
    private Button action(String label,Runnable run){Button b=Miuix.button(this,label);b.setOnClickListener(v->run.run());actions.add(b);return b;}
    private void manualAddress() {
        sync.setChecked(false);
        address.requestFocus();
        address.selectAll();
        android.view.inputmethod.InputMethodManager keyboard=getSystemService(android.view.inputmethod.InputMethodManager.class);
        if(keyboard!=null)keyboard.showSoftInput(address,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        backupHint.setText("使用手表上当前的连接地址与端口。配对端口可能与连接端口不同。"
                +"如果手表要求先用无线调试配对，请在电脑完成配对或改用 USB。");
    }

    private void usbHelp() {
        String commands="adb devices\nadb -d install -r \"你的APK文件.apk\"";
        new android.app.AlertDialog.Builder(this).setTitle("电脑 USB 安装")
                .setMessage("在电脑安装 Android Platform Tools。用支持数据传输的 USB 线或底座连接手表，"
                        +"开启表端 USB 调试并确认授权。将所选 APK 传到电脑，再在 APK 所在目录运行：\n\n"
                        +commands+"\n\n如果有多个 USB 设备，用 adb -s 手表序列号 install -r 替换第二行。"
                        +"签名不同时安装会提示失败，已有数据不会被自动清除。")
                .setNeutralButton("复制命令",(dialog,which)->{
                    ClipboardManager clipboard=getSystemService(ClipboardManager.class);
                    if(clipboard!=null)clipboard.setPrimaryClip(ClipData.newPlainText("ADB 安装",commands));
                }).setPositiveButton("知道了",null).show();
    }

    private void shareSelected() {
        ArrayList<Uri> files=new ArrayList<>();
        for(Uri uri:selected)if("content".equals(uri.getScheme()))files.add(uri);
        if(files.isEmpty()){backupHint.setText("请先从系统文件选择器选中要传到电脑的 APK。");return;}
        Intent send=new Intent(files.size()==1?Intent.ACTION_SEND:Intent.ACTION_SEND_MULTIPLE)
                .setType("application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ClipData clip=ClipData.newRawUri("手表安装 APK",files.get(0));
        for(int i=1;i<files.size();i++)clip.addItem(new ClipData.Item(files.get(i)));
        send.setClipData(clip);
        if(files.size()==1)send.putExtra(Intent.EXTRA_STREAM,files.get(0));
        else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM,files);
        try{startActivity(Intent.createChooser(send,"将所选 APK 传到电脑"));}
        catch(ActivityNotFoundException|SecurityException error){backupHint.setText("无法分享，请从手机文件管理器将 APK 复制到电脑。");}
    }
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
    private void busy(boolean value){busy=value;if(value)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);for(Button b:actions)b.setEnabled(!value);address.setEnabled(!value);lanAddress.setEnabled(!value);lanCode.setEnabled(!value);progress.setVisibility(value?android.view.View.VISIBLE:android.view.View.GONE);}

    private void sendLan(){
        if(busy)return;
        if(selected.isEmpty()){status.setText("请先选择 APK");return;}
        InstallTarget receiver;
        String code;
        try {
            String host=lanAddress.getText().toString().trim();
            receiver=InstallTarget.parse(host.contains(":")?host:host+":"+ApkTransfer.PORT);
            code=ApkTransfer.normalizeCode(lanCode.getText().toString());
        }catch(IllegalArgumentException error){status.setText(error.getMessage());return;}
        getPreferences(0).edit().putString("lan_address",receiver.host+":"+receiver.port).apply();
        List<Uri> batch=new ArrayList<>(selected);
        int token=++generation;
        LanApkSender sender=new LanApkSender();
        lanSender=sender;canceled=false;busy(true);
        status.setText("正在准备文件，请保持手表的接收页打开…");
        executor.execute(()->{
            List<LanApkSender.FileEntry> files=new ArrayList<>();
            String result;
            try(LanApkSender ignored=sender){
                long total=0;
                for(Uri uri:batch){
                    File file=copy(uri,ApkTransfer.MAX_BYTES-total);
                    files.add(new LanApkSender.FileEntry(file,name(uri)));
                    total+=file.length();
                    if(getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(),0)==null)
                        throw new IOException("所选文件中包含无法识别的完整 APK");
                }
                update(token,"正在投送，请保持两端连在同一 Wi-Fi…");
                sender.send(receiver,code,files);
                result="手表已收到 "+files.size()+" 个 APK。请在手表逐个点击安装。";
            }catch(javax.net.ssl.SSLHandshakeException error){
                result="无法确认接收设备，请核对手表当前地址及投送码。";
            }catch(java.net.ConnectException|java.net.SocketTimeoutException error){
                result="连接失败。请确认两端在同一 Wi-Fi，并在手表重新打开「接收 APK」，核对当前地址。";
            }catch(Exception error){result=message(error);}
            finally{
                for(LanApkSender.FileEntry item:files)item.file.delete();
            }
            String output=result;
            main.post(()->{
                if(token!=generation||isDestroyed())return;
                lanSender=null;busy(false);
                status.setText(canceled?"已取消投送。":output);
                if(!canceled&&output.startsWith("手表已收到"))lanCode.setText("");
            });
        });
    }
    private synchronized AdbKeyPair keys()throws Exception{
        File privateFile=new File(getFilesDir(),"watch-adb-key"),publicFile=new File(getFilesDir(),"watch-adb-key.pub");
        if(!privateFile.exists()||!publicFile.exists())AdbKeyPair.generate(privateFile,publicFile);
        privateFile.setReadable(false,false);privateFile.setReadable(true,true);privateFile.setWritable(false,false);privateFile.setWritable(true,true);
        return AdbKeyPair.read(privateFile,publicFile);
    }
    private Dadb connect(InstallTarget target)throws Exception{
        Dadb adb=Dadb.create(target.host,target.port,keys(),6000,60000,false);connection=adb;
        try {
            String model=adb.shell("getprop ro.product.model").getOutput().trim();
            String features=adb.shell("pm list features").getOutput();
            if(!features.contains("android.hardware.type.watch")&&!model.startsWith("OWW")&&!model.toLowerCase(Locale.ROOT).contains("watch"))throw new IOException("连接对象不是可识别的手表："+model);
            return adb;
        } catch(Exception error) {
            try { adb.close(); } catch(Exception ignored) {}
            throw error;
        }
    }
    private File copy(Uri uri)throws Exception{return copy(uri,ApkTransfer.MAX_BYTES);}
    private File copy(Uri uri,long maximum)throws Exception{
        if(maximum<=0)throw new IOException("所选 APK 总大小超过 512 MB");
        if(!"content".equals(uri.getScheme()))throw new IOException("请通过系统文件选择器选择 APK");
        File file=File.createTempFile("watch-install-",".apk",getCacheDir());
        try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(file)){
            if(in==null)throw new IOException("无法读取文件");byte[] buffer=new byte[65536];int n;long length=0;
            while((n=in.read(buffer))!=-1){if(canceled||Thread.currentThread().isInterrupted())throw new InterruptedIOException("已取消");length+=n;if(length>maximum)throw new IOException("APK 超过剩余的投送大小上限");out.write(buffer,0,n);}
            if(length==0)throw new IOException("APK 文件为空");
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
            }catch(Exception e){
                log.append(message(e)).append("\n可手填手表屏幕上的当前地址，或使用下方「电脑 USB 安装」。");
            }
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
    private void cancel(){
        if(!busy)return;
        canceled=true;Dadb adb=connection;LanApkSender sender=lanSender;
        if(adb!=null||sender!=null)new Thread(()->{
            if(adb!=null)try{adb.close();}catch(Exception ignored){}
            if(sender!=null)try{sender.close();}catch(IOException ignored){}
        },"OHealthInstallCancel").start();
        status.setText("正在取消并断开…");
    }
    private void applySyncedAddress(){
        if(syncedAddress==null||busy)return;SharedPreferences state=getSharedPreferences("watch_install_endpoint",0);
        long at=state.getLong("received",0),age=SystemClock.elapsedRealtime()-at;
        if(at<=0||age<0||age>12*60*60_000L){syncedAddress.setText("尚无近期蓝牙地址同步，可先手填地址或打开手表语音桥点同步。");return;}
        if(!state.getBoolean("wifi",false)){syncedAddress.setText("蓝牙桥报告：手表未连接 Wi-Fi，当前不能直连安装。");return;}
        String host=state.getString("host","");int port=state.getInt("port",0);String next=host+":"+(port>0?port:5555);
        syncedAddress.setText(state.getBoolean("ready",false)?"蓝牙桥已同步地址："+next:"蓝牙桥已同步 IP："+host+"；手表网络调试未开启。");
        if(getPreferences(0).getBoolean("auto_endpoint",true)&&!next.equals(lastSyncedAddress)){
            settingAddress=true;
            try{address.setText(next);}finally{settingAddress=false;}
            lastSyncedAddress=next;getPreferences(0).edit().putString("address",next).apply();
        }
    }
    public void onSharedPreferenceChanged(SharedPreferences p,String key){main.post(this::applySyncedAddress);}
    @Override protected void onResume(){super.onResume();applySyncedAddress();}
    @Override protected void onDestroy(){getSharedPreferences("watch_install_endpoint",0).unregisterOnSharedPreferenceChangeListener(this);cancel();generation++;executor.shutdownNow();super.onDestroy();}
}
