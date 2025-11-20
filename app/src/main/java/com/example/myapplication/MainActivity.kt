package com.example.myapplication

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var overlayView: OverlayView
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val generalDetector by lazy { CarDetector(this) }
    private val speedBumpDetector by lazy { SpeedBumpDetector(this) }
    private val rgbPreviewSize = Size(640, 480)
    private var depthProPredictor: DepthProPredictor? = null
    private var tflitePredictor: DepthProTFLitePredictor? = null
    private var depthProLoaded = false
    private var tfliteLoaded = false
    private var lastDepthTensor: FloatArray? = null
    private var lastDepthSize: Size? = null
    private var frameCounter = 0
    private val depthProEveryNFrames = 5 // throttle inference
    // Static image test mode: when true we skip camera and run detectors on assets/imagetest.jpg once.
    private val useStaticImage = false
    private var staticImageProcessed = false
    
    // Distance calculation for object pairs
    private val distanceCalculation by lazy { 
        DistanceCalculation(PlanarDistanceEstimator, null).apply {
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
        // Settings removed; using pure DepthPro-based depth estimation.

        if (useStaticImage) {
            // Initialize predictors needed for distance; run after they load.
            initDepthProPredictor()
            initTFLitePredictor()
            runStaticImageOnce()
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED
            ) {
                startCamera()
            } else {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .build().also { it.setSurfaceProvider(previewView.surfaceProvider) }

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setTargetResolution(rgbPreviewSize)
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
            if (useStaticImage && !staticImageProcessed && (!tfliteLoaded)) {
                // If TFLite not loaded yet, allow ONNX depth or fallback planar.
                runStaticImageOnce()
            }
        }
    }

    private fun initTFLitePredictor() {
        if (tflitePredictor != null) return
        tflitePredictor = DepthProTFLitePredictor(this, "models/depth_pro.tflite")
        cameraExecutor.execute {
            val ok = tflitePredictor?.load() == true
            tfliteLoaded = ok
            Log.i("MainActivity", "DepthPro TFLite loaded: $ok")
            if (useStaticImage && !staticImageProcessed) {
                // Prefer running with TFLite depth available.
                runStaticImageOnce()
            }
        }
    }

    private fun processImage(imageProxy: ImageProxy) {
        try {
            val base = ImageUtils.imageProxyToBitmap(imageProxy)
            if (base != null) {
                val rotation = imageProxy.imageInfo.rotationDegrees
                val rotated = ImageUtils.rotateBitmap(base, rotation)
                // Enable debug if needed (could toggle via build config or UI later)
                PlanarDistanceEstimator.debugEnabled = true
                // Attempt calibration load once
                if (frameCounter == 0) {
                    PlanarDistanceEstimator.loadRowCalibration(this)
                }
                val general = generalDetector.detect(rotated)
                val bumps = speedBumpDetector.detect(rotated)
                val merged = ArrayList<Detection>(general.size + bumps.size)
                merged.addAll(general)
                merged.addAll(bumps)

                // Append distance prioritizing depth -> ground plane -> size estimation.
                // Run DepthPro prediction every N frames, store latest depth tensor.
                        if (tfliteLoaded) {
                            // Prefer TFLite predictor if available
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
                // Pixel refinement for live frame (costly; optional - keep region small)
                val pixels = IntArray(rotated.width * rotated.height)
                rotated.getPixels(pixels, 0, rotated.width, 0, 0, rotated.width, rotated.height)
                // Calculate lane positions for vehicles
                val lanePositions = mutableMapOf<Int, PlanarDistanceEstimator.LanePositionResult>()
                
                val withDistance = merged.mapIndexed { index, det ->
                    val refinedBottom = PlanarDistanceEstimator.refineBottom(det.box, pixels, rotated.width, rotated.height, 24)
                    val depthM = if (predictor != null && depthData != null && depthSize != null) {
                        predictor.boxDistanceModeM(det.box, depthData, depthSize, Size(rotated.width, rotated.height))
                    } else null
                    val fusedPlanar = if (depthM == null) PlanarDistanceEstimator.estimateGroundDistance(det.box, det.label, rotated.height, refinedBottom) else null
                    val finalDistance = depthM ?: fusedPlanar
                    
                    // Estimate lane position for vehicles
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
                
                // Calculate distances between objects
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
                
                runOnUiThread { 
                    overlayView.updateLanePositions(lanePositions)
                    overlayView.updateDetectionsWithDistance(withDistance, rotated.width, rotated.height, distanceResult)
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

    private fun runStaticImageOnce() {
        if (staticImageProcessed) return
        try {
            assets.open("imagetest.jpg").use { stream ->
                val bmp = BitmapFactory.decodeStream(stream) ?: return
                // Simple heuristic intrinsics if not calibrated yet: fx, fy proportionate to width.
                if (PlanarDistanceEstimator.fx < 10f) {
                    PlanarDistanceEstimator.setIntrinsics(bmp.width * 1.2f, bmp.width * 1.2f, bmp.width / 2f, bmp.height / 2f)
                }
                val general = generalDetector.detect(bmp)
                val bumps = speedBumpDetector.detect(bmp)
                val merged = ArrayList<Detection>(general.size + bumps.size)
                merged.addAll(general)
                merged.addAll(bumps)
                val predictor = depthProPredictor
                val depthData = lastDepthTensor
                val depthSize = lastDepthSize
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                
                // Calculate lane positions for vehicles in static image
                val lanePositionsStatic = mutableMapOf<Int, PlanarDistanceEstimator.LanePositionResult>()
                
                val withDistance = merged.mapIndexed { index, det ->
                    val refinedBottom = PlanarDistanceEstimator.refineBottom(det.box, pixels, bmp.width, bmp.height, 28)
                    val depthM = if (predictor != null && depthData != null && depthSize != null) {
                        predictor.boxDistanceModeM(det.box, depthData, depthSize, Size(bmp.width, bmp.height))
                    } else null
                    val planarM = if (depthM == null) PlanarDistanceEstimator.estimateGroundDistance(det.box, det.label, bmp.height, refinedBottom) else null
                    val finalDistance = depthM ?: planarM
                    
                    // Estimate lane position for vehicles
                    val isVehicle = det.label.lowercase().let { 
                        it.contains("car") || it.contains("truck") || it.contains("bus") 
                    }
                    if (isVehicle) {
                        val lanePos = PlanarDistanceEstimator.estimateLanePosition(
                            det.box, 
                            bmp.width, 
                            bmp.height,
                            finalDistance
                        )
                        lanePositionsStatic[index] = lanePos
                        Log.i("LaneDetection", "Static image ${det.label}: ${lanePos.position} " +
                            "(AR=${String.format("%.2f", lanePos.aspectRatio)}, " +
                            "conf=${String.format("%.2f", lanePos.confidence)})")
                    }
                    
                    val distanceStr = when {
                        depthM != null -> String.format("%.2fm", depthM)
                        planarM != null -> String.format("%.2fm", planarM)
                        else -> "~"
                    }
                    Detection(det.box, "${det.label} $distanceStr", det.score)
                }
                
                // Calculate distances between objects for static image
                val distanceResult = if (merged.size >= 2) {
                    distanceCalculation.calculate(
                        boxes = merged.map { it.box },
                        labels = merged.map { it.label },
                        confidences = merged.map { it.score },
                        frameWidth = bmp.width,
                        frameHeight = bmp.height,
                        depthMap = depthData,
                        depthWidth = depthSize?.width ?: 0,
                        depthHeight = depthSize?.height ?: 0
                    )
                } else null
                
                overlayView.updateLanePositions(lanePositionsStatic)
                overlayView.updateDetectionsWithDistance(withDistance, bmp.width, bmp.height, distanceResult)
                if (distanceResult != null) {
                    Log.i("DistanceCalc", "Static image: ${distanceCalculation.getSummary(distanceResult)}")
                }
                staticImageProcessed = true
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Static image processing failed: ${e.message}")
        }
    }


    override fun onResume() { super.onResume(); if (!useStaticImage) initDepthProPredictor() }
}
