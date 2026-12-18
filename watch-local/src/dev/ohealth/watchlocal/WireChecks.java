package dev.ohealth.watchlocal;
import java.io.*;import org.json.*;
final class WireChecks {
 static int run()throws Exception{
  int passed=0;byte[]key=new byte[32];java.util.Arrays.fill(key,(byte)7);ByteArrayOutputStream buf=new ByteArrayOutputStream();Wire.write(new DataOutputStream(buf),key,"request",new JSONObject().put("id","check-only"));byte[]frame=buf.toByteArray();if(!"check-only".equals(Wire.read(new DataInputStream(new ByteArrayInputStream(frame)),key,"request").getString("id")))throw new AssertionError("roundtrip");passed++;
  byte[]wrong=key.clone();wrong[0]++;try{Wire.read(new DataInputStream(new ByteArrayInputStream(frame)),wrong,"request");throw new AssertionError("wrong key");}catch(SecurityException expected){passed++;}
  try{Wire.read(new DataInputStream(new ByteArrayInputStream(frame)),key,"response");throw new AssertionError("reflection");}catch(SecurityException expected){passed++;}
  byte[]over={0,0,32,1};try{Wire.read(new DataInputStream(new ByteArrayInputStream(over)),key,"request");throw new AssertionError("oversize");}catch(IOException expected){passed++;}
  return passed + voiceCommands();
 }
 static int voiceCommands(){
  int passed=0;
  if(VoiceCommand.parse("打开台灯")!=null||VoiceCommand.parse("请不要米家直连打开台灯")!=null||VoiceCommand.parse("米家直连测试")!=null)throw new AssertionError("unowned command");passed++;
  VoiceCommand dry=VoiceCommand.parse("米家直连测试，打开台灯");if(dry==null||!dry.mode.equals("match")||!dry.query.equals("打开台灯"))throw new AssertionError("dry command");passed++;
  VoiceCommand real=VoiceCommand.parse("米家直连，打开台灯");if(real==null||!real.mode.equals("execute"))throw new AssertionError("command");passed++;
  String[] commands={"米家，打开床头灯","米家打开床头灯","用米家，打开床头灯"};
  for(String text:commands){VoiceCommand c=VoiceCommand.parse(text);if(c==null||!c.mode.equals("execute")||!c.query.equals("打开床头灯"))throw new AssertionError("short prefix");}passed++;
  VoiceCommand shortDry=VoiceCommand.parse("米家测试，打开床头灯。");if(shortDry==null||!shortDry.mode.equals("match")||!shortDry.query.equals("打开床头灯"))throw new AssertionError("short dry");passed++;
  VoiceCommand probe=VoiceCommand.parse("米家，连接测试。");if(probe==null||!probe.mode.equals("probe"))throw new AssertionError("short probe");passed++;
  if(VoiceCommand.parse("米家")!=null||VoiceCommand.parse("米家测试")!=null||VoiceCommand.parse("小米家打开床头灯")!=null||VoiceCommand.parse("不要米家打开床头灯")!=null)throw new AssertionError("prefix boundary");passed++;
  VoiceCommand natural=VoiceCommand.parse("小布小布，请帮我用米家直联，打开床头灯。");
  if(natural==null||!natural.query.equals("打开床头灯")||!natural.mode.equals("execute"))throw new AssertionError("natural explicit prefix");passed++;
  if(VoiceCommand.parse("小布，请不要用米家打开床头灯")!=null)throw new AssertionError("negative command not owned");passed++;
  VoiceCommand naturalProbe=VoiceCommand.parse("请用米家，检查连接");
  if(naturalProbe==null||!naturalProbe.query.isEmpty()||!naturalProbe.mode.equals("probe"))throw new AssertionError("natural read-only probe");passed++;
  return passed;
 }
}
