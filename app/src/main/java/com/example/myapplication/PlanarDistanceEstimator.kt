package com.example.myapplication

import android.content.Context
import android.graphics.RectF
import android.util.Log
import kotlin.math.*

/**
 * Estimates ground-plane distance using perspective geometry.
 * Assumptions:
 *  - Ground is a horizontal plane (Y = 0 in world coordinates).
 *  - Camera extrinsics simplified to height (h) and pitch (tilt downward around X axis).
 *  - Camera optical axis points along +Z in its local coordinates.
 *  - Image coordinates origin at top-left; principal point (cx, cy).
 *
 * World frame definition used here:
 *  X: right, Y: up, Z: forward.
 * Camera is located at (0, h, 0) and pitched downward by pitchDeg around X.
 */
object PlanarDistanceEstimator {
    // Intrinsics (set these from actual calibration):
    @Volatile var fx: Float = 1500f
    @Volatile var fy: Float = 1500f
    @Volatile var cx: Float = 320f
    @Volatile var cy: Float = 240f

    // Extrinsics (simplified): camera height above ground (meters) and pitch angle (degrees, downward positive)
    @Volatile var cameraHeightM: Float = 1.4f
    @Volatile var pitchDeg: Float = 10f

    // Optional global scale after empirical calibration
    @Volatile var calibrationScale: Float = 1.0f
    
    // Final distance scale factor (apply to all distance outputs)
    @Volatile var distanceScaleFactor: Float = 0.5f  // Multiply final distances by this

    // Additional per-class multiplicative scales (fine tuning after global calibration)
    private val perClassScale = mutableMapOf<String, Float>()

    // Vehicle ground contact vertical offset fraction (portion of box height added below box.bottom)
    // Helps when detector draws box above wheels causing overestimation.
    @Volatile var vehicleContactOffsetFraction: Float = 0.08f

    // Optional regression mapping: distance = A * (1 / (v - cy)) + B
    @Volatile private var regA: Float? = null
    @Volatile private var regB: Float? = null
    @Volatile private var minRowForModel: Float = 0f
    @Volatile private var samplesCount: Int = 0

    // Nominal object heights (meters) used for size-prior distance estimate
    private val nominalHeightsM = mutableMapOf(
        "car" to 1.5f,
        "truck" to 3.0f,
        "bus" to 3.2f,
        "motorcycle" to 1.2f,
        "bicycle" to 1.4f,
        "person" to 1.7f
    )

    fun setNominalHeight(label: String, heightM: Float) {
        nominalHeightsM[label.lowercase()] = heightM
    }

    // Optional debug flag
    @Volatile var debugEnabled: Boolean = false

    // Lane position estimation parameters
    @Volatile var centerLaneWidthRatio: Float = 0.35f  // Center 35% of frame width is "center lane"
    @Volatile var squarenessThreshold: Float = 0.15f   // Aspect ratio tolerance for "square" (1.0 ± 0.15)
    @Volatile var minBoxWidthForLaneDetection: Float = 80f  // Minimum box width (pixels) for reliable estimation

    enum class LanePosition {
        CENTER,      // Car directly in front, centered
        LEFT_SIDE,   // Car in left lane
        RIGHT_SIDE,  // Car in right lane
        UNKNOWN      // Cannot determine (box too small, unclear position)
    }

    data class DistanceComponents(
        val geom: Float?,
        val regression: Float?,
        val bboxPrior: Float?,
        val simple: Float?,
        val fused: Float?
    )
    
    data class LanePositionResult(
        val position: LanePosition,
        val lateralOffset: Float,        // Horizontal offset from center (-1.0 to 1.0)
        val aspectRatio: Float,          // Width/Height ratio of bounding box
        val isSquarish: Boolean,         // True if aspect ratio ≈ 1.0
        val relativeSize: Float,         // Box size relative to frame
        val confidence: Float            // Confidence in lane position (0-1)
    )

    /**
     * Estimates lane position based on bounding box shape, size, and position.
     * 
     * Logic:
     * - Square-ish box (aspect ratio ≈ 1.0) + centered horizontally → CENTER lane
     * - Wide/horizontal box → side view, likely in adjacent lane
     * - Box positioned left/right of center → LEFT_SIDE / RIGHT_SIDE
     * - Larger boxes closer to camera are more reliable
     * 
     * @param box Detection bounding box
     * @param frameWidth Image frame width
     * @param frameHeight Image frame height
     * @param distanceM Optional estimated distance (helps with size normalization)
     * @return LanePositionResult with position estimate and confidence
     */
    fun estimateLanePosition(
        box: RectF,
        frameWidth: Int,
        frameHeight: Int,
        distanceM: Float? = null
    ): LanePositionResult {
        val boxWidth = box.width()
        val boxHeight = box.height()
        val centerX = (box.left + box.right) / 2f
        val centerY = (box.top + box.bottom) / 2f
        
        // Calculate aspect ratio (width/height)
        val aspectRatio = if (boxHeight > 0f) boxWidth / boxHeight else 0f
        
        // Check if box is square-ish (aspect ratio close to 1.0)
        val isSquarish = abs(aspectRatio - 1.0f) <= squarenessThreshold
        
        // Calculate lateral offset from frame center (-1.0 = far left, 0.0 = center, 1.0 = far right)
        val frameCenterX = frameWidth / 2f
        val lateralOffset = (centerX - frameCenterX) / frameCenterX
        
        // Calculate relative size (box area / frame area)
        val boxArea = boxWidth * boxHeight
        val frameArea = frameWidth * frameHeight
        val relativeSize = boxArea / frameArea
        
        // Determine if box center is in "center lane" region
        val centerLaneLeft = frameCenterX - (frameWidth * centerLaneWidthRatio / 2f)
        val centerLaneRight = frameCenterX + (frameWidth * centerLaneWidthRatio / 2f)
        val isInCenterRegion = centerX >= centerLaneLeft && centerX <= centerLaneRight
        
        // Size-based reliability: larger boxes are more reliable
        val sizeConfidence = min(1.0f, sqrt(relativeSize) * 3f).coerceIn(0f, 1f)
        
        // Width-based reliability: boxes wider than threshold are more reliable
        val widthConfidence = if (boxWidth >= minBoxWidthForLaneDetection) {
            1.0f
        } else {
            (boxWidth / minBoxWidthForLaneDetection).coerceIn(0f, 1f)
        }
        
        // Distance-based confidence: closer objects more reliable (if distance available)
        val distanceConfidence = if (distanceM != null && distanceM > 0f) {
            // Confidence decreases with distance: high for <10m, lower beyond
            (1.0f - (distanceM / 50f).coerceIn(0f, 1f)).coerceIn(0.3f, 1f)
        } else {
            0.7f  // Default moderate confidence
        }
        
        // Combined confidence
        val baseConfidence = (sizeConfidence + widthConfidence + distanceConfidence) / 3f
        
        // Determine lane position using multiple heuristics
        val position: LanePosition
        val finalConfidence: Float
        
        when {
            // Case 1: Square-ish box + centered → Likely CENTER lane (rear view)
            isSquarish && isInCenterRegion -> {
                position = LanePosition.CENTER
                finalConfidence = baseConfidence * 0.95f  // High confidence for square + centered
            }
            
            // Case 2: Square-ish box but off-center → Side lane (still rear view)
            isSquarish && !isInCenterRegion -> {
                position = if (lateralOffset < 0f) LanePosition.LEFT_SIDE else LanePosition.RIGHT_SIDE
                finalConfidence = baseConfidence * 0.85f  // Good confidence
            }
            
            // Case 3: Wide box (side view) + position determines lane
            aspectRatio > 1.0f + squarenessThreshold -> {
                position = when {
                    isInCenterRegion -> LanePosition.CENTER  // Wide but centered might be close
                    lateralOffset < -0.3f -> LanePosition.LEFT_SIDE
                    lateralOffset > 0.3f -> LanePosition.RIGHT_SIDE
                    else -> LanePosition.CENTER  // Borderline, assume center
                }
                finalConfidence = baseConfidence * 0.7f  // Lower confidence for side view
            }
            
            // Case 4: Tall box (front/rear view from angle)
            aspectRatio < 1.0f - squarenessThreshold -> {
                position = when {
                    isInCenterRegion -> LanePosition.CENTER
                    lateralOffset < 0f -> LanePosition.LEFT_SIDE
                    else -> LanePosition.RIGHT_SIDE
                }
                finalConfidence = baseConfidence * 0.75f
            }
            
            // Case 5: Box too small or unclear - use position only
            boxWidth < minBoxWidthForLaneDetection -> {
                position = when {
                    abs(lateralOffset) < 0.2f -> LanePosition.CENTER
                    lateralOffset < 0f -> LanePosition.LEFT_SIDE
                    lateralOffset > 0f -> LanePosition.RIGHT_SIDE
                    else -> LanePosition.UNKNOWN
                }
                finalConfidence = baseConfidence * 0.4f  // Low confidence
            }
            
            // Case 6: Default - use lateral position
            else -> {
                position = when {
                    isInCenterRegion -> LanePosition.CENTER
                    lateralOffset < 0f -> LanePosition.LEFT_SIDE
                    else -> LanePosition.RIGHT_SIDE
                }
                finalConfidence = baseConfidence * 0.6f
            }
        }
        
        if (debugEnabled) {
            Log.d("LanePosition", "Box: w=${boxWidth.toInt()} h=${boxHeight.toInt()} " +
                "AR=${String.format("%.2f", aspectRatio)} " +
                "offset=${String.format("%.2f", lateralOffset)} " +
                "square=$isSquarish center=$isInCenterRegion → $position (conf=${String.format("%.2f", finalConfidence)})")
        }
        
        return LanePositionResult(
            position = position,
            lateralOffset = lateralOffset,
            aspectRatio = aspectRatio,
            isSquarish = isSquarish,
            relativeSize = relativeSize,
            confidence = finalConfidence.coerceIn(0f, 1f)
        )
    }

    fun loadRowCalibration(context: Context, assetName: String = "row_calibration.csv") {
        try {
            context.assets.open(assetName).use { stream ->
                val text = stream.bufferedReader().readText()
                val samples = text.split('\n').mapNotNull { line ->
                    val parts = line.trim().split(',', ';')
                    if (parts.size < 2) return@mapNotNull null
                    val v = parts[0].toFloatOrNull() ?: return@mapNotNull null
                    val d = parts[1].toFloatOrNull() ?: return@mapNotNull null
                    v to d
                }
                calibrateRowMapping(samples)
                if (debugEnabled) Log.i("PlanarDistanceEstimator", "Loaded calibration samples=${samples.size}")
            }
        } catch (e: Exception) {
            if (debugEnabled) Log.w("PlanarDistanceEstimator", "No calibration file: ${e.message}")
        }
    }

    /**
     * Provide calibration samples: each pair (bottomPixelRow, knownDistanceMeters).
     * Performs linear regression on x = 1/(v - cy) to fit d = A*x + B.
     */
    @Synchronized
    fun calibrateRowMapping(samples: List<Pair<Float, Float>>) {
        val filtered = samples.filter { (v, d) -> d > 0f && (v - cy).absoluteValue > 1f }
        if (filtered.size < 3) return
        var sumX = 0.0
        var sumY = 0.0
        var sumXX = 0.0
        var sumXY = 0.0
        filtered.forEach { (v, d) ->
            val x = 1.0 / (v - cy)
            sumX += x
            sumY += d
            sumXX += x * x
            sumXY += x * d
        }
        val n = filtered.size.toDouble()
        val denom = (n * sumXX - sumX * sumX)
        if (denom == 0.0) return
        val a = ((n * sumXY - sumX * sumY) / denom).toFloat()
        val b = ((sumY - a * sumX) / n).toFloat()
        regA = a
        regB = b
        samplesCount = filtered.size
        // Track min usable row (to avoid extrapolation above horizon)
        minRowForModel = filtered.minOf { it.first }
    }

    /**
     * Estimate using regression model if available. Returns null if model not ready.
     */
    fun estimateFromRowModel(bottomRow: Float): Float? {
        val a = regA ?: return null
        val b = regB ?: return null
        if (bottomRow < minRowForModel - 4f) return null
        val denom = (bottomRow - cy)
        if (denom.absoluteValue < 1f) return null
        val x = 1f / denom
        val d = a * x + b
        return if (d.isFinite() && d > 0f) d * calibrationScale * distanceScaleFactor else null
    }

    /**
     * Distance from bounding box height using nominal class height prior.
     * d ≈ (fy * H_nominal) / h_pix
     */
    fun estimateFromBoxHeight(box: RectF, rawLabel: String?): Float? {
        val key = rawLabel?.substringBefore(' ')?.lowercase() ?: return null
        val H = nominalHeightsM[key] ?: return null
        val hPix = (box.bottom - box.top)
        if (hPix <= 6f) return null
        val d = (fy * H) / hPix
        return if (d.isFinite() && d > 0f) d * calibrationScale * distanceScaleFactor else null
    }

    /**
     * Simple bottom refinement: scans last N pixels of box for strongest vertical gradient row.
     * Provide an IntArray of ARGB pixels for the frame (row-major) and frame width.
     */
    fun refineBottom(box: RectF, pixels: IntArray?, frameW: Int, frameH: Int, searchPx: Int = 24): Float {
        if (pixels == null) return box.bottom
        val yStart = (box.bottom - searchPx).coerceAtLeast(box.top)
        val yEnd = box.bottom.coerceAtMost(frameH - 1f)
        val x1 = box.left.coerceIn(0f, frameW - 1f)
        val x2 = box.right.coerceIn(0f, frameW - 1f)
        val xi1 = x1.toInt()
        val xi2 = x2.toInt()
        var bestRow = box.bottom
        var bestScore = -1f
        for (yy in yStart.toInt()..yEnd.toInt()) {
            var gradSum = 0f
            var count = 0
            val rowOffset = yy * frameW
            val prevOffset = (yy - 1).coerceAtLeast(0) * frameW
            for (xx in xi1..xi2) {
                val c = pixels[rowOffset + xx]
                val p = pixels[prevOffset + xx]
                val cr = (c shr 16) and 0xFF; val pr = (p shr 16) and 0xFF
                val cg = (c shr 8) and 0xFF; val pg = (p shr 8) and 0xFF
                val cb = c and 0xFF; val pb = p and 0xFF
                val diff = ((cr - pr).absoluteValue + (cg - pg).absoluteValue + (cb - pb).absoluteValue) / 3f
                gradSum += diff
                count++
            }
            if (count > 0) {
                val score = gradSum / count
                if (score > bestScore) {
                    bestScore = score
                    bestRow = yy.toFloat()
                }
            }
        }
        return bestRow
    }

    /**
     * Configure intrinsics.
     */
    fun setIntrinsics(fx: Float, fy: Float, cx: Float, cy: Float) {
        this.fx = fx; this.fy = fy; this.cx = cx; this.cy = cy
    }

    /**
     * Configure simplified extrinsics.
     */
    fun setExtrinsics(cameraHeightM: Float, pitchDeg: Float) {
        this.cameraHeightM = cameraHeightM; this.pitchDeg = pitchDeg
    }

    /**
     * Calibrate scale using a known object on ground at known distance.
     */
    fun calibrateScale(knownDistanceM: Float, measuredDistanceM: Float) {
        if (measuredDistanceM > 0f) calibrationScale = knownDistanceM / measuredDistanceM
    }

    fun calibrateClassScale(classLabel: String, knownDistanceM: Float, measuredDistanceM: Float) {
        if (measuredDistanceM > 0f) perClassScale[classLabel.lowercase()] = knownDistanceM / measuredDistanceM
    }

    /**
     * Estimate distance along ground plane (horizontal) from camera to the ground projection
     * of the bottom-center of the detection box.
     * Returns null if ray does not intersect ground in front of camera.
     */
    fun estimateGroundDistance(box: RectF, rawLabel: String? = null, frameHeight: Int? = null, refinedBottom: Float? = null): Float? {
        val key = rawLabel?.substringBefore(' ')?.lowercase()
        val u = (box.left + box.right) * 0.5f
        var v = refinedBottom ?: box.bottom // initial / refined bottom pixel
        if (key != null && key in listOf("car", "truck", "motorcycle", "bicycle")) {
            val h = box.bottom - box.top
            v += h * vehicleContactOffsetFraction
            if (frameHeight != null) v = min(v, frameHeight - 1f)
        }

        val xNorm = (u - cx) / fx
        val yNorm = (v - cy) / fy

        // Ray direction in camera coordinates (not normalized yet):
        val dirCam = floatArrayOf(xNorm, yNorm, 1f)
        // Normalize direction vector
        val len = sqrt(dirCam[0]*dirCam[0] + dirCam[1]*dirCam[1] + dirCam[2]*dirCam[2])
        dirCam[0] /= len; dirCam[1] /= len; dirCam[2] /= len

        // Apply pitch rotation around X axis (downward positive)
        val pitchRad = Math.toRadians(pitchDeg.toDouble())
        val cosP = cos(pitchRad).toFloat()
        val sinP = sin(pitchRad).toFloat()
        // Rotation matrix R_x(pitch):
        val dirWorldY = cosP * dirCam[1] - sinP * dirCam[2]
        val dirWorldZ = sinP * dirCam[1] + cosP * dirCam[2]
        val dirWorldX = dirCam[0]

        // Camera position in world coordinates
        val camY = cameraHeightM

        // Ray: P = C + t * d. Ground plane: Y = 0.
        // Solve camY + t * dirWorldY = 0 => t = -camY / dirWorldY
        val t = -camY / dirWorldY
        if (t <= 0f || !t.isFinite()) return null // intersects behind or invalid

        val groundX = dirWorldX * t
        val groundZ = dirWorldZ * t

        // Horizontal distance on ground plane
        val baseDistance = sqrt(groundX*groundX + groundZ*groundZ) * calibrationScale * distanceScaleFactor
        val classScale = if (key != null) perClassScale[key] ?: 1f else 1f
        val distance = baseDistance * classScale
        if (!(distance.isFinite() && distance > 0f)) return null
        val candidates = mutableListOf<Float>()
        // Geometric and regression-blended estimate
        val reg = estimateFromRowModel(v)
        candidates.add(if (reg != null) (distance + reg) * 0.5f else distance)
        // Size-prior estimate from bbox height
        estimateFromBoxHeight(box, rawLabel)?.let { candidates.add(it) }
        // Simple pixel-row formula (robust baseline)
        val denom = (v - cy)
        if (denom.absoluteValue > 1f) {
            val simple = (cameraHeightM * fy) / denom.absoluteValue * distanceScaleFactor
            if (simple.isFinite() && simple > 0f) candidates.add(simple)
        }
        return when (candidates.size) {
            0 -> null
            1 -> candidates[0]
            else -> {
                candidates.sort()
                candidates[candidates.size / 2]
            }
        }
    }

    fun distanceComponents(box: RectF, rawLabel: String?, frameHeight: Int?, refinedBottom: Float?): DistanceComponents {
        val key = rawLabel?.substringBefore(' ')?.lowercase()
        val u = (box.left + box.right) * 0.5f
        var v = refinedBottom ?: box.bottom
        if (key != null && key in listOf("car", "truck", "motorcycle", "bicycle")) {
            val h = box.bottom - box.top
            v += h * vehicleContactOffsetFraction
            if (frameHeight != null) v = min(v, frameHeight - 1f)
        }
        val xNorm = (u - cx) / fx
        val yNorm = (v - cy) / fy
        val dirCam = floatArrayOf(xNorm, yNorm, 1f)
        val len = sqrt(dirCam[0]*dirCam[0] + dirCam[1]*dirCam[1] + dirCam[2]*dirCam[2])
        dirCam[0] /= len; dirCam[1] /= len; dirCam[2] /= len
        val pitchRad = Math.toRadians(pitchDeg.toDouble())
        val cosP = cos(pitchRad).toFloat()
        val sinP = sin(pitchRad).toFloat()
        val dirWorldY = cosP * dirCam[1] - sinP * dirCam[2]
        val dirWorldZ = sinP * dirCam[1] + cosP * dirCam[2]
        val dirWorldX = dirCam[0]
        val t = -cameraHeightM / dirWorldY
        val geom = if (t > 0f && t.isFinite()) {
            val gx = dirWorldX * t
            val gz = dirWorldZ * t
            sqrt(gx*gx + gz*gz) * calibrationScale * distanceScaleFactor
        } else null
        val reg = estimateFromRowModel(v)
        val bbox = estimateFromBoxHeight(box, rawLabel)
        val denom = (v - cy)
        val simple = if (denom.absoluteValue > 1f) (cameraHeightM * fy) / denom.absoluteValue * distanceScaleFactor else null
        val fused = estimateGroundDistance(box, rawLabel, frameHeight, refinedBottom)
        return DistanceComponents(geom, reg, bbox, simple, fused)
    }
}
