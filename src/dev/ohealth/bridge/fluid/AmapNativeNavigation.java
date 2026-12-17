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
            String turn = turn(body.optString("icon"));
            if (!turn.isEmpty() && FluidTemplateRouter.turnLabel(title).isEmpty()
                    && FluidTemplateRouter.turnLabel(detail).isEmpty()) title = (title + " " + turn).trim();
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
    private static String clean(String value) { return HonorCapsuleSource.text(value); }
    private static String turn(String icon) {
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
