package com.example.myapplication

import android.opengl.GLES20
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer

class Cube(h: Float) {
    private val vertexBuffer: FloatBuffer
    private val indexBuffer: ShortBuffer
    private val program: Int

    init {
        val vertices = floatArrayOf(
            -h, -h, -h,
             h, -h, -h,
             h,  h, -h,
            -h,  h, -h,
            -h, -h,  h,
             h, -h,  h,
             h,  h,  h,
            -h,  h,  h
        )

        val indices = shortArrayOf(
            0, 1, 2, 2, 3, 0,  // front
            1, 5, 6, 6, 2, 1,  // right
            5, 4, 7, 7, 6, 5,  // back
            4, 0, 3, 3, 7, 4,  // left
            3, 2, 6, 6, 7, 3,  // top
            4, 5, 1, 1, 0, 4   // bottom
        )

        vertexBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        vertexBuffer.put(vertices).position(0)

        indexBuffer = ByteBuffer.allocateDirect(indices.size * 2)
            .order(ByteOrder.nativeOrder()).asShortBuffer()
        indexBuffer.put(indices).position(0)

        program = ShaderUtils.createSimpleColorProgram()
    }

    fun draw(vpMatrix: FloatArray, modelMatrix: FloatArray, color: FloatArray) {
        GLES20.glUseProgram(program)

        val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
        val uMVP = GLES20.glGetUniformLocation(program, "uMVP")
        val uColor = GLES20.glGetUniformLocation(program, "uColor")

        val mvp = FloatArray(16)
        Matrix.multiplyMM(mvp, 0, vpMatrix, 0, modelMatrix, 0)

        GLES20.glEnableVertexAttribArray(aPosition)
        GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, 3 * 4, vertexBuffer)

        GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0)
        GLES20.glUniform4fv(uColor, 1, color, 0)

        GLES20.glDrawElements(GLES20.GL_TRIANGLES, 36, GLES20.GL_UNSIGNED_SHORT, indexBuffer)

        GLES20.glDisableVertexAttribArray(aPosition)
    }
}
