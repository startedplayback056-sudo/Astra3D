package com.astra3d.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.ParcelFileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.cos
import kotlin.math.sin

/**
 * Exports a deterministic 3D turntable preview through Android's hardware video encoder.
 * Output is H.264 video inside an MP4 container. Audio is intentionally not added in 0.4.0.
 */
object AstraVideoExporter {
    data class Config(
        val width: Int = 1280,
        val height: Int = 720,
        val frameRate: Int = 30,
        val durationSeconds: Int = 5
    ) {
        init {
            require(width % 2 == 0 && height % 2 == 0) { "Video dimensions must be even" }
            require(frameRate in 24..60) { "Frame rate must be between 24 and 60 FPS" }
            require(durationSeconds in 3..20) { "Duration must be between 3 and 20 seconds" }
        }
    }

    fun exportTurntable(
        context: Context,
        destination: Uri,
        vertices: FloatArray,
        config: Config,
        tint: FloatArray = floatArrayOf(1f, 1f, 1f),
        onProgress: (Float) -> Unit = {}
    ) {
        require(vertices.isNotEmpty() && vertices.size % 6 == 0) { "The current object has no valid triangle mesh" }

        var descriptor: ParcelFileDescriptor? = null
        var encoder: MediaCodec? = null
        var inputSurface: android.view.Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        var egl: EncoderEgl? = null
        var exportCompleted = false

        try {
            val activeDescriptor = context.contentResolver.openFileDescriptor(destination, "w")
                ?: error("Android tidak dapat membuka file tujuan.")
            descriptor = activeDescriptor

            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, config.width, config.height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, if (config.width >= 1920) 12_000_000 else 6_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, config.frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            val activeEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = activeEncoder
            activeEncoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val activeInputSurface = activeEncoder.createInputSurface()
            inputSurface = activeInputSurface
            activeEncoder.start()
            val activeMuxer = MediaMuxer(activeDescriptor.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = activeMuxer

            egl = EncoderEgl(activeInputSurface, config.width, config.height, vertices, tint)
            val frameCount = config.frameRate * config.durationSeconds
            val bufferInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) activeEncoder.signalEndOfInputStream()
                var sawEndOfStream = false
                var emptyPolls = 0
                while (!sawEndOfStream) {
                    val outputIndex = activeEncoder.dequeueOutputBuffer(bufferInfo, 10_000)
                    when {
                        outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) return
                            emptyPolls += 1
                            check(emptyPolls < 600) { "Timed out waiting for the H.264 encoder to finish" }
                        }
                        outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted) { "Encoder changed output format more than once" }
                            trackIndex = activeMuxer.addTrack(activeEncoder.outputFormat)
                            activeMuxer.start()
                            muxerStarted = true
                        }
                        outputIndex >= 0 -> {
                            emptyPolls = 0
                            val encoded = activeEncoder.getOutputBuffer(outputIndex)
                            if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                                bufferInfo.size = 0
                            }
                            if (bufferInfo.size > 0) {
                                check(muxerStarted && trackIndex >= 0) { "Video muxer has not started" }
                                checkNotNull(encoded) { "Encoder returned an empty output buffer" }
                                encoded.position(bufferInfo.offset)
                                encoded.limit(bufferInfo.offset + bufferInfo.size)
                                activeMuxer.writeSampleData(trackIndex, encoded, bufferInfo)
                            }
                            sawEndOfStream = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            activeEncoder.releaseOutputBuffer(outputIndex, false)
                        }
                    }
                }
            }

            for (frame in 0 until frameCount) {
                val timestampNs = frame * 1_000_000_000L / config.frameRate
                egl.drawFrame(frame.toFloat() / frameCount.toFloat(), timestampNs)
                drainEncoder(false)
                val progressStride = maxOf(1, frameCount / 100)
                if (frame == frameCount - 1 || frame % progressStride == 0) {
                    onProgress((frame + 1).toFloat() / frameCount.toFloat())
                }
            }

            drainEncoder(true)
            check(muxerStarted) { "Encoder did not produce an MP4 track" }
            activeMuxer.stop()
            muxerStarted = false
            exportCompleted = true
        } finally {
            try { egl?.release() } catch (_: Throwable) { }
            try { inputSurface?.release() } catch (_: Throwable) { }
            try { encoder?.stop() } catch (_: Throwable) { }
            try { encoder?.release() } catch (_: Throwable) { }
            try { if (muxerStarted) muxer?.stop() } catch (_: Throwable) { }
            try { muxer?.release() } catch (_: Throwable) { }
            try { descriptor?.close() } catch (_: Throwable) { }
            if (!exportCompleted) {
                try { context.contentResolver.delete(destination, null, null) } catch (_: Throwable) { }
            }
        }
    }

    private class EncoderEgl(
        private val inputSurface: android.view.Surface,
        private val width: Int,
        private val height: Int,
        vertices: FloatArray,
        tint: FloatArray
    ) {
        private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private var context = EGL14.EGL_NO_CONTEXT
        private var surface = EGL14.EGL_NO_SURFACE
        private var program = 0
        private var positionHandle = 0
        private var colorHandle = 0
        private var mvpHandle = 0
        private var tintHandle = 0
        private var vertexBuffer: FloatBuffer
        private val colorTint = FloatArray(3) { index -> tint.getOrElse(index) { 1f }.coerceIn(0f, 1f) }
        private val vertexCount = vertices.size / 6
        private val sceneBounds = computeBounds(vertices)
        private val sceneCenterX = (sceneBounds[0] + sceneBounds[3]) * 0.5f
        private val sceneCenterY = (sceneBounds[1] + sceneBounds[4]) * 0.5f
        private val sceneCenterZ = (sceneBounds[2] + sceneBounds[5]) * 0.5f
        private val sceneExtent = maxOf(
            sceneBounds[3] - sceneBounds[0],
            sceneBounds[4] - sceneBounds[1],
            sceneBounds[5] - sceneBounds[2]
        )
        private val projection = FloatArray(16)
        private val view = FloatArray(16)
        private val model = FloatArray(16)
        private val viewModel = FloatArray(16)
        private val mvp = FloatArray(16)

        init {
            check(display != EGL14.EGL_NO_DISPLAY) { "Cannot obtain EGL display" }
            val versions = IntArray(2)
            check(EGL14.eglInitialize(display, versions, 0, versions, 1)) { "Cannot initialize EGL" }

            val recordableAndroid = 0x3142
            val configAttributes = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                recordableAndroid, 1,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val configCount = IntArray(1)
            check(EGL14.eglChooseConfig(display, configAttributes, 0, configs, 0, 1, configCount, 0) && configCount[0] > 0) {
                "No EGL config supports recording to MediaCodec"
            }
            val config = checkNotNull(configs[0])
            val contextAttributes = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, contextAttributes, 0)
            check(context != EGL14.EGL_NO_CONTEXT) { "Cannot create EGL context" }
            surface = EGL14.eglCreateWindowSurface(display, config, inputSurface, intArrayOf(EGL14.EGL_NONE), 0)
            check(surface != EGL14.EGL_NO_SURFACE) { "Cannot create EGL encoder surface" }
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "Cannot activate EGL encoder context" }

            val vertexShader = """
                uniform mat4 uMvp;
                attribute vec3 aPosition;
                attribute vec3 aColor;
                varying vec3 vColor;
                void main() { gl_Position = uMvp * vec4(aPosition, 1.0); vColor = aColor; }
            """.trimIndent()
            val fragmentShader = """
                precision mediump float;
                uniform vec3 uTint;
                varying vec3 vColor;
                void main() { gl_FragColor = vec4(vColor * uTint, 1.0); }
            """.trimIndent()
            program = createProgram(vertexShader, fragmentShader)
            positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
            colorHandle = GLES20.glGetAttribLocation(program, "aColor")
            mvpHandle = GLES20.glGetUniformLocation(program, "uMvp")
            tintHandle = GLES20.glGetUniformLocation(program, "uTint")
            vertexBuffer = ByteBuffer.allocateDirect(vertices.size * 4).order(ByteOrder.nativeOrder())
                .asFloatBuffer().apply { put(vertices); position(0) }
            Matrix.perspectiveM(projection, 0, 42f, width.toFloat() / height, 0.1f, 100f)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glClearColor(0.035f, 0.055f, 0.075f, 1f)
        }

        fun drawFrame(progress: Float, presentationTimeNs: Long) {
            val angle = progress * 360f
            val orbit = Math.toRadians(30.0)
            val cameraDistance = maxOf(3.3f, sceneExtent * 1.4f + 2.5f)
            val eyeX = sceneCenterX + (cameraDistance * sin(orbit)).toFloat()
            val eyeY = sceneCenterY + 1.7f
            val eyeZ = sceneCenterZ + (cameraDistance * cos(orbit)).toFloat()
            Matrix.setLookAtM(view, 0, eyeX, eyeY, eyeZ, sceneCenterX, sceneCenterY, sceneCenterZ, 0f, 1f, 0f)
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, sceneCenterX, sceneCenterY, sceneCenterZ)
            Matrix.rotateM(model, 0, angle, 0f, 1f, 0f)
            Matrix.translateM(model, 0, -sceneCenterX, -sceneCenterY, -sceneCenterZ)
            Matrix.multiplyMM(viewModel, 0, view, 0, model, 0)
            Matrix.multiplyMM(mvp, 0, projection, 0, viewModel, 0)

            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glUseProgram(program)
            GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvp, 0)
            GLES20.glUniform3f(tintHandle, colorTint[0], colorTint[1], colorTint[2])
            vertexBuffer.position(0)
            GLES20.glEnableVertexAttribArray(positionHandle)
            GLES20.glVertexAttribPointer(positionHandle, 3, GLES20.GL_FLOAT, false, 24, vertexBuffer)
            vertexBuffer.position(3)
            GLES20.glEnableVertexAttribArray(colorHandle)
            GLES20.glVertexAttribPointer(colorHandle, 3, GLES20.GL_FLOAT, false, 24, vertexBuffer)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)
            GLES20.glDisableVertexAttribArray(positionHandle)
            GLES20.glDisableVertexAttribArray(colorHandle)

            EGLExt.eglPresentationTimeANDROID(display, surface, presentationTimeNs)
            check(EGL14.eglSwapBuffers(display, surface)) { "Failed to submit an encoded video frame" }
        }

        fun release() {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }

        private fun computeBounds(values: FloatArray): FloatArray {
            val bounds = floatArrayOf(
                Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
            )
            var index = 0
            while (index + 5 < values.size) {
                for (axis in 0..2) {
                    bounds[axis] = minOf(bounds[axis], values[index + axis])
                    bounds[axis + 3] = maxOf(bounds[axis + 3], values[index + axis])
                }
                index += 6
            }
            if (bounds.any { !it.isFinite() }) return floatArrayOf(-0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f)
            return bounds
        }

        private fun createProgram(vertexSource: String, fragmentSource: String): Int {
            fun compile(type: Int, source: String): Int {
                val shader = GLES20.glCreateShader(type)
                GLES20.glShaderSource(shader, source)
                GLES20.glCompileShader(shader)
                val status = IntArray(1)
                GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
                check(status[0] == GLES20.GL_TRUE) { GLES20.glGetShaderInfoLog(shader) }
                return shader
            }
            val vertex = compile(GLES20.GL_VERTEX_SHADER, vertexSource)
            val fragment = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
            val result = GLES20.glCreateProgram()
            GLES20.glAttachShader(result, vertex)
            GLES20.glAttachShader(result, fragment)
            GLES20.glLinkProgram(result)
            val status = IntArray(1)
            GLES20.glGetProgramiv(result, GLES20.GL_LINK_STATUS, status, 0)
            check(status[0] == GLES20.GL_TRUE) { GLES20.glGetProgramInfoLog(result) }
            GLES20.glDeleteShader(vertex)
            GLES20.glDeleteShader(fragment)
            return result
        }
    }
}
