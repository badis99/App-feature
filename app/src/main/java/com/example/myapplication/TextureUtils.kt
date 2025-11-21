package com.example.myapplication

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.GLES20
import android.opengl.GLUtils

object TextureUtils {
    fun createTextureFromBitmap(bitmap: Bitmap, repeat: Boolean = true): Int {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        val texId = textures[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)

        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S,
            if (repeat) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        )
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T,
            if (repeat) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        )

        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return texId
    }

    fun generateRoadTexture(width: Int = 768, height: Int = 1024, laneCount: Int = 3): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val topColor = Color.rgb(18, 18, 18)
        val bottomColor = Color.rgb(26, 26, 26)
        val bgPaint = Paint()
        val shader = android.graphics.LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            topColor, bottomColor,
            android.graphics.Shader.TileMode.CLAMP
        )
        bgPaint.shader = shader
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val stripe = Paint().apply { color = Color.rgb(30, 30, 30) }
        for (x in 0 until width step 32) {
            c.drawRect(x.toFloat(), 0f, (x + 2).toFloat(), height.toFloat(), stripe)
        }

        val white = Paint().apply { color = Color.rgb(235, 235, 235) }
        val edgeThickness = 12f
        c.drawRect(0f, 0f, edgeThickness, height.toFloat(), white)
        c.drawRect(width - edgeThickness, 0f, width.toFloat(), height.toFloat(), white)

        val lanes = laneCount.coerceIn(2, 4)
        val usableWidth = width - 2 * edgeThickness
        val laneWidth = usableWidth / lanes
        val lineThickness = 10f
        val dashLength = 48f
        val dashGap = 38f
        val whiteLinePaint = Paint().apply { color = Color.rgb(210, 210, 210) }

        for (i in 1 until lanes) {
            val x = edgeThickness + laneWidth * i
            var yPos = 0f
            while (yPos < height) {
                val yEnd = (yPos + dashLength).coerceAtMost(height.toFloat())
                c.drawRect(x - lineThickness / 2f, yPos, x + lineThickness / 2f, yEnd, whiteLinePaint)
                yPos += dashLength + dashGap
            }
        }

        return bmp
    }
}
