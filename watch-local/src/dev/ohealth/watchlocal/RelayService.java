package dev.ohealth.watchlocal;
import android.app.*;import android.bluetooth.*;import android.content.*;import android.net.Uri;import android.os.*;import android.util.Log;import org.json.*;import java.io.*;import java.util.concurrent.*;
public final class RelayService extends Service {
 private volatile boolean active,running;private BluetoothServerSocket server;
 private boolean watchingState;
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
  NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);nm.createNotificationChannel(new NotificationChannel("watch_voice",watch?"手机导航联动":"手表米家语音",NotificationManager.IMPORTANCE_LOW));
  PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  if(watch&&CompanionFeatures.has(this,CompanionFeatures.INSTALL_ENDPOINT))WatchEndpointSync.start(this);
  startForeground(7470,new Notification.Builder(this,"watch_voice").setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle(watch?"手机导航提醒已启用":"手表米家语音已启用").setContentText(watch?"接收已配对手机的导航节点与震感设置":"通过已配对手表接收米家直连指令").setContentIntent(open).setOngoing(true).build());
  if(!watchingState){registerReceiver(bluetoothState,new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));watchingState=true;}
  active=true;startListener();return START_STICKY;
 }
 private synchronized void startListener(){BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();if(active&&!running&&bt!=null&&bt.isEnabled()){running=true;new Thread(this::listen,"WatchVoiceServer").start();}}
 private void listen(){
  try{
   Pairing pair=Pairing.load(this);
   if(!(CompanionFeatures.isWatch(this)?"watch":"phone").equals(pair.role))return;
   if(pair.role.equals("watch"))WatchHaptics.start(this);if(!active)return;
   BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();if(bt==null||!bt.isEnabled())throw new IOException("bluetooth disabled");
   boolean isPhone=pair.role.equals("phone");
   server=bt.listenUsingRfcommWithServiceRecord(isPhone?"OHealth Phone Voice":"OHealth Watch Haptics",
           isPhone?Wire.PHONE_UUID:Wire.UUID);RelayTrace.mark(this,"listener","ready");Log.i("WatchVoiceRelay","secure Bluetooth listener ready");
   while(running){BluetoothSocket socket=server.accept();if(!pair.peer.equalsIgnoreCase(socket.getRemoteDevice().getAddress())||socket.getRemoteDevice().getBondState()!=BluetoothDevice.BOND_BONDED){Log.w("WatchVoiceRelay","unpaired incoming socket dropped");socket.close();continue;}RequestWake awake=new RequestWake(this,"phone");RelayTrace.mark(this,"phone","accepted");try{clients.execute(()->{try(RequestWake hold=awake){handle(socket,pair);}});}catch(RejectedExecutionException e){awake.close();socket.close();}}
  }catch(Exception e){Log.w("WatchVoiceRelay","listener stopped: "+e.getClass().getSimpleName());}
  finally{try{if(server!=null)server.close();}catch(Exception ignored){}running=false;BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();if(active&&bt!=null&&bt.isEnabled())try{timeouts.schedule(this::startListener,5,TimeUnit.SECONDS);}catch(RejectedExecutionException ignored){}}
 }
 private void handle(BluetoothSocket socket,Pairing pair){
  String phase="hello";
  ScheduledFuture<?> guard=timeouts.schedule(()->{try{socket.close();}catch(Exception ignored){}},20,TimeUnit.SECONDS);
  try{
   DataInputStream in=new DataInputStream(socket.getInputStream());DataOutputStream out=new DataOutputStream(socket.getOutputStream());String nonce=Wire.nonce();
   Wire.write(out,pair.key,"hello",new JSONObject().put("version",1).put("nonce",nonce));
   RelayTrace.mark(this,"phone","hello-sent");
   phase="request";JSONObject request=Wire.read(in,pair.key,"request");if(request.getInt("version")!=1||!nonce.equals(request.getString("nonce")))throw new SecurityException("nonce mismatch");
   String id=request.getString("id"),query=request.getString("query"),mode=request.getString("mode");
   if(mode.equals("endpoint")&&!CompanionFeatures.has(this,CompanionFeatures.INSTALL_ENDPOINT))throw new SecurityException("endpoint disabled");
   if(!id.matches("[a-zA-Z0-9-]{16,64}")||query.length()>(pair.role.equals("watch")?1024:256)
     ||(pair.role.equals("watch")?!mode.equals("haptic"):!(mode.equals("match")||mode.equals("execute")||mode.equals("probe")||mode.equals("endpoint"))))throw new SecurityException("invalid request");
   Bundle extras=new Bundle();extras.putString("id",id);extras.putString("query",query);extras.putString("mode",mode);
   RelayTrace.mark(this,"phone","provider:"+mode);
   phase="provider";Bundle result=pair.role.equals("watch")?WatchHaptics.accept(this,query,id):getContentResolver().call(Uri.parse("content://dev.ohealth.bridge.watch.voice"),mode.equals("endpoint")?"endpoint":"voice",null,extras);
   JSONObject reply=new JSONObject().put("version",1).put("nonce",nonce).put("id",id).put("matched",result!=null&&result.getBoolean("matched",false)).put("ok",result!=null&&result.getBoolean("ok",false)).put("message",result==null?"手机接口未返回结果":result.getString("message","手机接口未返回结果"));
   phase="response";Wire.write(out,pair.key,"response",reply);RelayTrace.mark(this,"phone","reply:"+mode+":"+reply.getBoolean("ok"));Log.i("WatchVoiceRelay","completed mode="+mode+" matched="+reply.getBoolean("matched")+" ok="+reply.getBoolean("ok"));
  }catch(Exception e){RelayTrace.mark(this,"phone","error:"+phase+":"+e.getClass().getSimpleName());Log.w("WatchVoiceRelay","request ended: "+phase+":"+e.getClass().getSimpleName());}
  finally{guard.cancel(false);try{socket.close();}catch(Exception ignored){}}
 }
 public void onDestroy(){active=false;running=false;if(watchingState){unregisterReceiver(bluetoothState);watchingState=false;}try{if(server!=null)server.close();}catch(Exception ignored){}clients.shutdownNow();timeouts.shutdownNow();super.onDestroy();}
}
