package com.example.myapplication

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.Toolbar
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_recordings)

        val toolbar = findViewById<Toolbar>(R.id.recordingsToolbar)
        toolbar.title = "Recordings"
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        toolbar.setNavigationOnClickListener { finish() }

        val container = findViewById<LinearLayout>(R.id.recordingsList)
        container.removeAllViews()

        // Look for recordings in externalCacheDir/sudden_impacts then filesDir
        val dirCandidates = listOfNotNull(externalCacheDir, filesDir).map { File(it, "sudden_impacts") }
        val dir = dirCandidates.firstOrNull { it.exists() } ?: dirCandidates.firstOrNull() ?: File(filesDir, "sudden_impacts")
        if (!dir.exists()) dir.mkdirs()

        // Keep images if present (we now save images + JSON). No cleanup performed.

        // Only show JSON detection files
        val files = dir.listFiles()?.filter { it.isFile && it.extension.equals("json", ignoreCase = true) }?.sortedByDescending { it.lastModified() } ?: emptyList()

        val inflater = LayoutInflater.from(this)
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        for (f in files) {
            val item = inflater.inflate(R.layout.item_recording, container, false) as ViewGroup
            val thumb = item.findViewById<ImageView>(R.id.recordingThumbnail)
            val title = item.findViewById<TextView>(R.id.recordingTitle)
            val subtitle = item.findViewById<TextView>(R.id.recordingSubtitle)
            val open = item.findViewById<ImageButton>(R.id.buttonOpen)

            title.text = f.name

            // Parse JSON to get frames_count
            var framesCount = 0
            try {
                val txt = f.readText()
                val root = org.json.JSONObject(txt)
                framesCount = root.optInt("frames_count", -1)
            } catch (_: Exception) {}

            subtitle.text = if (framesCount >= 0) "${dateFmt.format(Date(f.lastModified()))} • ${framesCount} frames" else "${dateFmt.format(Date(f.lastModified()))} • ${formatSize(f.length())}"

            // Try to show a thumbnail if the JSON references an image filename
            try {
                val txt = f.readText()
                val root = org.json.JSONObject(txt)
                val frames = root.optJSONArray("frames") ?: org.json.JSONArray()
                val firstFrame = if (frames.length() > 0) frames.optJSONObject(0) else null
                val thumbName = firstFrame?.optString("image") ?: ""
                if (thumbName.isNotEmpty()) {
                    val imgFile = File(dir, thumbName)
                    if (imgFile.exists()) {
                        val bmp = BitmapFactory.decodeFile(imgFile.absolutePath)
                        thumb.setImageBitmap(bmp)
                        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
                    } else {
                        thumb.setImageResource(android.R.drawable.ic_menu_info_details)
                        thumb.scaleType = ImageView.ScaleType.CENTER
                    }
                } else {
                    thumb.setImageResource(android.R.drawable.ic_menu_info_details)
                    thumb.scaleType = ImageView.ScaleType.CENTER
                }
            } catch (e: Exception) {
                thumb.setImageResource(android.R.drawable.ic_menu_info_details)
                thumb.scaleType = ImageView.ScaleType.CENTER
            }

            item.setOnClickListener { showJsonDialog(f) }
            open.setOnClickListener { showJsonDialog(f) }

            container.addView(item)
        }

        if (files.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No recordings saved yet"
                setTextColor(0xFFAAAAAA.toInt())
                textSize = 14f
                setPadding(12, 20, 12, 20)
            }
            container.addView(empty)
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var b = bytes.toDouble()
        var u = 0
        while (b >= 1024 && u < units.size - 1) { b /= 1024; u++ }
        return String.format(Locale.US, "%.1f %s", b, units[u])
    }

    private fun openFile(f: File) {
        // For JSON files, show parsed content in a dialog
        showJsonDialog(f)
    }

    private fun showJsonDialog(f: File) {
        try {
            val txt = f.readText()
            val root = org.json.JSONObject(txt)
            val frames = root.optJSONArray("frames") ?: org.json.JSONArray()

            val sb = StringBuilder()
            sb.append("File: ${f.name}\n\n")
            for (i in 0 until frames.length()) {
                val fr = frames.optJSONObject(i) ?: continue
                val dets = fr.optJSONArray("detections") ?: org.json.JSONArray()
                sb.append("Frame ${fr.optInt("index")} - ${dets.length()} detections\n")
                for (j in 0 until dets.length()) {
                    val d = dets.optJSONObject(j)
                    if (d != null) {
                        sb.append("  - ${d.optString("label")} ${d.optDouble("score")} [${d.optDouble("left")},${d.optDouble("top")},${d.optDouble("right")},${d.optDouble("bottom")} ]\n")
                    }
                }
                sb.append("\n")
            }

            val tv = TextView(this).apply {
                text = sb.toString()
                setTextAppearance(android.R.style.TextAppearance_Medium)
                setPadding(12,12,12,12)
                isVerticalScrollBarEnabled = true
            }

            val scroll = ScrollView(this)
            scroll.addView(tv)

            AlertDialog.Builder(this)
                .setTitle(f.name)
                .setView(scroll)
                .setPositiveButton("Close", null)
                .show()
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "Failed to open JSON: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
