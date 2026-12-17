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
    private static final Pattern ARRIVAL=Pattern.compile("([0-9]+)\\s*分(?:钟)?\\s*(?:后)?到站");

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
            action=waitingAction(heading,eta);
            if ("候车中".equals(action)) action=waitingAction("",detail);
            target=join(station,port.isEmpty()?"":port+"进站"," · ");
        }else if(state.equals("ride")||state.equals("transfer")||state.equals("alight")){
            action=heading.replaceAll("\\s+","");
            if(state.equals("transfer"))action=action.replace("下车","换乘");
            if(action.isEmpty())action=state.equals("transfer")?"准备换乘":state.equals("alight")?"准备下车":"乘车中";
            target=station.replaceFirst("^(?:下一站|下车站|换乘站)\\s*","")
                    .replaceFirst("(?:换乘|下车)$","").trim();
            String transfer = "";
            for (String part : detail.split(" · ")) {
                if (part.matches("(?:去|请)?(?:换乘|转乘)\\s*.+") && !part.startsWith("换乘站")
                        && (target.isEmpty() || !part.contains(target))) {
                    transfer = part;
                    break;
                }
            }
            if (state.equals("transfer") && !transfer.isEmpty()) route=join(transfer,direction," · ");
            else if (!next.isEmpty() && !next.equals("下一站") && (target.isEmpty() || !next.contains(target)))
                route=join(next,route," · ");
            if (target.isEmpty() && !next.equals("下一站")) target=next;
        }
        if(action.isEmpty())action="行程进行中";
        return new TransitWatchText(action,distinct(action,target," · "),distinct(join(action,target," "),route," · "),
                distinct(action,extra," · "));
    }
    static String distinct(String title, String body, String separator) {
        java.util.LinkedHashMap<String, String> parts = new java.util.LinkedHashMap<>();
        String primary = comparable(title);
        if (body != null) for (String raw : body.split("[·•\\n]+")) {
            String part = clean(raw), key = comparable(part);
            if (!key.isEmpty() && !primary.contains(key)) parts.putIfAbsent(key, part);
        }
        return String.join(separator, parts.values());
    }
    private static String comparable(String value) {
        return clean(value).replaceAll("[\\p{Punct}\\p{IsPunctuation}\\s]+","")
                .replace("请准备在","").replace("请准备","").replace("请","").replace("预计","");
    }
    static int arrivalMinutes(String text) {
        Matcher match = ARRIVAL.matcher(firstVehicleText(text));
        if (!match.find()) return -1;
        try { return Integer.parseInt(match.group(1)); }
        catch (NumberFormatException ignored) { return -1; }
    }
    static boolean imminentArrival(String text) {
        return firstVehicleText(text).contains("即将到站");
    }
    static String waitingAction(String heading, String eta) {
        String primary = clean(heading) + " " + firstVehicleText(eta);
        if (primary.contains("停运")) return "已停运";
        if (primary.contains("已到站") || primary.contains("车辆进站")) return "车辆已到站";
        if (imminentArrival(eta) || imminentArrival(heading)) return "即将到站";
        int minutes = arrivalMinutes(eta);
        if (minutes < 0) minutes = arrivalMinutes(heading);
        return minutes >= 0 ? minutes+"分钟到站" : "候车中";
    }
    private static String firstVehicleText(String text) {
        return text == null ? "" : text.split("下一[班辆趟]|第\\s*2\\s*[辆班趟]", 2)[0];
    }
    private static String clean(String value){return value==null?"":value.replaceAll("[\\p{Cntrl}]"," ").trim();}
    private static String join(String first,String second,String separator){return first.isEmpty()?second:second.isEmpty()?first:first+separator+second;}
}
