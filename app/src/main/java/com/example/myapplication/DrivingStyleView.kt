package com.example.myapplication

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class DrivingStyleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paintAggressive = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF5252.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 28f
        strokeCap = Paint.Cap.ROUND
    }

    private val paintNormal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFC107.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 28f
        strokeCap = Paint.Cap.ROUND
    }

    private val paintCalm = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4CAF50.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 28f
        strokeCap = Paint.Cap.ROUND
    }

    private val paintBackground = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF252525.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 28f
    }

    private val paintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        textSize = 32f
        isFakeBoldText = true
    }

    private val paintSubText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF888888.toInt()
        textAlign = Paint.Align.CENTER
        textSize = 14f
    }

    private val rect = RectF()

    var aggressivePercent = 10f
        set(value) {
            field = value.coerceIn(0f, 100f)
            invalidate()
        }

    var normalPercent = 70f
        set(value) {
            field = value.coerceIn(0f, 100f)
            invalidate()
        }

    var calmPercent = 20f
        set(value) {
            field = value.coerceIn(0f, 100f)
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val centerX = width / 2f
        val centerY = height / 2f
        val radius = (Math.min(width, height) / 2f) - 20f

        rect.set(
            centerX - radius,
            centerY - radius,
            centerX + radius,
            centerY + radius
        )

        // Draw background circle
        canvas.drawCircle(centerX, centerY, radius, paintBackground)

        // Calculate angles (start at top, go clockwise)
        val startAngle = -90f
        val total = aggressivePercent + normalPercent + calmPercent
        
        if (total > 0f) {
            var currentAngle = startAngle

            // Draw aggressive arc
            if (aggressivePercent > 0) {
                val sweepAngle = (aggressivePercent / total) * 360f
                canvas.drawArc(rect, currentAngle, sweepAngle, false, paintAggressive)
                currentAngle += sweepAngle
            }

            // Draw normal arc
            if (normalPercent > 0) {
                val sweepAngle = (normalPercent / total) * 360f
                canvas.drawArc(rect, currentAngle, sweepAngle, false, paintNormal)
                currentAngle += sweepAngle
            }

            // Draw calm arc
            if (calmPercent > 0) {
                val sweepAngle = (calmPercent / total) * 360f
                canvas.drawArc(rect, currentAngle, sweepAngle, false, paintCalm)
            }
        }

        // Draw center text (dominant style)
        val dominant = when {
            normalPercent >= aggressivePercent && normalPercent >= calmPercent -> "NORMAL"
            calmPercent >= aggressivePercent -> "CALM"
            else -> "AGGRESSIVE"
        }
        
        canvas.drawText(dominant, centerX, centerY, paintText)
        canvas.drawText("Driving", centerX, centerY + 24f, paintSubText)
    }

    fun updateStyle(aggressive: Float, normal: Float, calm: Float) {
        aggressivePercent = aggressive
        normalPercent = normal
        calmPercent = calm
    }
}
