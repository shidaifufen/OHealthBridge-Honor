package dev.ohealth.bridge.commute;

import org.json.*;
import java.util.*;
import java.text.SimpleDateFormat;

/** Local station catalogue and truthful ETA normalization. No generated train positions. */
public final class MetroData {
    public interface Fetch { JSONObject arrivals(String line, String station) throws Exception; }
    private final Map<String,JSONObject> stations=new LinkedHashMap<>();
    private final Map<String,List<JSONObject>> lines=new TreeMap<>((a,b)->Integer.compare(Integer.parseInt(a),Integer.parseInt(b)));
    private final Fetch fetch;
    public MetroData(JSONObject index, Fetch fetch) throws Exception {
        this.fetch=fetch;JSONArray list=index.getJSONArray("stations");
        for(int i=0;i<list.length();i++){
            JSONObject s=list.getJSONObject(i);stations.put(s.getString("upstream_id"),s);
            JSONArray ls=s.getJSONArray("lines");
            for(int j=0;j<ls.length();j++)lines.computeIfAbsent(ls.getJSONObject(j).getString("id"),k->new ArrayList<>()).add(s);
        }
        for(Map.Entry<String,List<JSONObject>> e:lines.entrySet())e.getValue().sort(Comparator.comparingInt(s->membership(s,e.getKey()).optInt("order")));
    }
    private static JSONObject membership(JSONObject s,String line){
        JSONArray a=s.optJSONArray("lines");if(a!=null)for(int i=0;i<a.length();i++){JSONObject m=a.optJSONObject(i);if(m!=null&&line.equals(m.optString("id")))return m;}return new JSONObject();
    }
    private static boolean real(String n){return n.equals("7")||n.equals("9")||n.equals("11");}
    private static String str(Map<String,?> v,String k){Object s=v.get(k);return s==null?"":s.toString();}
    private static int num(Map<String,?> v,String k){try{return Integer.parseInt(str(v,k));}catch(Exception e){return 0;}}
    private static double dec(Map<String,?> v,String k){try{return Double.parseDouble(str(v,k));}catch(Exception e){return 0;}}
    private static String fold(String s){return s.toLowerCase(Locale.ROOT).replace("地铁", "").replace("号线", "").replace(" ", "");}
    private String[] parse(String id){String[] p=id.split(":");if(p.length!=3||!p[0].equals("sz")||!lines.containsKey(p[1])||!(p[2].equals("0")||p[2].equals("1")))throw new IllegalArgumentException("未知地铁线路");return p;}
    private List<JSONObject> ordered(String line,boolean reverse){List<JSONObject> r=new ArrayList<>(lines.get(line));if(reverse)Collections.reverse(r);return r;}
    private JSONObject direction(String line,boolean reverse) throws Exception {
        List<JSONObject> list=ordered(line,reverse);String start=list.get(0).getString("name"),end=list.get(list.size()-1).getString("name");
        String name=membership(list.get(0),line).optString("name",line+"号线");
        return new JSONObject().put("lineId","sz:"+line+":"+(reverse?1:0)).put("name","地铁"+name).put("lineNo",name)
            .put("direction",reverse?1:0).put("startStop",start).put("endStop",end).put("isSubway",true);
    }
    private JSONObject stop(JSONObject s) throws Exception {return new JSONObject().put("stopId",s.getString("upstream_id")).put("name",s.getString("name")).put("lat",s.optDouble("lat")).put("lng",s.optDouble("lng")).put("isSubway",true);}
    public JSONObject dispatch(String endpoint,Map<String,?> v,long now) throws Exception {
        switch(endpoint){
            case "search":{
                String q=fold(str(v,"keyword"));JSONArray ls=new JSONArray(),ss=new JSONArray();
                for(String n:lines.keySet()){
                    String display=membership(lines.get(n).get(0),n).optString("name",n+"号线");
                    if(q.isEmpty()||n.equals(q)||!q.matches("[0-9]+")&&fold(display).contains(q)){ls.put(direction(n,false));ls.put(direction(n,true));}
                }
                for(JSONObject s:stations.values())if(q.isEmpty()||fold(s.getString("name")).contains(q)||s.getString("slug").contains(q))ss.put(stop(s));
                return new JSONObject().put("lines",ls).put("stops",ss);
            }
            case "nearby":{
                double lat=dec(v,"lat"),lng=dec(v,"lng");JSONArray out=new JSONArray();
                if(lat==0||lng==0)return new JSONObject().put("stops",out);
                List<JSONObject> sorted=new ArrayList<>(stations.values());sorted.sort(Comparator.comparingDouble(s->distance(lat,lng,s.optDouble("lat"),s.optDouble("lng"))));
                int limit=Math.max(1,Math.min(20,num(v,"limit")));
                for(JSONObject s:sorted){double d=distance(lat,lng,s.optDouble("lat"),s.optDouble("lng"));if(d>2500||out.length()>=limit)break;out.put(stop(s).put("distanceMeters",Math.round(d)));}
                return new JSONObject().put("stops",out);
            }
            case "stop":{
                JSONObject s=stations.get(str(v,"stopId"));if(s==null)throw new IllegalArgumentException("未知地铁站");JSONArray ls=new JSONArray();
                JSONArray memberships=s.getJSONArray("lines");for(int i=0;i<memberships.length();i++){String n=memberships.getJSONObject(i).getString("id");for(boolean reverse:new boolean[]{false,true}){
                    Map<String,Object> request=new HashMap<>();request.put("lineId","sz:"+n+":"+(reverse?1:0));request.put("stationId",s.getString("upstream_id"));
                    JSONObject detail=line(request,now,true);
                    ls.put(new JSONObject().put("line",detail.getJSONObject("line")).put("statusText",detail.getString("statusDescription")).put("buses",detail.getJSONArray("buses")));
                }}
                return new JSONObject().put("stops",new JSONArray().put(stop(s).put("lines",ls)));
            }
            case "line":return line(v,now,false);
            case "arrivals":return line(v,now,true);
            default:throw new IllegalArgumentException("未知地铁请求");
        }
    }
    private JSONObject line(Map<String,?> v,long now,boolean live) throws Exception {
        String[] p=parse(str(v,"lineId"));String n=p[1];boolean reverse=p[2].equals("1");List<JSONObject> list=ordered(n,reverse);
        JSONArray stops=new JSONArray();int target=0;
        for(int i=0;i<list.size();i++){JSONObject s=list.get(i);stops.put(stop(s).put("order",i+1));if(s.getString("upstream_id").equals(str(v,"stationId")))target=i+1;}
        if(target==0)target=num(v,"targetOrder");
        if(target<1||target>list.size()){
            double lat=dec(v,"userLat"),lng=dec(v,"userLng");target=1;
            if(lat!=0&&lng!=0){double best=Double.MAX_VALUE;for(int i=0;i<list.size();i++){JSONObject s=list.get(i);double d=distance(lat,lng,s.optDouble("lat"),s.optDouble("lng"));if(d<best){best=d;target=i+1;}}}
        }
        JSONObject station=list.get(target-1),member=membership(station,n);JSONObject sched=member.optJSONObject(reverse?"left_schedule":"right_schedule");
        JSONObject dir=direction(n,reverse);boolean weekend=weekend(now);String suffix=weekend?"rest":"work";
        if(sched!=null){dir.put("firstTime",clock(sched.optString("first_"+suffix))).put("lastTime",clock(sched.optString("last_"+suffix)));}
        JSONObject result=new JSONObject().put("line",dir).put("reverse",direction(n,!reverse)).put("stops",stops).put("targetOrder",target)
            .put("buses",new JSONArray()).put("operatingState","NO_REALTIME").put("statusDescription","仅线路站表，暂无实时到站");
        if(!live)return result;
        if(!real(n))return result;
        if(target==list.size())return result.put("statusDescription","当前方向已到终点站");
        JSONObject raw;
        try{raw=fetch.arrivals(n,station.getString("upstream_id"));}catch(Exception e){return result.put("statusDescription","实时接口暂不可用，保留线路站表");}
        JSONObject normalized=normalize(raw,reverse,target,now);result.put("buses",normalized.getJSONArray("buses"));
        result.put("operatingState",normalized.getString("operatingState")).put("statusDescription",normalized.getString("statusDescription"));
        JSONArray buses=normalized.getJSONArray("buses");
        if(buses.length()>0){String summary=station.getString("name")+"："+buses.getJSONObject(0).getString("expectedArrivalTimeText");
            if(buses.length()>1)summary+="，下一班"+buses.getJSONObject(1).getString("expectedArrivalTimeText");
            result.put("statusDescription",summary+" · 实时到站");}
        return result;
    }
    public static JSONObject normalize(JSONObject raw,boolean reverse,int target,long now) throws Exception {
        JSONArray trains=new JSONArray();JSONObject out=new JSONObject().put("buses",trains).put("operatingState","NO_REALTIME").put("statusDescription","暂无有效实时到站");
        long timestamp=parseTime(raw.optString("timestamp"));long age=now-timestamp;
        if(!"200".equals(raw.optString("code"))||timestamp<=0||age>90000||age< -60000)return out.put("statusDescription","实时数据已过期或不可用");
        JSONObject data=raw.optJSONObject("data"),pair=data==null?null:data.optJSONObject(reverse?"leftTrainArrive":"rightTrainArrive");if(pair==null)return out;
        Set<String> seen=new HashSet<>();
        for(int i=1;i<=2;i++){
            String id=pair.optString("trainId"+i).trim(),text=pair.optString("arriveTime"+i).trim();if(id.isEmpty()||id.equals("null")||!seen.add(id))continue;
            long at=parseTime(pair.optString("arriveDate"+i));int seconds;
            if(at>0)seconds=(int)Math.ceil((at-now)/1000.0);else {int eta=parseEta(text);seconds=eta<0?-1:eta==0&&age<=30000?0:eta-(int)Math.max(0,age/1000);}
            if(seconds< -30||seconds>7200||seconds<0&&at<=0)continue;seconds=Math.max(0,seconds);
            // ETA is not a train location: order 0 prevents inferred boarding from a fabricated position.
            trains.put(new JSONObject().put("busId",id).put("plateOrFleetNo",id).put("order",0).put("etaSeconds",seconds)
                .put("isArrived",seconds==0).put("expectedArrivalTimeText",seconds==0?"即将到站":(int)Math.ceil(seconds/60.0)+"分钟"));
        }
        if(trains.length()>0)out.put("operatingState","RUNNING").put("statusDescription","深圳地铁实时到站 · 不提供列车位置");
        return out;
    }
    public static int parseEta(String s){
        if(s.equals("即将到站")||s.equals("已到站")||s.equals("到站")||s.equals("列车到站")||s.equals("列车进站"))return 0;
        if(s.matches("\\d{1,3}分钟\\d{1,2}秒")){String[] p=s.split("分钟");return Integer.parseInt(p[0])*60+Integer.parseInt(p[1].substring(0,p[1].length()-1));}
        if(s.matches("\\d{1,3}分钟"))return Integer.parseInt(s.substring(0,s.length()-2))*60;
        if(s.matches("\\d{1,4}秒"))return Integer.parseInt(s.substring(0,s.length()-1));
        if(s.matches("\\d{1,3}:\\d{2}")){String[] p=s.split(":");int sec=Integer.parseInt(p[1]);return sec<60?Integer.parseInt(p[0])*60+sec:-1;}
        return -1;
    }
    private static String clock(String s){return s.matches("\\d{2}:\\d{2}")?s:"";}
    public static long parseTime(String s){try{SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT);f.setLenient(false);f.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));if(s.length()!=19)return -1;return f.parse(s).getTime();}catch(Exception e){return -1;}}
    private static boolean weekend(long n){Calendar c=Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));c.setTimeInMillis(n);return c.get(Calendar.DAY_OF_WEEK)==Calendar.SATURDAY||c.get(Calendar.DAY_OF_WEEK)==Calendar.SUNDAY;}
    private static double distance(double a,double b,double c,double d){double x=Math.toRadians(c-a),y=Math.toRadians(d-b);double s=Math.sin(x/2)*Math.sin(x/2)+Math.cos(Math.toRadians(a))*Math.cos(Math.toRadians(c))*Math.sin(y/2)*Math.sin(y/2);return 6371000*2*Math.asin(Math.sqrt(Math.min(1,s)));}
}
