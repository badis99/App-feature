package com.example.myapplication

import android.content.Context
import android.util.Log
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.common.FileUtil
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.concurrent.Future

class EcoModelLogger(private val context: Context) {
    private var interpreter: Interpreter? = null
    private var runnerFuture: Future<*>? = null
    @Volatile private var running = false
    private var listener: ((index: Int, total: Int, pred: Float?, gt: Float?) -> Unit)? = null

    fun setListener(l: ((index: Int, total: Int, pred: Float?, gt: Float?) -> Unit)?) { listener = l }

    fun start() {
        if (running) return
        running = true

        val executor = Executors.newSingleThreadExecutor()
        runnerFuture = executor.submit {
            try {
                // Load model from assets (packaged from project-level Eco_Score_mobile_bundle)
                val modelBuffer = FileUtil.loadMappedFile(context, "eco/eco_model_embedded.tflite")
                interpreter = Interpreter(modelBuffer)

                val features = loadFeatures()
                val rows = loadCsvRows()
                if (rows.isEmpty()) {
                    Log.w(TAG, "No rows found in test_batch_10.csv; nothing to log")
                    return@submit
                }

                var i = 0
                while (running && i < rows.size) {
                    val row = rows[i]
                    val (x, gt) = buildInput(features, row)

                    val input = arrayOf(x)
                    val output = FloatArray(1)
                    try {
                        interpreter?.run(input, output)
                        val y = output.getOrNull(0)
                        Log.i(TAG, "row=${i + 1}/${rows.size} eco_score_pred=${fmt(y)}" +
                                (gt?.let { " gt=${fmt(it)}" } ?: ""))
                        listener?.invoke(i + 1, rows.size, y, gt)
                    } catch (e: Exception) {
                        Log.e(TAG, "Inference failed on row ${i + 1}: ${e.message}")
                    }

                    i++
                    // Interval: 3 seconds
                    sleepInterruptibly(3000)
                }
            } catch (e: Exception) {
                Log.e(TAG, "EcoModelLogger error: ${e.message}")
            } finally {
                interpreter?.close()
                interpreter = null
                running = false
            }
        }
    }

    fun stop() {
        running = false
        try { runnerFuture?.cancel(true) } catch (_: Exception) {}
        try { interpreter?.close() } catch (_: Exception) {}
        interpreter = null
    }

    private fun loadFeatures(): List<String> {
        context.assets.open("eco/features.json").use { stream ->
            val text = stream.bufferedReader().readText()
            val obj = JSONObject(text)
            val arr = obj.getJSONArray("features")
            return List(arr.length()) { idx -> arr.getString(idx) }
        }
    }

    private data class CsvRow(val values: List<String>)

    private fun loadCsvRows(): List<CsvRow> {
        context.assets.open("eco/test_batch_10.csv").use { stream ->
            BufferedReader(InputStreamReader(stream)).use { br ->
                val lines = br.lineSequence().toList()
                if (lines.isEmpty()) return emptyList()
                val header = lines.first().split(',').map { it.trim() }
                val rows = mutableListOf<CsvRow>()
                for (i in 1 until lines.size) {
                    val line = lines[i].trim()
                    if (line.isEmpty()) continue
                    val cols = line.split(',').map { it.trim() }
                    // Pad or trim to header size for safety
                    val fixed = when {
                        cols.size < header.size -> cols + List(header.size - cols.size) { "" }
                        cols.size > header.size -> cols.subList(0, header.size)
                        else -> cols
                    }
                    rows.add(CsvRow(fixed))
                }
                return rows
            }
        }
    }

    private fun buildInput(features: List<String>, row: CsvRow): Pair<FloatArray, Float?> {
        // Build header index map from CSV header by re-reading first line
        val header: List<String> = context.assets.open("eco/test_batch_10.csv").use { stream ->
            BufferedReader(InputStreamReader(stream)).use { br ->
                br.readLine()?.split(',')?.map { it.trim() } ?: emptyList()
            }
        }
        val indexByName = header.withIndex().associate { it.value to it.index }

        val x = FloatArray(features.size) { i ->
            val name = features[i]
            val idx = indexByName[name]
            val str = if (idx != null && idx < row.values.size) row.values[idx] else ""
            toFloatOrNaN(str)
        }
        // Optional ground truth in last column named 'eco_score'
        val gtIdx = header.indexOfFirst { it.equals("eco_score", ignoreCase = true) }
        val gt = if (gtIdx >= 0 && gtIdx < row.values.size) row.values[gtIdx].toFloatOrNull() else null
        return x to gt
    }

    private fun toFloatOrNaN(s: String): Float {
        if (s.isEmpty()) return Float.NaN
        return s.toFloatOrNull() ?: Float.NaN
    }

    private fun sleepInterruptibly(ms: Long) {
        try { Thread.sleep(ms) } catch (_: InterruptedException) { /* ignored */ }
    }

    private fun fmt(v: Float?): String = if (v == null || !v.isFinite()) "NaN" else String.format("%.4f", v)

    companion object { private const val TAG = "EcoScore" }
}
