package dev.ohealth.watchlocal;
final class VoiceCommand {
 final String query,mode;
 VoiceCommand(String q,String m){query=q;mode=m;}
 static VoiceCommand parse(String raw){
  if(raw==null||raw.length()>280)return null;String q=raw.trim().replaceFirst("[\\s，。！？,.!?]+$","");
  q=q.replaceFirst("^(?:小布小布|小布)[\\s，。,:：]+","")
      .replaceFirst("^(?:请帮我|帮我|请你|请)(?=(?:用|让|通过)米家)","");
  String[] prefixes={"用米家直连","让米家直连","通过米家直连","米家直连",
      "用米家直联","让米家直联","通过米家直联","米家直联","通过米家","让米家","用米家","米家"};
  String rest=null;for(String prefix:prefixes)if(q.startsWith(prefix)){rest=q.substring(prefix.length()).replaceFirst("^[\\s，。,:：]+","");break;}
  if(rest==null||rest.isEmpty()||rest.length()>256)return null;
  if(rest.equals("连接测试")||rest.equals("检查连接"))return new VoiceCommand("","probe");
  String lc=rest.toLowerCase(java.util.Locale.ROOT);
  if(lc.equals("接听")||lc.equals("接听来电")||lc.equals("接听电话")||lc.equals("接电话")||lc.equals("接听微信")||lc.equals("接听微信来电"))return new VoiceCommand("","call_answer");
  if(lc.equals("拒接")||lc.equals("拒绝来电")||lc.equals("拒接来电")||lc.equals("挂断")||lc.equals("不接")||lc.equals("拒绝微信来电"))return new VoiceCommand("","call_decline");
  String mode="execute";if(rest.startsWith("测试")){mode="match";rest=rest.substring(2).replaceFirst("^[\\s，。,:：]+","");}
  if(rest.isEmpty())return null;
  return new VoiceCommand(rest,mode);
 }
}
