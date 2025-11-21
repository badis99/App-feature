package com.example.myapplication

import android.content.Context
import android.opengl.GLSurfaceView
import android.util.AttributeSet

class MyGLSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {
    
    private val renderer: MyGLRenderer

    init {
        setEGLContextClientVersion(2)
        renderer = MyGLRenderer(context)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun updateDetections(objects: List<MyGLRenderer.DetectionObject>) {
        queueEvent {
            renderer.updateDetections(objects)
        }
    }

    fun setLaneCount(lanes: Int) {
        queueEvent {
            renderer.setLaneCount(lanes)
        }
    }
}
