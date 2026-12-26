package org.jellyfin.mobile.player.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Video output for 10-bit SDR content (jellyfin-android "dither" fork).
 *
 * The default path hands decoded frames straight to Android, which truncates 10-bit SDR video to the 8-bit
 * display pipeline without dithering: visible banding in dark gradients. Here the decoder renders into a
 * [SurfaceTexture]; a shader samples it in float precision, scales it to the view (= display) resolution and
 * adds triangular noise of one 8-bit step before the final 8-bit write, so the extra precision survives as
 * fine grain instead of steps.
 */
@SuppressLint("ViewConstructor")
class DitherVideoView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer,
    SurfaceTexture.OnFrameAvailableListener {

    /** Called on the main thread with the decoder surface (or null when it is gone). */
    var onDecoderSurface: ((Surface?) -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    @Volatile private var frameAvailable = false
    private val texMatrix = FloatArray(16)
    private var program = 0
    private var textureId = 0
    private var aPos = 0
    private var aTex = 0
    private var uTexMatrix = 0
    private var uSeed = 0
    private var frame = 0

    private val quad: FloatBuffer = ByteBuffer.allocateDirect(4 * 16).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        // x, y, u, v (triangle strip)
        put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f))
        position(0)
    }

    init {
        setEGLContextClientVersion(2)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = buildProgram()
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aTex = GLES20.glGetAttribLocation(program, "aTex")
        uTexMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix")
        uSeed = GLES20.glGetUniformLocation(program, "uSeed")

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        textureId = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val oldTexture = surfaceTexture
        val oldSurface = surface
        val st = SurfaceTexture(textureId).also { it.setOnFrameAvailableListener(this) }
        val s = Surface(st)
        surfaceTexture = st
        surface = s
        frameAvailable = false
        android.opengl.Matrix.setIdentityM(texMatrix, 0)
        mainHandler.post {
            onDecoderSurface?.invoke(s)
            oldSurface?.release()
            oldTexture?.release()
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val st = surfaceTexture ?: return
        if (frameAvailable) {
            frameAvailable = false
            try {
                st.updateTexImage()
                st.getTransformMatrix(texMatrix)
            } catch (_: RuntimeException) {
                return
            }
        }
        frame = (frame + 1) and 1023

        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)
        GLES20.glUniform1f(uSeed, frame * 0.6180339f)

        quad.position(0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(aPos)
        quad.position(2)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)
    }

    override fun onFrameAvailable(surfaceTexture: SurfaceTexture?) {
        frameAvailable = true
        requestRender()
    }

    override fun onDetachedFromWindow() {
        val s = surface
        val st = surfaceTexture
        surface = null
        surfaceTexture = null
        onDecoderSurface?.invoke(null)
        super.onDetachedFromWindow()
        s?.release()
        st?.release()
    }

    private fun buildProgram(): Int {
        val vs = compile(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vs)
            GLES20.glAttachShader(it, fs)
            GLES20.glLinkProgram(it)
        }
    }

    private fun compile(type: Int, source: String): Int = GLES20.glCreateShader(type).also {
        GLES20.glShaderSource(it, source)
        GLES20.glCompileShader(it)
    }

    private companion object {
        const val VERTEX_SHADER = """
            attribute vec4 aPos;
            attribute vec4 aTex;
            uniform mat4 uTexMatrix;
            varying vec2 vTex;
            void main() {
                gl_Position = aPos;
                vTex = (uTexMatrix * aTex).xy;
            }
        """

        // Triangular-PDF noise of +-1 LSB (8-bit) added in float before the 8-bit framebuffer write.
        const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform samplerExternalOES sTex;
            uniform float uSeed;
            varying vec2 vTex;
            float hash(vec2 p) {
                vec3 p3 = fract(vec3(p.xyx) * 0.1031 + uSeed);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }
            void main() {
                vec3 c = texture2D(sTex, vTex).rgb;
                vec2 xy = gl_FragCoord.xy;
                float n = hash(xy) + hash(xy + vec2(47.0, 113.0)) - 1.0;
                gl_FragColor = vec4(clamp(c + n / 255.0, 0.0, 1.0), 1.0);
            }
        """
    }
}
