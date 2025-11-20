package com.example.myapplication

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View

data class Detection(val box: RectF, val label: String, val score: Float)

class OverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val boxes = mutableListOf<Detection>()
    private var srcW: Int = 0
    private var srcH: Int = 0
    
    // Distance calculation results
    private var distanceResult: DistanceCalculation.DistanceResult? = null
    var showDistanceLines: Boolean = true

    private val boxPaint = Paint().apply {
        color = Color.GREEN
        style = Paint.Style.STROKE
        strokeWidth = 6f
        isAntiAlias = true
    }
    
    private val distanceLinePaint = Paint().apply {
        color = Color.YELLOW
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
        pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
    }
    
    private val distanceTextPaint = Paint().apply {
        color = Color.YELLOW
        textSize = 28f
        isAntiAlias = true
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    
    private val distanceBgPaint = Paint().apply {
        color = 0xCC000000.toInt()
        style = Paint.Style.FILL
    }
    
    private val laneIndicatorPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 8f
        isAntiAlias = true
    }
    
    private val laneTextPaint = Paint().apply {
        color = Color.WHITE
        textSize = 24f
        isAntiAlias = true
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    
    // Lane position data for each detection
    private val lanePositions = mutableMapOf<Int, PlanarDistanceEstimator.LanePositionResult>()
    
    fun updateLanePositions(positions: Map<Int, PlanarDistanceEstimator.LanePositionResult>) {
        lanePositions.clear()
        lanePositions.putAll(positions)
    }
    
        private fun colorFor(label: String): Int {
            return when (label.lowercase()) {
                "car" -> Color.GREEN
                "person" -> Color.CYAN
                "bicycle" -> Color.YELLOW
                "motorcycle" -> Color.rgb(255, 165, 0) // orange
                "truck" -> Color.RED
                "speed_bump", "speed bump" -> Color.BLUE
                "cat" -> Color.MAGENTA
                else -> {
                    val h = (label.hashCode() and 0xFFFF) % 360
                    Color.HSVToColor(floatArrayOf(h.toFloat(), 0.65f, 0.95f))
                }
            }
        }
        
        private fun colorForLane(position: PlanarDistanceEstimator.LanePosition): Int {
            return when (position) {
                PlanarDistanceEstimator.LanePosition.CENTER -> Color.rgb(0, 255, 0)      // Bright green
                PlanarDistanceEstimator.LanePosition.LEFT_SIDE -> Color.rgb(255, 200, 0)  // Orange-yellow
                PlanarDistanceEstimator.LanePosition.RIGHT_SIDE -> Color.rgb(0, 200, 255) // Cyan
                PlanarDistanceEstimator.LanePosition.UNKNOWN -> Color.GRAY
            }
        }
    private val textPaint = Paint().apply {
        color = Color.WHITE
        textSize = 32f
        isAntiAlias = true
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val textBgPaint = Paint().apply {
        color = 0x80000000.toInt()
        style = Paint.Style.FILL
    }

    fun updateDetections(newDetections: List<Detection>, sourceWidth: Int, sourceHeight: Int) {
        boxes.clear()
        boxes.addAll(newDetections)
        srcW = sourceWidth
        srcH = sourceHeight
        postInvalidateOnAnimation()
    }
    
    fun updateDetectionsWithDistance(
        newDetections: List<Detection>,
        sourceWidth: Int,
        sourceHeight: Int,
        distResult: DistanceCalculation.DistanceResult?
    ) {
        boxes.clear()
        boxes.addAll(newDetections)
        srcW = sourceWidth
        srcH = sourceHeight
        distanceResult = distResult
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (srcW == 0 || srcH == 0) return

        val scaleX = width.toFloat() / srcW
        val scaleY = height.toFloat() / srcH
        val scale = minOf(scaleX, scaleY)
        val dx = (width - srcW * scale) / 2f
        val dy = (height - srcH * scale) / 2f

        // Draw distance lines first (so they appear behind boxes)
        if (showDistanceLines && distanceResult != null) {
            drawDistanceLines(canvas, scale, dx, dy)
        }

        val placedLabels = mutableListOf<RectF>()
        boxes.forEachIndexed { index, det ->
            val rect = RectF(
                det.box.left * scale + dx,
                det.box.top * scale + dy,
                det.box.right * scale + dx,
                det.box.bottom * scale + dy
            )
            
            // Get lane position if available for this car
            val laneInfo = lanePositions[index]
            val isVehicle = det.label.lowercase().let { 
                it.contains("car") || it.contains("truck") || it.contains("bus") 
            }
            
            // Draw box with lane-aware coloring for vehicles
            if (isVehicle && laneInfo != null && laneInfo.confidence > 0.5f) {
                boxPaint.color = colorForLane(laneInfo.position)
                boxPaint.strokeWidth = 8f  // Thicker for lane indication
            } else {
                boxPaint.color = colorFor(det.label)
                boxPaint.strokeWidth = 6f
            }
            canvas.drawRect(rect, boxPaint)
            
            // Draw lane indicator bar at bottom of box for vehicles
            if (isVehicle && laneInfo != null && laneInfo.confidence > 0.4f) {
                laneIndicatorPaint.color = colorForLane(laneInfo.position)
                laneIndicatorPaint.alpha = (laneInfo.confidence * 255).toInt()
                val barY = rect.bottom - 4f
                canvas.drawLine(rect.left, barY, rect.right, barY, laneIndicatorPaint)
            }

            // Add lane position to label for vehicles
            val laneEmoji = if (isVehicle && laneInfo != null && laneInfo.confidence > 0.5f) {
                when (laneInfo.position) {
                    PlanarDistanceEstimator.LanePosition.CENTER -> " [C]"
                    PlanarDistanceEstimator.LanePosition.LEFT_SIDE -> " [L]"
                    PlanarDistanceEstimator.LanePosition.RIGHT_SIDE -> " [R]"
                    else -> ""
                }
            } else ""
            
            val label = "${det.label} ${(det.score * 100).toInt()}%$laneEmoji"
            val pad = 6f
            val textW = textPaint.measureText(label)
            val textH = textPaint.fontMetrics.run { bottom - top }

            // Initial attempt: place at top-left of the box
            var bgRect = RectF(
                rect.left,
                rect.top - textH - 2 * pad,
                rect.left + textW + 2 * pad,
                rect.top
            )

            // If above goes out of view, place inside the box
            if (bgRect.top < 0) {
                bgRect.offsetTo(bgRect.left, rect.top + 2)
                bgRect.bottom = bgRect.top + textH + 2 * pad
            }

            // Avoid overlapping previous labels by shifting down, then try above if needed
            fun intersectsAny(r: RectF) = placedLabels.any { RectF.intersects(it, r) }

            var attempts = 0
            val maxAttempts = 10
            while (intersectsAny(bgRect) && attempts < maxAttempts) {
                bgRect.offset(0f, textH + 2 * pad)
                if (bgRect.bottom > rect.bottom) {
                    // try placing above the top edge
                    bgRect.offsetTo(bgRect.left, rect.top - textH - 2 * pad)
                }
                attempts++
            }

            placedLabels.add(bgRect)
            canvas.drawRoundRect(bgRect, 8f, 8f, textBgPaint)
            canvas.drawText(label, bgRect.left + pad, bgRect.bottom - pad, textPaint)
        }
    }
    
    private fun drawDistanceLines(canvas: Canvas, scale: Float, dx: Float, dy: Float) {
        val result = distanceResult ?: return
        
        result.distancePairs.forEach { pair ->
            // Get centroids of both detections
            val c1 = pair.detection1.centroid
            val c2 = pair.detection2.centroid
            
            // Transform to screen coordinates
            val x1 = c1.x * scale + dx
            val y1 = c1.y * scale + dy
            val x2 = c2.x * scale + dx
            val y2 = c2.y * scale + dy
            
            // Draw line between centroids
            canvas.drawLine(x1, y1, x2, y2, distanceLinePaint)
            
            // Draw small circles at endpoints
            val circlePaint = Paint(distanceLinePaint).apply {
                style = Paint.Style.FILL
                pathEffect = null
            }
            canvas.drawCircle(x1, y1, 8f, circlePaint)
            canvas.drawCircle(x2, y2, 8f, circlePaint)
            
            // Draw distance text at midpoint
            val midX = (x1 + x2) / 2f
            val midY = (y1 + y2) / 2f
            
            val distText = when {
                pair.realWorldDistanceM != null -> {
                    val distM = pair.realWorldDistanceM
                    when {
                        distM < 1f -> "${(distM * 100).toInt()}cm"
                        distM < 10f -> String.format("%.1fm", distM)
                        else -> "${distM.toInt()}m"
                    }
                }
                else -> "${pair.pixelDistance.toInt()}px"
            }
            
            // Draw text background
            val textWidth = distanceTextPaint.measureText(distText)
            val textHeight = distanceTextPaint.fontMetrics.let { it.descent - it.ascent }
            val bgPad = 8f
            val bgRect = RectF(
                midX - textWidth / 2 - bgPad,
                midY - textHeight / 2 - bgPad,
                midX + textWidth / 2 + bgPad,
                midY + textHeight / 2 + bgPad
            )
            canvas.drawRoundRect(bgRect, 6f, 6f, distanceBgPaint)
            
            // Draw text
            val textY = midY - (distanceTextPaint.fontMetrics.ascent + distanceTextPaint.fontMetrics.descent) / 2
            canvas.drawText(distText, midX, textY, distanceTextPaint)
        }
    }
}
