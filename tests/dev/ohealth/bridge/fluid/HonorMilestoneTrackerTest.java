package dev.ohealth.bridge.fluid;

/** Pure JVM behavioral checks; no live notifications or device commands. */
public final class HonorMilestoneTrackerTest {
    private static int checks;
    private static final String PKG = "example.delivery";
    private static void check(boolean value, String name) {
        checks++;
        if (!value) throw new AssertionError(name);
    }
    private static boolean update(HonorMilestoneTracker tracker, FluidTemplateSpec spec, String title,
                                  String body, boolean live, boolean enabled) {
        HonorMilestoneTracker.Decision decision = tracker.prepare("card", PKG, spec, title, body, live, enabled);
        tracker.commit(decision);
        return decision.alert;
    }
    public static void main(String[] args) {
        HonorMilestoneTracker t = new HonorMilestoneTracker();
        FluidTemplateSpec delivery = new FluidTemplateSpec("delivery-3step", "center:common");
        check(!update(t, delivery, "商家已接单", "预计20分钟送达", true, true), "initial baseline is quiet");
        check(!update(t, delivery, "商家已接单", "预计19分钟送达", true, true), "ETA-only update");
        check(update(t, delivery, "骑手取餐中", "预计18分钟送达", true, true), "pickup milestone");
        check(!update(t, delivery, "骑手取餐中", "预计17分钟送达", true, true), "repeated pickup");
        check(update(t, delivery, "骑手配送中", "预计12分钟送达", true, true), "delivery milestone");
        check(!update(t, delivery, "已取餐", "预计10分钟送达", true, true), "same milestone different wording");
        check(!update(t, delivery, "取餐中", "旧内容重放", true, true), "old milestone does not buzz again");
        check(!update(t, delivery, "配送中", "旧内容重放", true, true), "return to already-seen stage");
        check(update(t, delivery, "即将送达", "预计2分钟送达", true, true), "nearby milestone");
        check(update(t, delivery, "已送达", "祝用餐愉快", true, true), "completion milestone");
        t.clear();
        check(!update(t, delivery, "商家已接单", "", true, true), "new connection baseline");
        check(!update(t, delivery, "骑手取餐中", "", true, false), "switch off");
        check(!update(t, delivery, "骑手取餐中", "", true, true), "switch on never catches up old alerts");
        check(!update(t, delivery, "配送中", "", false, true), "stale replay");
        check(!update(t, delivery, "配送中", "", true, true), "replay absorbed silently");
        FluidTemplateSpec common = new FluidTemplateSpec("common", "center:common");
        t.clear();
        check(!update(t, common, "YOYO提醒", "还有10分钟", true, true), "YOYO initial baseline");
        check(!update(t, common, "YOYO提醒", "还有9分钟", true, true), "countdown update");
        check(update(t, common, "YOYO提醒", "现在出发", true, true), "YOYO status change");
        t.clear();
        FluidTemplateSpec nav = new FluidTemplateSpec("navigation", "center:common");
        nav.navAngle = 90; nav.navMeters = 300; nav.navBucket = 0;
        check(!update(t, nav, "右转", "300米", true, true), "navigation baseline");
        nav.navMeters = 100; nav.navBucket = 1;
        check(update(t, nav, "右转", "100米", true, true), "closer navigation bucket");
        nav.navMeters = 90;
        check(!update(t, nav, "右转", "90米", true, true), "same navigation bucket");
        nav.navAngle = -90; nav.navMeters = 40; nav.navBucket = 3;
        check(update(t, nav, "左转", "40米", true, true), "changed direction alerts once");
        check(!update(t, nav, "左转", "40米", true, true), "same turn repeated remains quiet");
        nav.navOffRoute = true;
        check(update(t, nav, "重新规划", "", true, true), "off route once");
        check(!update(t, nav, "重新规划", "", true, true), "off route repeated");
        t.clear();
        update(t, delivery, "已接单", "", true, true);
        HonorMilestoneTracker.Decision failed = t.prepare("card", PKG, delivery, "配送中", "", true, true);
        check(failed.alert, "candidate milestone");
        check(t.prepare("card", PKG, delivery, "配送中", "", true, true).alert, "unsent candidate is not consumed");
        t.remove("card");
        check(!update(t, delivery, "配送中", "", true, true), "removed card gets new baseline");
        System.out.println("Honor milestones: " + checks + " checks passed");
    }
}
