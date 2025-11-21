package com.example.myapplication

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.util.Size
import android.view.Surface
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var overlayView: OverlayView
    private lateinit var simple3DView: Simple3DView
    private lateinit var glSurfaceView: MyGLSurfaceView
    private lateinit var cameraContainer: android.view.View
    private lateinit var threeDContainer: android.view.View
    private lateinit var viewToggleButton: android.widget.Button
    
    // Dashboard UI elements
    private lateinit var ecoScoreValue: TextView
    private lateinit var ecoScoreLabel: TextView
    private lateinit var ecoProgressBar: android.widget.ProgressBar
    private lateinit var drivingStyleView: DrivingStyleView
    private lateinit var aggressivePercent: TextView
    private lateinit var normalPercent: TextView
    private lateinit var calmPercent: TextView
    private lateinit var diagnosticIcon: android.widget.ImageView
    private lateinit var diagnosticStatus: TextView
    private lateinit var diagnosticDetails: TextView
    private lateinit var oilStatus: TextView
    private lateinit var brakeStatus: TextView
    private lateinit var tireStatus: TextView
    
    private var is3DViewActive = true
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val generalDetector by lazy { CarDetector(this) }
    private var drivingStylePredictor: DrivingStylePredictor? = null
    private val speedBumpDetector by lazy { SpeedBumpDetector(this) }
    private var depthProPredictor: DepthProPredictor? = null
    private var tflitePredictor: DepthProTFLitePredictor? = null
    private var depthProLoaded = false
    private var tfliteLoaded = false
    private var lastDepthTensor: FloatArray? = null
    private var lastDepthSize: Size? = null
    private var frameCounter = 0
    private val depthProEveryNFrames = 5
    private var ecoLogger: EcoModelLogger? = null

    private val distanceCalculation by lazy {
        DistanceCalculation(PlanarDistanceEstimator).apply {
            pixelDistanceThreshold = 30f
            maxPairsToTrack = 8
            showAllPairs = false
        }
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        overlayView = findViewById(R.id.overlayView)
        simple3DView = findViewById(R.id.simple3DView)
        glSurfaceView = findViewById(R.id.glSurfaceView)
        cameraContainer = findViewById(R.id.cameraContainer)
        threeDContainer = findViewById(R.id.threeDContainer)
        viewToggleButton = findViewById(R.id.viewToggleButton)
        
        // Dashboard elements
        ecoScoreValue = findViewById(R.id.ecoScoreValue)
        ecoScoreLabel = findViewById(R.id.ecoScoreLabel)
        ecoProgressBar = findViewById(R.id.ecoProgressBar)
        drivingStyleView = findViewById(R.id.drivingStyleView)
        aggressivePercent = findViewById(R.id.aggressivePercent)
        normalPercent = findViewById(R.id.normalPercent)
        calmPercent = findViewById(R.id.calmPercent)
        diagnosticIcon = findViewById(R.id.diagnosticIcon)
        diagnosticStatus = findViewById(R.id.diagnosticStatus)
        diagnosticDetails = findViewById(R.id.diagnosticDetails)
        oilStatus = findViewById(R.id.oilStatus)
        brakeStatus = findViewById(R.id.brakeStatus)
        tireStatus = findViewById(R.id.tireStatus)

        viewToggleButton.setOnClickListener {
            toggleView()
        }
        
        // Initialize driving style with demo values
        updateDrivingStyle(10f, 70f, 20f)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }

        ecoLogger = EcoModelLogger(this).also { logger ->
            logger.setListener { index, total, pred, gt ->
                runOnUiThread {
                    val score = pred ?: 0f
                    updateEcoScore(score)
                }
            }
            logger.start()
        }
        
        // Initialize and start driving style predictor
        drivingStylePredictor = DrivingStylePredictor(this).also { predictor ->
            cameraExecutor.execute {
                val loaded = predictor.load()
                if (loaded) {
                    predictor.setListener(object : DrivingStylePredictor.PredictionListener {
                        override fun onPrediction(aggressive: Float, calm: Float, normal: Float, predictedClass: String) {
                            runOnUiThread {
                                updateDrivingStyle(aggressive, normal, calm)
                            }
                        }
                    })
                    predictor.start(intervalSeconds = 3)
                    Log.i("MainActivity", "Driving style predictor started")
                }
            }
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .build().also { it.setSurfaceProvider(previewView.surfaceProvider) }

            val resolutionSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(
                    AspectRatioStrategy(
                        AspectRatio.RATIO_16_9,
                        AspectRatioStrategy.FALLBACK_RULE_AUTO
                    )
                )
                .build()

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(resolutionSelector)
                .setTargetRotation(Surface.ROTATION_90)
                .build()

            analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                processImage(imageProxy)
            }

            try {
                cameraProvider.unbindAll()
                val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, analysis)
                initDepthProPredictor()
                initTFLitePredictor()
            } catch (_: Exception) {
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun initDepthProPredictor() {
        if (depthProPredictor != null) return
        depthProPredictor = DepthProPredictor(this, "depth_pro_int8.onnx")
        cameraExecutor.execute {
            val ok = depthProPredictor?.load() == true
            depthProLoaded = ok
            Log.i("MainActivity", "DepthPro ONNX loaded: $ok")
        }
    }

    private fun initTFLitePredictor() {
        if (tflitePredictor != null) return
        tflitePredictor = DepthProTFLitePredictor(this, "models/depth_pro.tflite")
        cameraExecutor.execute {
            val ok = tflitePredictor?.load() == true
            tfliteLoaded = ok
            Log.i("MainActivity", "DepthPro TFLite loaded: $ok")
        }
    }

    private fun processImage(imageProxy: ImageProxy) {
        try {
            val base = ImageUtils.imageProxyToBitmap(imageProxy)
            if (base != null) {
                val rotation = imageProxy.imageInfo.rotationDegrees
                val rotated = ImageUtils.rotateBitmap(base, rotation)
                PlanarDistanceEstimator.debugEnabled = true

                if (frameCounter == 0) {
                    PlanarDistanceEstimator.loadRowCalibration(this)
                }

                val general = generalDetector.detect(rotated)
                val bumps = speedBumpDetector.detect(rotated)
                val merged = ArrayList<Detection>(general.size + bumps.size)
                merged.addAll(general)
                merged.addAll(bumps)

                if (tfliteLoaded) {
                    tflitePredictor?.predictDepth(rotated)?.let { pair ->
                        val (arr, fpx) = pair
                        lastDepthTensor = arr
                        lastDepthSize = Size(rotated.width, rotated.height)
                    }
                } else if (depthProLoaded) {
                    frameCounter++
                    if (frameCounter % depthProEveryNFrames == 0 || lastDepthTensor == null) {
                        depthProPredictor?.predictDepth(rotated)?.let { pair ->
                            val (arr, fpx) = pair
                            lastDepthTensor = arr
                            lastDepthSize = Size(rotated.width, rotated.height)
                            Log.d("DepthPro", "Updated depth tensor size=${arr.size} f_px=${fpx}")
                        }
                    }
                }

                val predictor = depthProPredictor
                val depthData = lastDepthTensor
                val depthSize = lastDepthSize
                val pixels = IntArray(rotated.width * rotated.height)
                rotated.getPixels(pixels, 0, rotated.width, 0, 0, rotated.width, rotated.height)
                val lanePositions = mutableMapOf<Int, PlanarDistanceEstimator.LanePositionResult>()
                
                val withDistance = merged.mapIndexed { index, det ->
                    val refinedBottom = PlanarDistanceEstimator.refineBottom(det.box, pixels, rotated.width, rotated.height, 24)
                    val depthM = if (predictor != null && depthData != null && depthSize != null) {
                        predictor.boxDistanceModeM(det.box, depthData, depthSize, Size(rotated.width, rotated.height))
                    } else null
                    val fusedPlanar = if (depthM == null) PlanarDistanceEstimator.estimateGroundDistance(det.box, det.label, rotated.height, refinedBottom) else null
                    val finalDistance = depthM ?: fusedPlanar
                    
                    val isVehicle = det.label.lowercase().let { 
                        it.contains("car") || it.contains("truck") || it.contains("bus") 
                    }
                    if (isVehicle) {
                        val lanePos = PlanarDistanceEstimator.estimateLanePosition(
                            det.box, 
                            rotated.width, 
                            rotated.height,
                            finalDistance
                        )
                        lanePositions[index] = lanePos
                        
                        if (PlanarDistanceEstimator.debugEnabled && lanePos.confidence > 0.5f) {
                            Log.d("LaneDetection", "${det.label}: ${lanePos.position} " +
                                "(AR=${String.format("%.2f", lanePos.aspectRatio)}, " +
                                "offset=${String.format("%.2f", lanePos.lateralOffset)}, " +
                                "conf=${String.format("%.2f", lanePos.confidence)})")
                        }
                    }
                    
                    val comps = if (PlanarDistanceEstimator.debugEnabled) PlanarDistanceEstimator.distanceComponents(det.box, det.label, rotated.height, refinedBottom) else null
                    val distanceStr = when {
                        depthM != null -> String.format("%.2fm", depthM)
                        fusedPlanar != null -> String.format("%.2fm", fusedPlanar)
                        else -> "~"
                    }
                    if (comps != null) {
                        Log.d("DistDbg", "label=${det.label} geom=${comps.geom} reg=${comps.regression} bbox=${comps.bboxPrior} simple=${comps.simple} fused=${comps.fused}")
                    }
                    Detection(det.box, "${det.label} $distanceStr", det.score)
                }
                
                val distanceResult = if (merged.size >= 2) {
                    distanceCalculation.calculate(
                        boxes = merged.map { it.box },
                        labels = merged.map { it.label },
                        confidences = merged.map { it.score },
                        frameWidth = rotated.width,
                        frameHeight = rotated.height,
                        depthMap = depthData,
                        depthWidth = depthSize?.width ?: 0,
                        depthHeight = depthSize?.height ?: 0
                    )
                } else null
                
                // Build 3D view markers from detections
                val markers = merged.mapIndexedNotNull { index, det ->
                    val depthM = if (predictor != null && depthData != null && depthSize != null) {
                        predictor.boxDistanceModeM(det.box, depthData, depthSize, Size(rotated.width, rotated.height))
                    } else null
                    val fusedPlanar = if (depthM == null) PlanarDistanceEstimator.estimateGroundDistance(det.box, det.label, rotated.height, PlanarDistanceEstimator.refineBottom(det.box, pixels, rotated.width, rotated.height, 24)) else null
                    val finalDistance = depthM ?: fusedPlanar
                    
                    val lanePos = lanePositions[index] ?: return@mapIndexedNotNull null
                    val lateralOffset = when (lanePos.position) {
                        PlanarDistanceEstimator.LanePosition.LEFT_SIDE -> -0.5f
                        PlanarDistanceEstimator.LanePosition.RIGHT_SIDE -> 0.5f
                        PlanarDistanceEstimator.LanePosition.CENTER -> 0f
                        else -> 0f
                    }
                    
                    if (finalDistance != null && finalDistance > 0f && finalDistance < 50f) {
                        Simple3DView.ObjectMarker(
                            det.label,
                            finalDistance,
                            lateralOffset,
                            lanePos.position
                        )
                    } else null
                }
                
                runOnUiThread { 
                    overlayView.updateLanePositions(lanePositions)
                    overlayView.updateDetectionsWithDistance(withDistance, rotated.width, rotated.height, distanceResult)
                    simple3DView.updateObjects(markers)
                    
                    // Update 3D OpenGL view with detected objects
                    if (is3DViewActive) {
                        update3DView(merged, lanePositions, depthData, depthSize, rotated, predictor)
                    }
                    
                    if (distanceResult != null) {
                        Log.d("DistanceCalc", distanceCalculation.getSummary(distanceResult))
                    }
                }
                if (rotated !== base) base.recycle()
            }
        } catch (_: Exception) {
        } finally {
            imageProxy.close()
        }
    }

    private fun toggleView() {
        is3DViewActive = !is3DViewActive
        
        if (is3DViewActive) {
            // Show 3D view
            cameraContainer.visibility = android.view.View.GONE
            threeDContainer.visibility = android.view.View.VISIBLE
            viewToggleButton.text = "CAMERA"
            viewToggleButton.setBackgroundColor(android.graphics.Color.parseColor("#CC2E7D32"))
        } else {
            // Show camera view
            cameraContainer.visibility = android.view.View.VISIBLE
            threeDContainer.visibility = android.view.View.GONE
            viewToggleButton.text = "3D VIEW"
            viewToggleButton.setBackgroundColor(android.graphics.Color.parseColor("#CC1A1A1A"))
        }
    }
    
    private fun updateEcoScore(score: Float) {
        val clampedScore = score.coerceIn(0f, 100f)
        ecoScoreValue.text = String.format("%.0f", clampedScore)
        ecoProgressBar.progress = clampedScore.toInt()
        
        // Update label and color based on score
        when {
            clampedScore >= 80 -> {
                ecoScoreLabel.text = "Excellent"
                ecoScoreValue.setTextColor(0xFF00E676.toInt())
                ecoProgressBar.progressTintList = android.content.res.ColorStateList.valueOf(0xFF00E676.toInt())
            }
            clampedScore >= 60 -> {
                ecoScoreLabel.text = "Good"
                ecoScoreValue.setTextColor(0xFF4CAF50.toInt())
                ecoProgressBar.progressTintList = android.content.res.ColorStateList.valueOf(0xFF4CAF50.toInt())
            }
            clampedScore >= 40 -> {
                ecoScoreLabel.text = "Average"
                ecoScoreValue.setTextColor(0xFFFFC107.toInt())
                ecoProgressBar.progressTintList = android.content.res.ColorStateList.valueOf(0xFFFFC107.toInt())
            }
            else -> {
                ecoScoreLabel.text = "Poor"
                ecoScoreValue.setTextColor(0xFFFF5252.toInt())
                ecoProgressBar.progressTintList = android.content.res.ColorStateList.valueOf(0xFFFF5252.toInt())
            }
        }
    }
    
    private fun updateDrivingStyle(aggressive: Float, normal: Float, calm: Float) {
        drivingStyleView.updateStyle(aggressive, normal, calm)
        aggressivePercent.text = "${aggressive.toInt()}%"
        normalPercent.text = "${normal.toInt()}%"
        calmPercent.text = "${calm.toInt()}%"
    }
    
    private fun updateDiagnostic(status: String, details: String, hasIssues: Boolean) {
        diagnosticStatus.text = status
        diagnosticDetails.text = details
        
        if (hasIssues) {
            diagnosticIcon.setColorFilter(0xFFFF5252.toInt())
            diagnosticStatus.setTextColor(0xFFFF5252.toInt())
        } else {
            diagnosticIcon.setColorFilter(0xFF00E676.toInt())
            diagnosticStatus.setTextColor(0xFFFFFFFF.toInt())
        }
    }

    private fun update3DView(
        detections: List<Detection>,
        lanePositions: Map<Int, PlanarDistanceEstimator.LanePositionResult>,
        depthData: FloatArray?,
        depthSize: Size?,
        bitmap: android.graphics.Bitmap,
        predictor: DepthProPredictor?
    ) {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        
        // Player car position (fixed in 3D space)
        val playerCarX = 0f
        val playerCarZ = -3.0f
        
        val glObjects = detections.mapIndexedNotNull { index, det ->
            val depthM = if (predictor != null && depthData != null && depthSize != null) {
                predictor.boxDistanceModeM(det.box, depthData, depthSize, Size(bitmap.width, bitmap.height))
            } else null
            val fusedPlanar = if (depthM == null) {
                PlanarDistanceEstimator.estimateGroundDistance(
                    det.box, det.label, bitmap.height,
                    PlanarDistanceEstimator.refineBottom(det.box, pixels, bitmap.width, bitmap.height, 24)
                )
            } else null
            val finalDistance = depthM ?: fusedPlanar ?: return@mapIndexedNotNull null
            
            if (finalDistance <= 0f || finalDistance > 50f) return@mapIndexedNotNull null
            
            val lanePos = lanePositions[index]
            val lateralOffset = lanePos?.lateralOffset ?: 0f
            
            // Convert to 3D world coordinates RELATIVE to player car
            // X: lateral offset from player car (-2 to 2 meters for road width)
            // Y: ground level (same as player)
            // Z: distance ahead of player car (negative Z is forward)
            val worldX = playerCarX + (lateralOffset * 2f)
            val worldY = -4.0f // Same ground level as player
            val worldZ = playerCarZ - finalDistance  // Objects ahead of player
            
            MyGLRenderer.DetectionObject(
                det.label,
                worldX,
                worldY,
                worldZ
            )
        }
        
        glSurfaceView.updateDetections(glObjects)
    }

    override fun onDestroy() {
        try { ecoLogger?.stop() } catch (_: Exception) {}
        ecoLogger = null
        try { drivingStylePredictor?.close() } catch (_: Exception) {}
        drivingStylePredictor = null
        cameraExecutor.shutdown()
        super.onDestroy()
    }
}
