package dev.ohealth.bridge.mijia;
import android.content.SharedPreferences;import android.os.Bundle;import org.json.*;import java.security.*;import java.nio.charset.StandardCharsets;import java.util.*;import java.util.concurrent.Callable;
/** Durable at-most-once submission for a request ID, including uncertain failures. */
final class ExecutionJournal {
 static synchronized Bundle execute(SharedPreferences journal,String id,String query,Callable<Bundle> execute)throws Exception{
  String hash=hash(query),previous=journal.getString(id,null);
  if(previous!=null){JSONObject old=new JSONObject(previous);if(!hash.equals(old.optString("hash")))return result(false,false,"重复请求内容不一致，已拒绝");return result(old.optBoolean("matched",true),old.optBoolean("ok",false),old.optString("message","此指令已提交，结果未确认，请检查设备"));}
  SharedPreferences.Editor edit=journal.edit();long now=System.currentTimeMillis();
  for(Map.Entry<String,?> entry:journal.getAll().entrySet())try{if(now-new JSONObject(String.valueOf(entry.getValue())).optLong("time",0)>86400000L)edit.remove(entry.getKey());}catch(Exception ignored){edit.remove(entry.getKey());}
  JSONObject record=new JSONObject().put("hash",hash).put("time",now).put("matched",true).put("ok",false).put("message","此指令已提交，结果未确认，请检查设备；不会自动重试");
  if(!edit.putString(id,record.toString()).commit())return result(true,false,"无法保存去重记录，未执行");
  Bundle actual;
  try{actual=execute.call();}catch(Exception e){return result(true,false,record.getString("message"));}
  boolean ok=actual!=null&&actual.getBoolean("ok",false);String message=actual==null?"":actual.getString("replyText","");
  if(message==null||message.trim().isEmpty())message=ok?"米家指令已执行":"米家执行结果未确认，请检查设备；不会自动重试";
  record.put("ok",ok).put("message",message.substring(0,Math.min(512,message.length())));journal.edit().putString(id,record.toString()).commit();
  return result(true,ok,record.getString("message"));
 }
 private static String hash(String s)throws Exception{byte[] h=MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte v:h)b.append(String.format(java.util.Locale.ROOT,"%02x",v&255));return b.toString();}
 private static Bundle result(boolean matched,boolean ok,String text){Bundle b=new Bundle();b.putBoolean("matched",matched);b.putBoolean("ok",ok);b.putString("message",text);return b;}
}
