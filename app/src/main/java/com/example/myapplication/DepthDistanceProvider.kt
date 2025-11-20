package com.example.myapplication

import android.content.Context
import android.graphics.RectF
import android.hardware.camera2.*
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.Image
import android.media.ImageReader
import android.graphics.ImageFormat
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import java.nio.ShortBuffer
import kotlin.math.roundToInt

/**
 * DepthDistanceProvider leverages the device depth camera (e.g., ToF / stereo) to obtain
 * per-pixel distance instead of estimating via object size. Requires that the camera reports
 * REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT and supports ImageFormat.DEPTH16.
 *
 * Depth format assumptions:
 *  - DEPTH16 stores unsigned millimeters (Android spec: 16-bit containing depth in millimeters).
 *  - Some devices may offset or scale; empirical validation recommended.
 *
 * Usage:
 *  val provider = DepthDistanceProvider(context, cameraIdDepth)
 *  provider.start()
 *  val distanceM = provider.distanceForBox(detectionBox, rgbFrameSize, depthFrameSize)
 *
 * Coordinate mapping:
 *  - Detection runs on the RGB preview size (rgbFrameSize).
 *  - Depth frame often differs. We scale bounding box coordinates to depth frame using linear scaling.
 *
 * Fallback: If depth not available or invalid, use DistanceEstimator.
 */
class DepthDistanceProvider(
    private val context: Context,
    private val cameraId: String
) {
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var depthReader: ImageReader? = null
    private var depthHandler: Handler? = null
    @Volatile private var latestDepthImage: Image? = null

    fun isDepthSupported(): Boolean {
        val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = mgr.getCameraCharacteristics(cameraId)
        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return false
        val supportsDepth = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT)
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val hasFormat = map?.getOutputSizes(ImageFormat.DEPTH16)?.isNotEmpty() == true
        return supportsDepth && hasFormat
    }

    fun start(onReady: (() -> Unit)? = null) {
        if (!isDepthSupported()) return
        val thread = HandlerThread("depth-thread").apply { start() }
        depthHandler = Handler(thread.looper)
        val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        mgr.openCamera(cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                cameraDevice = device
                setupDepthStream(onReady)
            }
            override fun onDisconnected(device: CameraDevice) { device.close() }
            override fun onError(device: CameraDevice, error: Int) { device.close() }
        }, depthHandler)
    }

    @Volatile var depthSize: Size? = null

    private fun setupDepthStream(onReady: (() -> Unit)?) {
        val chars = (context.getSystemService(Context.CAMERA_SERVICE) as CameraManager).getCameraCharacteristics(cameraId)
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        val chosen = chooseDepthSize(map)
        depthSize = chosen
        depthReader = ImageReader.newInstance(chosen.width, chosen.height, ImageFormat.DEPTH16, 2)
        depthReader?.setOnImageAvailableListener({ reader ->
            latestDepthImage?.close()
            latestDepthImage = reader.acquireLatestImage()
        }, depthHandler)

        val surfaces = listOf(depthReader!!.surface)
        cameraDevice?.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                captureSession = session
                val request = cameraDevice!!.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(depthReader!!.surface)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                }.build()
                session.setRepeatingRequest(request, null, depthHandler)
                onReady?.invoke()
            }
            override fun onConfigureFailed(session: CameraCaptureSession) {}
        }, depthHandler)
    }

    private fun chooseDepthSize(map: StreamConfigurationMap): Size {
        val sizes = map.getOutputSizes(ImageFormat.DEPTH16)
        // Prefer medium resolution to balance performance.
        return sizes.sortedBy { it.width * it.height }.getOrElse(sizes.size / 2) { sizes[0] }
    }

    /** Get distance (meters) by sampling median depth inside the bounding box mapped to depth frame. */
    fun distanceForBox(box: RectF, rgbSize: Size, depthSize: Size): Float? {
        val image = latestDepthImage ?: return null
        if (image.format != ImageFormat.DEPTH16) return null
        val mapped = scaleBox(box, rgbSize, depthSize)
        val buffer = image.planes[0].buffer.asShortBuffer()
        val width = image.width
        val height = image.height
        val left = mapped.left.roundToInt().coerceIn(0, width - 1)
        val right = mapped.right.roundToInt().coerceIn(left + 1, width)
        val top = mapped.top.roundToInt().coerceIn(0, height - 1)
        val bottom = mapped.bottom.roundToInt().coerceIn(top + 1, height)

        val samples = ArrayList<Int>()
        val stride = (right - left).coerceAtLeast(1)
        val stepY = ((bottom - top) / 10).coerceAtLeast(1)
        val stepX = (stride / 10).coerceAtLeast(1)
        for (y in top until bottom step stepY) {
            val rowOffset = y * width
            for (x in left until right step stepX) {
                val depthMm = buffer.get(rowOffset + x).toInt() and 0xFFFF
                if (depthMm in 200..20000) { // filter plausible range 0.2m - 20m
                    samples.add(depthMm)
                }
            }
        }
        if (samples.isEmpty()) return null
        samples.sort()
        val medianMm = samples[samples.size / 2]
        return medianMm / 1000f
    }

    private fun scaleBox(box: RectF, src: Size, dst: Size): RectF {
        val scaleX = dst.width.toFloat() / src.width
        val scaleY = dst.height.toFloat() / src.height
        return RectF(
            box.left * scaleX,
            box.top * scaleY,
            box.right * scaleX,
            box.bottom * scaleY
        )
    }

    fun stop() {
        latestDepthImage?.close()
        latestDepthImage = null
        depthReader?.close()
        captureSession?.close()
        cameraDevice?.close()
        depthHandler?.looper?.thread?.interrupt()
        depthHandler = null
        depthSize = null
    }

    companion object {
        /** Find first back-facing depth-capable camera ID. */
        fun findDepthCameraId(context: Context): String? {
            val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            return mgr.cameraIdList.firstOrNull { id ->
                val chars = mgr.getCameraCharacteristics(id)
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                val hasDepth = caps?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT) == true
                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val hasFormat = map?.getOutputSizes(ImageFormat.DEPTH16)?.isNotEmpty() == true
                facing == CameraCharacteristics.LENS_FACING_BACK && hasDepth && hasFormat
            }
        }
    }
}