package dev.ohealth.bridge.fluid;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Priority-ordered text for the small native watch card and its notification preview. */
final class TransitWatchText {
    final String action, target, route, extra, preview;
    private static final Pattern DISTANCE=Pattern.compile("(?:剩|步行)\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(公里|千米|米|km|m)",Pattern.CASE_INSENSITIVE);
    private static final Pattern PORT=Pattern.compile("([A-Za-z][A-Za-z0-9]*口|[0-9]+号口|[东南西北]口)(进站|出站)?");
    private static final Pattern DIRECTION=Pattern.compile("([^·，,\\n]+)方向");
    private static final Pattern ARRIVAL=Pattern.compile("([0-9]+)\\s*分钟到站");

    private TransitWatchText(String action,String target,String route,String extra){
        this.action=action;this.target=target;this.route=route;this.extra=extra;
        preview=join(target,route,"\n");
    }
    static TransitWatchText build(String state,String heading,String station,String line,String next,
                                  String detail,String eta,int meters){
        state=clean(state);heading=clean(heading);station=clean(station);line=clean(line);
        next=clean(next);detail=clean(detail);eta=clean(eta);
        String shortLine=line.replaceAll("[（(][^）)]*[）)]","").replaceFirst("^地铁(?=.*号线)","").trim();
        String direction="";
        Matcher directions=DIRECTION.matcher(detail);
        while(directions.find()){
            String candidate=clean(directions.group(1));
            if(!candidate.isEmpty()&&!candidate.equals(line)&&!candidate.contains("进站"))direction=candidate+"方向";
        }
        String route=join(shortLine,direction," · ");
        String port="";Matcher ports=PORT.matcher(detail);if(ports.find())port=ports.group(1);
        String distance="";Matcher distances=DISTANCE.matcher(detail);
        if(distances.find()){
            String unit=distances.group(2).toLowerCase(Locale.ROOT);
            distance=distances.group(1)+(unit.equals("米")||unit.equals("m")?"米":"公里");
        }else if(meters>=0)distance=meters<1000?meters+"米":String.format(Locale.ROOT,"%.1f公里",meters/1000f);
        String action=heading,target=station,extra=eta;
        if(state.equals("walk")||state.equals("transfer_walk")){
            action=join(state.equals("walk")?"步行":"步行换乘",distance," ");
            target=join(station,port.isEmpty()?"":port+"进站"," · ");
        }else if(state.equals("final_walk")){
            action=heading.startsWith("即将")?"即将到达":join("步行",distance," ");
            target=join(station,port.isEmpty()?"":port+"出站"," · ");
        }else if(state.equals("wait")){
            Matcher arrival=ARRIVAL.matcher(eta);action=arrival.find()?arrival.group(1)+"分钟到站":"候车中";
            target=join(station,port.isEmpty()?"":port+"进站"," · ");
        }else if(state.equals("ride")||state.equals("transfer")||state.equals("alight")){
            action=heading.replaceAll("\\s+","");
            if(state.equals("transfer"))action=action.replace("下车","换乘");
            if(action.isEmpty())action=state.equals("transfer")?"准备换乘":state.equals("alight")?"准备下车":"乘车中";
            target=station.isEmpty()?"":station+(state.equals("transfer")?"换乘":"下车");
            route=join(next,detail," · ");
            if(route.isEmpty())route=shortLine;
        }
        if(action.isEmpty())action="行程进行中";
        return new TransitWatchText(action,target,route,extra);
    }
    private static String clean(String value){return value==null?"":value.replaceAll("[\\p{Cntrl}]"," ").trim();}
    private static String join(String first,String second,String separator){return first.isEmpty()?second:second.isEmpty()?first:first+separator+second;}
}
