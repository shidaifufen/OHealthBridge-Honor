package dev.ohealth.bridge.earbuds;

import android.os.Build;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Use the SystemUI row's normal expand action for our collapsed notification body. */
public final class EarbudsNotificationExpansion {
    private static boolean installed;

    public static synchronized void install(ClassLoader loader) {
        if (installed || !"HONOR".equalsIgnoreCase(Build.MANUFACTURER)) return;
        try {
            Class<?> clicker = Class.forName("com.android.systemui.statusbar.notification.NotificationClicker", false, loader);
            Class<?> rowType = Class.forName("com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", false, loader);
            installed = Xp.hookMethod(clicker, "onClick", new Class<?>[]{View.class}, new Xp.MethodHook() {
                @Override protected Object before(XposedInterface.Chain chain) {
                    View row = (View) chain.getArg(0);
                    if (row == null) return PROCEED;
                    // MagicOS also passes NotifContainerLayout for unrelated rows. Do
                    // not probe getEntry on every notification click (it logs a stack).
                    while (!rowType.isInstance(row) && row.getParent() instanceof View)
                        row = (View) row.getParent();
                    if (!rowType.isInstance(row)) return PROCEED;
                    try {
                        Object entry = Xp.callMethod(row, "getEntry");
                        Object source = entry == null ? null : Xp.callMethod(entry, "getSbn");
                        if (!(source instanceof StatusBarNotification)) return PROCEED;
                        StatusBarNotification sbn = (StatusBarNotification) source;
                        if (!"dev.ohealth.bridge".equals(sbn.getPackageName()) || sbn.getId() != EarbudsWidget.ID
                                || !"native_earbuds".equals(sbn.getNotification().getChannelId())) return PROCEED;
                        if (!Boolean.TRUE.equals(Xp.callMethod(row, "isExpanded"))) {
                            if (!row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_EXPAND, null)) {
                                Xp.callMethod(row, "expandNotification");
                            }
                        }
                        return null;
                    } catch (RuntimeException e) {
                        return PROCEED;
                    }
                }
            });
        } catch (ClassNotFoundException ignored) {
            Xp.log("OHealthBridge.Earbuds", "row_click_unavailable_use_system_expand");
        }
    }

    private EarbudsNotificationExpansion() {}
}
