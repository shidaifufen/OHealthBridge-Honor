/* Adapted from OHealth Fluid Unlock, MIT License.
 * Copyright (c) 2026 OHealth Fluid Unlock contributors.
 * See META-INF/OHealthFluidUnlock-LICENSE.txt.
 */
package dev.ohealth.bridge.fluid;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

import dev.ohealth.bridge.Xp;

/**
 * 构造流体云设置页所需的 {@code FluidUiData}，复刻 {@code FluidViewModel.loadData()} 的分组逻辑。
 */
final class FluidUiFactory {

    private static final String TAG = "OHealthBridge.Fluid";

    private static final String UI_PKG = "com.heytap.health.watch.notification.impl.ui.";
    private static final String BRAND_ITEM = UI_PKG + "BrandItem";
    private static final String INSTALLED_ITEM = UI_PKG + "FluidInstalledItem";
    private static final String FLUID_UI_DATA = UI_PKG + "FluidUiData";

    private static final String FLUID_APP_INFO =
            "com.heytap.health.watch.notification.impl.fluid.FluidAppInfo";
    private static final String FLUID_CONFIG_CENTER =
            "com.heytap.health.watch.notification.impl.fluid.FluidConfigCenter";
    private FluidUiFactory() {
    }

    static Object build(ClassLoader cl) {
        try {
            final Object[] brands = parseBrandArray(cl);
            if (brands == null) {
                Xp.log(TAG, "FluidUiFactory: brand list parse failed");
                return null;
            }

            final Map<Object, Object> supportApps = resolveSupportApps(cl);
            final List<ResolveInfo> resolveInfos = queryLauncherActivities();
            final PackageManager pm = packageManager();

            final Boolean[] flags = resolveDeviceFlags(cl);
            final boolean isIWatch = flags != null && Boolean.TRUE.equals(flags[0]);
            final boolean isBand2 = flags != null && Boolean.TRUE.equals(flags[1]);
            final List<Object> iwatchList = isIWatch ? resolveListField(cl, "getIWATCH_FLUID_LISTS") : null;
            final List<Object> band2List = isBand2 ? resolveListField(cl, "getBAND2_FLUID_LISTS") : null;

            final ArrayList<Object> installed = new ArrayList<>();
            final ArrayList<Object> moreApps = new ArrayList<>();

            int matched = 0;
            int filtered = 0;
            for (Object brand : brands) {
                if (brand == null) {
                    continue;
                }
                final String hostPkg = str(invoke(brand, "getHostPkgName"));
                final String brandCode = str(invoke(brand, "getBrandCode"));

                Object appInfo = supportApps.get(hostPkg);
                if (appInfo == null) appInfo = supportApps.get(brandCode);
                if (appInfo == null) {
                    continue;
                }
                matched++;

                if (iwatchList != null && !iwatchList.contains(hostPkg)) {
                    filtered++;
                    continue;
                }
                if (band2List != null && !band2List.contains(hostPkg)) {
                    filtered++;
                    continue;
                }

                final String label = pkgInstallLabel(brand, brandCode, hostPkg, resolveInfos, supportApps, pm);

                if (label != null && !label.trim().isEmpty()) {
                    final Object item = buildInstalledItem(cl, brand, label, appInfo);
                    if (item != null) {
                        installed.add(item);
                    }
                } else if (!bool(invoke(brand, "getSystemApp"))) {
                    moreApps.add(brand);
                }
            }

            Xp.log(TAG, "FluidUiFactory: brands=" + brands.length
                    + ", matched=" + matched
                    + ", filteredByModel=" + filtered
                    + ", installed=" + installed.size()
                    + ", moreApps=" + moreApps.size()
                    + ", iWatch=" + isIWatch + ", band2=" + isBand2);

            return buildUiData(cl, installed, moreApps);
        } catch (Throwable t) {
            Xp.log(TAG, "FluidUiFactory.build failed: " + t, t);
            return null;
        }
    }

    private static String pkgInstallLabel(Object brand, String brandCode, String hostPkg,
                                          List<ResolveInfo> resolveInfos,
                                          Map<Object, Object> supportApps,
                                          PackageManager pm) {
        if (bool(invoke(brand, "getSystemApp")) && supportApps.containsKey(brandCode)) {
            return str(invoke(brand, "getBrandName"));
        }

        if (pm == null || hostPkg.isEmpty()) {
            return null;
        }
        for (ResolveInfo ri : resolveInfos) {
            if (ri.activityInfo == null) {
                continue;
            }
            if (hostPkg.equalsIgnoreCase(ri.activityInfo.packageName)) {
                try {
                    final CharSequence label = ri.loadLabel(pm);
                    if (label != null) {
                        return label.toString();
                    }
                } catch (Throwable ignored) {
                }
                return str(invoke(brand, "getBrandName"));
            }
        }
        return null;
    }

    private static Object[] parseBrandArray(ClassLoader cl) throws Exception {
        final Class<?> brandItemCls = Class.forName(BRAND_ITEM, false, cl);
        // The app's GsonUtil is R8-renamed in 6.11.10. BrandItem's Parcelable
        // constructor remains stable; use Android JSON without its private serializer.
        final Constructor<?> ctor = brandItemCls.getDeclaredConstructor(boolean.class,
                String.class, int.class, String.class, String.class, String.class);
        ctor.setAccessible(true);
        JSONArray rows = new JSONArray(FakeData.brandListJson(cl));
        Object[] brands = new Object[rows.length()];
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            brands[i] = ctor.newInstance(row.optBoolean("systemApp"), row.getString("brandCode"),
                    row.optInt("brandSwitch", 1), row.getString("brandName"),
                    row.optString("brandIcon", ""), row.getString("hostPkgName"));
        }
        return brands;
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Object> resolveSupportApps(ClassLoader cl) {
        try {
            final Object map = OHealthCompat.getSupportAppsMap(cl);
            if (map instanceof Map) {
                return (Map<Object, Object>) map;
            }
        } catch (Throwable t) {
            Xp.log(TAG, "SUPPORT_APPS unavailable: " + t.getClass().getSimpleName());
        }
        return new HashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> resolveListField(ClassLoader cl, String getter) {
        try {
            final Class<?> cc = Class.forName(FLUID_CONFIG_CENTER, false, cl);
            final Object self = cc.getField("INSTANCE").get(null);
            final Method m = cc.getDeclaredMethod(getter);
            m.setAccessible(true);
            final Object list = m.invoke(self);
            if (list instanceof List) {
                return (List<Object>) list;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Boolean[] resolveDeviceFlags(ClassLoader cl) {
        try {
            final Class<?> dm = Class.forName(
                    "com.heytap.health.devicemanager.client.DMHeytap", false, cl);
            final Object managerApi = dm.getField("managerApi").get(null);
            if (managerApi == null) {
                return null;
            }

            final Class<?> managerApiCls = Class.forName(
                    "com.heytap.health.devicemanager.client.api.DMManagerApi", false, cl);
            final Class<?> roleCls = Class.forName(
                    "com.heytap.health.devicemanager.client.role.DeviceBasegetRole", false, cl);
            final Class<?> roleAllCls = Class.forName(
                    "com.heytap.health.devicemanager.client.role.DeviceBasegetRole$All", false, cl);

            final Object roleInstance = roleAllCls.getField("INSTANCE").get(null);

            final Method getMac = managerApiCls.getMethod("getCurrActiveMacByRole", roleCls);
            getMac.setAccessible(true);
            final Object mac = getMac.invoke(managerApi, roleInstance);
            if (!(mac instanceof String)) {
                return null;
            }

            final Class<?> tool = Class.forName(
                    "com.heytap.health.deviceability.NotificationAbilityTool", false, cl);
            final Method buildByMac = tool.getDeclaredMethod("buildByMac", String.class);
            buildByMac.setAccessible(true);
            final Object ability = buildByMac.invoke(null, mac);
            if (ability == null) {
                return null;
            }

            return new Boolean[]{
                    Boolean.valueOf(bool(invoke(ability, "isIWatchOS"))),
                    Boolean.valueOf(bool(invoke(ability, "isBand2")))
            };
        } catch (Throwable t) {
            Xp.log(TAG, "device flags unavailable (" + t.getClass().getSimpleName()
                    + "), skipping model filter");
            return null;
        }
    }

    private static List<ResolveInfo> queryLauncherActivities() {
        try {
            final Context ctx = OHealthCompat.appContext();
            if (ctx == null) {
                return Collections.emptyList();
            }
            final Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_LAUNCHER);
            final List<ResolveInfo> list = ctx.getPackageManager().queryIntentActivities(intent, 0);
            return list == null ? Collections.emptyList() : list;
        } catch (Throwable t) {
            Xp.log(TAG, "queryIntentActivities failed: " + t.getClass().getSimpleName());
            return Collections.emptyList();
        }
    }

    private static PackageManager packageManager() {
        final Context ctx = OHealthCompat.appContext();
        return ctx == null ? null : ctx.getPackageManager();
    }

    private static Object buildInstalledItem(ClassLoader cl, Object brand,
                                             String appName, Object appInfo) {
        try {
            final Class<?> itemCls = OHealthCompat.findFirstClass(cl, INSTALLED_ITEM, UI_PKG + "v");
            if (itemCls == null) throw new ClassNotFoundException("FluidInstalledItem");
            final Class<?> brandCls = Class.forName(BRAND_ITEM, false, cl);
            final Class<?> appInfoCls = Class.forName(FLUID_APP_INFO, false, cl);

            final Constructor<?> ctor = itemCls.getDeclaredConstructor(
                    brandCls, String.class, String.class, appInfoCls);
            ctor.setAccessible(true);

            final Object summary = invoke(appInfo, "getFixedSummary");
            return ctor.newInstance(brand, appName,
                    summary == null ? "" : String.valueOf(summary), appInfo);
        } catch (Throwable t) {
            Xp.log(TAG, "buildInstalledItem failed: " + t.getClass().getSimpleName());
            return null;
        }
    }

    private static Object buildUiData(ClassLoader cl, ArrayList<Object> installed,
                                      ArrayList<Object> moreApps) throws Exception {
        final Class<?> uiDataCls = OHealthCompat.findFirstClass(cl, FLUID_UI_DATA, UI_PKG + "a0");
        if (uiDataCls == null) throw new ClassNotFoundException("FluidUiData");
        // The second parameter changed from List to ArrayList after R8. Validate
        // both collection types, rather than accepting an arbitrary constructor.
        for (Constructor<?> ctor : uiDataCls.getDeclaredConstructors()) {
            Class<?>[] types = ctor.getParameterTypes();
            if (types.length != 4 || types[0] != int.class || types[3] != boolean.class
                    || !List.class.isAssignableFrom(types[1]) || !List.class.isAssignableFrom(types[2])
                    || !types[1].isInstance(installed) || !types[2].isInstance(moreApps)) continue;
            ctor.setAccessible(true);
            return ctor.newInstance(tipImage(), installed, moreApps, Boolean.TRUE);
        }
        throw new NoSuchMethodException("FluidUiData constructor");
    }

    private static int tipImage() {
        Context ctx = OHealthCompat.appContext();
        if (ctx == null) throw new IllegalStateException("Health context unavailable");
        for (String name : new String[]{"notification_fluid_tips_round_unbent",
                "notification_fluid_tips_square_old"}) {
            int id = ctx.getResources().getIdentifier(name, "drawable", ctx.getPackageName());
            if (id != 0) return id;
        }
        // A zero resource ID crashes Compose's painterResource on the loaded page.
        throw new IllegalStateException("Fluid illustration unavailable");
    }

    private static Object invoke(Object target, String getter) {
        if (target == null) {
            return null;
        }
        try {
            final Method m = target.getClass().getMethod(getter);
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static boolean bool(Object o) {
        return o instanceof Boolean && (Boolean) o;
    }
}
