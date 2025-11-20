package com.example.myapplication

import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.*

/**
 * Android implementation of YOLO11-style Distance Calculation between detected objects.
 * Calculates Euclidean pixel distances between object centroids and converts to real-world
 * distance estimates when depth/distance information is available.
 *
 * Features:
 * - Pixel distance calculation between object centroids
 * - Real-world distance estimation using depth/planar distance data
 * - Distance line tracking between object pairs
 * - Configurable distance calculation modes
 */
class DistanceCalculation(
    private val distanceEstimator: PlanarDistanceEstimator? = PlanarDistanceEstimator,
    private val depthProvider: DepthDistanceProvider? = null
) {

    // Configurable parameters
    var pixelDistanceThreshold: Float = 50f  // Minimum pixel distance to consider
    var maxPairsToTrack: Int = 10            // Maximum number of object pairs to track
    var useDepthForDistance: Boolean = true  // Use depth information when available
    var showAllPairs: Boolean = false        // Show all pairs or only closest pairs

    /**
     * Represents a detection with spatial information
     */
    data class Detection(
        val box: RectF,
        val label: String,
        val confidence: Float,
        val id: Int,
        val centroid: PointF,
        val distanceM: Float? = null  // Distance from camera in meters
    ) {
        companion object {
            fun from(box: RectF, label: String, confidence: Float, id: Int, distanceM: Float? = null): Detection {
                val cx = (box.left + box.right) / 2f
                val cy = (box.top + box.bottom) / 2f
                return Detection(box, label, confidence, id, PointF(cx, cy), distanceM)
            }
        }
    }

    /**
     * Represents a distance measurement between two objects
     */
    data class DistancePair(
        val detection1: Detection,
        val detection2: Detection,
        val pixelDistance: Float,
        val realWorldDistanceM: Float?,
        val confidence: Float
    ) {
        val centerPoint: PointF
            get() = PointF(
                (detection1.centroid.x + detection2.centroid.x) / 2f,
                (detection1.centroid.y + detection2.centroid.y) / 2f
            )
    }

    /**
     * Result of distance calculation for a frame
     */
    data class DistanceResult(
        val detections: List<Detection>,
        val distancePairs: List<DistancePair>,
        val frameWidth: Int,
        val frameHeight: Int,
        val timestamp: Long = System.currentTimeMillis()
    )

    /**
     * Main processing method - calculates distances between detected objects
     * 
     * @param boxes List of bounding boxes
     * @param labels List of corresponding labels
     * @param confidences List of detection confidences
     * @param frameWidth Width of the frame
     * @param frameHeight Height of the frame
     * @param depthMap Optional depth map for real-world distance calculation
     * @return DistanceResult containing all distance measurements
     */
    fun calculate(
        boxes: List<RectF>,
        labels: List<String>,
        confidences: List<Float>,
        frameWidth: Int,
        frameHeight: Int,
        depthMap: FloatArray? = null,
        depthWidth: Int = 0,
        depthHeight: Int = 0
    ): DistanceResult {
        // Create Detection objects with distance estimates
        val detections = boxes.mapIndexed { index, box ->
            val label = labels.getOrNull(index) ?: "unknown"
            val confidence = confidences.getOrNull(index) ?: 0f
            
            // Estimate distance from camera
            val distanceM = estimateObjectDistance(
                box, label, frameHeight, depthMap, depthWidth, depthHeight
            )
            
            Detection.from(box, label, confidence, index, distanceM)
        }

        // Calculate distances between all valid pairs
        val distancePairs = calculateDistancePairs(detections, frameWidth, frameHeight)

        return DistanceResult(detections, distancePairs, frameWidth, frameHeight)
    }

    /**
     * Estimates distance from camera to object using available methods
     */
    private fun estimateObjectDistance(
        box: RectF,
        label: String,
        frameHeight: Int,
        depthMap: FloatArray?,
        depthWidth: Int,
        depthHeight: Int
    ): Float? {
        // Try depth map first if available
        if (useDepthForDistance && depthMap != null && depthWidth > 0 && depthHeight > 0) {
            val depth = sampleDepthAtBox(box, depthMap, depthWidth, depthHeight)
            if (depth != null && depth > 0f) return depth
        }

        // Fall back to planar distance estimation
        return distanceEstimator?.estimateGroundDistance(box, label, frameHeight)
    }

    /**
     * Samples depth map at object location
     */
    private fun sampleDepthAtBox(
        box: RectF,
        depthMap: FloatArray,
        depthWidth: Int,
        depthHeight: Int
    ): Float? {
        // Sample center and bottom-center of box
        val cx = ((box.left + box.right) / 2f).toInt().coerceIn(0, depthWidth - 1)
        val cy = ((box.top + box.bottom) / 2f).toInt().coerceIn(0, depthHeight - 1)
        val by = box.bottom.toInt().coerceIn(0, depthHeight - 1)

        val centerIdx = cy * depthWidth + cx
        val bottomIdx = by * depthWidth + cx

        val centerDepth = if (centerIdx < depthMap.size) depthMap[centerIdx] else null
        val bottomDepth = if (bottomIdx < depthMap.size) depthMap[bottomIdx] else null

        // Use bottom depth if available (more accurate for ground objects)
        return bottomDepth ?: centerDepth
    }

    /**
     * Calculates distance pairs between all detected objects
     */
    private fun calculateDistancePairs(
        detections: List<Detection>,
        frameWidth: Int,
        frameHeight: Int
    ): List<DistancePair> {
        if (detections.size < 2) return emptyList()

        val pairs = mutableListOf<DistancePair>()

        // Calculate distances between all pairs
        for (i in detections.indices) {
            for (j in i + 1 until detections.size) {
                val det1 = detections[i]
                val det2 = detections[j]

                // Calculate pixel distance between centroids
                val pixelDist = calculatePixelDistance(det1.centroid, det2.centroid)

                // Skip if below threshold
                if (pixelDist < pixelDistanceThreshold) continue

                // Calculate real-world distance if both objects have distance estimates
                val realWorldDist = calculateRealWorldDistance(det1, det2)

                // Calculate confidence based on detection confidences
                val pairConfidence = (det1.confidence + det2.confidence) / 2f

                pairs.add(DistancePair(det1, det2, pixelDist, realWorldDist, pairConfidence))
            }
        }

        // Sort by real-world distance (or pixel distance if not available)
        pairs.sortBy { it.realWorldDistanceM ?: it.pixelDistance }

        // Limit number of pairs if needed
        return if (showAllPairs) {
            pairs
        } else {
            pairs.take(maxPairsToTrack)
        }
    }

    /**
     * Calculates Euclidean distance between two points in pixel space
     */
    private fun calculatePixelDistance(p1: PointF, p2: PointF): Float {
        val dx = p2.x - p1.x
        val dy = p2.y - p1.y
        return sqrt(dx * dx + dy * dy)
    }

    /**
     * Estimates real-world distance between two objects using their camera distances
     * and spatial geometry.
     */
    private fun calculateRealWorldDistance(det1: Detection, det2: Detection): Float? {
        val d1 = det1.distanceM ?: return null
        val d2 = det2.distanceM ?: return null

        // If both objects are at similar distances, use simple planar approximation
        if (abs(d1 - d2) < 1.0f) {
            // Objects approximately at same depth - use planar distance
            val dx = det2.centroid.x - det1.centroid.x
            val dy = det2.centroid.y - det1.centroid.y
            
            // Convert pixel distance to meters using average distance and focal length
            val avgDistance = (d1 + d2) / 2f
            val fx = distanceEstimator?.fx ?: 1500f
            val fy = distanceEstimator?.fy ?: 1500f
            
            val realDx = (dx / fx) * avgDistance
            val realDy = (dy / fy) * avgDistance
            
            return sqrt(realDx * realDx + realDy * realDy)
        } else {
            // Objects at different depths - use 3D distance
            // Convert centroids to 3D points using camera model
            val p1_3d = unprojectPoint(det1.centroid, d1)
            val p2_3d = unprojectPoint(det2.centroid, d2)
            
            if (p1_3d != null && p2_3d != null) {
                return calculate3DDistance(p1_3d, p2_3d)
            }
        }

        return null
    }

    /**
     * Unprojects a 2D image point to 3D world coordinates given depth
     */
    private fun unprojectPoint(point: PointF, depth: Float): FloatArray? {
        val fx = distanceEstimator?.fx ?: return null
        val fy = distanceEstimator?.fy ?: return null
        val cx = distanceEstimator?.cx ?: return null
        val cy = distanceEstimator?.cy ?: return null

        val x = (point.x - cx) * depth / fx
        val y = (point.y - cy) * depth / fy
        val z = depth

        return floatArrayOf(x, y, z)
    }

    /**
     * Calculates Euclidean distance between two 3D points
     */
    private fun calculate3DDistance(p1: FloatArray, p2: FloatArray): Float {
        val dx = p2[0] - p1[0]
        val dy = p2[1] - p1[1]
        val dz = p2[2] - p1[2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /**
     * Filters distance pairs by label types
     */
    fun filterPairsByLabels(
        pairs: List<DistancePair>,
        allowedLabels: Set<String>? = null,
        excludeLabels: Set<String>? = null
    ): List<DistancePair> {
        return pairs.filter { pair ->
            val label1 = pair.detection1.label.substringBefore(' ')
            val label2 = pair.detection2.label.substringBefore(' ')

            val allowedCheck = allowedLabels?.let {
                label1 in it || label2 in it
            } ?: true

            val excludeCheck = excludeLabels?.let {
                label1 !in it && label2 !in it
            } ?: true

            allowedCheck && excludeCheck
        }
    }

    /**
     * Gets the closest pair of objects
     */
    fun getClosestPair(result: DistanceResult): DistancePair? {
        return result.distancePairs
            .minByOrNull { it.realWorldDistanceM ?: Float.MAX_VALUE }
    }

    /**
     * Gets all pairs involving a specific detection
     */
    fun getPairsForDetection(result: DistanceResult, detectionId: Int): List<DistancePair> {
        return result.distancePairs.filter {
            it.detection1.id == detectionId || it.detection2.id == detectionId
        }
    }

    /**
     * Formats distance for display
     */
    fun formatDistance(distanceM: Float?): String {
        return when {
            distanceM == null -> "N/A"
            distanceM < 1f -> "${(distanceM * 100).toInt()}cm"
            distanceM < 10f -> String.format("%.1fm", distanceM)
            else -> "${distanceM.toInt()}m"
        }
    }

    /**
     * Creates a summary string for a distance result
     */
    fun getSummary(result: DistanceResult): String {
        val numObjects = result.detections.size
        val numPairs = result.distancePairs.size
        val closestPair = getClosestPair(result)
        
        return buildString {
            append("Objects: $numObjects, Pairs: $numPairs")
            if (closestPair != null) {
                append("\nClosest: ")
                append("${closestPair.detection1.label} ↔ ${closestPair.detection2.label} ")
                append(formatDistance(closestPair.realWorldDistanceM))
            }
        }
    }
}
