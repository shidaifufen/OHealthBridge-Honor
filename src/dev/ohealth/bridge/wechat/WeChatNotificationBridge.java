package dev.ohealth.bridge.wechat;

import android.app.BroadcastOptions;
import android.app.Notification;
import android.app.PendingIntent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.content.Context;
import android.content.Intent;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.lang.reflect.Method;
import java.util.UUID;

import dev.ohealth.bridge.Xp;
import dev.ohealth.transfer.CallLabel;
import io.github.libxposed.api.XposedInterface;

/** Maps incoming invitations observed by Health's existing notification listener. */
public final class WeChatNotificationBridge {
    static final String ANSWER_INTENT = "answer_intent";
    static final String DECLINE_INTENT = "decline_intent";
    static final String TELECOM_RESULT = "telecom_result";
    static final int TELECOM_READY = 1;
    static final int TELECOM_FAILED = -1;
    static final String TELECOM_OWNER = "telecom_owner";
    private static final long FALLBACK_TIMEOUT_MS = 2_100;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String LISTENER =
            "com.heytap.health.watch.commonnotification.HeytapNotificationListenerService";
    // WeChat replaces the incoming invitation with this ongoing notification when its call UI opens.
    private static final int VOIP_FOREGROUND_ID = 40;
    private static final long FOREGROUND_HANDOFF_MS = 2_500;
    private static String currentKey;
    private static String invitationKey;
    private static String currentId;
    private static String foregroundKey;
    private static int invitationUid;
    private static long currentExpires;
    private static long invitationPostedAt;
    private static int handoffVersion;
    private static boolean followsForegroundCall;
    private static DeferredNotification deferred;

    private WeChatNotificationBridge() {}

    public static void install() {
        if (Build.VERSION.SDK_INT < 34) return;
        try {
            Class<?> listener = Xp.findClass(LISTENER);
            Method entry = listener.getDeclaredMethod("onNotificationPosted", StatusBarNotification.class,
                    NotificationListenerService.RankingMap.class);
            XposedInterface framework = Xp.getInterface();
            XposedInterface.Invoker<?, Method> original = framework.getInvoker(entry)
                    .setType(XposedInterface.Invoker.Type.ORIGIN);
            framework.hook(entry).intercept(chain -> {
                Context context = (Context) chain.getThisObject();
                StatusBarNotification posted = (StatusBarNotification) chain.getArg(0);
                if (posted == null || !WeChatCallHook.PACKAGE.equals(posted.getPackageName())) return chain.proceed();
                Object[] args = chain.getArgs().toArray();
                Runnable stock = () -> {
                    try { original.invoke(context, args); }
                    catch (ReflectiveOperationException | RuntimeException failure) {
                        Xp.log("OHealthBridge.WeChatCall", "stock_forward_failed", failure);
                    }
                };
                try {
                    if (observe(context, posted, false, stock)) return null;
                } catch (RuntimeException failure) {
                    Xp.log("OHealthBridge.WeChatCall", "notification_mapping_failed", failure);
                }
                return chain.proceed();
            });
            int removed = Xp.hookAllMethods(listener, "onNotificationRemoved", removalCallback());
            Xp.log("OHealthBridge.WeChatCall", "notification_listener_ready priority=true removed=" + removed);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            Xp.log("OHealthBridge.WeChatCall", "notification_listener_unavailable", failure);
        }
    }

    private static Xp.MethodHook removalCallback() {
        return new Xp.MethodHook() {
            @Override protected Object after(XposedInterface.Chain chain, Object result) {
                if (!chain.getArgs().isEmpty() && chain.getArg(0) instanceof StatusBarNotification
                        && chain.getThisObject() instanceof Context) {
                    try {
                        observe((Context) chain.getThisObject(), (StatusBarNotification) chain.getArg(0), true, null);
                    } catch (RuntimeException failure) {
                        Xp.log("OHealthBridge.WeChatCall", "notification_mapping_failed " + failure.getClass().getSimpleName());
                    }
                }
                return result;
            }
        };
    }

    private static synchronized boolean observe(Context context, StatusBarNotification posted, boolean removed,
                                                Runnable stock) {
        if (!WeChatCallHook.PACKAGE.equals(posted.getPackageName())) return false;
        Notification note = posted.getNotification();
        // Our extra phone controls also originate in WeChat. Relaying them as an
        // ordinary message opens WeChatDialogActivity on top of the active card.
        if (!removed && note != null && WeChatCallHook.isBridgeNotice(
                posted.getId(), posted.getTag(), note.getChannelId())) {
            Xp.log("OHealthBridge.WeChatCall", "local_controls_not_mirrored");
            return true;
        }
        if (!removed && currentId != null && SystemClock.elapsedRealtime() < currentExpires
                && matchesForegroundCall(posted)) {
            foregroundKey = posted.getKey();
            // #40 is the ongoing foreground-service update; #41 owns the invitation
            // and the single fallback if the watch cannot show an actionable card.
            if (deferred != null) return true;
            if (!posted.getKey().equals(currentKey)) return false;
        }
        if (removed && !followsForegroundCall && posted.getKey().equals(foregroundKey)) foregroundKey = null;
        if (removed || !isInvitation(note)) {
            if (posted.getKey().equals(currentKey)) {
                if (followsForegroundCall) {
                    if (removed) clear(context);
                } else {
                    String id = currentId;
                    if (foregroundKey != null) handoff(foregroundKey);
                    else {
                        int version = ++handoffVersion;
                        MAIN.postDelayed(() -> finishHandoff(context, id, version), 400);
                    }
                }
            }
            return false;
        }
        if (posted.getKey().equals(invitationKey) && SystemClock.elapsedRealtime() < currentExpires
                && (!followsForegroundCall || posted.getPostTime() == invitationPostedAt)) {
            // Once released, let newer stock updates through. Never consume a second invitation silently.
            handoffVersion++;
            if (deferred == null) return false;
            deferred.stock = stock;
            return true;
        }
        clear(context);
        long age = Math.max(0, System.currentTimeMillis() - posted.getPostTime());
        if (age >= WeChatCallHook.VALID_FOR_MS) return false;
        currentKey = invitationKey = posted.getKey();
        currentId = UUID.randomUUID().toString();
        currentExpires = SystemClock.elapsedRealtime() + WeChatCallHook.VALID_FOR_MS - age;
        invitationPostedAt = posted.getPostTime();
        invitationUid = posted.getUid();
        Bundle fields = note.extras;
        boolean video = fields != null && (fields.getBoolean("android.callIsVideo")
                || String.valueOf(fields.getCharSequence(Notification.EXTRA_TEXT)).contains("视频")
                || String.valueOf(fields.getCharSequence(Notification.EXTRA_TITLE)).contains("视频"));
        PendingIntent answer = action(note, true);
        PendingIntent decline = action(note, false);
        DeferredNotification wait = new DeferredNotification(context, stock);
        try {
            send(context, WeChatCallHook.stateIntent(currentId, currentExpires, true, video)
                    .putExtra(CallLabel.EXTRA, WeChatInvitation.caller(context, note))
                    .putExtra("check_invitation", posted.getId() == WeChatInvitation.ID)
                    .putExtra(ANSWER_INTENT, answer).putExtra(DECLINE_INTENT, decline)
                    .putExtra(TELECOM_RESULT, portableReceiver(wait.receiver)));
        } catch (RuntimeException failure) {
            currentKey = invitationKey = currentId = null;
            return false;
        }
        deferred = wait;
        MAIN.postDelayed(wait.timeout, FALLBACK_TIMEOUT_MS);
        MAIN.postDelayed(wait.expire, Math.max(0, currentExpires - SystemClock.elapsedRealtime()));
        Xp.log("OHealthBridge.WeChatCall", "native_invitation_observed answer=" + (answer != null)
                + " decline=" + (decline != null));
        return true;
    }

    private static synchronized void finishHandoff(Context context, String id, int version) {
        if (version != handoffVersion) return;
        if (!id.equals(currentId) || followsForegroundCall) return;
        String key = foregroundKey == null ? findForegroundCall(context) : foregroundKey;
        if (key != null) handoff(key);
        else {
            if (deferred != null && deferred.owner == null) deferred.fallback("no_telecom_handoff");
            clear(context);
        }
    }

    private static void handoff(String key) {
        currentKey = key;
        followsForegroundCall = true;
        Xp.log("OHealthBridge.WeChatCall", "native_invitation_handoff_to_voip_service");
    }

    private static String findForegroundCall(Context context) {
        long now = System.currentTimeMillis();
        if (!(context instanceof NotificationListenerService) || now - invitationPostedAt > FOREGROUND_HANDOFF_MS
                || SystemClock.elapsedRealtime() >= currentExpires) return null;
        StatusBarNotification[] active;
        try {
            active = ((NotificationListenerService) context).getActiveNotifications();
        } catch (RuntimeException unavailable) {
            Xp.log("OHealthBridge.WeChatCall", "voip_service_notification_unavailable");
            return null;
        }
        if (active == null) return null;
        for (StatusBarNotification candidate : active) {
            if (matchesForegroundCall(candidate)) return candidate.getKey();
        }
        return null;
    }

    private static boolean matchesForegroundCall(StatusBarNotification candidate) {
        int callFlags = Notification.FLAG_FOREGROUND_SERVICE | Notification.FLAG_ONGOING_EVENT;
        return candidate.getId() == VOIP_FOREGROUND_ID && candidate.getUid() == invitationUid
                && WeChatCallHook.PACKAGE.equals(candidate.getPackageName())
                && Math.abs(candidate.getPostTime() - invitationPostedAt) <= FOREGROUND_HANDOFF_MS
                && (candidate.getNotification().flags & callFlags) != 0;
    }

    private static void clear(Context context) {
        if (currentId == null) return;
        Intent end = WeChatCallHook.stateIntent(currentId, currentExpires, false, false);
        currentKey = invitationKey = currentId = foregroundKey = null;
        followsForegroundCall = false;
        if (deferred != null) deferred.dispose();
        deferred = null;
        send(context, end);
    }

    private static ResultReceiver portableReceiver(ResultReceiver receiver) {
        Parcel parcel = Parcel.obtain();
        try {
            receiver.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return ResultReceiver.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    private static final class DeferredNotification {
        private Runnable stock;
        private IBinder owner;
        private final Runnable timeout = () -> fallback("timeout");
        private final Runnable expire;
        private final IBinder.DeathRecipient ownerDied = () -> MAIN.post(() -> fallback("service_died"));
        private final ResultReceiver receiver = new ResultReceiver(MAIN) {
            @Override protected void onReceiveResult(int result, Bundle data) {
                if (result == TELECOM_READY && data != null) confirm(data.getBinder(TELECOM_OWNER));
                else fallback("service_failed");
            }
        };

        DeferredNotification(Context context, Runnable stock) {
            this.stock = stock;
            expire = () -> {
                synchronized (WeChatNotificationBridge.class) {
                    if (deferred == this) clear(context);
                }
            };
        }

        private void confirm(IBinder binder) {
            synchronized (WeChatNotificationBridge.class) {
                if (deferred != this || binder == null || owner != null) return;
                try {
                    binder.linkToDeath(ownerDied, 0);
                    owner = binder;
                    MAIN.removeCallbacks(timeout);
                    Xp.log("OHealthBridge.WeChatCall", "stock_notification_held_for_telecom");
                } catch (RemoteException gone) {
                    fallback("service_died");
                }
            }
        }

        private void fallback(String reason) {
            Runnable forward;
            synchronized (WeChatNotificationBridge.class) {
                if (deferred != this) return;
                forward = stock;
                dispose();
                deferred = null;
                if (SystemClock.elapsedRealtime() >= currentExpires) return;
            }
            Xp.log("OHealthBridge.WeChatCall", "stock_notification_fallback " + reason);
            forward.run();
        }

        private void dispose() {
            MAIN.removeCallbacks(timeout);
            MAIN.removeCallbacks(expire);
            stock = null;
            if (owner != null) {
                try { owner.unlinkToDeath(ownerDied, 0); }
                catch (java.util.NoSuchElementException ignored) { /* The remote process already died. */ }
            }
            owner = null;
        }
    }

    private static boolean isInvitation(Notification note) {
        if (note == null || (note.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        int callType = note.extras == null ? 0 : note.extras.getInt("android.callType");
        if (callType != 0) return callType == 1; // Notification.CallStyle incoming call.
        String channel = note.getChannelId();
        return channel != null && (channel.startsWith("voip_norify_channel_silent")
                || channel.equals("video_call_msg"));
    }

    private static PendingIntent action(Notification note, boolean accept) {
        PendingIntent pending = note.extras == null ? null : note.extras.getParcelable(
                accept ? "android.answerIntent" : "android.declineIntent", PendingIntent.class);
        if (fromWeChat(pending)) return pending;
        if (note.actions == null) return null;
        for (Notification.Action action : note.actions) {
            String title = String.valueOf(action.title).trim();
            boolean matches = accept ? title.matches("接听|接聽|接受|接听语音通话|接听视频通话|(?i:Answer|Accept)")
                    : title.matches("拒绝|拒絕|拒接|拒绝邀请|(?i:Decline|Reject)");
            if (matches && fromWeChat(action.actionIntent)) return action.actionIntent;
        }
        return null;
    }

    static boolean fromWeChat(PendingIntent action) {
        return action != null && WeChatCallHook.PACKAGE.equals(action.getCreatorPackage());
    }

    private static void send(Context context, Intent state) {
        context.sendBroadcast(state, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
    }
}
