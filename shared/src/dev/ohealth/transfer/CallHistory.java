package dev.ohealth.transfer;

import java.util.LinkedHashMap;
import java.util.Map;

/** Main-thread delivery history. A withdrawal can arrive before the original invitation. */
public final class CallHistory {
    private final Map<String, Long> seen = new LinkedHashMap<>();

    public boolean first(String id, long now, long expires) {
        if (now >= expires || expires - now > 45000) return false;
        seen.entrySet().removeIf(entry -> entry.getValue() <= now);
        if (seen.containsKey(id)) return false;
        remember(id, expires);
        return true;
    }

    public void closed(String id, long now) {
        remember(id, now + 45000);
    }

    private void remember(String id, long expires) {
        seen.put(id, expires);
        if (seen.size() > 64) seen.remove(seen.keySet().iterator().next());
    }
}
