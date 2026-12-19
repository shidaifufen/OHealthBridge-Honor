package dev.ohealth.bridge.wechat;

import android.app.NotificationManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import dev.ohealth.bridge.Xp;
import dev.ohealth.transfer.CallLabel;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** WeChat 8.0.80 iLink one-to-one voice invitations, separate from the legacy d0 engine. */
final class VoipMpIncoming {
    private static final String TAG = "OHealthBridge.WeChatCall";
    private final Context app;
    private final WeChatCallHook hook;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Field launcher, state, role, type, roomId;
    private final Method active, answer, reject;
    private final Object invited, callee, voice;
    private final Runnable sync = this::refresh;
    private Object owner;
    private int room;
    private String label = CallLabel.DEFAULT;
    private boolean sent;

    VoipMpIncoming(Context app, ClassLoader loader, WeChatCallHook hook) throws ReflectiveOperationException {
        this.app = app;
        this.hook = hook;
        Class<?> api = Class.forName("nx5.n3", false, loader);
        Class<?> core = Class.forName("nx5.f1", false, loader);
        launcher = api.getDeclaredField("d");
        active = api.getDeclaredMethod("i");
        answer = api.getDeclaredMethod("Ci");
        reject = api.getDeclaredMethod("kb");
        state = core.getDeclaredField("f");
        role = core.getDeclaredField("c");
        type = core.getDeclaredField("b");
        roomId = core.getDeclaredField("e");
        invited = constant(state, "MAIN_UI_INVITED", 4);
        callee = constant(role, "MP_ROOM_ROLE_CALLEE", 2);
        voice = constant(type, "MP_ROOM_TYPE_VOICE", 1);
        if (active.getReturnType() != core || answer.getReturnType() != void.class
                || reject.getReturnType() != void.class || roomId.getType() != int.class) {
            throw new NoSuchMethodException("Unexpected VoIPMP controller shape");
        }
    }

    // R8 renamed the Java fields, but protobuf preserves the names and wire numbers.
    private static Object constant(Field field, String name, int number) throws ReflectiveOperationException {
        Class<?> type = field.getType();
        if (type.isEnum()) {
            Method wireNumber = type.getMethod("getNumber");
            for (Object value : type.getEnumConstants()) {
                if (name.equals(((Enum<?>) value).name()) && Integer.valueOf(number).equals(wireNumber.invoke(value))) {
                    return value;
                }
            }
        }
        throw new NoSuchFieldException(name);
    }

    void install(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        // g0 applies the room, role and state together. tx5.c also receives shortcut changes.
        Method update = Class.forName("nx5.g0", false, loader).getDeclaredMethod("invoke");
        Method shortcut = Class.forName("tx5.c", false, loader).getDeclaredMethod("a", state.getType());
        Method notification = Class.forName("gy5.b", false, loader)
                .getDeclaredMethod("b", String.class, boolean.class, boolean.class);
        for (Method method : new Method[]{update, shortcut, notification}) {
            module.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                main.removeCallbacks(sync);
                main.post(sync);
                return result;
            });
        }
        Xp.log(TAG, "voipmp_voice_controls_ready");
    }

    boolean busy() throws ReflectiveOperationException {
        Object current = active.invoke(launcher.get(null));
        if (current == null) return false;
        Object phase = state.get(current);
        return phase != null && !"MAIN_UI_CALL_END".equals(((Enum<?>) phase).name());
    }

    private boolean ringing(Object core, int expectedRoom) throws ReflectiveOperationException {
        return core != null && core == active.invoke(launcher.get(null))
                && state.get(core) == invited && role.get(core) == callee
                && type.get(core) == voice && roomId.getInt(core) == expectedRoom;
    }

    private String caller() {
        try {
            for (StatusBarNotification item : app.getSystemService(NotificationManager.class).getActiveNotifications()) {
                if (item.getId() == WeChatInvitation.ID && WeChatCallHook.PACKAGE.equals(item.getPackageName())
                        && Math.abs(System.currentTimeMillis() - item.getPostTime()) < 4_000) {
                    return WeChatInvitation.caller(app, item.getNotification());
                }
            }
        } catch (RuntimeException unavailable) {
            Xp.log(TAG, "invitation_name_unavailable");
        }
        return CallLabel.DEFAULT;
    }

    private void refresh() {
        main.removeCallbacks(sync);
        try {
            Object core = active.invoke(launcher.get(null));
            int nextRoom = core == null ? 0 : roomId.getInt(core);
            if (owner != null && (owner != core || room != nextRoom || !ringing(owner, room))) {
                hook.closeMp(owner);
                owner = null;
                sent = false;
                label = CallLabel.DEFAULT;
            }
            if (!ringing(core, nextRoom) || sent) return;
            if (owner == null) {
                owner = core;
                room = nextRoom;
                label = caller();
                Xp.log(TAG, "voipmp_voice_invited");
            }
            hook.offerMp(core, label, () -> ringing(core, nextRoom) && !sent, accept -> {
                if (sent || !ringing(core, nextRoom)) return false;
                (accept ? answer : reject).invoke(launcher.get(null));
                sent = true;
                Xp.log(TAG, accept ? "voipmp_answer_requested" : "voipmp_decline_requested");
                return true;
            });
        } catch (ReflectiveOperationException | RuntimeException error) {
            Xp.log(TAG, "voipmp_state_unavailable " + error.getClass().getSimpleName());
        }
    }

    void checkInvitation() {
        main.post(sync);
    }
}
