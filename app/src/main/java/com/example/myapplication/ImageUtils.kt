package com.example.myapplication

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import androidx.camera.core.ImageProxy

object ImageUtils {
    // Safe YUV_420_888 -> ARGB conversion that respects row/pixel strides
    fun imageProxyToBitmap(image: ImageProxy): Bitmap? {
        if (image.format != android.graphics.ImageFormat.YUV_420_888) return null
        if (image.planes.size < 3) return null

        val width = image.width
        val height = image.height

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride

        val uRowStride = uPlane.rowStride
        val vRowStride = vPlane.rowStride
        val uvPixelStride = uPlane.pixelStride // usually 2

        val out = IntArray(width * height)

        var outIndex = 0
        for (y in 0 until height) {
            val yRowStart = y * yRowStride
            val uvRowStart = (y / 2) * uRowStride
            val vvRowStart = (y / 2) * vRowStride

            for (x in 0 until width) {
                val yIndex = yRowStart + x * yPixelStride
                val uvIndex = uvRowStart + (x / 2) * uvPixelStride
                val vvIndex = vvRowStart + (x / 2) * uvPixelStride

                val Y = (yBuffer.get(yIndex).toInt() and 0xFF)
                val U = (uBuffer.get(uvIndex).toInt() and 0xFF)
                val V = (vBuffer.get(vvIndex).toInt() and 0xFF)

                var yVal = Y - 16
                val uVal = U - 128
                val vVal = V - 128
                if (yVal < 0) yVal = 0

                val r = (1.164f * yVal + 1.596f * vVal).toInt()
                val g = (1.164f * yVal - 0.392f * uVal - 0.813f * vVal).toInt()
                val b = (1.164f * yVal + 2.017f * uVal).toInt()

                val rC = r.coerceIn(0, 255)
                val gC = g.coerceIn(0, 255)
                val bC = b.coerceIn(0, 255)

                out[outIndex++] = Color.rgb(rC, gC, bC)
            }
        }

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, width, 0, 0, width, height)
        return bmp
    }

    fun rotateBitmap(src: Bitmap, rotationDegrees: Int): Bitmap {
        if (rotationDegrees % 360 == 0) return src
        val matrix = Matrix()
        matrix.postRotate(rotationDegrees.toFloat())
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }
}
