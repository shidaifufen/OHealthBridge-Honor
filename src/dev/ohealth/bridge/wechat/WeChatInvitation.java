package dev.ohealth.bridge.wechat;

import android.app.Notification;
import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import android.widget.TextView;

import dev.ohealth.transfer.CallLabel;

/** Only read the caller-name view in the incoming-call layout used by WeChat 8.0.80. */
final class WeChatInvitation {
    static final int ID = 41;
    private static final int LAYOUT = 0x7f0e1d9d;
    private static final int NAME = 0x7f0a4e12;

    static String caller(Context context, Notification notification) {
        if (notification == null) return CallLabel.DEFAULT;
        for (RemoteViews views : new RemoteViews[]{notification.contentView, notification.bigContentView}) {
            if (views == null || views.getLayoutId() != LAYOUT
                    || !WeChatCallHook.PACKAGE.equals(views.getPackage())) continue;
            try {
                View item = views.apply(context, new FrameLayout(context)).findViewById(NAME);
                if (item instanceof TextView) {
                    String name = CallLabel.display(((TextView) item).getText());
                    if (!name.equals(CallLabel.DEFAULT)) return name;
                }
            } catch (RuntimeException unavailable) {
                // Older notification variants only expose a title.
            }
        }
        return CallLabel.display(notification.extras == null ? null
                : notification.extras.getCharSequence(Notification.EXTRA_TITLE));
    }

    private WeChatInvitation() {}
}
