package dev.ohealth.bridge.fluid;

import android.app.BroadcastOptions;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import dev.ohealth.bridge.Xp;

/** Publishes only our transit card to the installed SystemUI extension, with a notification fallback. */
final class HonorTransitDisplay {
    static final String TAG = "OHealthBridge.Transit";
    static final String BUSINESS = "OHealthBridge 公交导航";
    static final String NOTIFICATION_TAG = "OHealthBridge.Transit";
    static final String ACTION = "dev.ohealth.bridge.action.TRANSIT_DISPLAY";
    static final String ACK = "dev.ohealth.bridge.action.TRANSIT_DISPLAY_ACK";
    private static final String CHANNEL = "ohealth_transit";
    private static final int ID = 0x4f485452;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static boolean registered;
    private static long sequence, acknowledged;
    private static AmapSceneData latest;

    static synchronized void update(Context ctx, AmapSceneData trip) {
        if (!"HONOR".equalsIgnoreCase(Build.MANUFACTURER)) return;
        Context app = ctx.getApplicationContext();
        latest = trip;
        if (!registered) {
            app.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (!ACK.equals(intent.getAction()) || !HonorCapsuleSource.trusted(this, context, "com.android.systemui")) return;
                    synchronized (HonorTransitDisplay.class) {
                        long value = intent.getLongExtra("sequence", -1);
                        if (value != sequence || !intent.getBooleanExtra("ok", false)) return;
                        acknowledged = value;
                        manager(app).cancel(NOTIFICATION_TAG, ID);
                    }
                }
            }, new IntentFilter(ACK), Context.RECEIVER_EXPORTED);
            registered = true;
        }
        long seq = ++sequence;
        app.sendBroadcast(new Intent(ACTION).setPackage("com.android.systemui")
                .putExtra("sequence", seq).putExtra("end", trip.end)
                .putExtra("presentation",trip.transitPresentation).putExtra("title", bounded(trip.title)).putExtra("body", bounded(trip.body)), null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        if (trip.end) { manager(app).cancel(NOTIFICATION_TAG, ID); return; }
        main.postDelayed(() -> {
            synchronized (HonorTransitDisplay.class) {
                if (seq == sequence && acknowledged != seq && latest != null && !latest.end)
                    notification(app, latest);
            }
        }, 3000);
    }
    private static String bounded(String value) {
        if (value == null) return "";
        if (value.length() <= 120) return value;
        int end = Character.isHighSurrogate(value.charAt(118)) ? 118 : 119;
        return value.substring(0, end) + "…";
    }
    private static NotificationManager manager(Context ctx) { return ctx.getSystemService(NotificationManager.class); }
    private static void notification(Context ctx, AmapSceneData trip) {
        try {
            NotificationManager nm = manager(ctx);
            NotificationChannel channel = new NotificationChannel(CHANNEL, "公交地铁行程", NotificationManager.IMPORTANCE_LOW);
            channel.setSound(null, null); channel.enableVibration(false); nm.createNotificationChannel(channel);
            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
            org.json.JSONObject model = TransitPresentation.validate(trip.transitPresentation);
            TransitPresentation.CardText card = model == null ? null : TransitPresentation.cardText(model);
            String title = card == null ? trip.title : card.action;
            String summary = card == null ? trip.body : card.summary();
            String expanded = card == null || card.timing.isEmpty() ? summary
                    : summary.isEmpty() ? card.timing : summary + "\n" + card.timing;
            Notification.Builder b = new Notification.Builder(ctx, CHANNEL)
                    .setSmallIcon(ctx.getApplicationInfo().icon == 0 ? android.R.drawable.ic_dialog_map : ctx.getApplicationInfo().icon)
                    .setContentTitle(title).setContentText(summary.isEmpty() ? expanded : summary)
                    .setStyle(new Notification.BigTextStyle().bigText(expanded))
                    .setCategory(Notification.CATEGORY_NAVIGATION).setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE).setTimeoutAfter(AmapTransitSession.TIMEOUT);
            if (launch != null) b.setContentIntent(PendingIntent.getActivity(ctx, ID, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            nm.notify(NOTIFICATION_TAG, ID, b.build());
            Xp.log(TAG, "notification_fallback");
        } catch (RuntimeException e) { Xp.log(TAG, "notification_unavailable " + e.getClass().getSimpleName()); }
    }
}
