package dev.ohealth.bridge.wechat;

import android.app.Activity;
import android.app.BroadcastOptions;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;

import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedModule;

/** Mirrors an incoming WeChat invitation using ordinary notification actions. */
public final class WeChatCallHook {
    public static final String PACKAGE = "com.tencent.mm";
    private static final String TAG = "OHealthBridge.WeChatCall";
    private static final String CHANNEL = "ohealth_wechat_call";
    private static final String ANSWER = "dev.ohealth.bridge.WECHAT_ANSWER";
    private static final String DECLINE = "dev.ohealth.bridge.WECHAT_DECLINE";
    private static final int VERSION = 3220; // WeChat 8.0.80, verified against its incoming-call controller.
    private static final int VERSION_MIN = 3100; // Oldest build whose obfuscated names are known compatible.
    private static final int NOTICE = 0x4f484357;
    static final long VALID_FOR_MS = 45_000;
    private static boolean installed;
    private static WeChatCallHook instance;

    /** Answer (true) or decline (false) the current incoming call. Returns false if no call is active. */
    private static boolean dispatchCurrent(String callId, boolean accept) {
        WeChatCallHook hook = instance;
        if (hook == null) return false;
        Incoming call = hook.current;
        if (call == null || !call.token.getSchemeSpecificPart().equals(callId)) return false;
        try {
            if (!hook.stillRinging(call)) {
                hook.clear();
                return false;
            }
            boolean accepted = call.control.perform(accept);
            if (accepted) hook.clearIfCurrent(call.manager, call.room);
            Xp.log(TAG, (accept ? "relay_answer_dispatched" : "relay_decline_dispatched") + " accepted=" + accepted);
            return accepted;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            Xp.log(TAG, "relay_action_failed " + failure.getClass().getSimpleName());
            return false;
        }
    }

    /** Sent from bridge process → WeChat process to execute answer/decline. */
    static final String ACTION_CONTROL = "dev.ohealth.bridge.WECHAT_CALL_CONTROL";
    /** Sent from WeChat process → bridge process to signal ringing state. */
    static final String ACTION_STATE  = "dev.ohealth.bridge.WECHAT_CALL_STATE";
    static final String CONTROL_PERMISSION = "dev.ohealth.bridge.permission.WATCH_VOICE";
    static final String CALL_ID = "call_id";
    static final String CALL_EXPIRES = "call_expires";

    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean controlRegistered;

    /**
     * Sends call state to the bridge process via an explicit broadcast.
     * Explicit broadcasts are exempt from Android 11 package-visibility restrictions.
     */
    private static void pushCallState(Incoming call, boolean ringing) {
        if (Build.VERSION.SDK_INT < 34) return;
        try {
            BroadcastOptions options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true);
            call.context.sendBroadcast(stateIntent(call.token.getSchemeSpecificPart(), call.expires,
                    ringing, call.video), null, options.toBundle());
        } catch (Exception failure) {
            Xp.log(TAG, "watch_call_state_broadcast_failed " + failure.getClass().getSimpleName());
        }
    }

    static Intent stateIntent(String id, long expires, boolean ringing, boolean video) {
        return new Intent(ACTION_STATE)
                .setComponent(new ComponentName("dev.ohealth.bridge", WeChatCallStateReceiver.class.getName()))
                .putExtra("ringing", ringing).putExtra("video", video)
                .putExtra(CALL_ID, id).putExtra(CALL_EXPIRES, expires);
    }

    /** Register (once) a receiver in the WeChat process for bridge→WeChat control intents. */
    private void ensureControlReceiver(Context context) {
        if (controlRegistered || context == null) return;
        BroadcastReceiver controlReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (ACTION_CONTROL.equals(i.getAction()) && i.hasExtra("accept")) {
                    dispatchCurrent(i.getStringExtra(CALL_ID), i.getBooleanExtra("accept", false));
                }
            }
        };
        IntentFilter f = new IntentFilter(ACTION_CONTROL);
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(controlReceiver, f, CONTROL_PERMISSION, main, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(controlReceiver, f, CONTROL_PERMISSION, main);
        }
        controlRegistered = true;
        Xp.log(TAG, "control_receiver_registered");
    }

    private final Field roomField, acceptingField, videoField, contextField;
    private final Method answer, decline;
    private Incoming current;

    private interface Ringing { boolean check() throws ReflectiveOperationException; }
    private interface Control { boolean perform(boolean accept) throws ReflectiveOperationException; }

    private WeChatCallHook(Field roomField, Field acceptingField, Field videoField, Field contextField,
                           Method answer, Method decline) {
        this.roomField = roomField;
        this.acceptingField = acceptingField;
        this.videoField = videoField;
        this.contextField = contextField;
        this.answer = answer;
        this.decline = decline;
    }

    public static synchronized void install(XposedModule module, ClassLoader loader) {
        if (installed) return;
        try {
            Class<?> base = Class.forName(PACKAGE + ".plugin.voip.model.n", false, loader);
            Class<?> controller = Class.forName(PACKAGE + ".plugin.voip.model.c0", false, loader);
            Class<?> room = Class.forName("gd5.pb7", false, loader);
            Class<?> host = Class.forName(PACKAGE + ".sdk.platformtools.x2", false, loader);
            Class<?> activity = Class.forName(PACKAGE + ".plugin.voip.ui.VideoActivity", false, loader);
            Field activeRoom = field(base, "n", room);
            WeChatCallHook hook = new WeChatCallHook(activeRoom, field(base, "q", boolean.class),
                    field(room, "m", int.class), field(host, "a", Context.class),
                    method(base, "u", void.class), method(controller, "A", void.class));
            Method incoming = method(base, "q", boolean.class, room);
            Method release = method(controller, "w", void.class);
            Method resume = method(activity, "onResume", void.class);
            Method destroy = method(activity, "onDestroy", void.class);
            module.hook(incoming).intercept(chain -> {
                Object result = chain.proceed();
                Object manager = chain.getThisObject(), invitation = chain.getArg(0);
                if (Boolean.TRUE.equals(result) && controller.isInstance(manager))
                    hook.main.post(() -> hook.offer(manager, invitation));
                return result;
            });
            module.hook(release).intercept(chain -> {
                Object manager = chain.getThisObject();
                Object oldRoom = Xp.getObjectField(manager, "n");
                Object result = chain.proceed();
                hook.main.post(() -> hook.clearIfCurrent(manager, oldRoom));
                return result;
            });
            module.hook(resume).intercept(chain -> {
                Object result = chain.proceed();
                Activity screen = (Activity) chain.getThisObject();
                hook.main.post(() -> hook.inspectActivity(screen, 0));
                return result;
            });
            module.hook(destroy).intercept(chain -> {
                Object result = chain.proceed();
                Activity screen = (Activity) chain.getThisObject();
                hook.main.post(() -> hook.clearIfCurrent(screen, screen));
                return result;
            });
            hook.installDirectIncoming(module, loader);
            try {
                hook.installNativeVoipNotification(module, loader, controller);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                Xp.log(TAG, "foreground_notification_probe_unavailable " + unavailable.getClass().getSimpleName());
            }
            try {
                hook.installIncomingBanner(module, loader);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                Xp.log(TAG, "incoming_banner_unavailable " + unavailable.getClass().getSimpleName());
            }
            // Register control receiver in WeChat process so bridge can answer/decline.
            Context hookCtx = null;
            try { hookCtx = (Context) hook.contextField.get(null); } catch (Exception ignored) {}
            if (hookCtx != null) hook.ensureControlReceiver(hookCtx.getApplicationContext());
            instance = hook;
            installed = true;
            Xp.log(TAG, "incoming_call_hook_ready");
        } catch (Throwable unavailable) {
            Xp.log(TAG, "incoming_call_hook_unavailable", unavailable);
        }
    }

    private void installDirectIncoming(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> controller = Class.forName(PACKAGE + ".plugin.voip.model.d0", false, loader);
        Class<?> stateType = Class.forName("gz4.p0", false, loader);
        Field stateField = field(controller, "e", stateType);
        Method stateCode = method(controller, "u", int.class);
        Method open = method(controller, "f0", void.class, Context.class, String.class,
                boolean.class, boolean.class, long.class);
        Class<?> implementation = Class.forName("x83.m", false, loader);
        if (!controller.isAssignableFrom(implementation)) throw new NoSuchMethodException("VoIP state implementation");
        Method transition = method(implementation, "F0", void.class, int.class);
        Method voiceAnswer = method(controller, "g0", boolean.class);
        Method videoAnswer = method(controller, "f", boolean.class);
        Method reject = method(controller, "z0", boolean.class, boolean.class);
        module.hook(open).intercept(chain -> {
            Context context = (Context) chain.getArg(0);
            boolean outgoing = Boolean.TRUE.equals(chain.getArg(2));
            boolean video = Boolean.TRUE.equals(chain.getArg(3));
            Object result = chain.proceed();
            if (!outgoing) {
                Object manager = chain.getThisObject();
                Object state = Xp.getObjectField(manager, "e");
                if (state != null) main.post(() -> offer(context, manager, state, video,
                        () -> stateField.get(manager) == state && ringingState((Integer) stateCode.invoke(manager)),
                        accept -> Boolean.TRUE.equals(accept ? (video ? videoAnswer : voiceAnswer).invoke(manager)
                                : reject.invoke(manager, video))));
            }
            return result;
        });
        module.hook(transition).intercept(chain -> {
            Object result = chain.proceed();
            Object manager = chain.getThisObject();
            main.post(() -> {
                Incoming call = current;
                if (call == null || call.manager != manager) return;
                try { if (!stillRinging(call)) clear(); }
                catch (ReflectiveOperationException | RuntimeException failure) { clear(); }
            });
            return result;
        });
    }

    private static boolean ringingState(int state) { return state == 256 || state == 257; }

    /** WeChat 8.0.80 uses this banner for incoming invitations, including the newer VoIP engine. */
    private void installIncomingBanner(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> base = Class.forName("vy4.d1", false, loader);
        Class<?> banner = Class.forName("vy4.y", false, loader);
        Field rootField = field(base, "e", View.class);
        Field bannerType = field(base, "t", int.class);
        Field roomKey = field(base, "g", long.class);
        Method show = method(banner, "t", void.class, Context.class, Intent.class, long.class,
                int.class, boolean.class, String.class, boolean.class, int.class);
        module.hook(show).intercept(chain -> {
            Object result = chain.proceed();
            Context context = (Context) chain.getArg(0);
            Object card = chain.getThisObject();
            long key = (Long) chain.getArg(2);
            boolean video = Boolean.TRUE.equals(chain.getArg(6));
            main.postDelayed(() -> {
                try {
                    if (versionCode(context) != VERSION || key == 0 || roomKey.getLong(card) != key) return;
                    int type = bannerType.getInt(card);
                    View root = (View) rootField.get(card);
                    if ((type != 1 && type != 3) || root == null || !root.isAttachedToWindow()) return;
                    // IDs verified against the native onAccept and onReject click listeners in 8.0.80.
                    View answerButton = root.findViewById(2131381760);
                    View rejectButton = root.findViewById(2131381782);
                    if (answerButton == null || rejectButton == null || !answerButton.hasOnClickListeners()
                            || !rejectButton.hasOnClickListeners()) return;
                    offer(context, card, root, video,
                            () -> root.isAttachedToWindow() && rootField.get(card) == root
                                    && roomKey.getLong(card) == key && bannerType.getInt(card) == type,
                            accept -> {
                                View button = accept ? answerButton : rejectButton;
                                return button.isShown() && button.isEnabled() && button.performClick();
                            });
                    if (current == null || current.room != root) return;
                    root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                        @Override public void onViewAttachedToWindow(View view) {}
                        @Override public void onViewDetachedFromWindow(View view) {
                            view.removeOnAttachStateChangeListener(this);
                            clearIfCurrent(card, root);
                        }
                    });
                    Xp.log(TAG, "native_incoming_banner_observed");
                } catch (ReflectiveOperationException | android.content.pm.PackageManager.NameNotFoundException
                         | RuntimeException failure) {
                    Xp.log(TAG, "incoming_banner_failed " + failure.getClass().getSimpleName());
                }
            }, 100L);
            return result;
        });
        Xp.log(TAG, "incoming_banner_ready");
    }

    /** Notification 40 also exists during outgoing and connected calls. Check live inbound state. */
    private void installNativeVoipNotification(XposedModule module, ClassLoader loader,
                                              Class<?> incomingManager) throws ReflectiveOperationException {
        String model = PACKAGE + ".plugin.voip.model.";
        Class<?> hubClass = Class.forName(model + "h2", false, loader);
        Method getHub = method(Class.forName("sy4.v", false, loader), "Gj", hubClass);
        Field inviteManager = field(hubClass, "z", incomingManager);
        Class<?> managerType = Class.forName(model + "d0", false, loader);
        Field liveManager = field(hubClass, "b", Class.forName("sy4.a", false, loader));
        Field state = field(managerType, "e", Class.forName("gz4.p0", false, loader));
        Field outgoing = field(managerType, "r", boolean.class);
        Method stateCode = method(managerType, "u", int.class);
        Method voiceAnswer = method(managerType, "g0", boolean.class);
        Method videoAnswer = method(managerType, "f", boolean.class);
        Method reject = method(managerType, "z0", boolean.class, boolean.class);
        Class<?> service = Class.forName(PACKAGE + ".plugin.voip.widget.VoipForegroundService", false, loader);
        Method publishNative = method(service, "a", void.class, Context.class, Intent.class,
                String.class, String.class, boolean.class);
        module.hook(publishNative).intercept(chain -> {
            Object result = chain.proceed();
            Context context = (Context) chain.getArg(0);
            boolean video = Boolean.TRUE.equals(chain.getArg(4));
            main.post(() -> {
                try {
                    Object hub = getHub.invoke(null);
                    if (hub == null) return;
                    Object manager = liveManager.get(hub);
                    if (managerType.isInstance(manager) && !outgoing.getBoolean(manager)
                            && ringingState((Integer) stateCode.invoke(manager))) {
                        Object snapshot = state.get(manager);
                        if (snapshot == null) return;
                        offer(context, manager, snapshot, video,
                                () -> state.get(manager) == snapshot && !outgoing.getBoolean(manager)
                                        && ringingState((Integer) stateCode.invoke(manager)),
                                accept -> Boolean.TRUE.equals(accept
                                        ? (video ? videoAnswer : voiceAnswer).invoke(manager)
                                        : reject.invoke(manager, video)));
                        return;
                    }
                    Object incoming = inviteManager.get(hub);
                    if (incoming != null && !acceptingField.getBoolean(incoming)) {
                        offer(incoming, roomField.get(incoming));
                    }
                } catch (ReflectiveOperationException | RuntimeException failure) {
                    Xp.log(TAG, "foreground_notification_probe_failed " + failure.getClass().getSimpleName());
                }
            });
            return result;
        });
        Xp.log(TAG, "foreground_notification_probe_ready");
    }

    private static Field field(Class<?> owner, String name, Class<?> type) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        if (field.getType() != type) throw new NoSuchFieldException(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(Class<?> owner, String name, Class<?> type, Class<?>... args)
            throws ReflectiveOperationException {
        Method method = owner.getDeclaredMethod(name, args);
        if (method.getReturnType() != type) throw new NoSuchMethodException(name);
        method.setAccessible(true);
        return method;
    }

    private boolean stillRinging(Incoming call) throws ReflectiveOperationException {
        return SystemClock.elapsedRealtime() < call.expires && call.ringing.check();
    }

    private void offer(Object manager, Object room) {
        if (room == null) return;
        try {
            Context context = (Context) contextField.get(null);
            offer(context, manager, room, videoField.getInt(room) == 0,
                    () -> room == roomField.get(manager) && !acceptingField.getBoolean(manager), accept -> {
                        (accept ? answer : decline).invoke(manager);
                        return true;
                    });
        } catch (ReflectiveOperationException | RuntimeException failed) {
            Xp.log(TAG, "incoming_session_unavailable " + failed.getClass().getSimpleName());
        }
    }

    private void offer(Context context, Object manager, Object room, boolean video, Ringing ringing, Control control) {
        if (context == null || !PACKAGE.equals(context.getPackageName())) return;
        if (current != null && current.room == room) return;
        try {
            long vc = versionCode(context);
            if (vc < VERSION_MIN) {
                Xp.log(TAG, "version_check_skip vc=" + vc + " min=" + VERSION_MIN);
                return;
            }
            if (vc != VERSION) Xp.log(TAG, "version_mismatch_proceeding vc=" + vc + " expected=" + VERSION);
            if (!ringing.check()) return;
            if (current != null && stillRinging(current)) return;
            Context app = context.getApplicationContext();
            Incoming next = new Incoming(app == null ? context : app, manager, room, video, ringing, control);
            clear();
            current = next;
            main.postDelayed(() -> clearIfCurrent(manager, room), VALID_FOR_MS);
            ensureControlReceiver(next.context);
            pushCallState(next, true);
            if (next.notifications != null && next.notifications.areNotificationsEnabled()) {
                next.register();
                publish(next, fullScreenIntent(next.context, manager instanceof Activity ? (Activity) manager : null));
                Xp.log(TAG, "incoming_notification_posted");
            }
        } catch (Throwable failed) {
            clearIfCurrent(manager, room);
            Xp.log(TAG, "incoming_notification_unavailable " + failed.getClass().getSimpleName());
        }
    }

    private void inspectActivity(Activity screen, int attempt) {
        if (screen.isFinishing() || screen.isDestroyed()) return;
        if (current != null) {
            resumed(screen);
            return;
        }
        CallButtons buttons = callButtons(screen);
        if (buttons != null) {
            offer(screen, screen, screen, buttons.video, () -> callButtons(screen) != null, accept -> {
                CallButtons currentButtons = callButtons(screen);
                return currentButtons != null && (accept ? currentButtons.answer : currentButtons.decline).performClick();
            });
        } else if (attempt < 5) {
            main.postDelayed(() -> inspectActivity(screen, attempt + 1), 250L * (attempt + 1));
        }
    }

    private static final class CallButtons {
        View answer, decline;
        boolean video, ambiguous;
    }

    private static CallButtons callButtons(Activity screen) {
        if (screen.isDestroyed() || screen.isFinishing() || screen.getWindow() == null) return null;
        CallButtons result = new CallButtons();
        scanButtons(screen.getWindow().getDecorView(), null, result, 0);
        return !result.ambiguous && result.answer != null && result.decline != null
                && result.answer != result.decline ? result : null;
    }

    private static void scanButtons(View view, View parentButton, CallButtons result, int depth) {
        if (depth > 20 || !view.isShown() || !view.isEnabled() || result.ambiguous) return;
        View button = view.isClickable() ? view : parentButton;
        CharSequence text = view.getContentDescription();
        if (text == null && view instanceof TextView) text = ((TextView) view).getText();
        String label = text == null ? "" : text.toString().trim();
        if (button != null) {
            switch (label) {
                case "接听视频": case "接听视频通话": case "接受视频邀請": case "Accept video call":
                    result.video = true;
                    // fall through
                case "接听": case "接聽": case "接受": case "接听语音通话": case "Answer": case "Accept":
                    if (result.answer != null && result.answer != button) result.ambiguous = true;
                    else result.answer = button;
                    break;
                case "拒绝": case "拒接": case "拒絕": case "拒絕來電": case "Decline": case "Reject":
                    if (result.decline != null && result.decline != button) result.ambiguous = true;
                    else result.decline = button;
                    break;
                default: break;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) scanButtons(group.getChildAt(i), button, result, depth + 1);
        }
    }

    @SuppressWarnings("deprecation")
    private static long versionCode(Context context) throws android.content.pm.PackageManager.NameNotFoundException {
        android.content.pm.PackageInfo pkg = context.getPackageManager().getPackageInfo(PACKAGE, 0);
        return Build.VERSION.SDK_INT >= 28 ? pkg.getLongVersionCode() : pkg.versionCode;
    }

    private void resumed(Activity screen) {
        Incoming call = current;
        if (call == null || screen.isFinishing() || screen.isDestroyed() || call.shownInActivity) return;
        try {
            if (!stillRinging(call)) {
                clear();
                return;
            }
            call.shownInActivity = true;
            publish(call, fullScreenIntent(call.context, screen));
        } catch (ReflectiveOperationException | RuntimeException failure) {
            Xp.log(TAG, "incoming_activity_refresh_failed " + failure.getClass().getSimpleName());
        }
    }

    private static PendingIntent fullScreenIntent(Context context, Activity screen) {
        Intent intent = screen != null && screen.getIntent() != null
                ? new Intent(screen.getIntent()).setClass(context, screen.getClass())
                : new Intent().setClassName(PACKAGE, PACKAGE + ".ui.LauncherUI");
        intent.setPackage(PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, screen == null ? NOTICE : NOTICE + 1, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void publish(Incoming call, PendingIntent open) {
        NotificationChannel channel = new NotificationChannel(CHANNEL, "微信来电联动", NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(null, null);
        call.notifications.createNotificationChannel(channel);
        int icon = call.context.getApplicationInfo().icon;
        Notification.Builder builder = new Notification.Builder(call.context, CHANNEL)
                .setSmallIcon(icon == 0 ? android.R.drawable.sym_call_incoming : icon)
                .setContentTitle(call.video ? "微信视频来电" : "微信语音来电")
                .setContentText("可在手表接听或拒接")
                .setContentIntent(open)
                .setCategory(Notification.CATEGORY_CALL)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(Math.max(1, call.expires - SystemClock.elapsedRealtime()))
                .addAction(action("接听微信来电", call.answerIntent))
                .addAction(action("拒接微信来电", call.declineIntent));
        if (Build.VERSION.SDK_INT < 34 || call.notifications.canUseFullScreenIntent())
            builder.setFullScreenIntent(open, true);
        call.notifications.notify(TAG, NOTICE, builder.build());
    }

    private static Notification.Action action(String title, PendingIntent intent) {
        return new Notification.Action.Builder(null, title, intent).setAllowGeneratedReplies(false).build();
    }

    private void act(Incoming call, Intent intent) {
        if (call != current || !call.token.equals(intent.getData())) return;
        boolean accept = ANSWER.equals(intent.getAction());
        if (!accept && !DECLINE.equals(intent.getAction())) return;
        try {
            boolean valid = stillRinging(call);
            clear();
            if (!valid) return;
            boolean accepted = call.control.perform(accept);
            Xp.log(TAG, (accept ? "incoming_answer_dispatched" : "incoming_decline_dispatched") + " accepted=" + accepted);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            Xp.log(TAG, "incoming_action_failed " + failure.getClass().getSimpleName());
        }
    }

    private void clearIfCurrent(Object manager, Object room) {
        if (current != null && current.manager == manager && current.room == room) clear();
    }

    private void clear() {
        Incoming call = current;
        current = null;
        if (call == null) return;
        if (call.registered) call.context.unregisterReceiver(call.receiver);
        call.answerIntent.cancel();
        call.declineIntent.cancel();
        if (call.notifications != null) call.notifications.cancel(TAG, NOTICE);
        pushCallState(call, false);
    }

    private final class Incoming {
        final Context context;
        final NotificationManager notifications;
        final Object manager, room;
        final boolean video;
        final Ringing ringing;
        final Control control;
        final long expires = SystemClock.elapsedRealtime() + VALID_FOR_MS;
        final Uri token = Uri.fromParts("ohealth-wechat-call", UUID.randomUUID().toString(), null);
        final PendingIntent answerIntent, declineIntent;
        boolean registered, shownInActivity;
        final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { act(Incoming.this, intent); }
        };

        Incoming(Context context, Object manager, Object room, boolean video, Ringing ringing, Control control) {
            this.context = context;
            this.manager = manager;
            this.room = room;
            this.video = video;
            this.ringing = ringing;
            this.control = control;
            notifications = context.getSystemService(NotificationManager.class);
            answerIntent = pending(ANSWER);
            declineIntent = pending(DECLINE);
        }

        private PendingIntent pending(String action) {
            Intent intent = new Intent(action, token).setPackage(PACKAGE);
            return PendingIntent.getBroadcast(context, 0, intent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
        }

        void register() {
            IntentFilter filter = new IntentFilter(ANSWER);
            filter.addAction(DECLINE);
            filter.addDataScheme(token.getScheme());
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else context.registerReceiver(receiver, filter);
            registered = true;
        }
    }
}
