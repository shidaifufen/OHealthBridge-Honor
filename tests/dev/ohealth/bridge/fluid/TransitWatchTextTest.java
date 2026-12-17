package dev.ohealth.bridge.fluid;

/** Legible card priorities for actual navigation stages, including the reported round-screen case. */
public final class TransitWatchTextTest {
    private static int checks;
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        TransitWatchText walk=TransitWatchText.build("walk","步行前往上车站","泥岗","9号线(梅林线)","",
                "剩 1.5 公里 · C口进站 · 9号线(梅林线) · 文锦方向","全程剩 38 分钟",1500);
        check(walk.action.equals("步行 1.5公里"),"immediate action and local distance are prominent");
        check(walk.target.equals("泥岗 · C口进站"),"station and entrance stay together");
        check(walk.route.equals("9号线 · 文锦方向"),"direction is retained after dropping redundant line alias");
        check(walk.preview.equals("泥岗 · C口进站\n9号线 · 文锦方向"),"notification preview contains two distinct short lines");
        check(!walk.preview.contains("38"),"whole-trip duration does not hide the next action");
        check(walk.extra.equals("全程剩 38 分钟"),"full-trip estimate remains available in expanded detail");
        TransitWatchText missing=TransitWatchText.build("walk","步行前往上车站","泥岗","9号线","","9号线 · 方向","",-1);
        check(missing.action.equals("步行"),"missing distance is not fabricated");
        check(missing.route.equals("9号线"),"empty direction is not shown");
        check(missing.target.equals("泥岗"),"missing entrance is not fabricated");
        TransitWatchText wait=TransitWatchText.build("wait","候车 · 9号线","泥岗","9号线","","C口进站 · 文锦方向","3 分钟到站 · 全程剩 38 分钟",20);
        check(wait.action.equals("3分钟到站"),"waiting prioritizes next vehicle ETA over trip ETA");
        TransitWatchText tripEta=TransitWatchText.build("wait","候车","泥岗","9号线","","","全程剩 38 分钟",0);
        check(tripEta.action.equals("候车中"),"trip ETA does not become a vehicle arrival estimate");
        TransitWatchText ride=TransitWatchText.build("ride","3 站后下车","石厦","7号线","下一站 皇岗村","换乘 3号线","",-1);
        check(ride.action.equals("3站后下车"),"remaining stops are prominent");
        check(ride.target.equals("石厦"),"station is retained without repeating the title action");
        check(ride.route.contains("下一站 皇岗村"),"next stop remains distinct from alighting station");
        TransitWatchText transfer=TransitWatchText.build("transfer","下一站下车","石厦","7号线","下一站 石厦","换乘 3号线","",-1);
        check(transfer.action.equals("下一站换乘"),"transfer action takes priority near transfer station");
        check(transfer.target.equals("石厦"),"transfer station is retained without repeating the title action");
        check(transfer.preview.equals("石厦\n换乘 3号线"),"transfer avoids duplicating the station");
        check(TransitWatchText.distinct("请准备在两站后下车","请准备在两站后下车"," · ").isEmpty(),
                "screenshot title and text collapse to one line");
        check(TransitWatchText.distinct("两站后下车","请准备在两站后下车 · 华新 · 华新"," · ").equals("华新"),
                "normalize polite prefix and keep the unique station");
        check(TransitWatchText.arrivalMinutes("预计 2 分钟到站 · 全程剩 35 分钟")==2,"vehicle ETA is explicit");
        check(TransitWatchText.arrivalMinutes("全程剩 35 分钟")==-1,"trip ETA is not vehicle ETA");
        check(TransitWatchText.arrivalMinutes("即将到站 · 下一班 7 分钟到站")==-1,"next vehicle cannot replace the imminent one");
        check(TransitWatchText.imminentArrival("即将到站 · 下一班 7 分钟到站"),"imminent first vehicle stays primary");
        TransitWatchText walkingTransfer=TransitWatchText.build("transfer_walk","步行换乘","岗厦北","2号线","","剩 230 米 · E口进站 · 赤湾方向","",230);
        check(walkingTransfer.action.equals("步行换乘 230米"),"walking transfer uses segment distance");
        check(walkingTransfer.target.equals("岗厦北 · E口进站"),"transfer entrance retained");
        TransitWatchText last=TransitWatchText.build("final_walk","即将到达目的地","目的地","9号线","","D口 · 步行 50 米","",50);
        check(last.action.equals("即将到达"),"arrival action takes precedence over remaining walk distance");
        check(last.target.equals("目的地 · D口出站"),"final walk uses exit wording");
        TransitWatchText vehicles = TransitWatchText.build("wait","候车 · 7号线","文化站","7号线","",
                "A口进站 · 开往西丽湖方向","预计 2 分钟到站 · 下一班 7 分钟到站 · 全程剩 38 分钟",10);
        check(vehicles.action.equals("2分钟到站") && vehicles.extra.equals("下一班 7 分钟到站 · 全程剩 38 分钟"),
                "lead vehicle never repeats in the expanded timing row");
        check(TransitWatchText.waitingAction("今日停运","").equals("已停运"),"suspended service visible in compact and expanded views");
        check(TransitWatchText.waitingAction("候车","全程剩 38 分钟").equals("候车中"),"overall trip estimate is not an arrival");
        check(TransitWatchText.waitingAction("候车","下一班 7 分钟到站").equals("候车中"),"secondary vehicle is not the lead vehicle");
        System.out.println("TransitWatchText: "+checks+" checks passed");
    }
}
