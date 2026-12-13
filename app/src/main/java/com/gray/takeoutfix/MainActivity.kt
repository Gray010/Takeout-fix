package com.gray.takeoutfix

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.exifinterface.media.ExifInterface
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val media = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "dng", "tif", "tiff",
        "mp4", "mov", "m4v", "3gp")
    private val exifWritable = setOf("jpg", "jpeg", "png", "webp") // what androidx ExifInterface can save

    private lateinit var src: EditText
    private lateinit var dst: EditText
    private lateinit var start: Button
    private lateinit var bar: ProgressBar
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sd = Environment.getExternalStorageDirectory().path
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 48, 48, 48) }
        col.addView(TextView(this).apply { text = "Unzipped Takeout folder" })
        src = EditText(this).apply { setText("$sd/Download/Takeout") }
        col.addView(src)
        col.addView(TextView(this).apply { text = "Output folder (must not exist yet)" })
        dst = EditText(this).apply { setText("$sd/Pictures/Takeout_fixed") }
        col.addView(dst)
        start = Button(this).apply { text = "Start" }
        col.addView(start)
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        col.addView(bar)
        status = TextView(this).apply { setTextIsSelectable(true) }
        col.addView(status)
        setContentView(ScrollView(this).apply { addView(col) })
        start.setOnClickListener { if (hasAccess()) begin() else askAccess() }
    }

    private fun hasAccess() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun askAccess() {
        status.text = "Allow file access, then come back and tap Start again."
        if (Build.VERSION.SDK_INT >= 30) {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    private fun begin() {
        val s = File(src.text.toString().trim())
        val d = File(dst.text.toString().trim())
        if (!s.isDirectory) { status.text = "Not a folder: $s"; return }
        if (d.exists()) { status.text = "Output already exists, pick a new folder: $d"; return }
        start.isEnabled = false
        Thread { process(s, d) }.start()
    }

    private fun ui(block: () -> Unit) = runOnUiThread(block)

    private fun process(srcDir: File, dstDir: File) {
        try {
            val files = srcDir.walkTopDown().filter { it.isFile && it.extension.lowercase() in media }.toList()
            ui { bar.max = files.size; status.text = "Found ${files.size} photos/videos. Working..." }
            val jsonCache = HashMap<File, List<String>>()
            val unmatched = ArrayList<String>()
            val outputs = ArrayList<String>()
            var fixed = 0
            files.forEachIndexed { i, f ->
                val out = File(dstDir, f.relativeTo(srcDir).path)
                out.parentFile?.mkdirs()
                f.copyTo(out)
                outputs += out.path
                val dir = f.parentFile!!
                val jsons = jsonCache.getOrPut(dir) {
                    dir.list()?.filter { it.lowercase().endsWith(".json") } ?: emptyList()
                }
                val j = Matcher.findJson(f.name, jsons)
                if (j == null) {
                    unmatched += f.path
                } else {
                    try {
                        apply(out, JSONObject(File(dir, j).readText()))
                        fixed++
                    } catch (e: Exception) {
                        unmatched += "${f.path}  (${e.message})"
                    }
                }
                if (i % 10 == 0) ui { bar.progress = i }
            }
            File(dstDir, "unmatched.txt").writeText(unmatched.joinToString("\n"))
            MediaScannerConnection.scanFile(this, outputs.toTypedArray(), null, null)
            ui {
                bar.progress = bar.max
                status.text = "Done. Fixed: $fixed. No JSON / failed: ${unmatched.size} " +
                    "(listed in unmatched.txt in the output folder).\n\n" + unmatched.take(50).joinToString("\n")
                start.isEnabled = true
            }
        } catch (e: Exception) {
            ui { status.text = "Stopped: ${e.message}"; start.isEnabled = true }
        }
    }

    private fun apply(out: File, meta: JSONObject) {
        val ts = meta.optJSONObject("photoTakenTime")?.optString("timestamp")?.toLongOrNull() ?: 0L
        if (out.extension.lowercase() in exifWritable) {
            val exif = ExifInterface(out.path)
            if (ts > 0) {
                val date = Date(ts * 1000)
                val d = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(date) // phone's time zone
                val off = SimpleDateFormat("XXX", Locale.US).format(date)
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, d)
                exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, d)
                exif.setAttribute(ExifInterface.TAG_DATETIME, d)
                exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, off)
                exif.setAttribute(ExifInterface.TAG_OFFSET_TIME, off)
            }
            var geo = meta.optJSONObject("geoData")
            if (geo == null || geo.optDouble("latitude", 0.0) == 0.0) geo = meta.optJSONObject("geoDataExif")
            val lat = geo?.optDouble("latitude", 0.0) ?: 0.0
            val lon = geo?.optDouble("longitude", 0.0) ?: 0.0
            if (lat != 0.0 || lon != 0.0) {
                exif.setLatLong(lat, lon)
                exif.setAltitude(geo?.optDouble("altitude", 0.0) ?: 0.0)
            }
            val desc = meta.optString("description").trim()
            if (desc.isNotEmpty()) exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, desc)
            exif.saveAttributes()
        }
        // shortcut: HEIC/videos only get the file date (ExifInterface can't write them); Gallery sorts by it
        if (ts > 0) out.setLastModified(ts * 1000)
    }
}
