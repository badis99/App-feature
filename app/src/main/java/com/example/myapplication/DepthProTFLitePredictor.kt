package com.example.myapplication

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Size
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * TFLite predictor for Depth Pro converted model. Assumes the TFLite model takes a [1, H, W, 3]
 * or [1,3,H,W] float32 input after our preprocessing, and returns canonical inverse depth and fov.
 *
 * Place a converted model file in `app/src/main/assets/models/depth_pro.tflite`.
 */
class DepthProTFLitePredictor(private val context: Context, private val assetPath: String = "models/depth_pro.tflite") {
    private var interpreter: Interpreter? = null
    private var inputHeight = 1536
    private var inputWidth = 1536

    fun load(): Boolean {
        return try {
            val model = FileUtil.loadMappedFile(context, assetPath)
            interpreter = Interpreter(model)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun close() { interpreter?.close(); interpreter = null }

    fun predictDepth(bitmap: Bitmap): Pair<FloatArray, Float>? {
        val interp = interpreter ?: return null
        val resized = Bitmap.createScaledBitmap(bitmap, inputWidth, inputHeight, true)

        // Prepare input buffer: model may expect NHWC float32 with normalization used in training.
        val byteBuffer = ByteBuffer.allocateDirect(4 * inputWidth * inputHeight * 3)
        byteBuffer.order(ByteOrder.nativeOrder())
        for (y in 0 until inputHeight) {
            for (x in 0 until inputWidth) {
                val c = resized.getPixel(x, y)
                // Normalize: (v/255*2 -1) matching ToTensor + Normalize([0.5],[0.5])
                val rf = (Color.red(c) / 255f * 2f) - 1f
                val gf = (Color.green(c) / 255f * 2f) - 1f
                val bf = (Color.blue(c) / 255f * 2f) - 1f
                byteBuffer.putFloat(rf)
                byteBuffer.putFloat(gf)
                byteBuffer.putFloat(bf)
            }
        }
        byteBuffer.rewind()

        // Prepare outputs. We expect two outputs: inverse depth [1,1,H,W] flattened and fov scalar.
        val outInv = Array(1) { Array(1) { Array(inputHeight) { FloatArray(inputWidth) } } }
        val outFov = FloatArray(1)
        val outputs: MutableMap<Int, Any> = HashMap()
        outputs[0] = outInv
        outputs[1] = outFov

        // Input index 0
        try {
            interp.runForMultipleInputsOutputs(arrayOf(byteBuffer), outputs)
        } catch (e: Exception) {
            e.printStackTrace()
            return null
        }

        // Flatten inverse depth
        val invFlatten = FloatArray(inputHeight * inputWidth)
        var idx = 0
        for (y in 0 until inputHeight) {
            for (x in 0 until inputWidth) {
                invFlatten[idx++] = outInv[0][0][y][x]
            }
        }
        // Compute f_px from fov
        val fovDeg = outFov.getOrNull(0) ?: 0f
        val f_px = 0.5f * inputWidth / kotlin.math.tan(0.5f * Math.toRadians(fovDeg.toDouble())).toFloat().coerceAtLeast(1e-4f)

        // Scale inverse depth and convert to depth
        val scaledInv = FloatArray(invFlatten.size) { i -> invFlatten[i] * (inputWidth / f_px) }
        val depth = FloatArray(scaledInv.size) { i -> 1f / scaledInv[i].coerceIn(1e-4f, 1e4f) }
        return depth to f_px
    }

    fun boxDistanceModeM(box: android.graphics.RectF, depthTensor: FloatArray, depthSize: Size, previewSize: Size, binWidthM: Float = 0.05f, maxDepthM: Float = 100f): Float? {
        if (depthTensor.isEmpty()) return null
        val scaleX = depthSize.width.toFloat() / previewSize.width
        val scaleY = depthSize.height.toFloat() / previewSize.height
        val l = (box.left * scaleX).toInt().coerceIn(0, depthSize.width - 1)
        val r = (box.right * scaleX).toInt().coerceIn(l + 1, depthSize.width)
        val t = (box.top * scaleY).toInt().coerceIn(0, depthSize.height - 1)
        val b = (box.bottom * scaleY).toInt().coerceIn(t + 1, depthSize.height)
        val w = depthSize.width

        val binCount = (maxDepthM / binWidthM).toInt().coerceAtLeast(1)
        val bins = IntArray(binCount)
        var samples = 0
        val stepY = max(1, (b - t) / 20)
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
        return (bestIdx + 0.5f) * binWidthM
    }
}
