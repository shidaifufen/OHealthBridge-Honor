package dev.ohealth.bridge.commute;
import org.json.*;
import java.nio.file.*;
import java.util.*;
public final class MetroDataTest {
    private static int checks;
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private static Map<String,Object> vars(String... kv){Map<String,Object> m=new HashMap<>();for(int i=0;i<kv.length;i+=2)m.put(kv[i],kv[i+1]);return m;}
    public static void main(String[] args)throws Exception{
        long now=MetroData.parseTime("2026-12-14 12:00:00");
        JSONObject pair=new JSONObject().put("trainId1","0913").put("arriveDate1","2026-12-14 12:02:00").put("arriveTime1","2分钟")
            .put("trainId2","0915").put("arriveTime2","5分钟");
        JSONObject raw=new JSONObject().put("code","200").put("timestamp","2026-12-14 12:00:00").put("data",new JSONObject().put("rightTrainArrive",pair));
        JSONObject valid=MetroData.normalize(raw,false,6,now);JSONArray b=valid.getJSONArray("buses");
        check(b.length()==2,"two live trains");check(b.getJSONObject(0).getInt("etaSeconds")==120,"absolute ETA");
        check(b.getJSONObject(1).getInt("etaSeconds")==300,"relative ETA");check(b.getJSONObject(0).getInt("order")==0,"no invented vehicle position");
        check(MetroData.normalize(raw,false,6,now+91000).getJSONArray("buses").length()==0,"stale data removed");
        check(MetroData.normalize(raw,false,6,now-61000).getJSONArray("buses").length()==0,"future timestamps rejected");
        check(MetroData.normalize(raw,true,6,now).getJSONArray("buses").length()==0,"directions do not cross");
        pair.put("trainId2","0913");check(MetroData.normalize(raw,false,6,now).getJSONArray("buses").length()==1,"duplicate IDs removed");
        pair.put("trainId2","0915").put("arriveTime2","--");check(MetroData.normalize(raw,false,6,now).getJSONArray("buses").length()==1,"unknown ETA removed");
        check(MetroData.parseEta("3分钟15秒")==195,"minutes seconds");check(MetroData.parseEta("列车进站")==0,"entering station");
        check(MetroData.parseEta("暂停服务")==-1,"not a duration");check(MetroData.parseEta("3:70")==-1,"invalid clock");
        check(MetroData.parseTime("2026-02-30 12:00:00")==-1,"strict dates");
        JSONObject index=new JSONObject(new String(Files.readAllBytes(Paths.get(args[0])),"UTF-8"));
        final int[] calls={0};MetroData data=new MetroData(index,(line,station)->{calls[0]++;return raw;});
        JSONArray found=data.dispatch("search",vars("keyword","3号线"),now).getJSONArray("lines");
        check(found.length()==2,"precise line search");check(data.dispatch("search",vars("keyword","地铁3号线"),now).getJSONArray("lines").length()==2,"metro prefix");
        check(data.dispatch("search",vars("keyword","1号线"),now).getJSONArray("lines").length()==2,"leading zero operator ID normalized");
        check(data.dispatch("line",vars("lineId","sz:66:0"),now).getJSONObject("line").getString("name").contains("支线"),"branch keeps official name");
        check(data.dispatch("search",vars("keyword","支线"),now).getJSONArray("lines").length()>=2,"branch name searchable");
        JSONObject shixia=data.dispatch("search",vars("keyword","石厦"),now).getJSONArray("stops").getJSONObject(0);
        String id=shixia.getString("stopId");check(id.equals("1403617075857534977"),"Shixia stable operator ID");
        JSONArray options=data.dispatch("stop",vars("stopId",id),now).getJSONArray("stops").getJSONObject(0).getJSONArray("lines");
        check(options.length()==4,"Shixia lines 3/7 in both directions");
        JSONObject three=data.dispatch("arrivals",vars("lineId","sz:3:0","stationId",id),now);
        check(three.getString("operatingState").equals("NO_REALTIME"),"unsupported line honest");check(three.getJSONArray("buses").length()==0,"no fake line3 arrivals");
        JSONObject forward=data.dispatch("line",vars("lineId","sz:3:0","stationId",id),now);
        JSONObject backward=data.dispatch("line",vars("lineId","sz:3:1","stationId",id),now);
        check(forward.getJSONObject("line").getString("endStop").equals(backward.getJSONObject("line").getString("startStop")),"reverse endpoints");
        JSONArray stops=forward.getJSONArray("stops");check(stops.getJSONObject(forward.getInt("targetOrder")-1).getString("name").equals("石厦"),"selected station order");
        JSONArray nearby=data.dispatch("nearby",vars("lat","22.5237","lng","114.0536","limit","5"),now).getJSONArray("stops");
        check(nearby.length()>0&&nearby.getJSONObject(0).getString("name").equals("石厦"),"nearby uses local coordinates");
        boolean rejected=false;try{data.dispatch("line",vars("lineId","https://example.com"),now);}catch(IllegalArgumentException e){rejected=true;}check(rejected,"reject arbitrary target");
        System.out.println("MetroData: "+checks+" checks passed; index="+index.getJSONArray("stations").length()+" stations");
    }
}
