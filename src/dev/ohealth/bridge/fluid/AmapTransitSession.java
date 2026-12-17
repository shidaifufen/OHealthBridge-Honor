package dev.ohealth.bridge.fluid;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;

/** Bounded, per-navigation merger for Amap's card (103) and optional live feed (113).
 * The UI card is authoritative. Preview plans and uncorrelated live data never start a trip.
 * Implemented here independently; no vendor renderer or provider impersonation is used. */
final class AmapTransitSession {
    static final long TIMEOUT = 30 * 60_000L;
    private static final long LIVE_TIMEOUT = 120_000L;
    private final ArrayDeque<JSONObject> plans = new ArrayDeque<>();
    private JSONObject lastMatchedPlan;
    private long lastMatchedLiveAt;
    private String lastMatchedLive = "";
    private JSONObject card, live;
    private JSONArray stages;
    private boolean active, navigationConfirmed, displayed;
    private long updated, liveAt;
    private String liveSignature = "";

    synchronized void begin() {
        if (active) return;
        active = true;
        card = null; stages = null; live = null; liveSignature = "";
    }

    synchronized AmapSceneData end() {
        active = false; navigationConfirmed = false; displayed = false; card = null; stages = null; live = null;
        plans.clear();
        liveSignature = "";
        return AmapSceneData.end(AmapSceneSource.TRANSIT);
    }

    static boolean isLivePayload(String payload) {
        try { return root(payload).has("datas"); }
        catch (Exception ignored) { return false; }
    }

    synchronized AmapSceneData accept(int channel, String payload, long now) {
        if (payload == null || payload.length() > AmapSceneSource.MAX_PAYLOAD) return null;
        try {
            JSONObject root = root(payload);
            if (channel == AmapSceneSource.TRANSIT) {
                JSONObject next = root.optJSONObject("cardData");
                if (next == null) return null;
                if (next.optBoolean("userStop", false)) return end();
                JSONArray nextStages = next.optJSONArray("planData");
                if (nextStages != null && nextStages.length() > 0 && nextStages.length() <= 24) {
                    // A changed itinerary invalidates live data from the previous route.
                    if (stages != null && !stageKey(stages).equals(stageKey(nextStages))) {
                        live = null; liveSignature = "";
                        lastMatchedPlan = null;
                    }
                    stages = nextStages;
                }
                if (!text(next, "title").isEmpty() || !pieces(next.optJSONArray("titleItems")).isEmpty()) {
                    card = next; active = true; updated = now;
                }
            } else if (channel == AmapSceneSource.DRIVE_GLASS) {
                JSONArray data = array(root.opt("datas"));
                if (data == null || data.length() > 32) return null;
                for (int i = 0; i < data.length(); i++) {
                    JSONObject entry = data.optJSONObject(i);
                    if (entry == null) continue;
                    JSONObject value = object(entry.opt("data"));
                    if (value == null) continue;
                    if (entry.optInt("type") == 24) {
                        JSONArray segments = value.optJSONArray("segmentlist");
                        if (segments != null && segments.length() <= 24) {
                            plans.addFirst(value);
                            while (plans.size() > 4) plans.removeLast();
                        }
                    } else if (entry.optInt("type") == 25) {
                        String signature = value.toString();
                        if (!signature.equals(liveSignature)) {
                            liveSignature = signature; liveAt = now;
                        }
                        live = value;
                    }
                }
            }
            return render(now);
        } catch (JSONException | RuntimeException ignored) { return null; }
    }

    synchronized AmapSceneData tick(long now) {
        if (active && card != null && now - updated >= TIMEOUT) return end();
        if (active && card == null && displayed && now - liveAt >= LIVE_TIMEOUT) {
            // Withdraw stale UI, but allow fresh data for the still-active navigation to resume it.
            displayed = false;
            return AmapSceneData.end(AmapSceneSource.TRANSIT);
        }
        return render(now);
    }

    synchronized boolean hasCard() { return active && (card != null || navigationConfirmed && live != null); }
    synchronized AmapSceneData confirmNavigation(long now) {
        navigationConfirmed = true;
        active = true;
        updated = now;
        return render(now);
    }

    private AmapSceneData render(long now) {
        if (card == null) return renderLive(now);
        if (!active || now - updated >= TIMEOUT) return null;
        // A correlated live route carries real boarding/alighting stops. The legacy
        // 103 card may contain only the label "下一站" in its station field.
        AmapSceneData precise = renderLive(now);
        if (precise != null) return precise;
        String instruction = pieces(card.optJSONArray("titleItems"));
        if (instruction.isEmpty()) instruction = text(card, "title");
        if (instruction.isEmpty()) return null;
        int index = card.optJSONObject("location") == null ? -1
                : card.optJSONObject("location").optInt("index", -1);
        if (stages == null || index < 0 || index >= stages.length()) index = -1;
        JSONObject stage = index < 0 ? null : stages.optJSONObject(index);
        JSONObject plan = matchingPlan();
        JSONObject segment = segment(plan, index);
        String line = text(card, "mainText");
        String station = text(card, "subText");
        LinkedHashSet<String> detail = new LinkedHashSet<>();
        add(detail, join(line, station));
        add(detail, pieces(card.optJSONArray("subTitleItems")));
        add(detail, text(card, "remainMessage"));
        String all = instruction + line;
        boolean riding = all.contains("站后") || all.contains("下车") || all.contains("乘坐")
                || all.contains("即将到站") || all.contains("出站");
        JSONObject location = card.optJSONObject("location");
        int stops = location == null ? -1 : location.optInt("remainStations", -1);
        if (riding && stops >= 0 && !all.contains("站后") && !instruction.contains("站"))
            add(detail, "剩 " + stops + " 站");
        boolean walking = stage != null && walk(stage);
        String eta = !riding && !walking && segment != null && live != null && now - liveAt < LIVE_TIMEOUT
                ? arrival(segment, now) : "";
        if (segment != null && riding) {
            JSONObject off = segment.optJSONObject("off_station");
            String offName = text(off, "name");
            if (offName.isEmpty()) offName = text(off, "stationName");
            if (!offName.isEmpty() && !all.contains(offName)) add(detail, "下车站 " + offName);
        }
        StringBuilder nodes = new StringBuilder();
        if (stages != null) for (int i = 0; i < stages.length(); i++) {
            JSONObject s = stages.optJSONObject(i);
            String name = text(s, "text");
            if (name.isEmpty()) name = walk(s) ? "步行" : "路段";
            if (i > 0) nodes.append('|');
            nodes.append(name.replace('|', ' '));
        }
        StringBuilder body = new StringBuilder();
        for (String part : detail) {
            if (body.length() > 0) body.append(" · ");
            body.append(part);
        }
        AmapSceneData result = new AmapSceneData(AmapSceneSource.TRANSIT, false, instruction, join(body.toString(), eta),
                -1, card.optInt("pathRemainTime", -1), -1, null, nodes.toString(), index);
        JSONArray displayLegs = new JSONArray();
        try {
            if (stages != null) for (int i = 0; i < stages.length(); i++) {
                JSONObject plannedSegment = segment(plan, i);
                JSONObject step = stages.optJSONObject(i);
                String label = text(step, "text");
                displayLegs.put(new JSONObject()
                        .put("label", label.isEmpty() ? (walk(step) ? "步行" : "路段") : TransitPresentation.trim(label, 70))
                        .put("color", plannedSegment == null ? 0xff8b919a : TransitPresentation.color(plannedSegment))
                        .put("weight", plannedSegment == null ? 60 : Math.max(1, plannedSegment.optInt("drivertime", 60))));
            }
        }
        catch(Exception ignored){}
        String offName = segment == null ? "" : text(segment.optJSONObject("off_station"), "name");
        if (offName.isEmpty() && segment != null) offName = text(segment.optJSONObject("off_station"), "stationName");
        String routeLine = segment == null ? line : text(segment, "bus_key_name");
        String next = riding && !station.isEmpty() && !station.equals("下一站") ? "下一站 " + station : "";
        String destination = riding && !offName.isEmpty() ? offName : station;
        if (destination.equals("下一站")) destination = "";
        String state = instruction.contains("换乘") && !walking ? "transfer"
                : instruction.contains("下车") ? "alight" : riding ? "ride" : walking ? "walk" : "wait";
        String rideDetail = body.toString();
        if (riding && !offName.isEmpty()) {
            boolean transfer = index >= 0 && stages != null && index < stages.length() - 1;
            rideDetail = (transfer ? "换乘站 " : "下车站 ") + offName + " · " + rideDetail;
            if (stops >= 0 && stops <= 1 && !state.equals("transfer")) state = transfer ? "transfer" : "alight";
        }
        String displayEta = result.seconds < 0 ? eta : join(eta,"全程剩 "+((result.seconds+59L)/60)+" 分钟");
        result.transitPresentation=TransitPresentation.build(instruction,routeLine,destination,next,rideDetail,displayEta,state,TransitPresentation.color(segment),-1,displayLegs,index);
        try {
            JSONObject presentation = new JSONObject(result.transitPresentation);
            presentation.put("start", segment == null ? "当前位置" : text(segment.optJSONObject("on_station"), "name"));
            presentation.put("end", destination);
            result.transitPresentation = presentation.toString();
        } catch (JSONException ignored) { }
        return result;
    }

    private AmapSceneData renderLive(long now) {
        if (!navigationConfirmed || !active || live == null || now - liveAt >= LIVE_TIMEOUT) return null;
        JSONObject location=live.optJSONObject("locationData"), reminder=live.optJSONObject("arriveRemind");
        if(location==null)return null;
        long path=location.optLong("pathID",-1);
        JSONObject plan=null;
        for(JSONObject p:plans) if(path>0 && p.optLong("path_id",-2)==path){plan=p;break;}
        if (plan == null && plans.isEmpty() && lastMatchedPlan != null && path > 0
                && path == lastMatchedPlan.optLong("path_id", -1) && liveAt > lastMatchedLiveAt
                && now - lastMatchedLiveAt < LIVE_TIMEOUT && !liveSignature.equals(lastMatchedLive)) {
            plan = lastMatchedPlan;
        }
        if (plan == null) return null;
        JSONArray segments=plan.optJSONArray("segmentlist"); if(segments==null||segments.length()==0)return null;
        int group=location.optInt("groupIndex",-1), groupType=location.optInt("groupType",-1);
        String busId=text(location,"busID"); int ride=-1;
        for(int i=0;i<segments.length();i++) if(!busId.isEmpty()&&busId.equals(text(segments.optJSONObject(i),"busid"))){ride=i;break;}
        if (group < 0 || group > segments.length() * 2 || groupType < 0) return null;
        if (groupType != 0 && ride < 0) return null;
        boolean riding=ride>=0 && groupType!=0;
        int segIndex=riding?ride:Math.min(segments.length(),group/2);
        boolean finalWalk=!riding && segIndex>=segments.length();
        JSONObject segment=segments.optJSONObject(Math.min(segIndex,segments.length()-1));
        JSONObject boarding = segment.optJSONObject("on_station"), leaving = segment.optJSONObject("off_station");
        String line=text(segment,"bus_key_name"), on=text(boarding,"name"), off=text(leaving,"name");
        int meters=location.optInt("groupRemainDistance",-1), seconds=location.optInt("pathRemainTime",-1);
        int remaining=reminder==null?-1:reminder.optInt("remainStopNum",-1);
        String next=reminder==null?"":text(reminder,"nextStopName");
        String heading, station, detail, state, eta="";
        if(riding){
            heading=remaining==1?"下一站下车":remaining==0?"准备下车":remaining>1?remaining+" 站后下车":"乘坐 "+line;
            station=off; state=remaining<=1&&remaining>=0?(ride<segments.length()-1?"transfer":"alight"):"ride";
            JSONObject following = segments.optJSONObject(ride + 1);
            if (following != null && state.equals("transfer")) {
                detail = join("换乘 " + text(following, "bus_key_name"), direction(following));
            } else {
                detail = direction(segment);
            }
            if (remaining >= 0 && remaining <= 1) {
                String door = text(leaving, "open_direction");
                if (door.contains("开门") && (door.contains("左") || door.contains("右"))) eta = join(eta, door);
            }
            if(!next.isEmpty())next="下一站 "+next;
        }else if(finalWalk){
            heading=meters>=0&&meters<=80?"即将到达目的地":"步行前往目的地";station=text(plan.optJSONObject("epoi"),"name");state="final_walk";
            detail=join(text(segment.optJSONObject("outport"),"name"),"步行 "+distance(meters));
        }else{
            station=on; String port=text(segment.optJSONObject("inport"),"name");
            boolean waiting=meters>=0&&meters<=60; heading=waiting?"候车 · "+line:segIndex==0?"步行前往上车站":"步行换乘";
            state=waiting?"wait":segIndex==0?"walk":"transfer_walk";
            detail=join(port.isEmpty()?"":port+"进站",join(line,direction(segment)));
            if(!waiting && meters>=0)detail=join("剩 "+distance(meters),detail);
            if(now-liveAt<LIVE_TIMEOUT)eta=arrival(segment,now);
            String carriage = boarding == null ? "" : text(boarding.optJSONObject("carriage_info"), "desc");
            if (!carriage.isEmpty()) eta = join(eta, carriage);
        }
        if(seconds>=0)eta=join(eta,"全程剩 "+((seconds+59)/60)+" 分钟");
        JSONArray displayLegs=new JSONArray();StringBuilder nodes=new StringBuilder();int currentIndex=segIndex*2+(riding?1:0);
        float progress=-1;
        try{
            for(int i=0;i<segments.length();i++){
                JSONObject s=segments.getJSONObject(i);
                String walking=i==0?"步行":"换乘";
                displayLegs.put(new JSONObject().put("label",walking).put("color",0xff848b94).put("weight",Math.max(1,s.optInt("foottime",60))));
                displayLegs.put(new JSONObject().put("label",TransitPresentation.trim(text(s,"bus_key_name"),70)).put("color",TransitPresentation.color(s)).put("weight",Math.max(1,s.optInt("drivertime",60))));
                if(nodes.length()>0)nodes.append('|');nodes.append(walking).append('|').append(text(s,"bus_key_name"));
            }
            displayLegs.put(new JSONObject().put("label","步行至终点").put("color",0xff848b94).put("weight",Math.max(1,plan.optInt("endfoottime",60))));nodes.append("|步行至终点");
            int total=riding?segment.optInt("driverlength",0):finalWalk?plan.optInt("endfootlength",0):segment.optInt("footlength",0);
            if(total>0&&meters>=0)progress=Math.max(0,Math.min(1,1f-(float)meters/total));
        }catch(Exception ignored){}
        if (plans.isEmpty()) plans.addFirst(plan);
        lastMatchedPlan = plan;
        lastMatchedLiveAt = liveAt;
        lastMatchedLive = liveSignature;
        AmapSceneData result=new AmapSceneData(AmapSceneSource.TRANSIT,false,heading,join(station,join(detail,eta)),meters,seconds,-1,null,nodes.toString(),currentIndex);
        result.transitPresentation=TransitPresentation.build(heading,line,station,next,detail,eta,state,TransitPresentation.color(segment),progress,displayLegs,currentIndex);
        try {
            JSONObject display = new JSONObject(result.transitPresentation);
            display.put("start", riding ? on : "当前位置");
            display.put("end", station);
            result.transitPresentation = display.toString();
        } catch (JSONException ignored) { }
        displayed=true;
        return result;
    }
    private static String direction(JSONObject segment) {
        String direction = text(segment, "directionName");
        return direction.isEmpty() || direction.endsWith("方向") ? direction : direction + "方向";
    }
    private static String distance(int meters){return meters<0?"":meters<1000?meters+" 米":String.format(java.util.Locale.ROOT,"%.1f 公里",meters/1000f);}

    private JSONObject matchingPlan() {
        if (stages == null) return null;
        for (JSONObject plan : plans) {
            JSONArray segs = plan.optJSONArray("segmentlist");
            if (segs == null) continue;
            int ride = 0; boolean fits = true;
            for (int i = 0; i < stages.length(); i++) {
                JSONObject stage = stages.optJSONObject(i);
                if (walk(stage)) continue;
                JSONObject seg = segs.optJSONObject(ride++);
                if (seg == null || !sameLine(text(stage, "text"), text(seg, "bus_key_name"))) {
                    fits = false; break;
                }
            }
            if (fits && ride > 0 && ride == segs.length()) return plan;
        }
        return null;
    }

    private JSONObject segment(JSONObject plan, int index) {
        if (plan == null || stages == null || index < 0 || walk(stages.optJSONObject(index))) return null;
        int ride = 0;
        for (int i = 0; i < index; i++) if (!walk(stages.optJSONObject(i))) ride++;
        return plan.optJSONArray("segmentlist").optJSONObject(ride);
    }

    private String arrival(JSONObject segment, long now) {
        String id = text(segment, "busid");
        if (id.isEmpty()) return "";
        if ("2".equals(text(segment, "bustype"))) {
            JSONObject match = find(live.optJSONArray("subway"), "lineId", id);
            JSONArray times = match == null ? null : match.optJSONArray("tripTime");
            if (times == null) return "";
            String first = trainArrival(times.optJSONObject(0));
            String next = trainArrival(times.optJSONObject(1));
            return next.isEmpty() || first.isEmpty() ? first : join(first, "下一班 " + next);
        }
        JSONObject rt = live.optJSONObject("realtime");
        JSONObject bus = find(rt == null ? null : rt.optJSONArray("buses"), "line", id);
        if (bus == null) return "";
        JSONArray trip = bus.optJSONArray("trip");
        JSONObject first = trip == null ? null : trip.optJSONObject(0);
        if (first != null) {
            int sec = first.optInt("arrival", -1);
            if (sec > 0 && sec <= 86400) {
                // It is an estimate, never synthesize an arrival or a state transition.
                long remain = Math.max(Math.min(sec, 60), sec - Math.max(0, now - liveAt) / 1000);
                String estimate = "预计 " + ((remain + 59) / 60) + " 分钟到站";
                JSONObject next = trip.optJSONObject(1);
                int second = next == null ? -1 : next.optInt("arrival", -1);
                if (second <= sec || second > 86400) return estimate;
                long later = Math.max(Math.min(second, 60), second - Math.max(0, now - liveAt) / 1000);
                return join(estimate, "下一辆 " + ((later + 59) / 60) + " 分钟到站");
            }
            String status = text(first, "main_title");
            if (!status.isEmpty()) return status;
        }
        Object doc = bus.opt("new_doc");
        return doc instanceof JSONObject ? text((JSONObject) doc, "main_title") : "";
    }

    private static String trainArrival(JSONObject train) {
        String estimate = text(train, "mainTitle");
        if (estimate.matches("[0-9]+\\s*分钟?")) return estimate.replaceFirst("分$", "分钟") + "到站";
        if (estimate.equals("即将") || estimate.equals("即将进站")) return "即将到站";
        return estimate.matches("[0-9]+") ? "" : estimate;
    }

    static boolean sameLine(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        return containsLine(a, b) || containsLine(b, a);
    }
    private static boolean containsLine(String whole, String part) {
        for (int at = whole.indexOf(part); at >= 0; at = whole.indexOf(part, at + 1)) {
            int end = at + part.length();
            if ((at == 0 || !Character.isDigit(whole.charAt(at - 1)))
                    && (end == whole.length() || !Character.isDigit(whole.charAt(end)))) return true;
        }
        return false;
    }
    private static JSONObject find(JSONArray values, String key, String id) {
        if (values != null) for (int i = 0; i < Math.min(values.length(), 64); i++) {
            JSONObject item = values.optJSONObject(i);
            if (id.equals(text(item, key))) return item;
        }
        return null;
    }
    private static boolean walk(JSONObject stage) {
        return stage == null || text(stage, "icon").startsWith("bus_foot")
                || "0".equals(text(stage, "capsuleType"));
    }
    private static String stageKey(JSONArray stages) {
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < stages.length(); i++) key.append(text(stages.optJSONObject(i), "text")).append('|');
        return key.toString();
    }
    private static JSONObject root(String value) throws JSONException {
        if (value == null || value.length() > AmapSceneSource.MAX_PAYLOAD) throw new JSONException("size");
        JSONObject root = new JSONObject(value);
        for (String key : new String[]{"message", "data"}) {
            JSONObject child = object(root.opt(key));
            if (child != null) root = child;
        }
        return root;
    }
    private static JSONObject object(Object value) throws JSONException {
        return value instanceof JSONObject ? (JSONObject) value
                : value instanceof String && ((String) value).trim().startsWith("{") ? new JSONObject((String) value) : null;
    }
    private static JSONArray array(Object value) throws JSONException {
        return value instanceof JSONArray ? (JSONArray) value
                : value instanceof String && ((String) value).trim().startsWith("[") ? new JSONArray((String) value) : null;
    }
    private static String pieces(JSONArray items) {
        StringBuilder out = new StringBuilder();
        if (items != null) for (int i = 0; i < Math.min(items.length(), 32); i++) out.append(text(items.optJSONObject(i), "text"));
        return clean(out.toString());
    }
    private static void add(LinkedHashSet<String> set, String value) { if (!value.isEmpty()) set.add(value); }
    private static String join(String a, String b) { return a.isEmpty() ? b : b.isEmpty() ? a : a + " · " + b; }
    private static String text(JSONObject o, String key) {
        if (o == null) return "";
        Object value = o.opt(key);
        return value instanceof String || value instanceof Number ? clean(value.toString()) : "";
    }
    private static String clean(String text) { return text.replaceAll("[\\p{Cntrl}&&[^\\n]]", "").trim(); }
}
