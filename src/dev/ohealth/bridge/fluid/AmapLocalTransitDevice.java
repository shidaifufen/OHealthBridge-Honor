package dev.ohealth.bridge.fluid;

import android.os.Build;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** A local IDevice consumer, explicitly named OHealthBridge, for the existing Amap wearable SDK.
 * Uses only the transit channels. Does not impersonate an OEM provider or contact another service. */
final class AmapLocalTransitDevice {
    private static final String PREFIX = "ohealth_bridge_local_transit_";
    private static final String BASE = "com.amap.bundle.wearable.connect.";
    private static boolean installed;

    static synchronized void install() {
        if (installed || !"HONOR".equalsIgnoreCase(Build.MANUFACTURER)) return;
        try {
            Class<?> config = Xp.findClass(BASE + "config.BizDeviceConfig");
            Class<?> registry = Xp.findClass(BASE + "config.BizDeviceConfigManager");
            // DeviceFactory returns BaseDevice, so an IDevice proxy must be registered
            // in the manager's IDevice map rather than returned from that factory.
            Method lookup = Xp.findMethodExact(registry, "a", int.class, String.class);
            Class<?> begin = Xp.findClass("j6");
            Method run = Xp.findMethodExact(begin, "run");
            Class<?> managerType = Xp.findClass(BASE + "AMapDeviceManager");
            if (begin.getDeclaredField("B").getType() != managerType) return;
            Class<?> devicesType = managerType.getDeclaredField("a").getType();
            if (!Map.class.isAssignableFrom(devicesType.getDeclaredField("a").getType())) return;
            Class<?> deviceType = Xp.findClass(BASE + "sdk.inter.IDevice");
            Class<?> info = Xp.findClass(BASE + "model.DeviceInfo");
            config.getDeclaredField("a");
            Object config103 = config.getConstructor(String.class).newInstance(PREFIX + "103");
            Object config113 = config.getConstructor(String.class).newInstance(PREFIX + "113");
            Object device103 = device(deviceType, info, config, config103, 103);
            Object device113 = device(deviceType, info, config, config113, 113);
            ThreadLocal<Boolean> ready = new ThreadLocal<>();
            Xp.getInterface().hook(run).intercept(chain -> {
                try {
                    Object manager = Xp.getObjectField(chain.getThisObject(), "B");
                    Object devices = Xp.getObjectField(manager, "a");
                    @SuppressWarnings("unchecked") Map<String, Object> map =
                            (Map<String, Object>) Xp.getObjectField(devices, "a");
                    map.put(PREFIX + "103", device103);
                    map.put(PREFIX + "113", device113);
                    ready.set(true);
                } catch (RuntimeException e) {
                    ready.set(false);
                    Xp.log(AmapSceneSource.TAG, "local_transit_registration_failed");
                }
                try { return chain.proceed(); }
                finally { ready.remove(); }
            });
            installed = Xp.hookMethod(lookup, new Xp.MethodHook() {
                @Override protected Object after(XposedInterface.Chain chain, Object result) {
                    int channel = (Integer) chain.getArg(0);
                    if (!Boolean.TRUE.equals(ready.get()) || (channel != 103 && channel != 113)
                            || !(result instanceof List)) return result;
                    ArrayList<Object> copy = new ArrayList<>((List<?>) result);
                    Object addition = channel == 103 ? config103 : config113;
                    if (!copy.contains(addition)) copy.add(addition);
                    return copy;
                }
            });
            Xp.log(AmapSceneSource.TAG, "local_transit_receiver=" + installed);
        } catch (Exception e) {
            Xp.log(AmapSceneSource.TAG, "local_transit_receiver_unavailable " + e.getClass().getSimpleName());
        }
    }

    private static Object device(Class<?> type, Class<?> infoType, Class<?> configType,
                                 Object config, int channel) throws Exception {
        Object info = infoType.getConstructor(String.class, String.class, configType)
                .newInstance(PREFIX + channel, "OHealthBridge 本机公交", config);
        Set<Object> callbacks = new CopyOnWriteArraySet<>();
        AtomicBoolean connected = new AtomicBoolean();
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "getDeviceInfo": return info;
                case "getDisplayName": return "OHealthBridge 本机公交";
                case "getDeviceType": return "ohealth_local";
                case "getExtraMap": return Collections.singletonMap("silentConnect", true);
                case "isConnected": return connected.get();
                case "isSupport": invoke(args[1], "onCallback", true); return null;
                case "addConnectCallback": if (args[0] != null) callbacks.add(args[0]); return null;
                case "removeConnectCallback": callbacks.remove(args[0]); return null;
                case "connect":
                    connected.set(true);
                    for (Object cb : callbacks) invoke(cb, "onConnect", proxy, 1, "local_receiver_ready");
                    Xp.log(AmapSceneSource.TAG, "local_transit_connected channel=" + channel);
                    return null;
                case "disconnect":
                    connected.set(false);
                    for (Object cb : callbacks) invoke(cb, "onDisconnect", proxy, 1, "local_receiver_closed");
                    return null;
                case "send":
                    // AmapSceneSource reads this same payload before SDK delivery.
                    if (args.length > 1 && args[1] != null) invoke(args[1], "onSendCallback", 1, "local_received");
                    return null;
                case "sendNotify": case "onReceiveBizBeginData": return null;
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                case "toString": return PREFIX + channel;
                default: return null;
            }
        });
    }

    private static void invoke(Object object, String name, Object... args) throws Exception {
        for (Method m : object.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                m.setAccessible(true); m.invoke(object, args); return;
            }
        }
        throw new NoSuchMethodException(name);
    }
}
