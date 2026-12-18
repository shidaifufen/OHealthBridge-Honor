package dev.ohealth.bridge.fluid;

import java.util.LinkedHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Per-trip state. Card replay must never consume an actual reminder. */
final class TransitAlerts {
    private static final String NUMBER = "([0-9零一二两三四五六七八九十百千]+)\\s*站";
    private static final Pattern STOPS = Pattern.compile(
            "(?:还有|距离下车|距下车|距离目的地|距目的地|距|剩余|剩|还差|再坐)\\s*" + NUMBER
            + "|(?<![0-9零一二两三四五六七八九十百千])" + NUMBER + "(?:后下车|后换乘|下车|换乘|到达|到站)");

    static int stops(String text) {
        if (text == null) return -1;
        Matcher match = STOPS.matcher(text);
        if (!match.find()) return -1;
        String token = match.group(1) == null ? match.group(2) : match.group(1);
        if (token.length() > 3) return -1;
        if (token.charAt(0) >= '0' && token.charAt(0) <= '9') {
            try { return Integer.parseInt(token); }
            catch (NumberFormatException invalid) { return -1; }
        }
        token = token.replace('两', '二');
        String digits = "零一二三四五六七八九";
        int ten = token.indexOf('十');
        if (ten < 0) return token.length() == 1 ? digits.indexOf(token) : -1;
        if (ten > 1 || token.length() > ten + 2) return -1;
        int tens = ten == 0 ? 1 : digits.indexOf(token.charAt(0));
        int ones = token.endsWith("十") && ten == token.length() - 1 ? 0
                : digits.indexOf(token.charAt(ten + 1));
        return tens <= 0 || ones < 0 ? -1 : tens * 10 + ones;
    }

    static String kind(String title, String state, String eta, boolean vehicle) {
        if (title.contains("本站") || title.contains("已到站") || title.contains("请下车")) return "arrived";
        int n = stops(title);
        boolean near = n >= 0 ? n <= 2 : title.contains("下一站") || title.contains("即将下车")
                || title.contains("即将换乘");
        if (near && (title.contains("换乘") && !title.contains("步行") || "transfer".equals(state)))
            return "transfer";
        if (near && (title.contains("下车") || "alight".equals(state)))
            return n == 2 ? "alight-2" : n == 1 || title.contains("下一站") ? "alight-1" : "alight";
        if ("wait".equals(state) || vehicle) {
            int minutes = TransitWatchText.arrivalMinutes(eta);
            if (TransitWatchText.imminentArrival(eta) || minutes >= 0 && minutes <= 2) return "vehicle-near";
        }
        return "";
    }

    private final LinkedHashMap<String, Object> events = new LinkedHashMap<>();
    synchronized Object reserve(String key, boolean replay) {
        if (replay || key.isEmpty() || events.containsKey(key)) return null;
        Object token = new Object();
        events.put(key, token);
        if (events.size() > 32) events.remove(events.keySet().iterator().next());
        return token;
    }
    synchronized void failed(String key, Object token) { events.remove(key, token); }
    synchronized void clear() { events.clear(); }
}
