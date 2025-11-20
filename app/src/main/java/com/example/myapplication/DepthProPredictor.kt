package com.example.myapplication

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Size
import ai.onnxruntime.*
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * DepthProPredictor loads an ONNX-exported Depth Pro model and produces a metric depth map (meters).
 * The exported model should output a single tensor [1,1,H,W] representing depth in meters.
 * If the export yields inverse depth or requires scaling, apply postprocessing accordingly.
 *
 * Asset placement: put `depth_pro_int8.onnx` or `depth_pro.onnx` in `app/src/main/assets/`.
 */
class DepthProPredictor(private val context: Context, private val assetName: String) {
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var inputShape: LongArray? = null

    fun load(): Boolean {
        return try {
            env = OrtEnvironment.getEnvironment()
            val modelBytes = context.assets.open(assetName).use { it.readBytes() }
            session = env!!.createSession(modelBytes, OrtSession.SessionOptions())
            val info = session!!.inputInfo.values.first().info as TensorInfo
            inputShape = info.shape
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Run depth inference on bitmap (will resize to model expected spatial size if static). */
    fun predictDepth(bitmap: Bitmap): Pair<FloatArray, Float>? {
        val s = session ?: return null
        val shape = inputShape ?: return null
        // Model is square; if exported with dynamic axes we still standardize to square expected size.
        val targetH = shape.getOrNull(2)?.takeIf { it > 0 }?.toInt() ?: 1536
        val targetW = shape.getOrNull(3)?.takeIf { it > 0 }?.toInt() ?: 1536
        val resized = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)

        val chw = rgbToCHWFloat(resized)
        val fb = FloatBuffer.wrap(chw)
        val inputTensor = OnnxTensor.createTensor(env, fb, longArrayOf(1, 3, targetH.toLong(), targetW.toLong()))
        val output = s.run(mapOf(s.inputNames.first() to inputTensor))
        // Expect two outputs: canonical_inverse_depth [1,1,H,W] and fov_deg [1] or [1,1]
        val invDepthVal = output.get(0).value
        val fovVal = output.get(1).value
        val invDepth = when (invDepthVal) {
            is Array<*> -> {
                @Suppress("UNCHECKED_CAST")
                (invDepthVal as Array<*>).flatMap { inner ->
                    when (inner) {
                        is FloatArray -> inner.asList()
                        is Array<*> -> (inner as Array<FloatArray>).flatMap { it.asList() }
                        else -> emptyList()
                    }
                }.toFloatArray()
            }
            is FloatArray -> invDepthVal
            else -> null
        } ?: return null
        val fovDeg: Float = when (fovVal) {
            is Array<*> -> {
                val arr = fovVal as Array<*>; (arr.first() as? FloatArray)?.firstOrNull() ?: 0f
            }
            is FloatArray -> fovVal.firstOrNull() ?: 0f
            else -> 0f
        }
        // Reconstruct metric depth: inverse_depth_tensor * (W / f_px) then depth = 1 / inverse_depth
        val f_px = 0.5f * targetW / kotlin.math.tan(0.5f * Math.toRadians(fovDeg.toDouble())).toFloat().coerceAtLeast(1e-4f)
        val scaledInv = FloatArray(invDepth.size) { i -> invDepth[i] * (targetW / f_px) }
        val depth = FloatArray(scaledInv.size) { i -> 1f / scaledInv[i].coerceIn(1e-4f, 1e4f) }
        output.get(0).close(); output.get(1).close(); output.close(); inputTensor.close()
        return depth to f_px
    }

    /** Compute median depth (m) for bounding box in original preview coordinates. */
    fun boxDistanceM(box: android.graphics.RectF, depthTensor: FloatArray, depthSize: Size, previewSize: Size): Float? {
        if (depthTensor.isEmpty()) return null
        val scaleX = depthSize.width.toFloat() / previewSize.width
        val scaleY = depthSize.height.toFloat() / previewSize.height
        val l = (box.left * scaleX).toInt().coerceIn(0, depthSize.width - 1)
        val r = (box.right * scaleX).toInt().coerceIn(l + 1, depthSize.width)
        val t = (box.top * scaleY).toInt().coerceIn(0, depthSize.height - 1)
        val b = (box.bottom * scaleY).toInt().coerceIn(t + 1, depthSize.height)
        val samples = ArrayList<Float>()
        val stepY = max(1, (b - t) / 10)
        val stepX = max(1, (r - l) / 10)
        for (y in t until b step stepY) {
            val rowOffset = y * depthSize.width
            for (x in l until r step stepX) {
                val d = depthTensor[rowOffset + x]
                if (d.isFinite() && d > 0f && d < 100f) samples.add(d)
            }
        }
        if (samples.isEmpty()) return null
        samples.sort()
        return samples[samples.size / 2]
    }

    /**
     * Compute mode depth (most frequent) in meters inside bounding box.
     * Uses histogram binning for robustness; ignores out-of-range & NaN values.
     */
    fun boxDistanceModeM(
        box: android.graphics.RectF,
        depthTensor: FloatArray,
        depthSize: Size,
        previewSize: Size,
        binWidthM: Float = 0.05f,
        maxDepthM: Float = 100f
    ): Float? {
        if (depthTensor.isEmpty()) return null
        val scaleX = depthSize.width.toFloat() / previewSize.width
        val scaleY = depthSize.height.toFloat() / previewSize.height
        val l = (box.left * scaleX).toInt().coerceIn(0, depthSize.width - 1)
        val r = (box.right * scaleX).toInt().coerceIn(l + 1, depthSize.width)
        val t = (box.top * scaleY).toInt().coerceIn(0, depthSize.height - 1)
        val b = (box.bottom * scaleY).toInt().coerceIn(t + 1, depthSize.height)
        val w = depthSize.width
        val h = depthSize.height

        val binCount = (maxDepthM / binWidthM).toInt().coerceAtLeast(1)
        val bins = IntArray(binCount)
        var samples = 0
        val stepY = max(1, (b - t) / 20) // finer sampling than median
        val stepX = max(1, (r - l) / 20)
        for (y in t until b step stepY) {
            val rowOffset = y * w
            for (x in l until r step stepX) {
                val d = depthTensor[rowOffset + x]
                if (d.isFinite() && d > 0f && d < maxDepthM) {
                    val idx = (d / binWidthM).toInt().coerceIn(0, binCount - 1)
                    bins[idx]++
                    samples++
                }
            }
        }
        if (samples == 0) return null
        var bestIdx = -1
        var bestCount = -1
        for (i in bins.indices) if (bins[i] > bestCount) { bestCount = bins[i]; bestIdx = i }
        if (bestIdx < 0) return null
        val modeCenter = (bestIdx + 0.5f) * binWidthM
        return modeCenter
    }

    /** Utility: Convert bitmap RGB -> normalized float CHW. */
    private fun rgbToCHWFloat(bmp: Bitmap): FloatArray {
        val w = bmp.width
        val h = bmp.height
        val out = FloatArray(3 * h * w)
        var rOffset = 0
        var gOffset = h * w
        var bOffset = 2 * h * w
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = bmp.getPixel(x, y)
                // ToTensor() then Normalize([0.5],[0.5]) => (v/255 -0.5)/0.5 = 2*(v/255)-1
                val rf = (Color.red(c) / 255f * 2f) - 1f
                val gf = (Color.green(c) / 255f * 2f) - 1f
                val bf = (Color.blue(c) / 255f * 2f) - 1f
                val idx = y * w + x
                out[rOffset + idx] = rf
                out[gOffset + idx] = gf
                out[bOffset + idx] = bf
            }
        }
        return out
    }
}