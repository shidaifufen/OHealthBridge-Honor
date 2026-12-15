package dev.ohealth.bridge.fluid;

import org.json.JSONArray;
import org.json.JSONObject;

/** Display-only transit model. No coordinates, URIs, or executable actions cross the UI IPC. */
final class TransitPresentation {
    static String build(String heading,String line,String station,String next,String detail,
                        String eta,String state,int color,float progress,JSONArray legs,int index) {
        try { return new JSONObject().put("heading",trim(heading,70)).put("line",trim(line,50))
                .put("station",trim(station,70)).put("next",trim(next,70)).put("detail",trim(detail,150))
                .put("eta",trim(eta,70)).put("state",trim(state,30)).put("color",color)
                .put("progress",Math.max(0,Math.min(1,progress))).put("legs",legs==null?new JSONArray():legs)
                .put("index",index).toString(); } catch(Exception e){return "";}
    }
    static String trim(String s,int n) { if(s==null)return ""; s=s.replaceAll("[\\p{Cntrl}]"," ").trim();return s.substring(0,Math.min(n,s.length())); }
    static JSONObject validate(String value) {
        if(value==null || value.length()>8192)return null;
        try { JSONObject o=new JSONObject(value); JSONArray legs=o.optJSONArray("legs"); if(legs==null || legs.length()>24)return null;
            for(String k:new String[]{"heading","line","station","next","detail","eta","state","start","end"}) if(o.optString(k).length()>160)return null;
            for(int i=0;i<legs.length();i++){JSONObject leg=legs.optJSONObject(i);if(leg==null||leg.optString("label").length()>70)return null;}
            return o; }catch(Exception e){return null;}
    }
    static String compactTitle(JSONObject model, String fallback) {
        if (model == null) return trim(fallback, 8);
        String state = model.optString("state");
        if (state.contains("walk")) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:剩 |步行 )([0-9.]+) (米|公里)")
                    .matcher(model.optString("detail"));
            if (m.find()) return "步行 " + m.group(1) + ("公里".equals(m.group(2)) ? "km" : "m");
            return "步行";
        }
        if ("wait".equals(state)) return "候车中";
        if ("transfer".equals(state)) return "准备换乘";
        if ("alight".equals(state)) return "准备下车";
        return trim(model.optString("heading", fallback), 8);
    }
    static int color(JSONObject segment) {
        String s=segment==null?"":segment.optString("color");
        try { if(s.matches("[0-9a-fA-F]{6}"))return 0xff000000|(int)Long.parseLong(s,16); }catch(Exception ignored){}
        return 0xff2692ee;
    }
}
