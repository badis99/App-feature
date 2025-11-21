package com.example.myapplication

import android.opengl.GLES20

object ShaderUtils {
    fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw RuntimeException("Shader compile failed: $log")
        }
        return shader
    }

    fun linkProgram(vertexShader: Int, fragmentShader: Int): Int {
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw RuntimeException("Program link failed: $log")
        }
        return program
    }

    fun createSimpleColorProgram(): Int {
        val vertexSrc = """
            attribute vec4 aPosition;
            uniform mat4 uMVP;
            void main() {
                gl_Position = uMVP * aPosition;
            }
        """.trimIndent()

        val fragmentSrc = """
            precision mediump float;
            uniform vec4 uColor;
            void main() {
                gl_FragColor = uColor;
            }
        """.trimIndent()

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        return linkProgram(vs, fs)
    }

    fun createLitColorProgram(): Int {
        val vertexSrc = """
            attribute vec4 aPosition;
            attribute vec3 aNormal;
            uniform mat4 uMVP;
            uniform mat4 uModel;
            varying vec3 vNormal;
            void main() {
                vNormal = normalize((uModel * vec4(aNormal, 0.0)).xyz);
                gl_Position = uMVP * aPosition;
            }
        """.trimIndent()

        val fragmentSrc = """
            precision mediump float;
            varying vec3 vNormal;
            uniform vec4 uColor;
            uniform vec3 uLightDir;
            uniform float uAmbient;
            void main() {
                float ndl = max(dot(normalize(vNormal), normalize(uLightDir)), 0.0);
                float lighting = clamp(uAmbient + pow(ndl, 1.2) * 0.85, 0.0, 1.0);
                float baseLum = dot(uColor.rgb, vec3(0.299, 0.587, 0.114));
                float g = clamp(baseLum * 0.35 + lighting * 0.65, 0.07, 0.92);
                gl_FragColor = vec4(vec3(g), uColor.a);
            }
        """.trimIndent()

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        return linkProgram(vs, fs)
    }

    fun createLitTextureProgram(): Int {
        val vertexSrc = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            attribute vec3 aNormal;
            uniform mat4 uMVP;
            uniform mat4 uModel;
            uniform vec2 uTexScale;
            uniform vec2 uTexOffset;
            varying vec2 vTexCoord;
            varying vec3 vNormal;
            void main() {
                vNormal = normalize((uModel * vec4(aNormal, 0.0)).xyz);
                vTexCoord = aTexCoord * uTexScale + uTexOffset;
                gl_Position = uMVP * aPosition;
            }
        """.trimIndent()

        val fragmentSrc = """
            precision mediump float;
            varying vec2 vTexCoord;
            varying vec3 vNormal;
            uniform sampler2D uTex;
            uniform vec3 uLightDir;
            uniform float uAmbient;
            uniform float uAlpha;
            void main() {
                vec4 base = texture2D(uTex, vTexCoord);
                float lum = dot(base.rgb, vec3(0.299, 0.587, 0.114));
                float ndl = max(dot(normalize(vNormal), normalize(uLightDir)), 0.0);
                float lighting = clamp(uAmbient + pow(ndl, 1.25) * 0.9, 0.0, 1.0);
                float g = clamp(lum * 0.45 + lighting * 0.55, 0.06, 0.94);
                gl_FragColor = vec4(vec3(g), uAlpha);
            }
        """.trimIndent()

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        return linkProgram(vs, fs)
    }
}
