package dev.ohealth.bridge.fluid;

import org.json.JSONArray;
import org.json.JSONObject;

/** Deterministic checks using Android's JSON parser, with no navigation or watch side effects. */
public final class AmapTransitChecks {
    /** Explicit local UI example, never passed to the watch or to Amap's navigation engine. */
    public static void showNativeExample(android.content.Context context) {
        AmapSceneData demo=new AmapSceneData(103, false,
                "公交显示自检", "6 秒后自动撤回 · 非真实行程", -1, -1, -1);
        try{
            JSONArray legs=new JSONArray().put(new JSONObject().put("label","步行").put("color",0xff7f8999).put("weight",1))
                    .put(new JSONObject().put("label","地铁7号线").put("color",0xff397ad1).put("weight",2))
                    .put(new JSONObject().put("label","地铁3号线").put("color",0xffd89536).put("weight",1));
            demo.transitPresentation=TransitPresentation.build("布局自检 · 非真实行程","地铁7号线","示例换乘站","","请检查下方全程概览排版","", "ride",0xff397ad1,0,legs,1);
        }catch(Exception ignored){}
        HonorTransitDisplay.update(context,demo);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                () -> HonorTransitDisplay.update(context, AmapSceneData.end(103)), 6000);
    }
    private static int count;
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError("公交：" + name);
        count++;
    }
    private static JSONObject stage(String name) throws Exception {
        return new JSONObject().put("text", name).put("capsuleType", 2);
    }
    private static JSONObject card(String title) throws Exception {
        return new JSONObject().put("title", title).put("mainText", "7号线")
                .put("subText", "文化站").put("location", new JSONObject().put("index", 0).put("remainStations", 3))
                .put("planData", new JSONArray().put(stage("7号线"))).put("pathRemainTime", 900);
    }
    private static String wrap(JSONObject card) throws Exception { return new JSONObject().put("cardData", card).toString(); }
    private static String plan(String line) throws Exception {
        JSONObject segment = new JSONObject().put("bus_key_name", line).put("busid", "bus7").put("bustype", "1")
                .put("off_station", new JSONObject().put("name", "公园站"));
        return data(24, new JSONObject().put("segmentlist", new JSONArray().put(segment)));
    }
    private static String data(int type, JSONObject body) throws Exception {
        return new JSONObject().put("datas", new JSONArray().put(new JSONObject().put("type", type).put("data", body))).toString();
    }
    private static String live(String id, int arrival) throws Exception {
        return data(25, new JSONObject().put("realtime", new JSONObject().put("buses", new JSONArray()
                .put(new JSONObject().put("line", id).put("trip", new JSONArray().put(new JSONObject().put("arrival", arrival)))))));
    }
    private static String localPlan(long path) throws Exception {
        JSONObject a = new JSONObject().put("busid", "route-a").put("bus_key_name", "7号线")
                .put("bustype", "2").put("color", "125ABE").put("footlength", 1500).put("driverlength", 3000)
                .put("foottime", 1000).put("drivertime", 600)
                .put("on_station", new JSONObject().put("name", "文化站"))
                .put("off_station", new JSONObject().put("name", "公园站"))
                .put("inport", new JSONObject().put("name", "A口"));
        JSONObject plan = new JSONObject().put("path_id", path).put("segmentlist", new JSONArray().put(a))
                .put("endfootlength", 500).put("endfoottime", 400).put("epoi", new JSONObject().put("name", "图书馆"));
        // Actual Amap channel 113 encodes datas as a JSON string.
        return new JSONObject().put("datas", new JSONArray().put(new JSONObject().put("type", 24).put("data", plan)).toString()).toString();
    }
    private static String localLive(long path, int group, int type, String bus, int meters, int stops) throws Exception {
        return data(25, new JSONObject().put("locationData", new JSONObject().put("pathID", path)
                .put("groupIndex", group).put("groupType", type).put("busID", bus)
                .put("groupRemainDistance", meters).put("pathRemainTime", 600))
                .put("arriveRemind", new JSONObject().put("remainStopNum", stops).put("nextStopName", "公园站")));
    }
    private static void liveChecks() throws Exception {
        AmapTransitSession s = new AmapTransitSession();
        check(s.accept(113, localPlan(42), 1000) == null, "字符串计划不提前显示");
        check(s.accept(113, localLive(42, 0, 0, "", 1500, 4), 1000) == null, "预览实时数据不启动导航");
        AmapSceneData walk = s.confirmNavigation(1000);
        check(walk != null && walk.title.contains("步行"), "真实开始信号启用实时路线");
        JSONObject view = TransitPresentation.validate(walk.transitPresentation);
        check(view != null && "文化站".equals(view.optString("station")), "上车站展示模型");
        check(view.optInt("color") == 0xff125abe && view.getJSONArray("legs").length() == 3, "线路色与分段进度");
        check("步行 1.5km".equals(TransitPresentation.compactTitle(view, walk.title)), "紧凑胶囊距离");
        check(s.accept(113, localLive(99, 0, 0, "", 100, 4), 1100) == null, "不同路径不合并");
        check(s.accept(113, localLive(42, -1, 0, "", 100, 4), 1200) == null, "缺少分组不猜测位置");
        check(s.accept(113, localLive(42, 1, 1, "other", 100, 4), 1300) == null, "未知乘车线路不猜测");
        AmapSceneData ride = s.accept(113, localLive(42, 1, 1, "route-a", 1500, 1), 1400);
        check(ride != null && ride.transitIndex == 1 && ride.title.contains("下车"), "乘车及下车提示");
        AmapTransitSession rich = new AmapTransitSession();
        rich.accept(113, localPlan(42), 1000);
        rich.accept(113, localLive(42, 1, 1, "route-a", 1500, 1), 1400);
        rich.confirmNavigation(1400);
        AmapSceneData withLegacy = rich.accept(103, wrap(card("下一站").put("subText", "下一站")), 1450);
        check(withLegacy != null && "公园站".equals(TransitPresentation.validate(withLegacy.transitPresentation).optString("station")), "模糊103卡片不覆盖已关联实时下车站");
        AmapSceneData endWalk = s.accept(113, localLive(42, 2, 0, "", 250, 0), 1500);
        check(endWalk != null && endWalk.transitIndex == 2 && endWalk.body.contains("图书馆"), "终点步行");
        check(s.tick(121500).end, "过期实时卡片撤回");
        check(s.tick(121501) == null, "撤回不重复发送");
        check(s.accept(113, localLive(42, 2, 0, "", 200, 0), 122000) != null, "导航仍在进行时可恢复新数据");
        s.end();
        check(s.accept(113, localLive(42, 0, 0, "", 100, 4), 123000) == null, "结束不被实时数据复活");
        check(s.confirmNavigation(123001)!=null,"显式重新开始可使用相同路径的新实时数据");
        s.end();
        s.accept(113,localLive(999,0,0,"",100,4),123100);
        check(s.confirmNavigation(123101)==null,"重新开始仍拒绝未知路径的数据");
        AmapTransitSession restart = new AmapTransitSession();
        restart.accept(113, localPlan(42), 1000);
        String prior = localLive(42, 0, 0, "", 200, 0);
        restart.accept(113, prior, 1100);
        check(restart.confirmNavigation(1100) != null, "新路径关联成功");
        restart.end();
        restart.accept(113, prior, 1200);
        check(restart.confirmNavigation(1201) == null, "重开不沿用前一次的相同原始包");
        restart.end();
        restart.accept(113, localLive(42, 0, 0, "", 100, 0), 121200);
        check(restart.confirmNavigation(121201) == null, "重开不关联已过期的路线");
        check(TransitPresentation.validate("{bad") == null, "损坏展示模型拒绝");
        check(TransitPresentation.validate(new JSONObject().put("legs", new JSONArray()).put("heading", new String(new char[161])).toString()) == null, "超长展示字段拒绝");
        JSONArray many = new JSONArray(); for(int i=0;i<25;i++) many.put(new JSONObject().put("label", "路段"));
        check(TransitPresentation.validate(new JSONObject().put("legs",many).toString()) == null, "过多路段拒绝");
    }
    public static String run() throws Exception {
        count = 0;
        JSONObject bike = new JSONObject().put("route_type", 1).put("icon", 3).put("remain_length", 97)
                .put("first_desc", "沿尚法街").put("route_remain_dist", 566);
        AmapSceneData directional = AmapNativeNavigation.footRide(new JSONObject().put("eventBody", bike).toString());
        check(directional != null && directional.title.equals("97米后右转")
                && directional.body.equals("沿尚法街") && directional.meters == 566, "骑行数字方向与当前指令距离");
        bike.put("second_desc", "150米后右转");
        AmapSceneData descriptive = AmapNativeNavigation.footRide(new JSONObject().put("eventBody", bike).toString());
        check(descriptive != null && descriptive.title.equals("150米后右转")
                && descriptive.body.equals("沿尚法街"), "骑行文字指令优先于图标和道路");
        bike.remove("first_desc"); bike.remove("second_desc"); bike.put("icon", 0);
        check(AmapNativeNavigation.footRide(new JSONObject().put("eventBody", bike).toString()) == null,
                "未知数字图标不生成导航方向");

        AmapTransitSession s = new AmapTransitSession();
        check(s.accept(113, plan("7号线"), 0) == null, "预览路线不创建行程");
        check(s.accept(103, wrap(new JSONObject().put("planData", new JSONArray().put(stage("7号线")))), 0) == null,
                "只有路线不创建行程");
        AmapSceneData trip = s.accept(103, wrap(card("3站后下车")), 10);
        check(trip.title.equals("3站后下车"), "保留下车指令");
        check(trip.body.contains("7号线") && trip.body.contains("文化站"), "线路和车站");
        check(trip.transitIndex == 0 && trip.transitNodes.equals("7号线"), "路线位置");
        check(trip.body.contains("公园站"), "匹配路线补充下车站");
        JSONObject structured = TransitPresentation.validate(trip.transitPresentation);
        check(structured != null && structured.optString("station").equals("公园站"), "结构站名使用下车站而非下一站");
        check(structured.optString("next").equals("下一站 文化站"), "下一站单独保留");
        FluidTemplateSpec structuredSpec = FluidTemplateRouter.buildStructuredTransit(trip, null);
        check(structuredSpec != null && structuredSpec.legacyB1.equals("3站后下车"), "手表主标题突出当前动作");
        check(structuredSpec.legacyC1.isEmpty(),"避免 C1 再写一次下车站");
        check(structuredSpec.legacyC2.startsWith("公园站\n"),"收起原生C2栏仍保留关键站名");
        android.os.Bundle summary=FluidCardPayload.build(AmapRouteSource.AMAP_PACKAGE,trip.title,trip.body,structuredSpec,123,0);
        check(summary.getString("sbn_title").equals("3站后下车"),"收起通知与展开卡片的当前动作一致");
        check(summary.getString("sbn_text").startsWith("公园站\n下一站 文化站"),"收起通知区分下车站与下一站");
        String[] scenes = {"步行至文化站", "等待地铁", "等待公交", "今日停运", "多条线路可乘", "乘坐7号线",
                "前方换乘", "即将到站(B口)出站", "步行换乘", "同站换乘", "B口出站", "已到达目的地"};
        for (String title : scenes) check(s.accept(103, wrap(card(title)), 20).title.equals(title), "场景指令：" + title);
        JSONObject item = card("备用标题").put("titleItems", new JSONArray().put(new JSONObject().put("text", "3站后"))
                .put(new JSONObject().put("text", "·公园站(B口)出站")));
        check(s.accept(103, wrap(item), 30).title.equals("3站后·公园站(B口)出站"), "富文本指令与出口");
        s.accept(103, wrap(card("等待公交")), 100);
        check(s.accept(113, live("wrong", 600), 100).body.indexOf("10 分钟到站") < 0, "拒绝不匹配实时线路");
        check(s.accept(113, live("bus7", 600), 100).body.contains("10 分钟到站"), "实时公交到站时间");
        check(s.tick(60_100).body.contains("9 分钟到站"), "倒计时推进");
        check(s.accept(113, live("bus7", 600), 60_100).body.contains("9 分钟到站"), "相同数据不重置倒计时");
        check(!s.tick(120_100).body.contains("分钟到站"), "陈旧实时数据隐藏");
        s.end();
        check(s.accept(113, live("bus7", 600), 200_000) == null, "结束后实时数据不复活卡片");
        s.accept(103, wrap(card("等待公交")), 300_000);
        check(!s.accept(113, live("bus7", 600), 300_000).body.contains("分钟到站"), "结束清除旧路线");
        check(s.accept(103, wrap(card("等待公交").put("userStop", true)), 300_100).end, "主动结束");
        s.accept(103, wrap(card("等待地铁")), 400_000);
        check(s.tick(400_000 + AmapTransitSession.TIMEOUT).end, "静默超时撤回");
        check(s.accept(103, "{bad", 0) == null && s.accept(113, "[]", 0) == null, "损坏数据忽略");
        check(!AmapTransitSession.sameLine("1号线", "11号线"), "线路数字边界");
        check(AmapTransitSession.sameLine("7号线", "地铁7号线(文化站--公园站)"), "长短线路名称匹配");
        check(!AmapTransitSession.isLivePayload("{\"eventType\":2}"), "驾车结束不误作公交");
        liveChecks();
        return "公交地铁：" + count + " 项检查通过（路线匹配、场景文字、倒计时、出口、撤回）";
    }
}
