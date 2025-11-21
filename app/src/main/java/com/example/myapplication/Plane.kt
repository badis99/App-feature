package com.example.myapplication

import android.opengl.GLES20
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer

class Plane(size: Float) {
    private val vertexBuffer: FloatBuffer
    private val normalBuffer: FloatBuffer
    private val texBuffer: FloatBuffer
    private val indexBuffer: ShortBuffer
    private val litTexProgram: Int
    private val litColorProgram: Int

    private val indices = shortArrayOf(
        0, 1, 2, 2, 3, 0
    )

    init {
        val hs = size / 2f
        val vertices = floatArrayOf(
            -hs, 0f, -hs,
             hs, 0f, -hs,
             hs, 0f,  hs,
            -hs, 0f,  hs
        )
        val normals = floatArrayOf(
            0f, 1f, 0f,
            0f, 1f, 0f,
            0f, 1f, 0f,
            0f, 1f, 0f
        )
        val tex = floatArrayOf(
            0f, 0f,
            1f, 0f,
            1f, 4f,
            0f, 4f
        )

        vertexBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        vertexBuffer.put(vertices).position(0)

        normalBuffer = ByteBuffer.allocateDirect(normals.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        normalBuffer.put(normals).position(0)

        texBuffer = ByteBuffer.allocateDirect(tex.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        texBuffer.put(tex).position(0)

        indexBuffer = ByteBuffer.allocateDirect(indices.size * 2)
            .order(ByteOrder.nativeOrder()).asShortBuffer()
        indexBuffer.put(indices).position(0)

        litTexProgram = ShaderUtils.createLitTextureProgram()
        litColorProgram = ShaderUtils.createLitColorProgram()
    }

    fun drawTexturedLit(
        vpMatrix: FloatArray,
        modelMatrix: FloatArray,
        textureId: Int,
        lightDir: FloatArray,
        ambient: Float,
        texScaleX: Float,
        texScaleY: Float,
        texOffsetX: Float = 0f,
        texOffsetY: Float = 0f
    ) {
        GLES20.glUseProgram(litTexProgram)

        val aPosition = GLES20.glGetAttribLocation(litTexProgram, "aPosition")
        val aTexCoord = GLES20.glGetAttribLocation(litTexProgram, "aTexCoord")
        val aNormal = GLES20.glGetAttribLocation(litTexProgram, "aNormal")
        val uMVP = GLES20.glGetUniformLocation(litTexProgram, "uMVP")
        val uModel = GLES20.glGetUniformLocation(litTexProgram, "uModel")
        val uTex = GLES20.glGetUniformLocation(litTexProgram, "uTex")
        val uLightDir = GLES20.glGetUniformLocation(litTexProgram, "uLightDir")
        val uAmbient = GLES20.glGetUniformLocation(litTexProgram, "uAmbient")
        val uTexScale = GLES20.glGetUniformLocation(litTexProgram, "uTexScale")
        val uTexOffset = GLES20.glGetUniformLocation(litTexProgram, "uTexOffset")
        val uAlpha = GLES20.glGetUniformLocation(litTexProgram, "uAlpha")

        val mvp = FloatArray(16)
        Matrix.multiplyMM(mvp, 0, vpMatrix, 0, modelMatrix, 0)

        GLES20.glEnableVertexAttribArray(aPosition)
        GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, 3 * 4, vertexBuffer)

        GLES20.glEnableVertexAttribArray(aNormal)
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 3 * 4, normalBuffer)

        GLES20.glEnableVertexAttribArray(aTexCoord)
        GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 2 * 4, texBuffer)

        GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMatrix, 0)
        GLES20.glUniform3fv(uLightDir, 1, lightDir, 0)
        GLES20.glUniform1f(uAmbient, ambient)
        GLES20.glUniform2f(uTexScale, texScaleX, texScaleY)
        GLES20.glUniform2f(uTexOffset, texOffsetX, texOffsetY)
        GLES20.glUniform1f(uAlpha, 0.8f)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(uTex, 0)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indices.size, GLES20.GL_UNSIGNED_SHORT, indexBuffer)
        GLES20.glDisable(GLES20.GL_BLEND)

        GLES20.glDisableVertexAttribArray(aTexCoord)
        GLES20.glDisableVertexAttribArray(aNormal)
        GLES20.glDisableVertexAttribArray(aPosition)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    fun drawLit(
        vpMatrix: FloatArray,
        modelMatrix: FloatArray,
        color: FloatArray,
        lightDir: FloatArray,
        ambient: Float
    ) {
        GLES20.glUseProgram(litColorProgram)

        val aPosition = GLES20.glGetAttribLocation(litColorProgram, "aPosition")
        val aNormal = GLES20.glGetAttribLocation(litColorProgram, "aNormal")
        val uMVP = GLES20.glGetUniformLocation(litColorProgram, "uMVP")
        val uModel = GLES20.glGetUniformLocation(litColorProgram, "uModel")
        val uColor = GLES20.glGetUniformLocation(litColorProgram, "uColor")
        val uLightDir = GLES20.glGetUniformLocation(litColorProgram, "uLightDir")
        val uAmbient = GLES20.glGetUniformLocation(litColorProgram, "uAmbient")

        val mvp = FloatArray(16)
        Matrix.multiplyMM(mvp, 0, vpMatrix, 0, modelMatrix, 0)

        GLES20.glEnableVertexAttribArray(aPosition)
        GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, 3 * 4, vertexBuffer)

        GLES20.glEnableVertexAttribArray(aNormal)
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 3 * 4, normalBuffer)

        GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMatrix, 0)
        GLES20.glUniform4fv(uColor, 1, color, 0)
        GLES20.glUniform3fv(uLightDir, 1, lightDir, 0)
        GLES20.glUniform1f(uAmbient, ambient)

        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indices.size, GLES20.GL_UNSIGNED_SHORT, indexBuffer)

        GLES20.glDisableVertexAttribArray(aNormal)
        GLES20.glDisableVertexAttribArray(aPosition)
    }
}
