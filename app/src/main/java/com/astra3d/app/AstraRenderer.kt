package com.astra3d.app

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

class AstraRenderer(initial: FloatArray) : GLSurfaceView.Renderer {
    @Volatile private var data = initial
    @Volatile private var yaw = 35f
    @Volatile private var pitch = 22f
    @Volatile private var zoom = 3.2f
    @Volatile private var autoRotate = false
    private var tintR = 1f
    private var tintG = 1f
    private var tintB = 1f

    private var program = 0
    private var positionHandle = 0
    private var colorHandle = 0
    private var mvpHandle = 0
    private var tintHandle = 0
    private var objectBuffer: FloatBuffer? = null
    private var gridBuffer: FloatBuffer? = null
    private var objectVertexCount = 0
    private var gridVertexCount = 0

    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val viewProjection = FloatArray(16)
    private val mvp = FloatArray(16)
    private var surfaceWidth = 1
    private var surfaceHeight = 1
    @Volatile private var sceneCenterX = 0f
    @Volatile private var sceneCenterY = 0f
    @Volatile private var sceneCenterZ = 0f
    @Volatile private var framedCenterX = 0f
    @Volatile private var framedCenterY = 0f
    @Volatile private var framedCenterZ = 0f
    @Volatile private var framedZoom = 3.2f

    fun setVertices(vertices: FloatArray) {
        data = vertices
        uploadObject()
    }

    fun orbitBy(dx: Float, dy: Float) {
        yaw += dx
        pitch = (pitch + dy).coerceIn(-85f, 85f)
    }

    fun zoomBy(factor: Float) {
        if (!factor.isFinite()) return
        zoom = (zoom * factor).coerceIn(1.5f, 12f)
    }

    fun panBy(dx: Float, dy: Float) {
        if (!dx.isFinite() || !dy.isFinite()) return
        val yawRadians = Math.toRadians(yaw.toDouble())
        val unitsPerPixel = zoom / surfaceHeight.coerceAtLeast(1) * 1.35f
        val rightX = kotlin.math.cos(yawRadians).toFloat()
        val rightZ = -kotlin.math.sin(yawRadians).toFloat()
        sceneCenterX -= rightX * dx * unitsPerPixel
        sceneCenterZ -= rightZ * dx * unitsPerPixel
        sceneCenterY += dy * unitsPerPixel
    }

    fun resetView() {
        yaw = 35f
        pitch = 22f
        zoom = 3.2f
        sceneCenterX = framedCenterX
        sceneCenterY = framedCenterY
        sceneCenterZ = framedCenterZ
        zoom = framedZoom
    }

    fun setTint(red: Float, green: Float, blue: Float) {
        tintR = red.coerceIn(0f, 1f)
        tintG = green.coerceIn(0f, 1f)
        tintB = blue.coerceIn(0f, 1f)
    }

    fun setAutoRotate(enabled: Boolean) { autoRotate = enabled }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.055f, 0.075f, 0.095f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        val vertexShader = """
            uniform mat4 uMvp;
            attribute vec3 aPosition;
            attribute vec3 aColor;
            varying vec3 vColor;
            void main() {
                gl_Position = uMvp * vec4(aPosition, 1.0);
                vColor = aColor;
            }
        """.trimIndent()
        val fragmentShader = """
            precision mediump float;
            uniform vec3 uTint;
            varying vec3 vColor;
            void main() { gl_FragColor = vec4(vColor * uTint, 1.0); }
        """.trimIndent()
        program = linkProgram(vertexShader, fragmentShader)
        positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        colorHandle = GLES20.glGetAttribLocation(program, "aColor")
        mvpHandle = GLES20.glGetUniformLocation(program, "uMvp")
        tintHandle = GLES20.glGetUniformLocation(program, "uTint")
        uploadObject()
        uploadGrid()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width.coerceAtLeast(1)
        surfaceHeight = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        Matrix.perspectiveM(projection, 0, 45f, surfaceWidth.toFloat() / surfaceHeight, 0.1f, 100f)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (autoRotate) yaw += 0.28f

        val yawRadians = Math.toRadians(yaw.toDouble())
        val pitchRadians = Math.toRadians(pitch.toDouble())
        val eyeX = sceneCenterX + (zoom * cos(pitchRadians) * sin(yawRadians)).toFloat()
        val eyeY = sceneCenterY + (zoom * sin(pitchRadians)).toFloat()
        val eyeZ = sceneCenterZ + (zoom * cos(pitchRadians) * cos(yawRadians)).toFloat()
        Matrix.setLookAtM(view, 0, eyeX, eyeY, eyeZ, sceneCenterX, sceneCenterY, sceneCenterZ, 0f, 1f, 0f)
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)

        GLES20.glUseProgram(program)
        GLES20.glUniform3f(tintHandle, 1f, 1f, 1f)
        GLES20.glUniformMatrix4fv(mvpHandle, 1, false, viewProjection, 0)
        drawBuffer(gridBuffer, gridVertexCount, GLES20.GL_LINES)

        GLES20.glUniform3f(tintHandle, tintR, tintG, tintB)
        drawBuffer(objectBuffer, objectVertexCount, GLES20.GL_TRIANGLES)
    }

    private fun drawBuffer(buffer: FloatBuffer?, count: Int, primitive: Int) {
        val vertices = buffer ?: return
        vertices.position(0)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle, 3, GLES20.GL_FLOAT, false, 24, vertices)
        vertices.position(3)
        GLES20.glEnableVertexAttribArray(colorHandle)
        GLES20.glVertexAttribPointer(colorHandle, 3, GLES20.GL_FLOAT, false, 24, vertices)
        GLES20.glDrawArrays(primitive, 0, count)
        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glDisableVertexAttribArray(colorHandle)
    }

    private fun uploadObject() {
        val values = data
        objectVertexCount = values.size / 6
        objectBuffer = toBuffer(values)
        if (values.isNotEmpty()) {
            val min = floatArrayOf(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
            val max = floatArrayOf(Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY)
            var index = 0
            while (index + 5 < values.size) {
                for (axis in 0..2) {
                    min[axis] = minOf(min[axis], values[index + axis])
                    max[axis] = maxOf(max[axis], values[index + axis])
                }
                index += 6
            }
            framedCenterX = (min[0] + max[0]) * 0.5f
            framedCenterY = (min[1] + max[1]) * 0.5f
            framedCenterZ = (min[2] + max[2]) * 0.5f
            sceneCenterX = framedCenterX
            sceneCenterY = framedCenterY
            sceneCenterZ = framedCenterZ
            val extent = maxOf(max[0] - min[0], max[1] - min[1], max[2] - min[2])
            framedZoom = (extent * 1.8f + 2.5f).coerceIn(1.5f, 12f)
            zoom = framedZoom
        }
    }

    private fun uploadGrid() {
        val values = ArrayList<Float>()
        val extent = 5
        for (i in -extent..extent) {
            val p = i.toFloat()
            val color = if (i == 0) floatArrayOf(0.30f, 0.42f, 0.48f) else floatArrayOf(0.15f, 0.21f, 0.25f)
            addLine(values, floatArrayOf(-extent.toFloat(), -0.54f, p), floatArrayOf(extent.toFloat(), -0.54f, p), color)
            addLine(values, floatArrayOf(p, -0.54f, -extent.toFloat()), floatArrayOf(p, -0.54f, extent.toFloat()), color)
        }
        addLine(values, floatArrayOf(-5f, -0.535f, 0f), floatArrayOf(5f, -0.535f, 0f), floatArrayOf(0.62f, 0.20f, 0.20f))
        addLine(values, floatArrayOf(0f, -0.535f, -5f), floatArrayOf(0f, -0.535f, 5f), floatArrayOf(0.20f, 0.42f, 0.72f))
        gridVertexCount = values.size / 6
        gridBuffer = toBuffer(values.toFloatArray())
    }

    private fun addLine(target: MutableList<Float>, a: FloatArray, b: FloatArray, color: FloatArray) {
        for (point in listOf(a, b)) {
            target.add(point[0]); target.add(point[1]); target.add(point[2])
            target.add(color[0]); target.add(color[1]); target.add(color[2])
        }
    }

    private fun toBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply { put(values); position(0) }

    private fun linkProgram(vertexSource: String, fragmentSource: String): Int {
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
