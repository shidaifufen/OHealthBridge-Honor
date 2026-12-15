package dev.ohealth.bridge.fluid;
import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;
import org.json.JSONObject;

/** Android runtime fixtures; no live broadcasts or watch cards are sent. */
public final class HonorLiveChecks {
    private static void check(boolean value, String label) { if (!value) throw new AssertionError(label); }
    private static String describeActions(RemoteViews rv) {
        try {
            java.lang.reflect.Field f = RemoteViews.class.getDeclaredField("mActions"); f.setAccessible(true);
            StringBuilder result = new StringBuilder();
            for (Object action : (java.util.Collection<?>) f.get(rv)) {
                result.append(action.getClass().getSimpleName()).append(":");
                for (Class<?> type = action.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                    for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                        if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                        field.setAccessible(true); Object value = field.get(action);
                        result.append(field.getName()).append("=").append(value == null ? "null" : value.getClass().getSimpleName()).append(",");
                        if (result.length() > 900) return result.substring(0, 900);
                    }
                }
            }
            return result.toString();
        } catch (Exception e) { return e.getClass().getSimpleName(); }
    }
    public static String run(Context ctx) throws Exception {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), android.R.layout.simple_list_item_1);
        rv.setTextViewText(android.R.id.text1, "旧状态");
        rv.setTextViewText(android.R.id.text1, "骑手正在配送");
        rv.setContentDescription(android.R.id.text2, "预计 10 分钟送达");
        rv.setProgressBar(android.R.id.progress, 200, 50, false);
        HonorRemoteContent data = HonorRemoteContent.read(rv);
        check(data.texts.contains("骑手正在配送") && !data.texts.contains("旧状态"), "last text wins");
        check(data.texts.contains("预计 10 分钟送达"), "accessible detail");
        check(data.progress == 25, "progress normalization");
        rv.setViewVisibility(android.R.id.text1, View.GONE);
        check(!HonorRemoteContent.read(rv).texts.contains("骑手正在配送"), "hidden label");
        rv.setProgressBar(android.R.id.progress, 100, 0, true);
        check(HonorRemoteContent.read(rv).progress == -1, "indeterminate progress");
        JSONObject body = new JSONObject().put("first_desc", "200米后右转").put("second_desc", "沿当前道路")
                .put("route_total_dist", 1000).put("route_remain_dist", 750).put("route_remain_time", 600);
        JSONObject event = new JSONObject().put("eventType", 1).put("eventBody", body);
        AmapSceneData nav = AmapNativeNavigation.footRide(event.toString());
        check(nav != null && !nav.end && nav.percent == 25 && nav.meters == 750 && nav.seconds == 600, "native foot metrics");
        check(nav.title.equals("200米后右转"), "native instruction");
        event.put("eventType", 2);
        check(AmapNativeNavigation.footRide(event.toString()).end, "native end");
        check(AmapNativeNavigation.footRide("bad json") == null, "malformed data");
        JSONObject drive = new JSONObject().put("intentEntity", new JSONObject().put("distance", "300")
                .put("distanceUnit", "米").put("operation", "左转").put("subTitle", "前方道路"));
        check(AmapNativeNavigation.drive(drive).title.equals("300米 左转"), "native drive");
        android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(64, 48, android.graphics.Bitmap.Config.ARGB_8888);
        image.eraseColor(0xffcc8844);
        RemoteViews illustrated = new RemoteViews(ctx.getPackageName(), android.R.layout.simple_list_item_1);
        illustrated.setImageViewBitmap(android.R.id.icon, image);
        HonorRemoteContent extracted = HonorRemoteContent.read(ctx, illustrated);
        check(HonorRemoteContent.validImage(extracted.image), "bitmap action extracted: " + (extracted.image == null ? describeActions(illustrated) : "invalid image"));
        android.graphics.Bitmap decoded = android.graphics.BitmapFactory.decodeByteArray(extracted.image, 0, extracted.image.length);
        check(decoded.getPixel(20, 20) == 0xffcc8844, "actual logo pixels preserved");
        decoded.recycle();
        illustrated.setViewVisibility(android.R.id.icon, View.GONE);
        check(HonorRemoteContent.read(ctx, illustrated).image == null, "hidden logo excluded");
        check(!HonorRemoteContent.validImage(new byte[49 * 1024]), "oversize IPC image excluded");
        check(!HonorRemoteContent.validImage(new byte[]{1, 2, 3}), "malformed IPC image excluded");
        image.recycle();
        return "荣耀实时卡片：15 项检查通过（文字、进度、高德转向、真实图片和图片边界）";
    }
}
