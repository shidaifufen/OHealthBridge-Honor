package dev.ohealth.bridge.fluid;

import org.json.JSONObject;

/** Only navigation instruction fields cross IPC; no destinations, coordinates, or account fields. */
final class AmapNativeNavigation {
    static AmapSceneData footRide(String payload) {
        if (payload == null || payload.length() > AmapSceneSource.MAX_PAYLOAD) return null;
        try {
            JSONObject root = new JSONObject(payload), body = root.optJSONObject("eventBody");
            if (root.optInt("eventType", -1) == 2) return AmapSceneData.end(AmapSceneSource.FOOT_RIDE);
            if (body == null) return null;
            String title = clean(body.optString("first_desc")), detail = clean(body.optString("second_desc"));
            if (!hasInstruction(title)) {
                if (hasInstruction(detail)) {
                    String road = title;
                    title = detail;
                    detail = road;
                } else {
                    String direction = turn(body.optString("icon"));
                    if (!direction.isEmpty()) {
                        int stepDistance = body.optInt("remain_length", -1);
                        detail = title.isEmpty() || detail.contains(title) ? detail
                                : detail.isEmpty() ? title : title + " · " + detail;
                        title = stepDistance > 0 ? stepDistance + "米后" + direction : direction;
                    }
                }
            }
            if (title.isEmpty()) { title = detail; detail = ""; }
            if (title.isEmpty()) return null;
            int total = body.optInt("route_total_dist", -1), meters = body.optInt("route_remain_dist", -1);
            return new AmapSceneData(AmapSceneSource.FOOT_RIDE, false, title, detail, meters,
                    body.optInt("route_remain_time", -1), AmapRouteSource.routeProgress(total, meters),
                    null, "", -1, body.optInt("route_type", 0) == 1 ? "bike" : "walk");
        } catch (org.json.JSONException e) { return null; }
    }
    static String mode(String text) {
        if (text.contains("骑行") || text.contains("自行车") || text.contains("电动车")) return "bike";
        if (text.contains("步行")) return "walk";
        return "car";
    }
    static AmapSceneData drive(JSONObject root) {
        JSONObject body = root == null ? null : root.optJSONObject("intentEntity");
        if (body == null) return null;
        String distance = clean(body.optString("distance")), unit = clean(body.optString("distanceUnit"));
        String operation = clean(body.optString("operation")), subtitle = clean(body.optString("subTitle"));
        if (distance.isEmpty() || operation.isEmpty()) return null;
        return new AmapSceneData(AmapSceneSource.DRIVE, false, distance + unit + " " + operation,
                subtitle, -1, -1, -1);
    }
    private static boolean hasInstruction(String text) {
        String action = FluidTemplateRouter.turnLabel(text);
        return text.contains("环岛") || (!action.isEmpty() && !"沿".equals(action) && !"继续".equals(action));
    }
    private static String clean(String value) { return HonorCapsuleSource.text(value); }
    private static String turn(String icon) {
        // Numeric walking arrows in Amap's UI payload, as used by HyperTransitIsland.
        switch (icon) {
            case "2": case "-5": return "左转";
            case "3": case "-6": return "右转";
            case "7": case "8": return "掉头";
            case "9": return "直行";
            default: break;
        }
        if (icon.contains("turn_left_diagonal") || icon.contains("turn_sl"))  return "左前方";
        if (icon.contains("turn_right_diagonal") || icon.contains("turn_sr")) return "右前方";
        if (icon.contains("turn_left"))   return "左转";
        if (icon.contains("turn_right"))  return "右转";
        if (icon.contains("uturn") || icon.contains("u_turn") || icon.contains("turn_around")) return "掉头";
        if (icon.contains("straight") || icon.contains("go_straight") || icon.contains("forward")) return "直行";
        if (icon.contains("merge_left") || icon.contains("keep_left"))  return "靠左";
        if (icon.contains("merge_right") || icon.contains("keep_right")) return "靠右";
        if (icon.contains("roundabout")) return "环岛";
        return "";
    }
}
