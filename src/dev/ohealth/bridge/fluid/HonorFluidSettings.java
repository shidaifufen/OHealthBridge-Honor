package dev.ohealth.bridge.fluid;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.os.*;
import android.provider.Settings;
import android.widget.Toast;
import java.lang.reflect.*;
import java.util.*;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;

/** Adds Honor controls to Health's native preference page, independently of ColorOS services. */
final class HonorFluidSettings {
    private static final String KEY = "ohealth_bridge_honor_fluid";
    static void install(ClassLoader cl, XposedInterface xp) {
        if (Build.VERSION.SDK_INT < 34 || !Build.MANUFACTURER.equalsIgnoreCase("HONOR")) return;
        try {
            Class<?> fragment = Class.forName("com.heytap.health.watch.notification.impl.ui.FluidFragment", false, cl);
            Class<?> screen = Class.forName("androidx.preference.PreferenceScreen", false, cl);
            // Preference assembly (f0) can be inlined by R8. The adapter callback
            // is a framework virtual entry point and runs after the screen is filled.
            Method bind = fragment.getDeclaredMethod("onCreateAdapter", screen);
            xp.hook(bind).intercept(chain -> {
                Object result = chain.proceed();
                try { bind(chain.getThisObject(), chain.getArg(0), cl); }
                catch (Throwable e) { Xp.log("OHealthBridge.Fluid", "Honor preferences unavailable", e); }
                return result;
            });
        } catch (Throwable e) { Xp.log("OHealthBridge.Fluid", "Honor preferences hook unavailable", e); }
    }
    private static void bind(Object fragment, Object screen, ClassLoader cl) throws Exception {
        if (Xp.callMethod(fragment, "findPreference", KEY) != null) return;
        Activity activity = (Activity) Xp.callMethod(fragment, "getActivity");
        if (activity == null) return;
        Context themed = (Context) Xp.callMethod(screen, "getContext");
        HonorFluidPolicy policy = HonorFluidPolicy.get(activity);
        Object category = create(cl, "com.coui.appcompat.preference.COUIPreferenceCategory", themed);
        Xp.callMethod(category, "setKey", KEY);
        Xp.callMethod(category, "setTitle", "荣耀胶囊同步");
        Xp.callMethod(category, "setOrder", -100);
        Object toggle = create(cl, "com.coui.appcompat.preference.COUISwitchPreference", themed);
        Xp.callMethod(toggle, "setKey", KEY + "_enabled");
        Xp.callMethod(toggle, "setPersistent", false);
        Xp.callMethod(toggle, "setTitle", "同步手机上岛内容到手表");
        Xp.callMethod(toggle, "setSummary", "YOYO 提醒及应用实况，手机和手表同时显示");
        Xp.callMethod(toggle, "setChecked", policy.enabled());
        listener(toggle, cl, "OnPreferenceChangeListener", "setOnPreferenceChangeListener", args -> {
            boolean saved = policy.save(Boolean.TRUE.equals(args[1]), policy.blocked(), policy.vibrateOnMajorUpdate());
            if (!saved) fail(activity);
            return saved;
        });
        Object apps = create(cl, "com.coui.appcompat.preference.COUIPreference", themed);
        Xp.callMethod(apps, "setKey", KEY + "_apps");
        Xp.callMethod(apps, "setTitle", "选择同步应用");
        Xp.callMethod(apps, "setSummary", "仅同步手机实际出现的胶囊；文字、进度和倒计时");
        listener(apps, cl, "OnPreferenceClickListener", "setOnPreferenceClickListener", args -> {
            showApps(activity); return true;
        });
        Object vibration = create(cl, "com.coui.appcompat.preference.COUISwitchPreference", themed);
        Xp.callMethod(vibration, "setKey", KEY + "_vibrate");
        Xp.callMethod(vibration, "setPersistent", false);
        Xp.callMethod(vibration, "setTitle", "大节点更新时震动");
        Xp.callMethod(vibration, "setSummary", "配送阶段、到站等重要变化提醒；进度和倒计时刷新保持静默");
        Xp.callMethod(vibration, "setChecked", policy.vibrateOnMajorUpdate());
        listener(vibration, cl, "OnPreferenceChangeListener", "setOnPreferenceChangeListener", args -> {
            boolean saved = policy.save(policy.enabled(), policy.blocked(), Boolean.TRUE.equals(args[1]));
            if (!saved) fail(activity);
            return saved;
        });
        Object navVibration = create(cl, "com.coui.appcompat.preference.COUISwitchPreference", themed);
        Xp.callMethod(navVibration, "setKey", KEY + "_navigation_vibration");
        Xp.callMethod(navVibration, "setPersistent", false);
        Xp.callMethod(navVibration, "setTitle", "地图与乘车指引震动");
        Xp.callMethod(navVibration, "setSummary", "转向临近、下车和换乘时提醒；普通距离刷新不震动");
        Xp.callMethod(navVibration, "setChecked", policy.navigationVibration());
        listener(navVibration, cl, "OnPreferenceChangeListener", "setOnPreferenceChangeListener", args -> {
            boolean saved = policy.setNavigationVibration(Boolean.TRUE.equals(args[1]));
            if (!saved) fail(activity);
            return saved;
        });
        Object strength = create(cl,"androidx.preference.Preference",themed);
        Xp.callMethod(strength,"setKey",KEY+"_navigation_strength");Xp.callMethod(strength,"setPersistent",false);
        Xp.callMethod(strength,"setTitle","导航震感");
        Xp.callMethod(strength,"setSummary",("strong".equals(policy.navigationStrength())?"明显双振":"轻柔双振")+" · 需两端联动桥 0.7，遵循手表勿扰");
        listener(strength,cl,"OnPreferenceClickListener","setOnPreferenceClickListener",args->{
            new android.app.AlertDialog.Builder(activity).setTitle("导航震感")
                .setSingleChoiceItems(new String[]{"轻柔双振","明显双振"},"strong".equals(policy.navigationStrength())?1:0,(dialog,which)->{
                    if(policy.setNavigationStrength(which==1?"strong":"gentle"))Xp.callMethod(strength,"setSummary",(which==1?"明显双振":"轻柔双振")+" · 需两端联动桥 0.7，遵循手表勿扰");
                    else fail(activity);dialog.dismiss();
                }).setNeutralButton("试振",(dialog,which)->NavigationHapticBridge.test(activity))
                .setPositiveButton("打开手机联动桥", (dialog, which) -> {
                    try {
                        activity.startActivity(new android.content.Intent().setClassName(
                                "dev.ohealth.watchlocal", "dev.ohealth.watchlocal.MainActivity"));
                    } catch (android.content.ActivityNotFoundException e) {
                        android.widget.Toast.makeText(activity, "请先安装手机联动桥", android.widget.Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消",null).show();return true;
        });
        // Create all children first, then attach the category to obtain its
        // PreferenceManager before adding them (AndroidX assigns IDs on add).
        Class<?> pref = Class.forName("androidx.preference.Preference", false, cl);
        Method add = Xp.findMethodExact(screen.getClass(), "addPreference", pref);
        if (!Boolean.TRUE.equals(add.invoke(screen, category))) throw new IllegalStateException("Category not attached");
        try {
            Method addChild = Xp.findMethodExact(category.getClass(), "addPreference", pref);
            if (!Boolean.TRUE.equals(addChild.invoke(category, toggle))
                    || !Boolean.TRUE.equals(addChild.invoke(category, vibration))
                    || !Boolean.TRUE.equals(addChild.invoke(category, navVibration))
                    || !Boolean.TRUE.equals(addChild.invoke(category, strength))
                    || !Boolean.TRUE.equals(addChild.invoke(category, apps))) throw new IllegalStateException("Controls not attached");
        } catch (Exception e) {
            Xp.findMethodExact(screen.getClass(), "removePreference", pref).invoke(screen, category);
            throw e;
        }
        Xp.log("OHealthBridge.Fluid", "Honor capsule preferences attached");
    }
    private static Object create(ClassLoader cl, String name, Context ctx) throws Exception {
        Class<?> type = Class.forName(name, false, cl);
        try { return type.getConstructor(Context.class).newInstance(ctx); }
        catch (NoSuchMethodException e) {
            return type.getConstructor(Context.class, android.util.AttributeSet.class).newInstance(ctx, null);
        }
    }
    interface Callback { boolean run(Object[] args); }
    private static void listener(Object pref, ClassLoader cl, String name, String setter, Callback cb) throws Exception {
        Class<?> type = Class.forName("androidx.preference.Preference$" + name, false, cl);
        Object proxy = Proxy.newProxyInstance(cl, new Class<?>[]{type}, (p, m, args) -> {
            if (m.getName().startsWith("onPreference")) return cb.run(args);
            if (m.getName().equals("equals")) return p == args[0];
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            return KEY;
        });
        Xp.callMethod(pref, setter, proxy);
    }
    private static void showApps(Activity activity) {
        HonorFluidPolicy policy = HonorFluidPolicy.get(activity);
        PackageManager pm = activity.getPackageManager();
        Map<String, String> labels = new LinkedHashMap<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
            if (info.activityInfo == null) continue;
            String pkg = info.activityInfo.packageName;
            if (pkg.equals(HonorCapsuleSource.HEALTH) || pkg.equals("dev.ohealth.bridge")) continue;
            labels.put(pkg, info.loadLabel(pm).toString());
        }
        for (String pkg : new String[]{"com.hihonor.magicvoice", "com.hihonor.assistant", "com.android.systemui"}) {
            try { labels.put(pkg, pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()); }
            catch (PackageManager.NameNotFoundException ignored) {}
        }
        List<String> packages = new ArrayList<>(labels.keySet());
        packages.sort((a,b) -> java.text.Collator.getInstance(java.util.Locale.CHINA).compare(labels.get(a), labels.get(b)));
        CharSequence[] names = new CharSequence[packages.size()];
        boolean[] checked = new boolean[names.length];
        for (int i=0;i<names.length;i++) { names[i]=labels.get(packages.get(i)); checked[i]=policy.selected(packages.get(i)); }
        new AlertDialog.Builder(activity).setTitle("荣耀胶囊同步应用")
                .setMultiChoiceItems(names, checked, (dialog, which, selected) -> checked[which]=selected)
                .setPositiveButton("保存", (dialog, which) -> {
                    Set<String> blocked=policy.blocked();
                    for (int i=0;i<packages.size();i++) { if(checked[i])blocked.remove(packages.get(i));else blocked.add(packages.get(i)); }
                    if(!policy.save(policy.enabled(),blocked,policy.vibrateOnMajorUpdate())) fail(activity);
                }).setNeutralButton("适用范围", (dialog,which) -> showOverview(activity))
                .setNegativeButton("取消",null).show();
    }
    static void showOverview(Activity activity) {
        new AlertDialog.Builder(activity).setTitle("荣耀胶囊同步")
                .setMessage("手机上岛后，将可读取的文字、真实进度和倒计时同步到手表。YOYO 提醒和应用实况使用同一通道。\n\n应用选择列表是本机已安装应用，是否产生胶囊由荣耀系统和应用决定。卡片中的本地图片会同步；只有图片、没有文字的卡片及可点击按钮暂不转发。\n\n下面的原有应用列表保留健康 App 的场景说明；荣耀胶囊使用上方的独立开关。")
                .setPositiveButton("选择应用",(d,w)->showApps(activity)).setNegativeButton("关闭",null).show();
    }
    static void showMissingSettings(Activity activity, Intent original) {
        String pkg = targetPackage(activity, original);
        Bundle extras = original.getExtras();
        if (pkg == null && extras != null) for (String key : extras.keySet()) {
            Object value = extras.get(key);
            if (!(value instanceof String) || !((String)value).matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) continue;
            try { activity.getPackageManager().getApplicationInfo((String)value,0); pkg=(String)value; break; }
            catch (PackageManager.NameNotFoundException ignored) {}
        }
        if (pkg == null) { showOverview(activity); return; }
        final String target=pkg;
        String label=target;
        try { label=activity.getPackageManager().getApplicationLabel(activity.getPackageManager().getApplicationInfo(target,0)).toString(); }
        catch(PackageManager.NameNotFoundException ignored) {}
        HonorFluidPolicy policy=HonorFluidPolicy.get(activity);
        final boolean[] selected={policy.selected(target)};
        new AlertDialog.Builder(activity).setTitle(label + " · 荣耀胶囊")
                .setMultiChoiceItems(new String[]{"同步该应用的手机胶囊到手表"},selected,(d,w,v)->selected[0]=v)
                .setPositiveButton("保存",(d,w)->{
                    Set<String> blocked=policy.blocked();if(selected[0])blocked.remove(target);else blocked.add(target);
                    if(!policy.save(policy.enabled(),blocked,policy.vibrateOnMajorUpdate())) fail(activity);
                }).setNeutralButton("通知设置",(d,w)->{
                    Intent settings=new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,target);
                    if(settings.resolveActivity(activity.getPackageManager())!=null)activity.startActivity(settings);
                }).setNegativeButton("取消",null).show();
    }
    private static String targetPackage(Activity activity, Intent original) {
        // Health 6.11.10 sends only a service ID in this nested Bundle, not a
        // package name. Resolve against its own current catalog, never guess.
        Bundle detail = original.getBundleExtra("key_item_detail");
        if (detail == null) return null;
        String id = detail.getString("flag_service_id", "");
        if (id.isEmpty()) return null;
        Object apps = OHealthCompat.getDefaultApps(activity.getClassLoader());
        if (!(apps instanceof List)) return null;
        for (Object app : (List<?>) apps) {
            if (!id.equals(Xp.callMethod(app, "getBrandCode"))) continue;
            Object value = Xp.callMethod(app, "getHostPkgName");
            if (!(value instanceof String)) continue;
            String pkg = (String) value;
            if (!pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) continue;
            try { activity.getPackageManager().getApplicationInfo(pkg,0); return pkg; }
            catch(PackageManager.NameNotFoundException ignored) {}
        }
        return null;
    }
    private static void fail(Context ctx) { Toast.makeText(ctx,"设置未保存，请重试",Toast.LENGTH_SHORT).show(); }
}
