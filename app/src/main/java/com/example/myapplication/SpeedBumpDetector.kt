package com.example.myapplication

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil
import org.tensorflow.lite.support.tensorbuffer.TensorBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SpeedBumpDetector(context: Context) {
    private var interpreter: Interpreter? = null
    private val inputSize = 640
    private val scoreThresh = 0.25f

    // Some custom exports may label speed bump as id 80, others as 0 (single-class).
    // We accept both by default.
    private val allowedClassIds = setOf(80, 0)

    init {
        try {
            val modelBuffer = FileUtil.loadMappedFile(context, "models/speed_bumps.tflite")
            val options = Interpreter.Options()
            interpreter = Interpreter(modelBuffer, options)
        } catch (e: Exception) {
            Log.w("SpeedBumpDetector", "TFLite model not found or failed to load: ${e.message}")
        }
    }

    fun detect(bitmap: Bitmap): List<Detection> {
        val tflite = interpreter ?: return emptyList()

        val srcW = bitmap.width
        val srcH = bitmap.height
        val resized = Bitmap.createScaledBitmap(bitmap, inputSize, inputSize, true)
        val input = bitmapToFloatBuffer(resized)

        val outputsCount = try { tflite.outputTensorCount } catch (_: Throwable) { 1 }
        val results = mutableListOf<Detection>()

        return try {
            if (outputsCount == 1) {
                val outShape = tflite.getOutputTensor(0).shape()
                val outBuf = TensorBuffer.createFixedSize(outShape, DataType.FLOAT32)
                val outputs = hashMapOf<Int, Any>(0 to outBuf.buffer)
                tflite.runForMultipleInputsOutputs(arrayOf(input), outputs)

                val floats = outBuf.floatArray
                val n = if (outShape.size >= 3) outShape[1] else (floats.size / 6)
                val sx = srcW.toFloat() / inputSize
                val sy = srcH.toFloat() / inputSize

                var idx = 0
                for (i in 0 until n) {
                    var x1 = floats[idx++]
                    var y1 = floats[idx++]
                    var x2 = floats[idx++]
                    var y2 = floats[idx++]
                    val score = floats[idx++]
                    val cls = floats[idx++]

                    val clsId = kotlin.math.round(cls).toInt()
                    if (score < scoreThresh) continue
                    if (allowedClassIds.isNotEmpty() && clsId !in allowedClassIds) continue

                    val maxCoord = maxOf(kotlin.math.abs(x1), kotlin.math.abs(y1), kotlin.math.abs(x2), kotlin.math.abs(y2))
                    if (maxCoord <= 1.5f) {
                        x1 *= inputSize
                        y1 *= inputSize
                        x2 *= inputSize
                        y2 *= inputSize
                    }

                    val left = kotlin.math.min(x1, x2) * sx
                    val top = kotlin.math.min(y1, y2) * sy
                    val right = kotlin.math.max(x1, x2) * sx
                    val bottom = kotlin.math.max(y1, y2) * sy

                    val rect = RectF(left, top, right, bottom)
                    rect.left = rect.left.coerceIn(0f, srcW.toFloat())
                    rect.top = rect.top.coerceIn(0f, srcH.toFloat())
                    rect.right = rect.right.coerceIn(0f, srcW.toFloat())
                    rect.bottom = rect.bottom.coerceIn(0f, srcH.toFloat())

                    if (rect.right > rect.left && rect.bottom > rect.top) {
                        results.add(Detection(rect, "speed_bump", score))
                    }
                }
                results
            } else {
                val boxesT = tflite.getOutputTensor(0)
                val scoresT = tflite.getOutputTensor(1)
                val classesT = tflite.getOutputTensor(2)

                val boxesB = TensorBuffer.createFixedSize(boxesT.shape(), DataType.FLOAT32)
                val scoresB = TensorBuffer.createFixedSize(scoresT.shape(), DataType.FLOAT32)
                val classesB = TensorBuffer.createFixedSize(classesT.shape(), DataType.FLOAT32)

                val outputs = hashMapOf<Int, Any>(
                    0 to boxesB.buffer,
                    1 to scoresB.buffer,
                    2 to classesB.buffer
                )
                tflite.runForMultipleInputsOutputs(arrayOf(input), outputs)

                val boxes = boxesB.floatArray
                val scores = scoresB.floatArray
                val classes = classesB.floatArray
                val n = minOf(scores.size, classes.size, boxes.size / 4)
                val sx = srcW.toFloat() / inputSize
                val sy = srcH.toFloat() / inputSize

                var bi = 0
                for (i in 0 until n) {
                    var x1 = boxes[bi++]
                    var y1 = boxes[bi++]
                    var x2 = boxes[bi++]
                    var y2 = boxes[bi++]
                    val score = scores[i]
                    val clsId = kotlin.math.round(classes[i]).toInt()
                    if (score < scoreThresh) continue
                    if (allowedClassIds.isNotEmpty() && clsId !in allowedClassIds) continue

                    val maxCoord = maxOf(kotlin.math.abs(x1), kotlin.math.abs(y1), kotlin.math.abs(x2), kotlin.math.abs(y2))
                    if (maxCoord <= 1.5f) {
                        x1 *= inputSize
                        y1 *= inputSize
                        x2 *= inputSize
                        y2 *= inputSize
                    }

                    val left = kotlin.math.min(x1, x2) * sx
                    val top = kotlin.math.min(y1, y2) * sy
                    val right = kotlin.math.max(x1, x2) * sx
                    val bottom = kotlin.math.max(y1, y2) * sy

                    val rect = RectF(left, top, right, bottom)
                    rect.left = rect.left.coerceIn(0f, srcW.toFloat())
                    rect.top = rect.top.coerceIn(0f, srcH.toFloat())
                    rect.right = rect.right.coerceIn(0f, srcW.toFloat())
                    rect.bottom = rect.bottom.coerceIn(0f, srcH.toFloat())

                    if (rect.right > rect.left && rect.bottom > rect.top) {
                        results.add(Detection(rect, "speed_bump", score))
                    }
                }
                results
            }
        } catch (e: Exception) {
            Log.w("SpeedBumpDetector", "Inference/parse error: ${e.message}")
            emptyList()
        }
    }

    private fun bitmapToFloatBuffer(bitmap: Bitmap): ByteBuffer {
        val imgData = ByteBuffer.allocateDirect(1 * inputSize * inputSize * 3 * 4)
        imgData.order(ByteOrder.nativeOrder())
        imgData.rewind()
        val intValues = IntArray(inputSize * inputSize)
        bitmap.getPixels(intValues, 0, inputSize, 0, 0, inputSize, inputSize)
        var i = 0
        for (y in 0 until inputSize) {
            for (x in 0 until inputSize) {
                val v = intValues[i++]
                val r = (v shr 16 and 0xFF) / 255f
                val g = (v shr 8 and 0xFF) / 255f
                val b = (v and 0xFF) / 255f
                imgData.putFloat(r)
                imgData.putFloat(g)
                imgData.putFloat(b)
            }
        }
        imgData.rewind()
        return imgData
    }
}
