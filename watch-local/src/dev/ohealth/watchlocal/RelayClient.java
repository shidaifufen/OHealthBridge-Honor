package dev.ohealth.watchlocal;
import android.content.*;import android.bluetooth.*;import java.io.*;import java.util.concurrent.*;import org.json.*;
final class RelayClient {
 private static final ScheduledExecutorService timeouts=Executors.newSingleThreadScheduledExecutor();
 static JSONObject request(Context c,String query,String mode,String id)throws Exception{
  Pairing pair=Pairing.load(c);if(pair.role.equals("phone")&&!mode.equals("haptic"))throw new IOException("wrong role");
  BluetoothAdapter adapter=BluetoothAdapter.getDefaultAdapter();if(adapter==null||!adapter.isEnabled())throw new IOException("bluetooth disabled");
  BluetoothDevice peer=adapter.getRemoteDevice(pair.peer);if(peer.getBondState()!=BluetoothDevice.BOND_BONDED)throw new SecurityException("phone no longer paired");
  BluetoothSocket socket=peer.createRfcommSocketToServiceRecord(Wire.UUID);
  ScheduledFuture<?> timeout=timeouts.schedule(()->{try{socket.close();}catch(IOException ignored){}},mode.equals("haptic")?7:22,TimeUnit.SECONDS);
  String phase="connect";
  try(RequestWake awake=new RequestWake(c,"watch")){
   RelayTrace.mark(c,"watch",phase);socket.connect();phase="hello";RelayTrace.mark(c,"watch",phase);DataInputStream in=new DataInputStream(socket.getInputStream());DataOutputStream out=new DataOutputStream(socket.getOutputStream());
   JSONObject hello=Wire.read(in,pair.key,"hello");String nonce=hello.getString("nonce");if(hello.getInt("version")!=1)throw new IOException("version mismatch");
   phase="submit";RelayTrace.mark(c,"watch",phase);
   Wire.write(out,pair.key,"request",new JSONObject().put("version",1).put("nonce",nonce).put("id",id).put("mode",mode).put("query",query));
   phase="response";RelayTrace.mark(c,"watch",phase);
   JSONObject result=Wire.read(in,pair.key,"response");if(!nonce.equals(result.getString("nonce"))||!id.equals(result.getString("id")))throw new SecurityException("response mismatch");RelayTrace.mark(c,"watch","complete:"+result.optBoolean("ok"));return result;
  }catch(Exception e){RelayTrace.mark(c,"watch",phase+":"+e.getClass().getSimpleName());android.util.Log.w("WatchVoiceLink","failed stage="+phase+" type="+e.getClass().getSimpleName());throw e;
  }finally{timeout.cancel(false);socket.close();}
 }
}
