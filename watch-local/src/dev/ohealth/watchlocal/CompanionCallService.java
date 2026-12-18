package dev.ohealth.watchlocal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.telecom.Connection;
import android.telecom.ConnectionRequest;
import android.telecom.ConnectionService;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telecom.VideoProfile;
import android.util.Log;

/** Exposes the ringing invitation to Telecom. WeChat owns the actual media session. */
public final class CompanionCallService extends ConnectionService {
    private static final String TAG = "WatchVoiceCall";
    private static final String CHANNEL = "ohealth_wechat_telecom";
    private static final int FOREGROUND_NOTIFICATION = 0x4f485443;
    private static final long STABLE_RINGING_MS = 600;
    private static final long BIND_RETRY_MS = 700;
    // Watch X3 rejects empty CLCC numbers, 11 zeroes, and addresses over 13 digits.
    // This placeholder identifies the incoming connection without exposing a phone number.
    private static final Uri HFP_INCOMING_ADDRESS = Uri.fromParts(PhoneAccount.SCHEME_TEL, "000000000000", null);
    private static final Binder SERVICE_OWNER = new Binder();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Incoming pending;
    private static WeChatConnection connection;
    private static CompanionCallService foregroundHost;
    private Incoming foregroundCall;

    private static final class Incoming {
        final String id;
        final long started;
        final long expires;
        final boolean direct;
        final PendingIntent answer, decline;
        ResultReceiver result;
        final CallReadiness readiness = new CallReadiness();
        boolean retryStarted;
        volatile String directId;
        long lastControl = -1_500;

        Incoming(String id, long remaining, boolean direct, PendingIntent answer, PendingIntent decline,
                 ResultReceiver result) {
            this.id = id;
            started = SystemClock.elapsedRealtime();
            expires = started + remaining;
            this.direct = direct;
            this.answer = answer;
            this.decline = decline;
            this.result = result;
            directId = direct ? id : null;
        }
    }

    static PhoneAccountHandle phoneAccountHandle(Context context) {
        return new PhoneAccountHandle(new ComponentName(context, CompanionCallService.class), "wechat_voip");
    }

    public static void registerPhoneAccount(Context context) {
        TelecomManager telecom = context.getSystemService(TelecomManager.class);
        if (telecom == null) return;
        PhoneAccountHandle handle = phoneAccountHandle(context);
        if (telecom.getPhoneAccount(handle) == null) {
            telecom.registerPhoneAccount(PhoneAccount.builder(handle, "微信来电")
                    .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED).build());
        }
    }

    static boolean accountReady(Context context) {
        TelecomManager manager=context.getSystemService(TelecomManager.class);
        return manager!=null && manager.getPhoneAccount(phoneAccountHandle(context))!=null;
    }

    static void startIncomingCall(Context context, String id, boolean video) {
        Intent intent = new Intent(context, CompanionCallService.class)
                .putExtra(CompanionCallState.CALL_ID, id).putExtra("video", video);
        try {
            // Start the same component before Telecom binds so MagicOS sees an active service.
            context.startForegroundService(intent);
        } catch (RuntimeException failure) {
            Log.w(TAG, "telecom_foreground_start_failed " + failure.getClass().getSimpleName());
            addNewIncomingCall(context, id, video);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Incoming call = pending;
        String id = intent == null ? null : intent.getStringExtra(CompanionCallState.CALL_ID);
        boolean video = intent != null && intent.getBooleanExtra("video", false);
        if (call == null || !call.id.equals(id) || SystemClock.elapsedRealtime() >= call.expires) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        try {
            NotificationManager notifications = getSystemService(NotificationManager.class);
            notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "微信来电桥接",
                    NotificationManager.IMPORTANCE_MIN));
            startForeground(FOREGROUND_NOTIFICATION, new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(android.R.drawable.sym_call_incoming)
                    .setContentTitle("微信来电桥接")
                    .setVisibility(Notification.VISIBILITY_SECRET).setOngoing(true).build());
            foregroundHost = this;
            foregroundCall = call;
            Log.i(TAG, "telecom_foreground_ready");
            MAIN.postDelayed(() -> {
                if (pending == call && SystemClock.elapsedRealtime() < call.expires) {
                    addNewIncomingCall(this, id, video);
                }
            }, 150);
            MAIN.postDelayed(() -> {
                if (pending == call && connection == null && SystemClock.elapsedRealtime() < call.expires) {
                    call.retryStarted = true;
                    Log.i(TAG, "telecom_bind_retry");
                    addNewIncomingCall(this, id, video);
                }
            }, 150 + BIND_RETRY_MS);
        } catch (RuntimeException failure) {
            Log.w(TAG, "telecom_foreground_failed " + failure.getClass().getSimpleName());
            addNewIncomingCall(this, id, video);
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    private static void addNewIncomingCall(Context context, String id, boolean video) {
        TelecomManager telecom = context.getSystemService(TelecomManager.class);
        Bundle extras = new Bundle();
        extras.putBoolean("video", video);
        extras.putString(CompanionCallState.CALL_ID, id);
        extras.putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, HFP_INCOMING_ADDRESS);
        try {
            if (telecom == null) throw new IllegalStateException("Telecom unavailable");
            registerPhoneAccount(context);
            telecom.addNewIncomingCall(phoneAccountHandle(context), extras);
            Log.i(TAG, "telecom_incoming_requested");
        } catch (RuntimeException failure) {
            Log.w(TAG, "telecom_incoming_failed " + failure.getClass().getSimpleName());
            Incoming call = pending;
            if (call != null && call.id.equals(id)
                    && (foregroundHost == null || call.retryStarted)) signal(call, false);
        }
    }

    static boolean reserveIncomingCall(String id, long remaining, boolean direct,
                                       PendingIntent answer, PendingIntent decline, ResultReceiver result) {
        Incoming previous = pending;
        long now = SystemClock.elapsedRealtime();
        if (previous != null && now < previous.expires) {
            if (now - previous.started <= 2_000) {
                if (direct && previous.directId == null) previous.directId = id;
                if (result != null && previous.direct && previous.result == null) {
                    previous.result = result;
                }
                confirmIfUsable(previous);
            }
            return false;
        }
        if (previous != null) endCurrentCall(previous.id, previous.direct);
        pending = new Incoming(id, remaining, direct, answer, decline, result);
        MAIN.postDelayed(() -> endCurrentCall(id, direct), remaining);
        return true;
    }

    /** Queues a control for the current invitation from the authenticated companion provider. */
    public static boolean dispatchControl(Context context, boolean accept) {
        Incoming call = pending;
        if (call == null || SystemClock.elapsedRealtime() >= call.expires) return false;
        if (call.directId == null && (accept ? call.answer : call.decline) == null) return false;
        return MAIN.post(() -> sendControl(context, call, accept));
    }

    static void endCurrentCall(String id, boolean direct) {
        Incoming call = pending;
        if (call == null) return;
        boolean matches = direct ? id.equals(call.directId) : !call.direct && id.equals(call.id);
        if (!matches) return;
        pending = null;
        WeChatConnection current = connection;
        connection = null;
        if (current != null) current.close(DisconnectCause.REMOTE);
        CompanionCallService host = foregroundHost;
        if (host != null && host.foregroundCall == call) {
            foregroundHost = null;
            host.foregroundCall = null;
            host.stopForeground(STOP_FOREGROUND_REMOVE);
            host.stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        if (foregroundHost == this) {
            foregroundHost = null;
            if (foregroundCall != null && foregroundCall == pending) signal(foregroundCall, false);
        }
        super.onDestroy();
    }

    @Override
    public Connection onCreateIncomingConnection(PhoneAccountHandle account, ConnectionRequest request) {
        Bundle extras = request.getExtras();
        if (extras != null && !extras.containsKey(CompanionCallState.CALL_ID)) {
            extras = extras.getBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS);
        }
        Incoming call = pending;
        if (call == null || extras == null || !call.id.equals(extras.getString(CompanionCallState.CALL_ID))
                || SystemClock.elapsedRealtime() >= call.expires || connection != null) {
            return Connection.createFailedConnection(new DisconnectCause(DisconnectCause.ERROR));
        }
        boolean video = extras.getBoolean("video");
        WeChatConnection result = new WeChatConnection(getApplicationContext(), call, video);
        result.setAddress(HFP_INCOMING_ADDRESS, TelecomManager.PRESENTATION_ALLOWED);
        result.setCallerDisplayName(video ? "微信视频来电" : "微信语音来电", TelecomManager.PRESENTATION_ALLOWED);
        result.setRinging();
        connection = result;
        Log.i(TAG, "telecom_call_ringing");
        MAIN.postDelayed(() -> {
            if (pending == call && connection == result && result.getState() == Connection.STATE_RINGING
                    && SystemClock.elapsedRealtime() < call.expires) {
                call.readiness.ringingStable();
                confirmIfUsable(call);
            }
        }, STABLE_RINGING_MS);
        return result;
    }

    @Override
    public void onCreateIncomingConnectionFailed(PhoneAccountHandle account, ConnectionRequest request) {
        Log.w(TAG, "telecom_connection_failed");
        Incoming call = pending;
        if (call != null && connection == null
                && (foregroundHost == null || call.retryStarted)) signal(call, false);
    }

    private static void confirmIfUsable(Incoming call) {
        if (pending != call || connection == null || connection.getState() != Connection.STATE_RINGING
                || SystemClock.elapsedRealtime() >= call.expires) return;
        if (call.readiness.canHold(call.directId != null, call.answer != null, call.decline != null)) {
            signal(call, true);
        } else {
            // A late matching control source can still arrive before the listener's timeout.
            Log.i(TAG, "telecom_waiting_for_controls_or_ringing");
        }
    }

    private static void signal(Incoming call, boolean ready) {
        if (!ready) call.readiness.failed();
        if (call.result == null) return;
        Bundle reply = new Bundle();
        if (ready) reply.putBinder(CompanionCallState.TELECOM_OWNER, SERVICE_OWNER);
        try {
            call.result.send(ready ? CompanionCallState.TELECOM_READY
                    : CompanionCallState.TELECOM_FAILED, reply);
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "telecom_result_unavailable");
        }
    }

    private static void sendControl(Context context, Incoming call, boolean accept) {
        long now = SystemClock.elapsedRealtime();
        if (pending != call || now >= call.expires || now - call.lastControl < 1_500) return;
        PendingIntent action = accept ? call.answer : call.decline;
        if (action != null) {
            try {
                action.send();
                call.lastControl = now;
                Log.i(TAG, accept ? "notification_answer_forwarded" : "notification_decline_forwarded");
                return;
            } catch (PendingIntent.CanceledException | RuntimeException ignored) {
                // The in-process control can still handle this invitation if it has a live session.
            }
        }
        if (call.directId == null) {
            signal(call, false);
            Log.i(TAG, "notification_control_unavailable");
            return;
        }
        Intent intent = new Intent(CompanionCallState.ACTION_CONTROL).setPackage("com.tencent.mm")
                .putExtra(CompanionCallState.CALL_ID, call.directId).putExtra("accept", accept);
        try {
            context.sendBroadcast(intent);
            call.lastControl = now;
            Log.i(TAG, accept ? "telecom_answer_forwarded" : "telecom_decline_forwarded");
        } catch (RuntimeException error) {
            signal(call, false);
            Log.w(TAG, "telecom_control_failed " + error.getClass().getSimpleName());
        }
    }

    private static final class WeChatConnection extends Connection {
        private final Context context;
        private final Incoming call;

        WeChatConnection(Context context, Incoming call, boolean video) {
            this.context = context;
            this.call = call;
            setConnectionProperties(PROPERTY_SELF_MANAGED);
            if (video) setVideoState(VideoProfile.STATE_BIDIRECTIONAL);
        }

        @Override public void onAnswer() { sendControl(context, call, true); }
        @Override public void onAnswer(int videoState) { onAnswer(); }
        @Override public void onReject() { sendControl(context, call, false); }
        @Override public void onReject(int reason) { onReject(); }
        @Override public void onReject(String replyMessage) { onReject(); }

        @Override public void onDisconnect() {
            onReject();
            if (connection == this) connection = null;
            close(DisconnectCause.LOCAL);
        }

        void close(int reason) {
            setDisconnected(new DisconnectCause(reason));
            destroy();
        }
    }
}
