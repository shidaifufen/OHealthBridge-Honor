package dev.ohealth.bridge.fluid;

import org.json.JSONArray;
import org.json.JSONObject;

/** Display-only transit model. No coordinates, URIs, or executable actions cross the UI IPC. */
final class TransitPresentation {
    static String build(String heading,String line,String station,String next,String detail,
                        String eta,String state,int color,float progress,JSONArray legs,int index) {
        try {
            JSONObject model = new JSONObject().put("heading",trim(heading,70)).put("line",trim(line,50))
                .put("station",trim(station,70)).put("next",trim(next,70)).put("detail",trim(detail,150))
                .put("eta",trim(eta,70)).put("state",trim(state,30)).put("color",color)
                .put("legs",legs==null?new JSONArray():legs).put("index",index);
            if (Float.isFinite(progress) && progress >= 0) model.put("progress",Math.min(1,progress));
            return model.toString();
        } catch(Exception e){return "";}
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
        if ("wait".equals(state)) {
            String action = displayText(model).action;
            return action.replace("分钟到站", "分到站");
        }
        if ("transfer".equals(state) || "alight".equals(state)) return trim(displayText(model).action, 8);
        return trim(model.optString("heading", fallback), 8);
    }

    static TransitWatchText displayText(JSONObject model) {
        return TransitWatchText.build(model.optString("state"), model.optString("heading"), model.optString("station"),
                model.optString("line"), model.optString("next"), model.optString("detail"), model.optString("eta"), -1);
    }

    static final class CardText {
        final String action, station, line, detail, timing;

        CardText(String action, String station, String line, String detail, String timing) {
            this.action = action;
            this.station = station;
            this.line = line;
            this.detail = detail;
            this.timing = timing;
        }

        String summary() { return join(station, join(line, detail, " · "), " · "); }
    }

    static CardText cardText(JSONObject model) {
        TransitWatchText watch = displayText(model);
        String line = TransitWatchText.distinct(watch.action, model.optString("line")
                .replaceAll("[（(][^）)]*[）)]", "").replaceFirst("^地铁(?=.*号线)", ""), " · ");
        String detail = TransitWatchText.distinct(watch.action + " " + watch.target + " " + line,
                watch.route, " · ");
        String timing = watch.extra;
        String shown = watch.action + " " + watch.target + " " + line + " " + detail + " " + timing;
        // Retain details that are not part of the structured headline, station, route or ETA.
        String raw = model.optString("detail");
        if (!model.optString("station").isEmpty()) {
            String station = java.util.regex.Pattern.quote(model.optString("station"));
            raw = raw.replaceAll("(?:下车站|换乘站)\\s*" + station + "(?=\\s*(?:·|$))", "");
        }
        detail = join(detail, TransitWatchText.distinct(shown, raw, " · "), " · ");
        return new CardText(watch.action, watch.target, line, detail, timing);
    }

    private static String join(String first, String second, String separator) {
        return first.isEmpty() ? second : second.isEmpty() ? first : first + separator + second;
    }
    static int color(JSONObject segment) {
        String s=segment==null?"":segment.optString("color");
        try { if(s.matches("[0-9a-fA-F]{6}"))return 0xff000000|(int)Long.parseLong(s,16); }catch(Exception ignored){}
        return 0xff2692ee;
    }
}
