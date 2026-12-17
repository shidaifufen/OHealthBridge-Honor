package dev.ohealth.bridge.watchcard;

import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.os.*;
import android.view.View;
import android.widget.Toast;
import java.lang.reflect.*;
import java.util.*;
import dev.ohealth.bridge.Xp;
import dev.ohealth.bridge.mijia.HonorDeviceCenter;
import dev.ohealth.bridge.ui.CameraSettings;
import io.github.libxposed.api.XposedInterface;

/** Adds an ephemeral third-party watch to MagicOS's own device-ball renderer. */
public final class HonorWatchCard {
    public static final String PACKAGE = "com.hihonor.controlcenter";
    private static final String PREFIX = "ohealth-local-watch-";
    private static final String TAG = "OHealthBridge.HonorWatchCard";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Handler io;
    private static ClassLoader loader;
    private static Object device;
    private static android.graphics.drawable.Drawable watchIcon;
    private static WatchState.BatterySnapshot snapshot;
    private static volatile Activity foreground;
    private static boolean installed, enabled = true;
    private static boolean mijiaBubbles;
    private static boolean forwardingEdition;
    private static boolean presented;
    private static String currentId = "";
    private static java.lang.ref.WeakReference<HonorWatchServicePanel> openPanel=new java.lang.ref.WeakReference<>(null);

    public static synchronized void install(ClassLoader cl, XposedInterface xp, boolean watch,
                                            boolean mijia, boolean forwardingOnlySettings) {
        if (installed || !"HONOR".equalsIgnoreCase(Build.MANUFACTURER)) return;
        enabled = watch;
        mijiaBubbles = mijia;
        forwardingEdition = forwardingOnlySettings;
        try {
            loader = cl;
            Class<?> manager = Class.forName("com.hihonor.controlviewnew.manager.DeviceBallManager", false, cl);
            Class<?> info = Class.forName("com.hihonor.controlviewnew.info.DeviceInfo", false, cl);
            // Resolve the known ABI before hooking any list. No partial fake roster.
            info.getConstructor();
            info.getDeclaredField("hnDeviceType");
            Class.forName("com.hihonor.controlviewnew.info.BatteryData", false, cl).getDeclaredConstructor();
            if (watch) Class.forName("com.hihonor.controlcenter_aar.bean.HnDeviceProductType", false, cl).getField("Third_Watch");
            for (String name : new String[]{"getShowRemoteDeviceInfoList"}) {
                Method method = manager.getDeclaredMethod(name);
                xp.hook(method).intercept(chain -> append(chain.proceed()));
            }
            xp.hook(manager.getDeclaredMethod("getDeviceInfoById", String.class)).intercept(chain -> {
                Object result = chain.proceed();
                Object appliance=HonorDeviceCenter.findBubble((String)chain.getArg(0));
                if(appliance!=null)return appliance;
                String key=(String)chain.getArg(0);
                if(key==null)return result;
                if(key.startsWith(PREFIX))return visible()&&currentId.equals(key)?device:null;
                return key.startsWith(HonorDeviceCenter.BUBBLE_PREFIX)?null:result;
            });
            xp.hook(manager.getDeclaredMethod("getShowRemoteDeviceNum")).intercept(chain -> {
                Object result = chain.proceed();
                Object list=Xp.callMethod(chain.getThisObject(),"getShowRemoteDeviceInfoList");
                return list instanceof List?((List<?>)list).size():result;
            });
            Class<?> ball = Class.forName("com.hihonor.controlviewnew.widget.BasicDeviceBallView", false, cl);
            for (Method method : ball.getDeclaredMethods()) {
                if (!method.getName().equals("createDeviceServiceCardView")) continue;
                xp.hook(method).intercept(chain -> {
                    View view = (View)chain.getThisObject();
                    String id=String.valueOf(Xp.callMethod(view,"getDeviceId"));
                    if(HonorDeviceCenter.controlBubble(id))return null;
                    if (currentId.equals(Xp.callMethod(view, "getDeviceId")) && !currentId.isEmpty()) {
                        Object image = Xp.getObjectField(view, "iconImageView");
                        if (image instanceof android.widget.ImageView) watchIcon=((android.widget.ImageView)image).getDrawable();
                        show(view.getContext()); return null;
                    }
                    return chain.proceed();
                });
            }
            // Native property queries cannot resolve our local ID. Battery comes from Health.
            Class<?> properties = Class.forName("com.hihonor.controlviewnew.utils.PropertyUtils", false, cl);
            for (Method method : properties.getDeclaredMethods()) {
                if (!(method.getName().equals("queryBatteryInfo") || method.getName().equals("queryChargeState"))
                        || method.getReturnType() != void.class || method.getParameterCount() == 0) continue;
                xp.hook(method).intercept(chain -> {
                    Object id = chain.getArg(0);
                    return id instanceof String && (((String)id).startsWith(PREFIX)||((String)id).startsWith(HonorDeviceCenter.BUBBLE_PREFIX)) ? null : chain.proceed();
                });
            }
            Class<?> layout=Class.forName("com.hihonor.controlviewnew.widget.DeviceBallLayoutManager",false,cl);
            xp.hook(layout.getDeclaredMethod("createDeviceBall",info,long.class)).intercept(chain->{
                Object adapter=chain.proceed();HonorDeviceCenter.bindAdapter(chain.getArg(0),adapter);return adapter;
            });
            dev.ohealth.bridge.mijia.HonorBubbleLayout.install(cl,xp);
            if (!watch) {
                installed = true;
                return;
            }
            HandlerThread thread = new HandlerThread("OHealth-HonorWatchCard"); thread.start(); io = new Handler(thread.getLooper());
            Class<?> home = Class.forName("com.hihonor.controlviewnew.NewControlHomeActivity", false, cl);
            xp.hook(home.getDeclaredMethod("onResume")).intercept(chain -> {
                Object result = chain.proceed(); foreground = (Activity)chain.getThisObject();
                io.removeCallbacks(poll); io.post(poll); return result;
            });
            for (String name : new String[]{"onPause", "onDestroy"}) {
                xp.hook(home.getDeclaredMethod(name)).intercept(chain -> {
                    if (foreground == chain.getThisObject()) { foreground = null; io.removeCallbacks(poll); }
                    return chain.proceed();
                });
            }
            installed = true; Xp.log(TAG, "native Third_Watch roster hooks installed");
        } catch (Throwable error) { Xp.log(TAG, "native watch card unavailable", error); }
    }

    private static final Runnable poll = new Runnable() {
        @Override public void run() {
            Activity activity = foreground;
            if (activity == null || activity.isDestroyed()) return;
            boolean allowed = forwardingEdition
                    ? !Boolean.FALSE.equals(CameraSettings.forwardingFlag(activity, "watch_card_enabled"))
                    : CameraSettings.isWatchCardEnabled(activity);
            WatchState.invalidateCache();
            WatchState.BatterySnapshot value = allowed ? WatchState.readBatterySnapshot(activity) : null;
            String model = value == null ? "" : value.model;
            if (value != null && model.isEmpty()) model = bluetoothName(activity, value.mac);
            final String label = model.isEmpty() ? "OPPO 手表" : model;
            MAIN.post(() -> {
                if (foreground != activity) return;
                try { update(activity, value, label, allowed); }
                catch (Throwable error) { Xp.log(TAG, "watch status refresh failed", error); }
            });
            if (foreground != null) io.postDelayed(this, 5000L);
        }
    };
    private static boolean visible() {
        return enabled && device != null && snapshot != null && !WatchCardStatus.normalize(snapshot.mac).isEmpty()
                && WatchCardStatus.fresh(snapshot.percent, snapshot.ts, System.currentTimeMillis());
    }
    private static Object append(Object result) {
        if (!(result instanceof List)) return result;
        List<Object> list = new ArrayList<>();
        for(Object item:(List<?>)result){String key=String.valueOf(Xp.callMethod(item,"getId"));if(!key.startsWith(PREFIX)&&!key.startsWith(HonorDeviceCenter.BUBBLE_PREFIX))list.add(item);}
        if (visible() && !contains(list)) list.add(0, device);
        return mijiaBubbles ? HonorDeviceCenter.appendBubbles(list) : list;
    }
    private static boolean contains(Collection<?> list) {
        if (snapshot == null) return false;
        for (Object item : list) {
            if (currentId.equals(Xp.callMethod(item, "getId"))) return true;
            Object mac = Xp.callMethod(item, "getBtMacAddress");
            if (mac instanceof String && WatchCardStatus.same((String)mac, snapshot.mac)) return true;
        }
        return false;
    }
    private static void update(Activity activity, WatchState.BatterySnapshot value, String label, boolean allowed) throws Exception {
        boolean wasVisible = presented; String oldId = currentId;
        int oldPercent = snapshot == null ? -1 : snapshot.percent;
        String oldName = device == null ? "" : String.valueOf(Xp.callMethod(device, "getName"));
        enabled = allowed; snapshot = value;
        boolean fresh = allowed && value != null && WatchCardStatus.fresh(value.percent, value.ts, System.currentTimeMillis())
                && !WatchCardStatus.normalize(value.mac).isEmpty();
        HonorWatchServicePanel panel=openPanel.get();
        if(panel!=null&&panel.isShowing())panel.updateConnection(fresh&&panel.deviceId.equals(PREFIX+WatchCardStatus.normalize(value.mac)),fresh?value.percent:-1);
        if (fresh) {
            String id = PREFIX + WatchCardStatus.normalize(value.mac);
            if (device == null || !id.equals(currentId)) {
                Class<?> info = Class.forName("com.hihonor.controlviewnew.info.DeviceInfo", false, loader);
                Object next = info.getConstructor().newInstance();
                Constructor<?> batteryConstructor = Class.forName("com.hihonor.controlviewnew.info.BatteryData", false, loader).getDeclaredConstructor();
                batteryConstructor.setAccessible(true);
                Object battery = batteryConstructor.newInstance();
                set(next, "batteryData", battery);
                set(next, "id", id); set(next, "name", label); set(next, "isSelf", false);
                set(next, "index", 0);
                set(next, "isOnline", true); set(next, "isShow", true); set(next, "shapeFeature", 0);
                set(next, "hnDeviceType", Class.forName("com.hihonor.controlcenter_aar.bean.HnDeviceProductType", false, loader)
                        .getField("Third_Watch").get(null));
                invoke(battery, "setPowerAbility", new Class<?>[]{int.class}, 4);
                device = next; currentId = id;
            }
            set(device, "name", label);
            Object battery = Xp.getObjectField(device, "batteryData");
            invoke(battery, "setNormalBattery", new Class<?>[]{int.class}, value.percent);
            Object adapter = Xp.callMethod(device, "getBasicDeviceBallViewAdapter");
            if (adapter != null) {
                Xp.callMethod(adapter, "setDeviceName", label);
                Xp.callMethod(adapter, "updateNormalBatteryLevel", value.percent, false);
            }
        }
        boolean nowVisible = visible();
        presented = nowVisible;
        if (WatchCardStatus.refreshRoster(wasVisible, nowVisible, oldId, currentId, oldName, label)) {
            Xp.callMethod(activity, "refreshLayout", 2);
            Xp.log(TAG, "native roster refreshed visible=" + nowVisible + " battery=" + (fresh ? value.percent : -1));
        } else if (nowVisible && oldPercent != value.percent) Xp.callMethod(activity, "refreshLayout", 9);
    }
    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
    private static Object invoke(Object target, String name, Class<?>[] types, Object... values) throws Exception {
        Method method = target.getClass().getMethod(name, types); return method.invoke(target, values);
    }
    private static String bluetoothName(Context context, String address) {
        try {
            String normalized = WatchCardStatus.normalize(address); if (normalized.isEmpty()) return "";
            StringBuilder mac = new StringBuilder();
            for (int i=0;i<12;i+=2) { if(i>0)mac.append(':');mac.append(normalized,i,i+2); }
            BluetoothManager manager = (BluetoothManager)context.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            String name = adapter == null ? null : adapter.getRemoteDevice(mac.toString()).getName();
            return name == null ? "" : name;
        } catch (Exception ignored) { return ""; }
    }
    public static void showDetails(Context context) { show(context); }
    private static void show(Context context) {
        while (context instanceof ContextWrapper && !(context instanceof Activity)) {
            Context base = ((ContextWrapper)context).getBaseContext();
            if (base == context) break;
            context = base;
        }
        if (!(context instanceof Activity) || !visible()) return;
        Activity activity = (Activity)context;
        final WatchState.BatterySnapshot selected = snapshot;
        String name = String.valueOf(Xp.callMethod(device, "getName"));
        try {
            final HonorWatchServicePanel[] holder = new HonorWatchServicePanel[1];
            holder[0] = new HonorWatchServicePanel(activity, loader, currentId, name, selected.percent, watchIcon,
                    () -> find(activity, holder[0], selected.mac, "start"),
                    () -> find(activity, holder[0], selected.mac, "stop"),
                    () -> {
                        Intent launch=activity.getPackageManager().getLaunchIntentForPackage("com.heytap.health");
                        if(launch!=null)activity.startActivity(launch);
                    });
            openPanel=new java.lang.ref.WeakReference<>(holder[0]);
        } catch (Throwable e) {
            Xp.log(TAG, "native service card unavailable", e);
            Toast.makeText(activity, "手表控制面板暂不可用，请重新打开设备中心", Toast.LENGTH_SHORT).show();
        }
    }
    private static void find(Activity activity, HonorWatchServicePanel dialog, String mac, String action) {
        KeyguardManager keyguard = (KeyguardManager)activity.getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard != null && keyguard.isDeviceLocked()) { Toast.makeText(activity, "请先解锁手机", Toast.LENGTH_SHORT).show(); return; }
        dialog.enable(false);
        io.post(() -> {
            long request = WatchState.submitFind(activity, action, mac);
            boolean ok = request > 0;
            MAIN.post(() -> {
                if (!dialog.isShowing()) return;
                dialog.setMessage(ok ? "指令已提交，等待健康服务发送…" : "手表状态已变化或连接不可用，请重新打开设备中心");
                if (!ok) enable(dialog);
            });
            if (ok) checkResult(activity, dialog, request, 0);
        });
    }
    private static void enable(HonorWatchServicePanel dialog) {
        dialog.enable(true);
    }
    private static void checkResult(Activity activity, HonorWatchServicePanel dialog, long request, int attempt) {
        io.postDelayed(() -> {
            if (activity.isDestroyed()) return;
            Bundle result = WatchState.findCommand(activity);
            String status = result == null ? "failed" : result.getLong("ts", 0) == request
                    ? result.getString("result", "pending") : "superseded";
            if ("pending".equals(status) && attempt < 7) { checkResult(activity, dialog, request, attempt+1); return; }
            MAIN.post(() -> {
                if (!dialog.isShowing()) return;
                dialog.setMessage("sent".equals(status) ? "健康服务已发送指令，请以手表响应为准"
                        : "superseded".equals(status) ? "已有新的查找请求，本次结果已失效"
                        : "pending".equals(status) ? "健康服务未及时响应，请检查连接后重试" : "发送失败或手表连接已变化，请重试");
                enable(dialog);
            });
        }, 500L);
    }
}
