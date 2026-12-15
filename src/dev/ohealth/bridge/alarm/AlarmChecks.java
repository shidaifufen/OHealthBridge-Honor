package dev.ohealth.bridge.alarm;
import android.app.Notification;

/** Pure notification classification checks; never schedules or rings an alarm. */
public final class AlarmChecks {
    public static String run() {
        if (!AlarmBridge.isSnoozeNotice("闹钟 (稍后提醒)|17:33 再响 - 提醒", 1, null)) throw new AssertionError("Honor snooze notice");
        if (AlarmBridge.isSnoozeNotice("提醒|17:33", 2, Notification.CATEGORY_ALARM)) throw new AssertionError("real ring");
        Notification n = new Notification();
        if (AlarmBridge.snoozeMinutes(n) != 10) throw new AssertionError("default ten minutes");
        n.actions = new Notification.Action[]{new Notification.Action(0, "5分钟后稍后提醒", null)};
        if (AlarmBridge.snoozeMinutes(n) != 5) throw new AssertionError("configured five minutes");
        n.actions = new Notification.Action[]{new Notification.Action(0, "稍后提醒", null)};
        if (AlarmBridge.snoozeMinutes(n) != 10) throw new AssertionError("Honor ten minutes");
        return "闹钟：5 项检查通过（荣耀贪睡通知、真实响铃、10/5 分钟）";
    }
}
