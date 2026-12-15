package com.mioppo.watchcam.bridge

import android.content.Context
import android.view.Surface

/** Phone camera transport; watch protocol and video encoding stay vendor independent. */
interface CameraBackend {
    interface Listener {
        fun onCameraReady()
        fun onCameraDisconnected()
        fun onZoomRatioChanged(zoomRatio: Float)
        fun onCameraFacingChanged(facing: Int)
        fun onCapturingModeChanged(mode: Int)
        fun onRecordingStateChanged(state: Int)
        fun onError(message: String) {}
    }
    fun connectAndStartStreaming(surface: Surface, width: Int, height: Int, fps: Int)
    fun onFrameProduced()
    fun triggerShutter()
    fun adjustZoom(zoomIn: Boolean)
    fun setTimerDuration(rawDuration: Int): Boolean
    fun closeCamera()
    fun stopAndDisconnect()

    companion object {
        fun create(context: Context, listener: Listener): CameraBackend {
            val honor = runCatching {
                context.packageManager.getServiceInfo(android.content.ComponentName(
                    HonorCameraClient.PACKAGE, HonorCameraClient.SERVICE), 0)
            }.isSuccess
            return if (honor) HonorCameraClient(context, listener)
                else XiaomiCameraRcsClient(context, listener)
        }
    }
}
