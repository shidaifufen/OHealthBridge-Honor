package dev.ohealth.watchlocal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import dev.ohealth.transfer.CallLabel;
import dev.ohealth.transfer.CallHistory;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.UUID;
import org.json.JSONObject;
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
    private static final ExecutorService WATCH = Executors.newSingleThreadExecutor();
    private static final Binder SERVICE_OWNER = new Binder();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CallHistory directHistory = new CallHistory();
    private static volatile Incoming pending;
    private static Invitation invitation;
    private static WeChatConnection connection;
    private static CompanionCallService foregroundHost;
    private Incoming foregroundCall;

    private static final class Invitation {
        final String id, name;
        final ResultReceiver result;
        final long at = SystemClock.elapsedRealtime();

        Invitation(String id, String name, ResultReceiver result) {
            this.id = id;
            this.name = name;
            this.result = result;
        }
    }

    private static final class Incoming {
        final Context app;
        final boolean video;
        volatile String name;
        boolean watchReady, watchRequested;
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
        volatile boolean watchControlStarted;
        volatile boolean replyWritten;

        Incoming(Context context, String id, long remaining, boolean direct, PendingIntent answer, PendingIntent decline,
                 ResultReceiver result, String name, boolean video) {
            this.app = context.getApplicationContext();
            this.name = name;
            this.video = video;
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

    static boolean attachInvitation(String id, String name, ResultReceiver result) {
        if (result == null) return false;
        MAIN.post(() -> {
            Invitation next = new Invitation(id, name, result);
            Incoming call = pending;
            if (call != null && call.direct && next.at - call.started < 2200 && call.result == null) {
                attach(call, next);
                return;
            }
            invitation = next;
            MAIN.postDelayed(() -> {
                if (invitation == next) {
                    invitation = null;
                    next.result.send(CompanionCallState.TELECOM_FAILED, Bundle.EMPTY);
                }
            }, 1700);
        });
        return true;
    }

    private static void attach(Incoming call, Invitation notice) {
        invitation = null;
        call.result = notice.result;
        if (!CallLabel.DEFAULT.equals(notice.name)) call.name = notice.name;
        if (call.watchReady) signal(call, true);
        else confirmIfUsable(call);
    }

    static void reserveIncomingCall(Context context, String id, long remaining, boolean direct,
                                    PendingIntent answer, PendingIntent decline, ResultReceiver result,
                                    String name, boolean video) {
        if (!CallReadiness.hasControls(direct, answer != null, decline != null)) return;
        Incoming next = new Incoming(context, id, remaining, direct, answer, decline, result, name, video);
        MAIN.post(() -> start(next));
    }

    private static void start(Incoming next) {
        Incoming previous = pending;
        long now = SystemClock.elapsedRealtime();
        if (now >= next.expires) return;
        if (next.direct && !directHistory.first(next.id, now, next.expires)) {
            Log.i(TAG, "ignored duplicate or withdrawn invitation");
            return;
        }
        if (previous != null && now < previous.expires && now - previous.started <= 2200) {
            if (next.id.equals(previous.id)) return;
            if (next.direct != previous.direct) {
                if (next.direct) previous.directId = next.id;
                else attach(previous, new Invitation(next.id, next.name, next.result));
                return;
            }
        }
        if (previous != null) endCurrentCall(previous.id, previous.direct);
        BootReceiver.restore(next.app, null);
        pending = next;
        if (next.direct && invitation != null && now - invitation.at < 1700) attach(next, invitation);
        MAIN.postDelayed(() -> endCurrentCall(next.id, next.direct), next.expires - now);
        // Give the native name row time to arrive before presenting the card once.
        MAIN.postDelayed(() -> {
            if (pending != next) return;
            next.watchRequested = true;
            WATCH.execute(() -> deliver(next, true));
        }, CallLabel.DEFAULT.equals(next.name) ? 320 : 0);
    }

    private static void deliver(Incoming call, boolean ringing) {
        deliver(call, ringing, true);
    }

    private static void deliver(Incoming call, boolean ringing, boolean mayRetry) {
        if (ringing && pending != call) return;
        boolean displayed = false;
        try {
            long now = System.currentTimeMillis();
            long remaining = call.expires - SystemClock.elapsedRealtime();
            if (ringing && remaining <= 0) return;
            JSONObject message = new JSONObject().put("kind", "call").put("at", now)
                    .put("ringing", ringing).put("video", call.video)
                    .put("expires", now + remaining).put("call_id", call.id);
            if (ringing) message.put(CallLabel.EXTRA, call.name);
            JSONObject reply = RelayClient.request(call.app, message.toString(), "haptic", UUID.randomUUID().toString());
            String receipt = reply.optString("message");
            displayed = reply.optBoolean("ok") && "call_visible".equals(receipt);
            if (ringing && reply.optBoolean("ok") && "call_delivered".equals(receipt)) {
                // Companion 0.63 opens the same UI but only acknowledges receipt.
                // Starting a second Telecom invitation here covers its buttons.
                Log.i(TAG, "legacy_watch_call_received");
                displayed = true;
            }
            Log.i(TAG, "watch_card ringing=" + ringing + " visible=" + displayed);
        } catch (RelayClient.NotSubmittedException unavailable) {
            // Only retry if the Bluetooth socket failed before submitting any payload.
            // An uncertain response must never display a second invitation.
            long now = SystemClock.elapsedRealtime();
            if (mayRetry && unavailable.getCause() instanceof java.io.IOException
                    && (!ringing || now - call.started < 900 && call.expires - now > 1000)) {
                MAIN.postDelayed(() -> {
                    if (ringing ? pending == call : pending == null)
                        WATCH.execute(() -> deliver(call, ringing, false));
                }, 220);
                Log.i(TAG, "watch_card_retry_before_submit ringing=" + ringing);
                return;
            }
            Log.w(TAG, "watch_card_not_submitted ringing=" + ringing);
        } catch (Exception unavailable) {
            Log.w(TAG, "watch_card_unavailable " + unavailable.getClass().getSimpleName());
        }
        if (!ringing) return;
        final boolean ready = displayed;
        MAIN.post(() -> {
            if (pending != call || SystemClock.elapsedRealtime() >= call.expires) return;
            call.watchReady = ready;
            if (ready) signal(call, true);
            else startIncomingCall(call.app, call.id, call.video);
        });
    }

    // Capture this invitation before dispatch. WeChat can end it on the main thread
    // while the relay is still writing the control result back on the existing socket.
    static Runnable watchControlStarted(String id) {
        Incoming call = pending;
        if (call == null || !call.id.equals(id) || SystemClock.elapsedRealtime() >= call.expires) return null;
        call.watchControlStarted = true;
        return () -> call.replyWritten = true;
    }

    private static void withdraw(Incoming call) {
        if (!call.watchRequested) return;
        if (!call.watchControlStarted) {
            WATCH.execute(() -> deliver(call, false));
            return;
        }
        MAIN.postDelayed(() -> {
            // The watch closes its own card on an affirmative control reply.
            if (call.replyWritten) Log.i(TAG, "watch_withdraw_via_control_reply");
            else WATCH.execute(() -> deliver(call, false));
        }, 600);
    }

    /** Queues a control for the current invitation from the authenticated companion provider. */
    public static boolean dispatchControl(Context context, boolean accept, String id) {
        Incoming call = pending;
        if (call == null || SystemClock.elapsedRealtime() >= call.expires) return false;
        if (id != null && !id.equals(call.id)) return false;
        if (call.directId == null && (accept ? call.answer : call.decline) == null) return false;
        if (Looper.myLooper() == Looper.getMainLooper()) return false;
        java.util.concurrent.CountDownLatch completed=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean accepted=new java.util.concurrent.atomic.AtomicBoolean();
        MAIN.post(() -> sendControl(context, call, accept, ok -> {accepted.set(ok);completed.countDown();}));
        try { return completed.await(2500,java.util.concurrent.TimeUnit.MILLISECONDS)&&accepted.get(); }
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();return false;}
    }

    static void endCurrentCall(String id, boolean direct) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> endCurrentCall(id, direct));
            return;
        }
        if (direct) directHistory.closed(id, SystemClock.elapsedRealtime());
        if (!direct && invitation != null && id.equals(invitation.id)) invitation = null;
        Incoming call = pending;
        if (call == null) return;
        boolean matches = direct ? id.equals(call.directId) : !call.direct && id.equals(call.id);
        if (!matches) return;
        pending = null;
        withdraw(call);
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
        result.setCallerDisplayName(call.name, TelecomManager.PRESENTATION_ALLOWED);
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
        sendControl(context,call,accept,ok -> Log.i(TAG,"native_control_confirmed="+ok+" accept="+accept));
    }

    private static void sendControl(Context context, Incoming call, boolean accept,
                                    java.util.function.Consumer<Boolean> completed) {
        long now = SystemClock.elapsedRealtime();
        if (pending != call || now >= call.expires || now - call.lastControl < 1_500) {
            completed.accept(false);return;
        }
        if(call.directId!=null){
            final boolean[] replied={false};
            ResultReceiver reply=new ResultReceiver(MAIN){
                @Override protected void onReceiveResult(int code,Bundle data){
                    if(replied[0])return;replied[0]=true;
                    Log.i(TAG,"wechat_control_result accepted="+(code==1)+" answer="+accept);
                    completed.accept(code==1);
                }
            };
            Intent control=new Intent(CompanionCallState.ACTION_CONTROL).setPackage("com.tencent.mm")
                    .putExtra(CompanionCallState.CALL_ID,call.directId).putExtra("accept",accept)
                    .putExtra("control_result",portableReceiver(reply));
            try{context.sendBroadcast(control);call.lastControl=now;}
            catch(RuntimeException failure){replied[0]=true;completed.accept(false);return;}
            MAIN.postDelayed(()->{if(!replied[0]){replied[0]=true;completed.accept(false);
                Log.w(TAG,"wechat_control_ack_timeout");}},2000);
            return;
        }
        PendingIntent action = accept ? call.answer : call.decline;
        if (action != null) {
            try {
                action.send();
                call.lastControl = now;
                Log.i(TAG, accept ? "notification_answer_forwarded" : "notification_decline_forwarded");
                completed.accept(true); // Native PendingIntent accepted delivery, not a call-state claim.
                return;
            } catch (PendingIntent.CanceledException | RuntimeException ignored) {
                // The in-process control can still handle this invitation if it has a live session.
            }
        }
        signal(call, false);
        Log.i(TAG, "notification_control_unavailable");
        completed.accept(false);
    }

    private static ResultReceiver portableReceiver(ResultReceiver receiver){
        android.os.Parcel parcel=android.os.Parcel.obtain();
        try{receiver.writeToParcel(parcel,0);parcel.setDataPosition(0);return ResultReceiver.CREATOR.createFromParcel(parcel);}
        finally{parcel.recycle();}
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
