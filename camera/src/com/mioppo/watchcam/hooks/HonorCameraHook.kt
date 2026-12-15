package com.mioppo.watchcam.hooks

import android.app.Activity
import android.content.Context
import android.os.*
import android.view.*
import com.mioppo.watchcam.BridgeLog
import com.mioppo.watchcam.bridge.HonorCameraClient
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Native Honor accessory API, with a UID-scoped local extension for camera controls. */
object HonorCameraHook {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var current: WeakReference<Activity>? = null
    private val allowed = arrayOf("com.heytap.health", "dev.ohealth.bridge")

    private fun permitted(context: Context): Boolean {
        val uid = Binder.getCallingUid()
        return allowed.any { pkg -> runCatching { context.packageManager.getApplicationInfo(pkg, 0).uid == uid }.getOrDefault(false) }
    }
    fun init(module: XposedModule, cl: ClassLoader) {
        try {
            val service = cl.loadClass(HonorCameraClient.SERVICE)
            val guard = service.getDeclaredMethod("a")
            check(guard.returnType == Void.TYPE && guard.parameterCount == 0)
            module.hook(guard).intercept { chain ->
                if (permitted(chain.thisObject as Context)) null else chain.proceed()
            }
            // Resolve the actual Binder from the service method, rather than hardcoding its obfuscated name.
            module.hook(service.getDeclaredMethod("onBind", android.content.Intent::class.java)).intercept { chain ->
                val result = chain.proceed()
                val binder = result as? Binder
                if (binder != null) installControl(module, binder.javaClass, chain.thisObject as Context)
                result
            }
            module.hook(Activity::class.java.getDeclaredMethod("onResume")).intercept { chain ->
                val result = chain.proceed()
                val activity = chain.thisObject as? Activity
                if (activity?.javaClass?.name == "com.hihonor.camera.controller.CameraActivity") current = WeakReference(activity)
                result
            }
            module.hook(Activity::class.java.getDeclaredMethod("onPause")).intercept { chain ->
                if (current?.get() === chain.thisObject) current = null
                chain.proceed()
            }
            BridgeLog.i("HonorCamera", "Native preview authorization installed (OPPO Health + self-test only)")
        } catch (t: Throwable) { BridgeLog.e("HonorCamera", "Unsupported Honor camera version: ${t.message}", t) }
    }
    private val hooked = mutableSetOf<Class<*>>()
    @Synchronized private fun installControl(module: XposedModule, cls: Class<*>, context: Context) {
        if (hooked.contains(cls)) return
        val method = cls.getDeclaredMethod("onTransact", Int::class.javaPrimitiveType, Parcel::class.java,
            Parcel::class.java, Int::class.javaPrimitiveType)
        module.hook(method).intercept { chain ->
            if (chain.args[0] != HonorCameraClient.CONTROL_TRANSACTION) chain.proceed() else {
                val data = chain.args[1] as Parcel
                val reply = chain.args[2] as? Parcel
                data.enforceInterface(HonorCameraClient.CONTROL_TOKEN)
                if (!permitted(context)) throw SecurityException("Camera control caller is not authorized")
                val command = data.readInt()
                val task = FutureTask { execute(command) }
                val result = if (Looper.myLooper() == Looper.getMainLooper()) execute(command) else {
                    main.post(task)
                    try { task.get(1500, TimeUnit.MILLISECONDS) } catch (_: Exception) { task.cancel(false); false }
                }
                reply?.writeNoException(); reply?.writeInt(if (result) 1 else 0)
                true
            }
        }
        hooked.add(cls)
    }
    private fun execute(command: Int): Boolean {
        val activity = current?.get() ?: return false
        if (activity.isFinishing || activity.isDestroyed || activity.isRestricted) return false
        return when (command) {
            HonorCameraClient.CLOSE -> { activity.finish(); true }
            HonorCameraClient.SHUTTER -> {
                // Invoke the visible native shutter, retaining native mode/capture restrictions.
                val id = activity.resources.getIdentifier("shutter_button", "id", HonorCameraClient.PACKAGE)
                val view = activity.findViewById<View>(id)
                if (view != null && view.isShown && view.isEnabled && view.hasOnClickListeners()) view.performClick()
                else {
                    val down = activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CAMERA))
                    val up = activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CAMERA))
                    down || up
                }
            }
            HonorCameraClient.ZOOM_IN, HonorCameraClient.ZOOM_OUT -> zoom(activity, command == HonorCameraClient.ZOOM_IN)
            else -> false
        }
    }
    private fun zoom(activity: Activity, zoomIn: Boolean): Boolean {
        val id = activity.resources.getIdentifier("main_zoom_view", "id", HonorCameraClient.PACKAGE)
        val view = activity.findViewById<View>(id) ?: return false
        if (!view.isShown || !view.isEnabled) return false
        val handled = view.performAccessibilityAction(if (zoomIn) android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null)
        if (handled) return true
        val key = if (zoomIn) KeyEvent.KEYCODE_ZOOM_IN else KeyEvent.KEYCODE_ZOOM_OUT
        val down = activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        val up = activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        return down || up
    }
}
