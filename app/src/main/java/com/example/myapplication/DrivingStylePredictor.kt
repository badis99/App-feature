package com.example.myapplication

import android.content.Context
import android.util.Log
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import java.io.BufferedReader
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.concurrent.thread

class DrivingStylePredictor(private val context: Context) {
    private val TAG = "DrivingStylePredictor"
    private var interpreter: Interpreter? = null
    private var featureColumns: List<String> = emptyList()
    private var classes: List<String> = emptyList()
    
    private var currentSampleIndex = 0
    private val sampleFeatures = mutableListOf<FloatArray>()
    private var isRunning = false
    private var predictorThread: Thread? = null
    
    interface PredictionListener {
        fun onPrediction(aggressive: Float, calm: Float, normal: Float, predictedClass: String)
    }
    
    private var listener: PredictionListener? = null
    
    fun setListener(listener: PredictionListener) {
        this.listener = listener
    }
    
    fun load(): Boolean {
        return try {
            // Load model
            val modelBuffer = loadModelFile("driving_style_model.tflite")
            interpreter = Interpreter(modelBuffer)
            Log.d(TAG, "Model loaded successfully")
            
            // Load metadata
            val featuresJson = context.assets.open("driving_style_features.json").bufferedReader().use { it.readText() }
            val json = JSONObject(featuresJson)
            
            val columnsArray = json.getJSONArray("feature_columns")
            featureColumns = List(columnsArray.length()) { columnsArray.getString(it) }
            
            val classesArray = json.getJSONArray("classes")
            classes = List(classesArray.length()) { classesArray.getString(it) }
            
            Log.d(TAG, "Features: ${featureColumns.size}, Classes: $classes")
            
            // Load sample data
            loadSampleData()
            
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load model", e)
            false
        }
    }
    
    private fun loadModelFile(filename: String): MappedByteBuffer {
        val fileDescriptor = context.assets.openFd(filename)
        val inputStream = FileInputStream(fileDescriptor.fileDescriptor)
        val fileChannel = inputStream.channel
        val startOffset = fileDescriptor.startOffset
        val declaredLength = fileDescriptor.declaredLength
        return fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)
    }
    
    private fun loadSampleData() {
        try {
            val reader = BufferedReader(InputStreamReader(context.assets.open("sample_window_features.csv")))
            val header = reader.readLine() // Skip header
            
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val values = line!!.split(",").map { it.toFloatOrNull() ?: 0f }
                if (values.size == 27) {
                    sampleFeatures.add(values.toFloatArray())
                }
            }
            reader.close()
            
            Log.d(TAG, "Loaded ${sampleFeatures.size} sample windows")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load sample data", e)
            // Create a default sample if loading fails
            sampleFeatures.add(FloatArray(27) { 0f })
        }
    }
    
    fun start(intervalSeconds: Int = 3) {
        if (isRunning) return
        
        isRunning = true
        predictorThread = thread {
            while (isRunning) {
                try {
                    if (sampleFeatures.isNotEmpty()) {
                        val features = sampleFeatures[currentSampleIndex % sampleFeatures.size]
                        val (probs, predicted) = predict(features)
                        
                        listener?.onPrediction(
                            aggressive = probs[0] * 100f,  // aggressive
                            calm = probs[1] * 100f,        // calm
                            normal = probs[2] * 100f,      // normal
                            predictedClass = predicted
                        )
                        
                        Log.d(TAG, "Prediction: $predicted (A:${String.format("%.1f", probs[0]*100)}% C:${String.format("%.1f", probs[1]*100)}% N:${String.format("%.1f", probs[2]*100)}%)")
                        
                        currentSampleIndex++
                    }
                    
                    Thread.sleep((intervalSeconds * 1000).toLong())
                } catch (e: InterruptedException) {
                    break
                } catch (e: Exception) {
                    Log.e(TAG, "Prediction error", e)
                }
            }
        }
    }
    
    fun predict(features: FloatArray): Pair<FloatArray, String> {
        if (interpreter == null) {
            Log.w(TAG, "Interpreter not initialized")
            return Pair(floatArrayOf(0.33f, 0.33f, 0.34f), "normal")
        }
        
        if (features.size != 27) {
            Log.w(TAG, "Invalid feature size: ${features.size}, expected 27")
            return Pair(floatArrayOf(0.33f, 0.33f, 0.34f), "normal")
        }
        
        // Prepare input buffer
        val inputBuffer = ByteBuffer.allocateDirect(27 * 4).order(ByteOrder.nativeOrder())
        features.forEach { inputBuffer.putFloat(it) }
        
        // Prepare output buffer
        val outputBuffer = ByteBuffer.allocateDirect(3 * 4).order(ByteOrder.nativeOrder())
        
        // Run inference
        interpreter?.run(inputBuffer, outputBuffer)
        
        // Extract results
        outputBuffer.rewind()
        val probs = FloatArray(3) { outputBuffer.getFloat() }
        
        // Find predicted class
        val maxIndex = probs.indices.maxByOrNull { probs[it] } ?: 0
        val predicted = classes[maxIndex]
        
        return Pair(probs, predicted)
    }
    
    fun stop() {
        isRunning = false
        predictorThread?.interrupt()
        predictorThread = null
    }
    
    fun close() {
        stop()
        interpreter?.close()
        interpreter = null
    }
}
