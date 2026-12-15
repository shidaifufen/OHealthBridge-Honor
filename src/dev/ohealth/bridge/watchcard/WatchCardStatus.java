package dev.ohealth.bridge.watchcard;

/** Shared freshness and identity checks. A stale battery sample never proves connectivity. */
final class WatchCardStatus {
    static final long MAX_AGE_MS = 45000L;
    static String normalize(String address) {
        if (address == null) return "";
        String value = address.replace(":", "").replace("-", "").toUpperCase(java.util.Locale.ROOT);
        return value.matches("[0-9A-F]{12}") ? value : "";
    }
    static boolean fresh(int percent, long timestamp, long now) {
        return percent >= 0 && percent <= 100 && timestamp > 0 && now >= timestamp
                && now - timestamp <= MAX_AGE_MS;
    }
    static boolean refreshRoster(boolean wasVisible, boolean visible, String oldId, String id,
                                 String oldName, String name) {
        return wasVisible != visible || (visible && (!java.util.Objects.equals(oldId, id)
                || !java.util.Objects.equals(oldName, name)));
    }
    static boolean same(String first, String second) {
        String a = normalize(first);
        return !a.isEmpty() && a.equals(normalize(second));
    }
}
