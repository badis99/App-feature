package com.example.myapplication

import android.graphics.RectF
import android.hardware.camera2.CameraCharacteristics
import android.util.Size

/**
 * DistanceEstimator rewritten to use the exact optical formula:
 * distance_mm = real_object_mm * focal_length_mm / object_image_sensor_mm
 * where object_image_sensor_mm = object_size_pixels_preview * sensorDimensionMm / previewDimensionPixels.
 *
 * Derivation:
 *  - pixel_pitch_mm = sensorDimensionMm / sensorDimensionPixels
 *  - object_size_sensor_pixels = object_size_preview_pixels * (sensorDimensionPixels / previewDimensionPixels)
 *  - object_image_sensor_mm = object_size_sensor_pixels * pixel_pitch_mm
 *    = object_size_preview_pixels * sensorDimensionMm / previewDimensionPixels
 *  Substitute in distance formula:
 *  distance_mm = real_object_mm * focal_length_mm * previewDimensionPixels / (object_size_preview_pixels * sensorDimensionMm)
 *
 * This avoids needing to know pixel size explicitly; we use CameraCharacteristics:
 *  - LENS_INFO_AVAILABLE_FOCAL_LENGTHS -> physical focal length(s) in mm
 *  - SENSOR_INFO_PHYSICAL_SIZE -> sensor width/height in mm
 *  - SENSOR_INFO_PIXEL_ARRAY_SIZE -> full sensor resolution in pixels (used only if you want full scaling path)
 * For preview scaling we only need the physical sensor dimension and the preview dimension actually used.
 *
 * Usage outline (Samsung A15 example):
 *  val chars = cameraManager.getCameraCharacteristics(cameraId)
 *  DistanceEstimator.initialize(chars, previewSize)
 *  val distanceM = DistanceEstimator.distanceFromKnownWidth(
 *        objectWidthPx = boxWidthPx,
 *        realWidthMm = 900f, // speed bump width
 *        previewWidthPx = frameWidth
 *  ) / 1000f
 *
 * Optional one-shot calibration: measure a reference object of known size & distance, compute predicted, store scale.
 */
object DistanceEstimator {
    @Volatile private var focalLengthMm: Float = 0f
    @Volatile private var sensorWidthMm: Float = 0f
    @Volatile private var sensorHeightMm: Float = 0f
    @Volatile private var initialized = false

    // Global calibration scale (multiplies final distance) to compensate residual error.
    @Volatile private var calibrationScale: Float = 1f

    /** Initialize from CameraCharacteristics. Call once after obtaining camera details. */
    fun initialize(characteristics: CameraCharacteristics, previewSize: Size) {
        val focalArray = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        val sensorPhysical = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        if (focalArray == null || focalArray.isEmpty() || sensorPhysical == null) return
        focalLengthMm = focalArray[0]
        sensorWidthMm = sensorPhysical.width
        sensorHeightMm = sensorPhysical.height
        initialized = true
    }

    /** Distance using object width in preview (pixels) and known real width (mm). */
    fun distanceFromKnownWidth(objectWidthPx: Float, realWidthMm: Float, previewWidthPx: Int): Float {
        if (!initialized || objectWidthPx <= 0f || previewWidthPx <= 0) return Float.NaN
        val distanceMm = realWidthMm * focalLengthMm * previewWidthPx / (objectWidthPx * sensorWidthMm)
        return distanceMm * calibrationScale
    }

    /** Distance using object height in preview (pixels) and known real height (mm). */
    fun distanceFromKnownHeight(objectHeightPx: Float, realHeightMm: Float, previewHeightPx: Int): Float {
        if (!initialized || objectHeightPx <= 0f || previewHeightPx <= 0) return Float.NaN
        val distanceMm = realHeightMm * focalLengthMm * previewHeightPx / (objectHeightPx * sensorHeightMm)
        return distanceMm * calibrationScale
    }

    /**
     * Estimate using bounding box and a provided real-world known dimension (mm).
     * axis = true -> use width, false -> use height.
     */
    fun distanceFromBox(box: RectF, realSizeMm: Float, previewWidthPx: Int, previewHeightPx: Int, useWidth: Boolean): Float {
        val sizePx = if (useWidth) (box.right - box.left) else (box.bottom - box.top)
        return if (useWidth) distanceFromKnownWidth(sizePx, realSizeMm, previewWidthPx) else distanceFromKnownHeight(sizePx, realSizeMm, previewHeightPx)
    }

    /** Calibrate scale using a sample measurement: known distance & size. */
    fun calibrateUsingWidthSample(objectWidthPx: Float, realWidthMm: Float, previewWidthPx: Int, measuredDistanceMm: Float) {
        val predicted = distanceFromKnownWidth(objectWidthPx, realWidthMm, previewWidthPx)
        if (predicted.isFinite() && predicted > 0f && measuredDistanceMm > 0f) {
            calibrationScale = measuredDistanceMm / predicted
        }
    }

    fun calibrateUsingHeightSample(objectHeightPx: Float, realHeightMm: Float, previewHeightPx: Int, measuredDistanceMm: Float) {
        val predicted = distanceFromKnownHeight(objectHeightPx, realHeightMm, previewHeightPx)
        if (predicted.isFinite() && predicted > 0f && measuredDistanceMm > 0f) {
            calibrationScale = measuredDistanceMm / predicted
        }
    }

    fun clearCalibration() { calibrationScale = 1f }

    // --- Backward compatibility wrapper ---
    // If existing code called estimateDistanceMeters(label, box, frameWidth, frameHeight), recreate similar behavior.
    // Provides nominal object sizes in millimeters for coarse estimation.
    private val nominalHeightsMm = mapOf(
        "person" to 1700f,
        "bicycle" to 1100f,
        "motorcycle" to 1200f,
        "car" to 1450f,
        "truck" to 2250f
    )
    private const val speedBumpWidthMm = 900f

    /**
     * Compatibility method returning distance in meters using class heuristics.
     * Prefer the explicit width/height methods for higher accuracy.
     */
    fun estimateDistanceMeters(label: String, box: RectF, frameWidth: Int, frameHeight: Int): Float? {
        if (!initialized) return null
        val key = label.substringBefore(' ').lowercase()
        val boxHeightPx = (box.bottom - box.top).coerceAtLeast(1f)
        val boxWidthPx = (box.right - box.left).coerceAtLeast(1f)
        val distanceMm = when (key) {
            "speed_bump", "speed", "speedbump" -> distanceFromKnownWidth(boxWidthPx, speedBumpWidthMm, frameWidth)
            else -> {
                val realHeightMm = nominalHeightsMm[key] ?: return null
                distanceFromKnownHeight(boxHeightPx, realHeightMm, frameHeight)
            }
        }
        return if (distanceMm.isFinite() && distanceMm > 0f) distanceMm / 1000f else null
    }
}


