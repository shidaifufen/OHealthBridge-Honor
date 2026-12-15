package dev.ohealth.bridge.fluid;

import android.widget.RemoteViews;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import dev.ohealth.bridge.Xp;
import java.lang.reflect.Field;
import java.util.*;

/** Reads bounded text, progress and local image actions. Never inflates layouts or executes PendingIntents/URIs. */
final class HonorRemoteContent {
    final LinkedHashSet<String> texts = new LinkedHashSet<>();
    static final int MAX_IMAGE_BYTES = 48 * 1024;
    byte[] image;
    private Context context;
    int progress = -1;
    private int budget = 256;
    static HonorRemoteContent read(Object... views) {
        return read(null, views);
    }
    static HonorRemoteContent read(Context context, Object... views) {
        HonorRemoteContent out = new HonorRemoteContent();
        out.context = context;
        for (Object view : views) out.visit(view, 0);
        return out;
    }
    static boolean validImage(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) return false;
        BitmapFactory.Options options = new BitmapFactory.Options(); options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        return options.outWidth > 0 && options.outWidth <= 96 && options.outHeight > 0 && options.outHeight <= 96;
    }
    private byte[] image(Object value, Object view) {
        try {
            byte[] bytes = null;
            if (value instanceof Bitmap) bytes = FluidNotificationContent.bitmapToPng((Bitmap)value);
            else if (context != null && value instanceof Icon) bytes = FluidNotificationContent.iconPng(context, (Icon)value);
            else if (context != null && value instanceof Integer && (Integer)value != 0) {
                Context pkg = context.createPackageContext(((RemoteViews)view).getPackage(), 0);
                bytes = FluidNotificationContent.drawableToPng(pkg.getDrawable((Integer)value));
            }
            return validImage(bytes) ? bytes : null;
        } catch (Exception | LinkageError ignored) { return null; }
    }
    private void visit(Object view, int depth) {
        if (!(view instanceof RemoteViews) || depth > 4 || budget <= 0) return;
        visit(field(view, "mLandscape"), depth + 1);
        visit(field(view, "mPortrait"), depth + 1);
        Object actions = field(view, "mActions");
        if (!(actions instanceof Collection)) return;
        Map<Integer, Object> images = new LinkedHashMap<>();
        Map<Integer, String> labels = new LinkedHashMap<>(), descriptions = new LinkedHashMap<>();
        Set<Integer> hidden = new HashSet<>();
        Map<Integer, Integer> max = new HashMap<>(), value = new HashMap<>();
        Set<Integer> indeterminate = new HashSet<>();
        for (Object action : (Collection<?>)actions) {
            if (budget-- <= 0) break;
            // Android 17 moved these members behind m-prefixed fields.
            Object id = member(action, "mViewId", "viewId"), method = member(action, "mMethodName", "methodName"), val = member(action, "mValue", "value");
            if (!(id instanceof Integer)) { visit(field(action, "mNestedViews"), depth + 1); continue; }
            int key = (Integer)id;
            if ("setImageBitmap".equals(method)) {
                Object bitmap = member(action, "mBitmap", "bitmap");
                if (bitmap == null) bitmap = val;
                Object bitmapId = member(action, "mBitmapId", "bitmapId");
                if (bitmap == null && bitmapId instanceof Integer) {
                    try { bitmap = Xp.callMethod(field(view, "mBitmapCache"), "getBitmapForId", bitmapId); }
                    catch (Throwable ignored) {}
                }
                images.put(key, bitmap);
            } else if ("setImageIcon".equals(method) || "setImageResource".equals(method)) images.put(key, val);
            else if ("setText".equals(method)) labels.put(key, HonorCapsuleSource.text(val));
            else if ("setContentDescription".equals(method)) descriptions.put(key, HonorCapsuleSource.text(val));
            else if ("setVisibility".equals(method) && val instanceof Integer) {
                if ((Integer)val == 0) hidden.remove(key); else hidden.add(key);
            } else if ("setMax".equals(method) && val instanceof Integer) max.put(key, (Integer)val);
            else if ("setProgress".equals(method) && val instanceof Integer) value.put(key, (Integer)val);
            else if ("setIndeterminate".equals(method)) {
                if (Boolean.TRUE.equals(val)) indeterminate.add(key); else indeterminate.remove(key);
            }
            visit(field(action, "mNestedViews"), depth + 1);
        }
        if (image == null) for (Map.Entry<Integer, Object> entry : images.entrySet()) {
            if (!hidden.contains(entry.getKey())) {
                byte[] candidate = image(entry.getValue(), view);
                if (candidate != null) { image = candidate; break; }
            }
        }
        for (Map.Entry<Integer, String> entry : descriptions.entrySet()) labels.putIfAbsent(entry.getKey(), entry.getValue());
        for (Map.Entry<Integer, String> entry : labels.entrySet()) {
            String text = entry.getValue();
            if (!hidden.contains(entry.getKey()) && !text.isEmpty() && texts.size() < 24) texts.add(text);
        }
        for (Integer id : value.keySet()) if (!hidden.contains(id) && !indeterminate.contains(id)
                && max.getOrDefault(id, 0) > 0) {
            progress = (int)(Math.max(0L, Math.min((long)max.get(id), value.get(id))) * 100L / max.get(id));
            break;
        }
    }
    private static Object member(Object target, String current, String legacy) {
        Object result = field(target, current);
        return result != null ? result : field(target, legacy);
    }
    private static Object field(Object target, String name) {
        if (target == null) return null;
        for (Class<?> cls = target.getClass(); cls != null; cls = cls.getSuperclass()) {
            try { Field f = cls.getDeclaredField(name); f.setAccessible(true); return f.get(target); }
            catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
        return null;
    }
}
