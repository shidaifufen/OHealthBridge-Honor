package dev.ohealth.watchlocal;
import android.content.*;import android.bluetooth.*;import org.json.*;import java.io.*;import java.nio.charset.StandardCharsets;import java.util.*;
import android.util.AtomicFile;
final class Pairing {
 final String role,peer;final byte[] key;
 Pairing(String r,String p,byte[] k){role=r;peer=p;key=k;}
 static Pairing load(Context c)throws Exception{
  File f=new File(c.getFilesDir(),"pair.json");if(f.length()>4096)throw new IOException("invalid pairing");
  ByteArrayOutputStream b=new ByteArrayOutputStream();
  try(InputStream in=new AtomicFile(f).openRead()){
   byte[] buf=new byte[1024];int n;
   while((n=in.read(buf))!=-1){
    if(b.size()+n>4096)throw new IOException("invalid pairing");
    b.write(buf,0,n);
   }
  }
  JSONObject j=new JSONObject(new String(b.toByteArray(),StandardCharsets.UTF_8));String role=j.getString("role"),peer=j.getString("peer"),hex=j.getString("key");
  if(!(role.equals("phone")||role.equals("watch"))||!BluetoothAdapter.checkBluetoothAddress(peer)||!hex.matches("[0-9a-f]{64}"))throw new IOException("invalid pairing");
  byte[] key=new byte[32];for(int i=0;i<32;i++)key[i]=(byte)Integer.parseInt(hex.substring(i*2,i*2+2),16);
  return new Pairing(role,peer,key);
 }
 static void save(Context context,String role,String peer,String code)throws Exception {
  if (!("watch".equals(role)||"phone".equals(role))||!BluetoothAdapter.checkBluetoothAddress(peer))
   throw new IllegalArgumentException("Invalid peer");
  String normalized=normalizeCode(code);
  if (!normalized.matches("[0-9a-f]{32}")) throw new IllegalArgumentException("Invalid pairing code");
  byte[] key=java.security.MessageDigest.getInstance("SHA-256")
          .digest(("ohealth-pairing-v1:"+normalized).getBytes(StandardCharsets.US_ASCII));
  JSONObject value=new JSONObject().put("role",role).put("peer",peer).put("key",hex(key));
  AtomicFile file=new AtomicFile(new File(context.getFilesDir(),"pair.json"));
  FileOutputStream out=file.startWrite();
  try {
   out.write(value.toString().getBytes(StandardCharsets.UTF_8));
   file.finishWrite(out);
  } catch(IOException|RuntimeException error) {
   file.failWrite(out);
   throw error;
  }
 }
 static String normalizeCode(String code){
  return code.replaceAll("[\\s-]","").toLowerCase(Locale.ROOT);
 }
 static String pairingCode(){
  byte[] random=new byte[16];new java.security.SecureRandom().nextBytes(random);
  return hex(random);
 }
 private static String hex(byte[] value){
  char[] alphabet="0123456789abcdef".toCharArray(),text=new char[value.length*2];
  for(int i=0;i<value.length;i++){int n=value[i]&255;text[i*2]=alphabet[n>>>4];text[i*2+1]=alphabet[n&15];}
  return new String(text);
 }
 static void inventory(Context c){try{JSONArray a=new JSONArray();BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();if(bt!=null)for(BluetoothDevice d:bt.getBondedDevices())a.put(new JSONObject().put("name",d.getName()).put("address",d.getAddress()).put("type",d.getType()));try(FileOutputStream out=c.openFileOutput("bonded.json",Context.MODE_PRIVATE)){out.write(a.toString().getBytes(StandardCharsets.UTF_8));}}catch(Exception ignored){}}
}
