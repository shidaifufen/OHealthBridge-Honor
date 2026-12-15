package dev.ohealth.bridge.fluid;

import android.app.Notification;
import android.os.Bundle;

/** Runs against Android's actual Notification/Bundle implementation from the local diagnostics screen. */
public final class StandardNotificationChecks {
    private StandardNotificationChecks() {}
    private static Notification sample() {
        Notification n = new Notification();
        n.extras = new Bundle();
        n.extras.putCharSequence(Notification.EXTRA_TITLE, "配送中");
        n.extras.putCharSequence(Notification.EXTRA_TEXT, "预计 10 分钟到达");
        n.extras.putInt(Notification.EXTRA_PROGRESS, 25);
        n.extras.putInt(Notification.EXTRA_PROGRESS_MAX, 100);
        n.flags = Notification.FLAG_ONGOING_EVENT;
        return n;
    }
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static String run() {
        Notification n = sample();
        check(StandardLiveNotificationParser.parse(n).progress == 25, "progress=25");
        n.extras.putInt(Notification.EXTRA_PROGRESS, 80);
        check(StandardLiveNotificationParser.parse(n).progress == 80, "progress update");
        n.extras.putInt(Notification.EXTRA_PROGRESS, Integer.MAX_VALUE);
        check(StandardLiveNotificationParser.parse(n).progress == 100, "progress clamp/overflow");
        n.extras.putBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, true);
        check(StandardLiveNotificationParser.parse(n).progress == -1, "unknown progress");
        n = sample(); n.visibility = Notification.VISIBILITY_SECRET;
        check(!StandardLiveNotificationParser.accepts(n), "secret notification excluded");
        n = sample(); n.flags |= Notification.FLAG_GROUP_SUMMARY;
        check(!StandardLiveNotificationParser.accepts(n), "group summary excluded");
        n = sample(); n.flags = 0;
        check(!StandardLiveNotificationParser.accepts(n), "ordinary notification excluded");
        n = sample(); n.extras.remove(Notification.EXTRA_PROGRESS_MAX);
        check(!StandardLiveNotificationParser.accepts(n), "unstructured ongoing excluded");
        n.category = "navigation";
        check(StandardLiveNotificationParser.accepts(n), "navigation included");
        n.extras.clear();
        check(!StandardLiveNotificationParser.accepts(n), "empty navigation excluded");
        n = sample(); n.category = Notification.CATEGORY_TRANSPORT;
        check(!StandardLiveNotificationParser.accepts(n), "media category excluded");
        n = sample(); n.extras.putString(Notification.EXTRA_TEMPLATE, "android.app.Notification$MediaStyle");
        check(!StandardLiveNotificationParser.accepts(n), "media style excluded");
        return "标准通知：12 项检查通过（进度、边界、隐私、播放通知去重）";
    }
}
