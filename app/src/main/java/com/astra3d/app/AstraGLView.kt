package com.astra3d.app

import android.content.Context
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import kotlin.math.sqrt

class AstraGLView(context: Context, initialVertices: FloatArray) : GLSurfaceView(context) {
    private val astraRenderer = AstraRenderer(initialVertices)
    @Volatile private var submittedVertices = initialVertices
    @Volatile private var submittedTint = floatArrayOf(1f, 1f, 1f)
    @Volatile private var submittedAutoRotate = false
    private var previousX = 0f
    private var previousY = 0f
    private var previousPinchDistance = 0f
    private var previousCentroidX = 0f
    private var previousCentroidY = 0f

    init {
        setEGLContextClientVersion(2)
        setRenderer(astraRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        preserveEGLContextOnPause = true
    }

    fun setVertices(vertices: FloatArray) {
        if (submittedVertices === vertices) return
        submittedVertices = vertices
        queueEvent { astraRenderer.setVertices(vertices) }
    }

    fun setTint(red: Float, green: Float, blue: Float) {
        val next = floatArrayOf(red, green, blue)
        if (submittedTint.contentEquals(next)) return
        submittedTint = next
        queueEvent { astraRenderer.setTint(red, green, blue) }
    }

    fun setAutoRotate(enabled: Boolean) {
        if (submittedAutoRotate == enabled) return
        submittedAutoRotate = enabled
        queueEvent { astraRenderer.setAutoRotate(enabled) }
    }

    fun resetView() {
        astraRenderer.resetView()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                previousX = event.x
                previousY = event.y
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                previousPinchDistance = pointerDistance(event)
                previousCentroidX = (event.getX(0) + event.getX(1)) * 0.5f
                previousCentroidY = (event.getY(0) + event.getY(1)) * 0.5f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val currentDistance = pointerDistance(event)
                    val centroidX = (event.getX(0) + event.getX(1)) * 0.5f
                    val centroidY = (event.getY(0) + event.getY(1)) * 0.5f
                    if (previousPinchDistance > 0f && currentDistance > 1f) {
                        astraRenderer.zoomBy(previousPinchDistance / currentDistance)
                    }
                    astraRenderer.panBy(centroidX - previousCentroidX, centroidY - previousCentroidY)
                    previousPinchDistance = currentDistance
                    previousCentroidX = centroidX
                    previousCentroidY = centroidY
                } else {
                    astraRenderer.orbitBy((event.x - previousX) * 0.6f, (event.y - previousY) * 0.6f)
                }
                previousX = event.x
                previousY = event.y
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                previousPinchDistance = 0f
                previousCentroidX = 0f
                previousCentroidY = 0f
                val remainingIndex = if (event.actionIndex == 0) 1 else 0
                if (remainingIndex < event.pointerCount) {
                    previousX = event.getX(remainingIndex)
                    previousY = event.getY(remainingIndex)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                previousPinchDistance = 0f
                previousCentroidX = 0f
                previousCentroidY = 0f
                return true
            }
        }
        return true
    }

    private fun pointerDistance(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return sqrt(dx * dx + dy * dy).toFloat()
    }
}
