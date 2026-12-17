package dev.ohealth.watchlocal;
import java.io.*;import java.nio.charset.StandardCharsets;import java.security.*;import javax.crypto.*;import javax.crypto.spec.SecretKeySpec;import org.json.*;import android.util.Base64;
final class Wire {
 static final java.util.UUID UUID=java.util.UUID.fromString("94287fd1-75b4-4ac2-8459-cc17833a6f20");
 // Keep watch-bound haptics on the existing service. Phone-bound traffic has its own SDP record.
 static final java.util.UUID PHONE_UUID=java.util.UUID.fromString("3202c41d-26d4-4cae-bf0a-d1dfdb223f83");
 private static byte[] mac(byte[]key,String kind,byte[]body)throws Exception{Mac m=Mac.getInstance("HmacSHA256");m.init(new SecretKeySpec(key,"HmacSHA256"));m.update(kind.getBytes(StandardCharsets.UTF_8));m.update((byte)0);return m.doFinal(body);}
 static void write(DataOutputStream out,byte[]key,String kind,JSONObject body)throws Exception{byte[]raw=body.toString().getBytes(StandardCharsets.UTF_8);JSONObject envelope=new JSONObject().put("body",Base64.encodeToString(raw,Base64.NO_WRAP)).put("mac",Base64.encodeToString(mac(key,kind,raw),Base64.NO_WRAP));byte[] data=envelope.toString().getBytes(StandardCharsets.UTF_8);if(data.length>8192)throw new IOException("oversized frame");out.writeInt(data.length);out.write(data);out.flush();}
 static JSONObject read(DataInputStream in,byte[]key,String kind)throws Exception{int len=in.readInt();if(len<=0||len>8192)throw new IOException("invalid frame");byte[]data=new byte[len];in.readFully(data);JSONObject e=new JSONObject(new String(data,StandardCharsets.UTF_8));byte[]body=Base64.decode(e.getString("body"),Base64.NO_WRAP),sig=Base64.decode(e.getString("mac"),Base64.NO_WRAP);if(!MessageDigest.isEqual(mac(key,kind,body),sig))throw new SecurityException("authentication failed");return new JSONObject(new String(body,StandardCharsets.UTF_8));}
 static String nonce(){byte[]bytes=new byte[24];new SecureRandom().nextBytes(bytes);return Base64.encodeToString(bytes,Base64.NO_WRAP);}
}
