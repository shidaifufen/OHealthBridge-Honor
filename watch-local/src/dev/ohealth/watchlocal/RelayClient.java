package dev.ohealth.watchlocal;
import android.content.*;import android.bluetooth.*;import java.io.*;import java.util.concurrent.*;import org.json.*;
final class RelayClient {
 private static final java.util.concurrent.locks.ReentrantLock connection =
   new java.util.concurrent.locks.ReentrantLock(true);
 private static final ScheduledExecutorService timeouts=Executors.newSingleThreadScheduledExecutor();
 static JSONObject request(Context c,String query,String mode,String id)throws Exception{
  boolean endpoint="endpoint".equals(mode);
  if (endpoint) {
   if(!connection.tryLock(0,TimeUnit.MILLISECONDS))throw new IOException("relay busy");
  } else if (!connection.tryLock(7,TimeUnit.SECONDS)) {
   throw new NotSubmittedException(new IOException("relay busy"));
  }
  try {
   try { return exchange(c,query,mode,id); }
   catch (NotSubmittedException e) {
    if(endpoint || "haptic".equals(mode) || !(e.getCause() instanceof IOException))throw e;
    Thread.sleep(250);
    return exchange(c,query,mode,id);
   }
  } finally { connection.unlock(); }
 }

 static final class NotSubmittedException extends IOException {
  NotSubmittedException(Exception cause) { super(cause); }
 }

 private static JSONObject exchange(Context c,String query,String mode,String id)throws Exception{
  boolean haptic="haptic".equals(mode), endpoint="endpoint".equals(mode);
  Pairing pair;
  BluetoothSocket socket;
  try {
   pair=Pairing.load(c);if(pair.role.equals("phone")&&!haptic)throw new IllegalStateException("wrong role");
   BluetoothAdapter adapter=BluetoothAdapter.getDefaultAdapter();
   if(adapter==null||!adapter.isEnabled())throw new IllegalStateException("bluetooth disabled");
   BluetoothDevice peer=adapter.getRemoteDevice(pair.peer);
   if(peer.getBondState()!=BluetoothDevice.BOND_BONDED)throw new SecurityException("peer no longer paired");
   socket=peer.createRfcommSocketToServiceRecord(haptic?Wire.UUID:Wire.PHONE_UUID);
  } catch(Exception unavailable) {
   throw new NotSubmittedException(unavailable);
  }
  ScheduledFuture<?> timeout=closeAfter(socket,endpoint?5:7);
  String phase="connect";
  try(RequestWake awake=new RequestWake(c,"watch")){
   RelayTrace.mark(c,"watch",phase);socket.connect();phase="hello";RelayTrace.mark(c,"watch",phase);
   DataInputStream in=new DataInputStream(socket.getInputStream());
   DataOutputStream out=new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
   JSONObject hello=Wire.read(in,pair.key,"hello");String nonce=hello.getString("nonce");if(hello.getInt("version")!=1)throw new IOException("version mismatch");
   if (!haptic && !endpoint) {
    timeout.cancel(false);
    timeout=closeAfter(socket,16);
   }
   phase="submit";RelayTrace.mark(c,"watch",phase);
   Wire.write(out,pair.key,"request",new JSONObject().put("version",1).put("nonce",nonce).put("id",id).put("mode",mode).put("query",query));
   phase="response";RelayTrace.mark(c,"watch",phase);
   JSONObject result=Wire.read(in,pair.key,"response");if(!nonce.equals(result.getString("nonce"))||!id.equals(result.getString("id")))throw new SecurityException("response mismatch");RelayTrace.mark(c,"watch","complete:"+result.optBoolean("ok"));return result;
  }catch(Exception e){RelayTrace.mark(c,"watch",mode+":"+phase+":"+e.getClass().getSimpleName());android.util.Log.w("WatchVoiceLink","failed mode="+mode+" stage="+phase+" type="+e.getClass().getSimpleName());
   if(phase.equals("connect") || phase.equals("hello"))
    throw new NotSubmittedException(e);
   throw e;
  }finally{timeout.cancel(false);try{socket.close();}catch(IOException ignored){}}
 }
 private static ScheduledFuture<?> closeAfter(BluetoothSocket socket,int seconds) {
  return timeouts.schedule(()->{try{socket.close();}catch(IOException ignored){}},seconds,TimeUnit.SECONDS);
 }
}
