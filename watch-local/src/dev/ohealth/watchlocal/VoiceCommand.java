package dev.ohealth.watchlocal;
final class VoiceCommand {
 final String query,mode;
 VoiceCommand(String q,String m){query=q;mode=m;}
 static VoiceCommand parse(String raw){
  if(raw==null||raw.length()>280)return null;String q=raw.trim().replaceFirst("[\\s，。！？,.!?]+$","");
  String[] prefixes={"用米家直连","让米家直连","通过米家直连","米家直连","用米家直联","米家直联","通过米家","让米家","用米家","米家"};
  String rest=null;for(String prefix:prefixes)if(q.startsWith(prefix)){rest=q.substring(prefix.length()).replaceFirst("^[\\s，。,:：]+","");break;}
  if(rest==null||rest.isEmpty()||rest.length()>256)return null;
  if(rest.equals("连接测试")||rest.equals("检查连接"))return new VoiceCommand("","probe");
  String mode="execute";if(rest.startsWith("测试")){mode="match";rest=rest.substring(2).replaceFirst("^[\\s，。,:：]+","");}
  if(rest.isEmpty())return null;
  return new VoiceCommand(rest,mode);
 }
}
