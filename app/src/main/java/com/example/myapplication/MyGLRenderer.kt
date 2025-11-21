package com.example.myapplication

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import android.os.SystemClock

class MyGLRenderer(private val context: Context) : GLSurfaceView.Renderer {
    private val TAG = "MyGLRenderer"
    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val tmpMatrix = FloatArray(16)
    private var firstFrameLogged = false

    private lateinit var plane: Plane
    private var car: GltfModel? = null
    private var bus: GltfModel? = null
    private var person: GltfModel? = null
    private var colorLitProgram: Int = 0
    private var roadTextureId: Int = 0

    private var laneCount: Int = 3
    private val lightDir = floatArrayOf(0.3f, 1.0f, 0.5f)
    private val ambient = 0.3f

    private var lastTimeMs: Long = -1L
    private var roadScroll: Float = 0f
    private var roadSpeed: Float = 0.3f

    private val groundOffsetY = -4.0f
    private val roadScaleX = 0.4f
    private val roadScaleZ = 50.0f

    private val planeSize = 20.0f
    
    // Player car (always centered)
    private val playerCarX = 0f
    private val playerCarY = -4.0f
    private val playerCarZ = -3.0f
    private val playerCarScale = 0.8f
    
    // Detection objects to render (relative to player car)
    data class DetectionObject(
        val label: String,
        val worldX: Float,
        val worldY: Float,
        val worldZ: Float
    )
    private var detections = listOf<DetectionObject>()

    override fun onSurfaceCreated(unused: javax.microedition.khronos.opengles.GL10?, config: javax.microedition.khronos.egl.EGLConfig?) {
        GLES20.glClearColor(0.07f, 0.07f, 0.07f, 1f) // Tesla dark theme
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        plane = Plane(planeSize)
        colorLitProgram = ShaderUtils.createLitColorProgram()

        try {
            val bmp = TextureUtils.generateRoadTexture(768, 1024, laneCount)
            roadTextureId = TextureUtils.createTextureFromBitmap(bmp, repeat = true)
            bmp.recycle()
            Log.d(TAG, "Road texture created")
        } catch (t: Throwable) {
            Log.e(TAG, "Road texture creation failed", t)
        }

        try {
            car = GltfModel.loadFromAsset(context.assets, "models/car.glb")
            bus = GltfModel.loadFromAsset(context.assets, "models/bus.glb")
            person = GltfModel.loadFromAsset(context.assets, "models/person.glb")
            Log.d(TAG, "Models loaded successfully")
        } catch (t: Throwable) {
            Log.e(TAG, "Model load failed", t)
        }

        // Camera behind car (third-person view for demo)
        Matrix.setLookAtM(
            viewMatrix, 0,
            playerCarX, playerCarY + 3.5f, playerCarZ + 6.5f,   // Eye behind and above car
            playerCarX, playerCarY, playerCarZ - 10f,            // Look ahead of car
            0f, 1f, 0f
        )
    }

    override fun onSurfaceChanged(unused: javax.microedition.khronos.opengles.GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val ratio = width.toFloat() / height
        Matrix.perspectiveM(projMatrix, 0, 55f, ratio, 0.1f, 1000f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)
    }

    override fun onDrawFrame(unused: javax.microedition.khronos.opengles.GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        val now = SystemClock.uptimeMillis()
        if (lastTimeMs < 0) lastTimeMs = now
        val dt = (now - lastTimeMs) / 1000f
        lastTimeMs = now
        if (dt.isFinite()) {
            roadScroll = (roadScroll + roadSpeed * dt) % 1f
            if (roadScroll < 0f) roadScroll += 1f
        }

        // Draw scrolling road centered on player car
        Matrix.setIdentityM(tmpMatrix, 0)
        Matrix.translateM(tmpMatrix, 0, playerCarX, groundOffsetY, playerCarZ - 20f)
        Matrix.scaleM(tmpMatrix, 0, roadScaleX, 1f, roadScaleZ)
        if (roadTextureId != 0) {
            val texScaleX = 1f
            val texScaleY = (planeSize / 4f) * roadScaleZ
            plane.drawTexturedLit(vpMatrix, tmpMatrix, roadTextureId, lightDir, ambient, texScaleX, texScaleY, 0f, roadScroll)
        } else {
            plane.drawLit(vpMatrix, tmpMatrix, floatArrayOf(0.15f, 0.15f, 0.15f, 1f), lightDir, ambient)
        }

        // Draw player car (your car - always visible at fixed position)
        car?.let { model ->
            Matrix.setIdentityM(tmpMatrix, 0)
            Matrix.translateM(tmpMatrix, 0, playerCarX, playerCarY, playerCarZ)
            Matrix.scaleM(tmpMatrix, 0, playerCarScale, playerCarScale, playerCarScale)
            // Player car in white/silver
            model.drawLitColor(vpMatrix, tmpMatrix, floatArrayOf(0.9f, 0.9f, 0.92f, 1f), colorLitProgram, lightDir, ambient)
        }

        // Draw detected objects (relative to player car)
        for (det in detections) {
            val model = when {
                det.label.contains("car", ignoreCase = true) -> car
                det.label.contains("bus", ignoreCase = true) -> bus
                det.label.contains("person", ignoreCase = true) -> person
                else -> null
            }
            
            model?.let { m ->
                Matrix.setIdentityM(tmpMatrix, 0)
                Matrix.translateM(tmpMatrix, 0, det.worldX, det.worldY, det.worldZ)
                
                // Scale models appropriately
                val scale = when (m) {
                    car -> 0.8f
                    bus -> 1.2f
                    person -> 0.5f
                    else -> 1f
                }
                Matrix.scaleM(tmpMatrix, 0, scale, scale, scale)
                
                // Color coding: cyan for cars/bus, white for pedestrians
                val color = if (det.label.contains("person", ignoreCase = true)) {
                    floatArrayOf(0.95f, 0.95f, 0.95f, 1f)
                } else {
                    floatArrayOf(0.2f, 0.8f, 0.9f, 1f)
                }
                
                m.drawLitColor(vpMatrix, tmpMatrix, color, colorLitProgram, lightDir, ambient)
            }
        }
    }

    fun updateDetections(objects: List<DetectionObject>) {
        detections = objects
    }

    fun setLaneCount(lanes: Int) {
        val newCount = lanes.coerceIn(2, 4)
        if (newCount == laneCount) return
        laneCount = newCount
        
        if (roadTextureId != 0) {
            val ids = intArrayOf(roadTextureId)
            GLES20.glDeleteTextures(1, ids, 0)
        }
        
        try {
            val bmp = TextureUtils.generateRoadTexture(768, 1024, laneCount)
            roadTextureId = TextureUtils.createTextureFromBitmap(bmp, repeat = true)
            bmp.recycle()
        } catch (t: Throwable) {
            Log.e(TAG, "Road texture regeneration failed", t)
        }
    }
}
