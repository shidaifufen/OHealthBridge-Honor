package dev.ohealth.watchlocal;
import android.app.*;import android.bluetooth.*;import android.content.*;import android.net.Uri;import android.os.*;import android.util.Log;import org.json.*;import java.io.*;import java.util.concurrent.*;
public final class RelayService extends Service {
 private static volatile RelayService instance;
 private int failures;
 static boolean listening(){
  RelayService current=instance;
  return current!=null&&current.active&&current.running&&current.server!=null&&current.server!=current.recovering;
 }
 static String status(Context c,boolean watch){
  if(!c.getSharedPreferences("relay",MODE_PRIVATE).getBoolean(watch?"navigation_enabled":"enabled",true))return "已停用";
  try{
   BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();
   if(bt==null||!bt.isEnabled())return "等待蓝牙开启";
  }catch(SecurityException denied){return "缺少蓝牙权限";}
  if(listening())return "蓝牙监听中";
  return instance==null?"未启动":"等待监听恢复";
 }
 private volatile boolean active,running;private volatile BluetoothServerSocket server;
 private volatile BluetoothServerSocket recovering;
 private volatile BluetoothServerSocket failedListener;
 private volatile long helloFailedAt;
 private boolean watchingState;
 private PhoneCallInbox callInbox;
 private final BroadcastReceiver bluetoothState=new BroadcastReceiver(){public void onReceive(Context c,Intent i){
  int state=i.getIntExtra(BluetoothAdapter.EXTRA_STATE,-1);
  if(state==BluetoothAdapter.STATE_ON)startListener();
  else if(state==BluetoothAdapter.STATE_TURNING_OFF||state==BluetoothAdapter.STATE_OFF)try{if(server!=null)server.close();}catch(Exception ignored){}
 }};
 private final ExecutorService clients=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(2),new ThreadPoolExecutor.AbortPolicy());
 private final ScheduledExecutorService timeouts=Executors.newSingleThreadScheduledExecutor();
 public IBinder onBind(Intent i){return null;}
 public int onStartCommand(Intent i,int flags,int id){
  boolean watch=CompanionFeatures.isWatch(this);
  if(!CompanionFeatures.has(this,watch?CompanionFeatures.NAVIGATION:CompanionFeatures.VOICE)){stopSelf();return START_NOT_STICKY;}
  if(!getSharedPreferences("relay",MODE_PRIVATE).getBoolean(watch?"navigation_enabled":"enabled",true)){
   stopSelf();return START_NOT_STICKY;
  }
  if(active){startListener();return START_STICKY;}
  if(!watch&&CompanionFeatures.has(this,CompanionFeatures.VOICE)){
   if (Build.VERSION.SDK_INT >= 34 && callInbox == null) {
    try {
     PhoneCallInbox inbox = new PhoneCallInbox();
     registerReceiver(inbox, new IntentFilter(dev.ohealth.transfer.CallDelivery.ACTION), RECEIVER_EXPORTED);
     callInbox = inbox;
     Log.i("WatchVoiceCall", "foreground_inbox_ready");
    } catch (RuntimeException failure) {
     Log.w("WatchVoiceCall", "foreground_inbox_unavailable " + failure.getClass().getSimpleName());
    }
   }
   try{CompanionCallService.registerPhoneAccount(this);}
   catch(RuntimeException failure){Log.w("WatchVoiceCall","phone_account_register_failed "+failure.getClass().getSimpleName());}
  }
  NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);nm.createNotificationChannel(new NotificationChannel("watch_voice",watch?"手机导航联动":"手表米家语音",NotificationManager.IMPORTANCE_LOW));
  PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  if(watch&&CompanionFeatures.has(this,CompanionFeatures.INSTALL_ENDPOINT))WatchEndpointSync.start(this);
  startForeground(7470,new Notification.Builder(this,"watch_voice").setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle(watch?"手机导航提醒已启用":"手表米家语音已启用").setContentText(watch?"接收已配对手机的导航节点与震感设置":"通过已配对手表接收米家直连指令").setContentIntent(open).setOngoing(true).build());
  if(!watchingState){registerReceiver(bluetoothState,new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));watchingState=true;}
  active=true;instance=this;startListener();return START_STICKY;
 }
 private synchronized void startListener(){BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();if(active&&!running&&bt!=null&&bt.isEnabled()){running=true;new Thread(this::listen,"WatchVoiceServer").start();}}
 private void listen(){
  try{
   Pairing pair=Pairing.load(this);
   if(!(CompanionFeatures.isWatch(this)?"watch":"phone").equals(pair.role))return;
   if(pair.role.equals("watch"))WatchHaptics.start(this);if(!active)return;
   BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();if(bt==null||!bt.isEnabled())throw new IOException("bluetooth disabled");
   boolean isPhone=pair.role.equals("phone");
   BluetoothServerSocket listener=bt.listenUsingRfcommWithServiceRecord(isPhone?"OHealth Phone Voice":"OHealth Watch Haptics",
           isPhone?Wire.PHONE_UUID:Wire.UUID);server=listener;
   if(!active)return;
   failures=0;
   RelayTrace.mark(this,"listener","ready");Log.i("WatchVoiceRelay","secure Bluetooth listener ready");
   while(running){BluetoothSocket socket=listener.accept();if(!pair.peer.equalsIgnoreCase(socket.getRemoteDevice().getAddress())||socket.getRemoteDevice().getBondState()!=BluetoothDevice.BOND_BONDED){Log.w("WatchVoiceRelay","unpaired incoming socket dropped");socket.close();continue;}RequestWake awake=new RequestWake(this,"phone");RelayTrace.mark(this,"phone","accepted");try{clients.execute(()->{try(RequestWake hold=awake){handle(socket,pair,listener);}});}catch(RejectedExecutionException e){awake.close();socket.close();}}
  }catch(Exception e){
   if(active)RelayTrace.mark(this,"listener","error:"+e.getClass().getSimpleName());
   Log.w("WatchVoiceRelay","listener stopped: "+e.getClass().getSimpleName());}
  finally{
   BluetoothServerSocket previous=server;
   try{if(previous!=null)previous.close();}catch(Exception ignored){}
   long retryMs=previous!=null&&previous==recovering?800:Math.min(120000L,5000L<<Math.min(5,failures++));
   server=null;recovering=null;running=false;
   BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();
   if(active&&bt!=null&&bt.isEnabled())try{timeouts.schedule(this::startListener,retryMs,TimeUnit.MILLISECONDS);}
   catch(RejectedExecutionException ignored){}
  }
 }
 private void handle(BluetoothSocket socket,Pairing pair,BluetoothServerSocket listener){
  String phase="hello";
  ScheduledFuture<?> guard=timeouts.schedule(()->{try{socket.close();}catch(Exception ignored){}},20,TimeUnit.SECONDS);
  try{
   DataInputStream in=new DataInputStream(socket.getInputStream());
   DataOutputStream out=new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));String nonce=Wire.nonce();
   Wire.write(out,pair.key,"hello",new JSONObject().put("version",1).put("nonce",nonce));
   failedListener=null;
   RelayTrace.mark(this,"phone","hello-sent");
   phase="request";JSONObject request=Wire.read(in,pair.key,"request");if(request.getInt("version")!=1||!nonce.equals(request.getString("nonce")))throw new SecurityException("nonce mismatch");
   String id=request.getString("id"),query=request.getString("query"),mode=request.getString("mode");
   if(mode.equals("endpoint")&&!CompanionFeatures.has(this,CompanionFeatures.INSTALL_ENDPOINT))throw new SecurityException("endpoint disabled");
   if(!id.matches("[a-zA-Z0-9-]{16,64}")||query.length()>(pair.role.equals("watch")?1024:256)
     ||(pair.role.equals("watch")?!mode.equals("haptic"):!(mode.equals("match")||mode.equals("execute")||mode.equals("probe")||mode.equals("endpoint")||mode.equals("call_answer")||mode.equals("call_decline"))))throw new SecurityException("invalid request");
   Bundle extras=new Bundle();extras.putString("id",id);extras.putString("query",query);extras.putString("mode",mode);
   RelayTrace.mark(this,"phone","provider:"+mode);
   Runnable confirmed = ("call_answer".equals(mode) || "call_decline".equals(mode))
           ? CompanionCallService.watchControlStarted(query) : null;
   phase="provider";Bundle result=pair.role.equals("watch")?WatchHaptics.accept(this,query,id):getContentResolver().call(Uri.parse("content://dev.ohealth.bridge.watch.voice"),mode.equals("endpoint")?"endpoint":"voice",null,extras);
   JSONObject reply=new JSONObject().put("version",1).put("nonce",nonce).put("id",id).put("matched",result!=null&&result.getBoolean("matched",false)).put("ok",result!=null&&result.getBoolean("ok",false)).put("message",result==null?"手机接口未返回结果":result.getString("message","手机接口未返回结果"));
   phase="response";
   Wire.write(out,pair.key,"response",reply);
   if (confirmed != null && reply.getBoolean("ok")) confirmed.run();
   RelayTrace.mark(this,"phone","reply:"+mode+":"+reply.getBoolean("ok"));
   Log.i("WatchVoiceRelay","completed mode="+mode+" matched="+reply.getBoolean("matched")+" ok="+reply.getBoolean("ok"));
  }catch(Exception e){RelayTrace.mark(this,"phone","error:"+phase+":"+e.getClass().getSimpleName());Log.w("WatchVoiceRelay","request ended: "+phase+":"+e.getClass().getSimpleName());
   if(e instanceof IOException&&phase.equals("hello"))recoverListener(listener);
  }
  finally{guard.cancel(false);try{socket.close();}catch(Exception ignored){}}
 }
 private void recoverListener(BluetoothServerSocket listener){
  long now=SystemClock.elapsedRealtime();
  if(active&&listener==server&&listener==failedListener&&now-helloFailedAt<30000){
   recovering=listener;failedListener=null;
   RelayTrace.mark(this,"listener","recovering_hello");
   try{listener.close();}catch(IOException ignored){}
   return;
  }
  failedListener=listener;helloFailedAt=now;
 }
 public void onDestroy(){
  if(instance==this)instance=null;
  active=false;
  running=false;
  if (callInbox != null) unregisterReceiver(callInbox);
  if(watchingState){unregisterReceiver(bluetoothState);watchingState=false;}
  try{if(server!=null)server.close();}catch(Exception ignored){}
  clients.shutdownNow();
  timeouts.shutdownNow();
  super.onDestroy();
 }
}
