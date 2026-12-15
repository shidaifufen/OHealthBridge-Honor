package dev.ohealth.watchlocal;
import android.content.*;import android.bluetooth.*;import org.json.*;import java.io.*;import java.nio.charset.StandardCharsets;import java.util.*;
final class Pairing {
 final String role,peer;final byte[] key;
 Pairing(String r,String p,byte[] k){role=r;peer=p;key=k;}
 static Pairing load(Context c)throws Exception{
  File f=new File(c.getFilesDir(),"pair.json");if(!f.isFile()||f.length()>4096)throw new IOException("not paired");
  ByteArrayOutputStream b=new ByteArrayOutputStream();try(InputStream in=new FileInputStream(f)){byte[] buf=new byte[1024];int n;while((n=in.read(buf))!=-1)b.write(buf,0,n);}
  JSONObject j=new JSONObject(new String(b.toByteArray(),StandardCharsets.UTF_8));String role=j.getString("role"),peer=j.getString("peer"),hex=j.getString("key");
  if(!(role.equals("phone")||role.equals("watch"))||!BluetoothAdapter.checkBluetoothAddress(peer)||!hex.matches("[0-9a-f]{64}"))throw new IOException("invalid pairing");
  byte[] key=new byte[32];for(int i=0;i<32;i++)key[i]=(byte)Integer.parseInt(hex.substring(i*2,i*2+2),16);
  return new Pairing(role,peer,key);
 }
 static void inventory(Context c){try{JSONArray a=new JSONArray();BluetoothAdapter bt=BluetoothAdapter.getDefaultAdapter();if(bt!=null)for(BluetoothDevice d:bt.getBondedDevices())a.put(new JSONObject().put("name",d.getName()).put("address",d.getAddress()).put("type",d.getType()));try(FileOutputStream out=c.openFileOutput("bonded.json",Context.MODE_PRIVATE)){out.write(a.toString().getBytes(StandardCharsets.UTF_8));}}catch(Exception ignored){}}
}
