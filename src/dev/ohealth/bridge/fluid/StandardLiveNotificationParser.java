package dev.ohealth.bridge.fluid;

import android.app.Notification;
import android.os.Bundle;

/** Public Android notification fields; intentionally does not guess Honor private extras. */
final class StandardLiveNotificationParser {
    private StandardLiveNotificationParser() {}

    static boolean accepts(Notification n) {
        if (isMedia(n) || n == null || n.extras == null || n.visibility == Notification.VISIBILITY_SECRET
                || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        Bundle e = n.extras;
        boolean ongoing = (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;
        boolean progress = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0
                || e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false);
        boolean navigation = "navigation".equals(n.category);
        // A request to be promoted is insufficient: check the system-assigned flag when available.
        boolean promoted = false;
        try { promoted = (n.flags & Notification.class.getField("FLAG_PROMOTED_ONGOING").getInt(null)) != 0; }
        catch (ReflectiveOperationException ignored) {}
        boolean text = !read(e, Notification.EXTRA_TITLE).isEmpty()
                || !read(e, Notification.EXTRA_TEXT).isEmpty()
                || !read(e, Notification.EXTRA_BIG_TEXT).isEmpty();
        return text && (promoted || ongoing && (progress || navigation));
    }

    static boolean isMedia(Notification n) {
        if (n == null) return false;
        if (Notification.CATEGORY_TRANSPORT.equals(n.category)) return true;
        Bundle e = n.extras;
        return e != null && (e.containsKey(Notification.EXTRA_MEDIA_SESSION)
                || String.valueOf(e.getString(Notification.EXTRA_TEMPLATE, "")).contains("MediaStyle"));
    }

    static HyperOsFocusParser.FocusData parse(Notification n) {
        if (!accepts(n)) return null;
        Bundle e = n.extras;
        HyperOsFocusParser.FocusData data = new HyperOsFocusParser.FocusData();
        data.title = read(e, Notification.EXTRA_TITLE);
        data.content = read(e, Notification.EXTRA_BIG_TEXT);
        if (data.content.isEmpty()) data.content = read(e, Notification.EXTRA_TEXT);
        data.subContent = read(e, Notification.EXTRA_SUB_TEXT);
        int max = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        if (max > 0 && !e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)) {
            long current = Math.max(0L, Math.min((long)max, e.getInt(Notification.EXTRA_PROGRESS, 0)));
            data.progress = (int)(current * 100L / max);
        }
        return data;
    }

    private static String read(Bundle e, String key) {
        CharSequence value = e.getCharSequence(key);
        return value == null ? "" : value.toString().trim();
    }
}
