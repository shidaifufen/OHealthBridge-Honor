package com.mioppo.watchcam.bridge

import android.content.*
import android.os.*
import android.view.Surface
import com.mioppo.watchcam.BridgeLog

/** Honor 171 native accessory Surface interface. No Honor account/Kit service is involved. */
class HonorCameraClient(private val context: Context, private val listener: CameraBackend.Listener) : CameraBackend {
    companion object {
        const val PACKAGE = "com.hihonor.camera"
        const val SERVICE = "com.hihonor.camera.accessorise.aidl.CameraAccessoriseService"
        const val DESCRIPTOR = "com.hihonor.camera.accessorise.aidl.ICameraAccessoriseService"
        const val CONTROL_TOKEN = "dev.ohealth.bridge.HonorCameraControl.v1"
        const val CONTROL_TRANSACTION = 0x004f4842
        const val SHUTTER = 1
        const val ZOOM_IN = 2
        const val ZOOM_OUT = 3
        const val CLOSE = 4
    }
    private val main = Handler(Looper.getMainLooper())
    private var binder: IBinder? = null
    private var surface: Surface? = null
    private var relay: HonorPreviewRelay? = null
    private var bound = false
    @Volatile private var stopped = true
    @Volatile private var ready = false
    private var timerMs = 0L
    @Volatile private var lastFrameAt = 0L
    private var frameCount = 0L
    private val watchdog = object : Runnable {
        override fun run() {
            if (stopped || !ready) return
            if (SystemClock.elapsedRealtime() - lastFrameAt > 6000) fail("荣耀相机已停止输出画面")
            else main.postDelayed(this, 1000)
        }
    }
    private val death = IBinder.DeathRecipient { main.post { fail("荣耀相机服务已退出") } }
    private val timeout = Runnable { if (!ready && !stopped) fail("8 秒内未收到画面；请检查荣耀相机 LSPosed 作用域并重启相机") }
    // The native service does not start CameraActivity or retain a controller on a normal launch.
    // Reapply the Surface while the accessory activity finishes creating its camera environment.
    private val attachSurface = object : Runnable {
        override fun run() {
            if (stopped || ready || binder == null) return
            runCatching { call(1) { p -> p.writeInt(1); surface!!.writeToParcel(p, 0) } }
                .onFailure { fail("荣耀取景连接失败：${it.message}") }
            // Attach once: enabling the same encoder queue repeatedly can stall Honor's sharing stream.
        }
    }

    private fun callback(name: String, read: (Int, Parcel) -> Boolean): Binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) { reply?.writeString(name); return true }
            if (code !in 1..2) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(name)
            if (!read(code, data)) return false
            reply?.writeNoException()
            return true
        }
    }
    private val config = callback("com.hihonor.camera.accessorise.aidl.IOutputConfigCallback") { code, p ->
        when (code) {
            1 -> { val w = p.readInt(); val h = p.readInt(); relay?.setNativeSize(w,h); BridgeLog.diag("HonorCamera", "Native preview ${w}x${h}") }
            2 -> {
                val mode = p.readString().orEmpty()
                // Native mode names are passed only when recognised; do not invent recording states.
                if (mode.equals("video", true)) listener.onCapturingModeChanged(162)
                else if (mode.equals("photo", true)) listener.onCapturingModeChanged(163)
                BridgeLog.diag("HonorCamera", "Native mode=$mode")
            }
        }
        true
    }
    private val state = callback("com.hihonor.camera.accessorise.aidl.IPreviewStateCallback") { code, p ->
        if (code != 1) false else { BridgeLog.diag("HonorCamera", "Native preview state=${p.readInt()}"); true }
    }
    private val capture = callback("com.hihonor.camera.accessorise.aidl.ICaptureEventCallback") { code, p ->
        if (code != 1) false else { BridgeLog.diag("HonorCamera", "Native capture event=${p.readInt()}"); true }
    }
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (stopped) return
            binder = service
            runCatching {
                service.linkToDeath(death, 0)
                call(3) { it.writeStrongBinder(config) }
                call(5) { it.writeStrongBinder(state) }
                call(7) { it.writeStrongBinder(capture) }
                BridgeLog.diag("HonorCamera", "service connected; relay surface pending")
                main.postDelayed(attachSurface, 1200)
            }.onFailure { fail("荣耀取景连接失败：${it.message}") }
        }
        override fun onServiceDisconnected(name: ComponentName) { fail("荣耀相机连接断开") }
        override fun onNullBinding(name: ComponentName) { fail("荣耀相机拒绝绑定") }
        override fun onBindingDied(name: ComponentName) { fail("荣耀相机绑定失效") }
    }
    private fun call(code: Int, token: String = DESCRIPTOR, write: (Parcel) -> Unit = {}): Int {
        val target = binder ?: error("Camera service disconnected")
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(token); write(data)
            check(target.transact(code, data, reply, 0)) { "Unsupported camera transaction $code" }
            reply.readException()
            return if (reply.dataAvail() >= 4) reply.readInt() else 0
        } finally { data.recycle(); reply.recycle() }
    }
    override fun connectAndStartStreaming(surface: Surface, width: Int, height: Int, fps: Int) {
        main.post {
            stopAndDisconnect()
            stopped = false; ready = false; frameCount = 0
            runCatching {
                val scaler = HonorPreviewRelay { message -> main.post { fail(message) } }; relay = scaler
                this.surface = scaler.start(surface, width, height, fps)
                context.startActivity(Intent("com.hihonor.media.action.CAMERA_ACCESSORISE_ENTER")
                    .setPackage(PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                bound = context.bindService(Intent().setComponent(ComponentName(PACKAGE, SERVICE)), connection, Context.BIND_AUTO_CREATE)
                check(bound) { "bindService returned false" }
                main.postDelayed(timeout, 8000)
            }.onFailure { fail("无法绑定荣耀相机：${it.message}") }
        }
    }
    override fun onFrameProduced() {
        if (stopped) return
        frameCount++
        lastFrameAt = SystemClock.elapsedRealtime()
        if (!ready) { BridgeLog.diag("HonorCamera", "first encoded frame received"); ready = true; main.removeCallbacks(timeout); main.removeCallbacks(attachSurface); main.postDelayed(watchdog, 1000); listener.onCameraReady() }
    }
    private fun control(command: Int) {
        if (stopped || !ready) return
        runCatching { check(call(CONTROL_TRANSACTION, CONTROL_TOKEN) { it.writeInt(command) } == 1) { "相机当前界面不支持此操作" } }
            .onFailure { listener.onError(it.message ?: "相机控制失败") }
    }
    override fun triggerShutter() { main.postDelayed({ control(SHUTTER) }, timerMs) }
    override fun adjustZoom(zoomIn: Boolean) { control(if (zoomIn) ZOOM_IN else ZOOM_OUT) }
    override fun setTimerDuration(rawDuration: Int): Boolean {
        timerMs = when (rawDuration) { 0 -> 0; 1, 3 -> 3000; 2, 10 -> 10000; 5 -> 5000; 3000, 5000, 10000 -> rawDuration.toLong(); else -> return false }
        return true
    }
    override fun closeCamera() { control(CLOSE) }
    override fun stopAndDisconnect() {
        stopped = true; ready = false; main.removeCallbacksAndMessages(null)
        if (binder != null) {
            for ((code, cb) in listOf(4 to config, 6 to state, 8 to capture)) runCatching { call(code) { it.writeStrongBinder(cb) } }
            runCatching { call(2) }
            runCatching { binder?.unlinkToDeath(death, 0) }
        }
        binder = null; surface = null
        relay?.close(); relay = null
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
    }
    private fun fail(message: String) {
        if (stopped) return
        BridgeLog.e("HonorCamera", message)
        listener.onError(message); stopAndDisconnect(); listener.onCameraDisconnected()
    }
}
