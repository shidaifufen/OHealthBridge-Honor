package dev.ohealth.bridge.fluid;

import java.util.*;

/** Per-capsule milestones, independent of rendering progress and replay transport. */
final class HonorMilestoneTracker {
    private final Map<String, State> states = new LinkedHashMap<>();

    static final class Decision {
        final String key;
        final State next;
        final boolean alert;
        Decision(String key, State next, boolean alert) { this.key = key; this.next = next; this.alert = alert; }
    }
    private static final class State {
        String pkg, milestone;
        Set<String> seen = new LinkedHashSet<>();
        int angle, meters, bucket;
        boolean offRoute;
        State(String pkg, FluidTemplateSpec spec, String milestone) {
            this.pkg = pkg; this.milestone = milestone;
            angle = spec.navAngle; meters = spec.navMeters; bucket = spec.navBucket; offRoute = spec.navOffRoute;
        }
    }

    Decision prepare(String key, String pkg, FluidTemplateSpec spec, String title, String body,
                     boolean live, boolean enabled) {
        State previous = states.get(key);
        if (previous != null && !previous.pkg.equals(pkg)) previous = null;
        String milestone = milestone(spec, title, body);
        State next = new State(pkg, spec, milestone);
        if (previous != null) next.seen.addAll(previous.seen);
        boolean changed = false;
        if ("navigation".equals(spec.sceneName)) {
            if (previous != null) {
                changed = NavigationAlerts.update(true,previous.angle,spec.navAngle,previous.meters,spec.navMeters,previous.bucket,spec.navBucket,previous.offRoute,spec.navOffRoute);
            }
        } else if (!milestone.isEmpty()) {
            changed = previous != null && !next.seen.contains(milestone);
        }
        if (!milestone.isEmpty()) {
            next.seen.add(milestone);
            while (next.seen.size() > 64) next.seen.remove(next.seen.iterator().next());
        }
        // Baseline/new connection and replay only update state, never buzz old events.
        return new Decision(key, next, changed && live && enabled);
    }
    void commit(Decision decision) {
        states.put(decision.key, decision.next);
        while (states.size() > 64) states.remove(states.keySet().iterator().next());
    }
    void remove(String key) { states.remove(key); }
    void clear() { states.clear(); }

    private static String milestone(FluidTemplateSpec spec, String title, String body) {
        String scene = spec.sceneName;
        if ("delivery-3step".equals(scene) || "express-3step".equals(scene)) {
            String stage = deliveryStage(title);
            if (stage.isEmpty()) stage = deliveryStage(body);
            return stage.isEmpty() ? "" : scene + ":" + stage;
        }
        if ("taxi-2step".equals(scene)) return scene + ":" + spec.taxiStage;
        if ("public-transit".equals(scene) || "realtime-vehicle".equals(scene) || "transit-arrive".equals(scene)) {
            int stage = spec.stateFingerprint;
            return stage == 8101 || stage == 8102 || stage == 8200 ? "transit:" + stage : "";
        }
        if ("access-code".equals(scene) || "travel".equals(scene) || "bike-2step".equals(scene))
            return scene + ":" + spec.stateFingerprint;
        // Generic YOYO cards: ignore changing numerical metrics and whitespace.
        return scene + ":" + normalize(title) + "|" + normalize(body);
    }
    private static String deliveryStage(String text) {
        if (text == null) return "";
        if (contains(text, "已取消", "已退款", "退款成功")) return "cancelled";
        if (contains(text, "已送达", "已签收", "已放至", "已存入", "已完成")) return "delivered";
        if (contains(text, "即将送达", "即将到达", "马上送达")) return "nearby";
        if (contains(text, "配送中", "派送中", "正在派送", "正在配送", "已取餐", "已取货", "正在送货")) return "delivering";
        if (contains(text, "运输中", "已发出", "运送中")) return "in_transit";
        if (contains(text, "骑手到店", "骑手已到店", "取餐中", "取货中", "赶往商家", "赶往店")) return "picking_up";
        if (contains(text, "已接单", "备餐中", "制作中", "商家备餐")) return "accepted";
        if (contains(text, "已揽收", "已取件")) return "collected";
        return "";
    }
    private static boolean contains(String text, String... words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }
    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("[0-9０-９]+(?:[.,:：][0-9０-９]+)*", "#")
                .replaceAll("\\s+", "").trim();
    }
}
