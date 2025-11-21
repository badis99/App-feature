package com.example.myapplication

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * Simplified 2D top-down visualization showing detected objects.
 * Tesla-style minimalist display as a starting point before full 3D OpenGL.
 */
class Simple3DView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val bgPaint = Paint().apply {
        color = Color.rgb(18, 18, 18)
        style = Paint.Style.FILL
    }

    private val carPaint = Paint().apply {
        color = Color.rgb(255, 255, 255)
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val pedestrianPaint = Paint().apply {
        color = Color.rgb(100, 200, 255)
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val speedBumpPaint = Paint().apply {
        color = Color.rgb(255, 200, 50)
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val lanePaint = Paint().apply {
        color = Color.rgb(80, 80, 80)
        style = Paint.Style.STROKE
        strokeWidth = 2f
        isAntiAlias = true
    }

    private val egoCarPaint = Paint().apply {
        color = Color.rgb(0, 255, 100)
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    data class ObjectMarker(
        val label: String,
        val distance: Float,  // meters
        val lateralOffset: Float,  // -1 (left) to +1 (right)
        val lane: PlanarDistanceEstimator.LanePosition
    )

    private var objects = listOf<ObjectMarker>()

    fun updateObjects(newObjects: List<ObjectMarker>) {
        objects = newObjects
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()

        // Background
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Draw lane lines (3 lanes)
        val laneWidth = w / 3f
        for (i in 1..2) {
            val x = i * laneWidth
            canvas.drawLine(x, 0f, x, h, lanePaint)
        }

        // Draw ego vehicle at bottom center
        val egoSize = 30f
        val egoX = w / 2f
        val egoY = h - 40f
        canvas.drawRect(
            egoX - egoSize / 2f,
            egoY - egoSize,
            egoX + egoSize / 2f,
            egoY,
            egoCarPaint
        )

        // Draw detected objects
        // Map distance (0-50m) to Y position (h to 0)
        val maxDist = 50f
        for (obj in objects) {
            val distY = h * (1f - (obj.distance / maxDist).coerceIn(0f, 1f))
            val lateralX = w / 2f + (obj.lateralOffset * w * 0.4f)

            val size = when {
                obj.label.contains("car", ignoreCase = true) -> 25f
                obj.label.contains("person", ignoreCase = true) || 
                obj.label.contains("pedestrian", ignoreCase = true) -> 15f
                obj.label.contains("bump", ignoreCase = true) -> 40f
                else -> 20f
            }

            val paint = when {
                obj.label.contains("car", ignoreCase = true) -> carPaint
                obj.label.contains("person", ignoreCase = true) ||
                obj.label.contains("pedestrian", ignoreCase = true) -> pedestrianPaint
                obj.label.contains("bump", ignoreCase = true) -> speedBumpPaint
                else -> carPaint
            }

            canvas.drawCircle(lateralX, distY, size / 2f, paint)
        }
    }
}
