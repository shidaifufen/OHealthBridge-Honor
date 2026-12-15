package com.mioppo.watchcam.bridge

import android.graphics.SurfaceTexture
import android.opengl.*
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Consumes Honor's shared camera buffers promptly and scales them into the watch encoder queue. */
internal class HonorPreviewRelay(private val onError: (String) -> Unit) {
    private val thread = HandlerThread("HonorPreviewRelay").apply { start() }
    private val handler = Handler(thread.looper)
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private var texture: SurfaceTexture? = null
    private var input: Surface? = null
    private var textureId = 0
    private var program = 0
    @Volatile private var closed = false
    private var width = 0
    private var height = 0
    private var frameIntervalNs = 0L
    private var lastDrawNs = 0L
    private val matrix = FloatArray(16)
    private val vertices = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f,-1f,0f,0f, 1f,-1f,1f,0f, -1f,1f,0f,1f, 1f,1f,1f,1f)); position(0)
    }
    fun start(output: Surface, width: Int, height: Int, fps: Int = 15): Surface {
        val init = FutureTask {
            this.width = width; this.height = height
            frameIntervalNs = 1_000_000_000L / fps.coerceIn(10, 30)
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0)) { "EGL initialize" }
            val configs = arrayOfNulls<EGLConfig>(1)
            check(EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,
                EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_ALPHA_SIZE,8,EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT,0x3142,1,EGL14.EGL_NONE),0,configs,0,1,IntArray(1),0))
            val config = configs[0] ?: error("No recordable EGL config")
            context = EGL14.eglCreateContext(display,config,EGL14.EGL_NO_CONTEXT,intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE),0)
            window = EGL14.eglCreateWindowSurface(display,config,output,intArrayOf(EGL14.EGL_NONE),0)
            check(EGL14.eglMakeCurrent(display,window,window,context)) { "EGL make current" }
            val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0); textureId = ids[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE)
            val vertex = shader(GLES20.GL_VERTEX_SHADER,"attribute vec4 pos; attribute vec4 uv; uniform mat4 tex; varying vec2 v; void main(){gl_Position=pos;v=(tex*uv).xy;}")
            val fragment = shader(GLES20.GL_FRAGMENT_SHADER,"#extension GL_OES_EGL_image_external : require\nprecision mediump float;uniform samplerExternalOES camera;varying vec2 v;void main(){gl_FragColor=texture2D(camera,v);}")
            program = GLES20.glCreateProgram(); GLES20.glAttachShader(program,vertex); GLES20.glAttachShader(program,fragment); GLES20.glLinkProgram(program)
            val status = IntArray(1); GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,status,0)
            GLES20.glDeleteShader(vertex); GLES20.glDeleteShader(fragment)
            check(status[0] != 0) { "EGL program: ${GLES20.glGetProgramInfoLog(program)}" }
            val consumer = SurfaceTexture(textureId); texture = consumer
            consumer.setDefaultBufferSize(1200, 960)
            consumer.setOnFrameAvailableListener({ draw() },handler)
            Surface(consumer).also { input = it }
        }
        handler.post(init)
        return init.get(3, TimeUnit.SECONDS)
    }
    fun setNativeSize(width: Int, height: Int) {
        if (width in 64..8192 && height in 64..8192) handler.post { if (!closed) texture?.setDefaultBufferSize(width,height) }
    }
    private fun shader(type: Int, source: String): Int {
        val id = GLES20.glCreateShader(type); GLES20.glShaderSource(id,source); GLES20.glCompileShader(id)
        val status = IntArray(1); GLES20.glGetShaderiv(id,GLES20.GL_COMPILE_STATUS,status,0)
        check(status[0] != 0) { GLES20.glGetShaderInfoLog(id) }; return id
    }
    private fun draw() {
        if (closed) return
        try {
            val source = texture ?: return
            // Always consume the native buffer, even when skipping an encoder frame.
            source.updateTexImage()
            val now = android.os.SystemClock.elapsedRealtimeNanos()
            if (lastDrawNs > 0 && now - lastDrawNs < frameIntervalNs) return
            lastDrawNs = now
            source.getTransformMatrix(matrix)
            GLES20.glViewport(0,0,width,height); GLES20.glUseProgram(program)
            val pos = GLES20.glGetAttribLocation(program,"pos"); val uv = GLES20.glGetAttribLocation(program,"uv")
            vertices.position(0); GLES20.glVertexAttribPointer(pos,2,GLES20.GL_FLOAT,false,16,vertices); GLES20.glEnableVertexAttribArray(pos)
            vertices.position(2); GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,vertices); GLES20.glEnableVertexAttribArray(uv)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program,"tex"),1,false,matrix,0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,textureId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program,"camera"),0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4)
            EGLExt.eglPresentationTimeANDROID(display,window,source.timestamp)
            check(EGL14.eglSwapBuffers(display,window)) { "EGL swap failed" }
        } catch (t: Throwable) { if (!closed) onError("荣耀画面转码失败：${t.message}") }
    }
    fun close() {
        closed = true
        handler.post {
            texture?.setOnFrameAvailableListener(null); input?.release(); texture?.release()
            input = null; texture = null
            if (display != EGL14.EGL_NO_DISPLAY) {
                if (program != 0) GLES20.glDeleteProgram(program)
                if (textureId != 0) GLES20.glDeleteTextures(1,intArrayOf(textureId),0)
                EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display,window); EGL14.eglDestroyContext(display,context); EGL14.eglTerminate(display)
            }
            thread.quitSafely()
        }
    }
}
