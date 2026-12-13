package com.gray.takeoutfix

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.exifinterface.media.ExifInterface
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val media = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "dng", "tif", "tiff",
        "mp4", "mov", "m4v", "3gp")
    private val exifWritable = setOf("jpg", "jpeg", "png", "webp") // what androidx ExifInterface can save

    private data class Opts(val copy: Boolean, val byMonth: Boolean, val date: Boolean,
                            val gps: Boolean, val desc: Boolean, val join: Boolean)

    private lateinit var src: EditText
    private lateinit var dst: EditText
    private lateinit var mode: RadioGroup
    private lateinit var outBox: View
    private lateinit var start: Button
    private lateinit var bar: ProgressBar
    private lateinit var counter: TextView
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView

    // worker-thread state
    private var done = 0; private var total = 0; private var fixed = 0; private var joined = 0
    private var noJson = 0; private var dups = 0; private var failed = 0
    private val pending = StringBuilder()
    private var lastFlush = 0L
    private var logFile: BufferedWriter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        src = findViewById(R.id.src); dst = findViewById(R.id.dst); mode = findViewById(R.id.mode)
        outBox = findViewById(R.id.outBox); start = findViewById(R.id.start); bar = findViewById(R.id.bar)
        counter = findViewById(R.id.counter); logView = findViewById(R.id.log); logScroll = findViewById(R.id.logScroll)

        val sd = Environment.getExternalStorageDirectory().path
        src.setText("$sd/Download/Takeout")
        dst.setText("$sd/Pictures/Takeout_fixed")
        findViewById<Button>(R.id.pickSrc).setOnClickListener { pick(REQ_SRC) }
        findViewById<Button>(R.id.pickDst).setOnClickListener { pick(REQ_DST) }
        mode.setOnCheckedChangeListener { _, id -> outBox.visibility = if (id == R.id.modeCopy) View.VISIBLE else View.GONE }
        start.setOnClickListener { if (hasAccess()) begin() else askAccess() }
    }

    // ---------- folder picking ----------

    @Suppress("DEPRECATION")
    private fun pick(req: Int) = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), req)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        val path = treeToPath(uri)
        if (path == null) {
            logView.text = "Pick the folder through your phone's storage (☰ → phone name / Internal storage), " +
                "not the Downloads or Recent shortcuts.\n"
            return
        }
        if (requestCode == REQ_SRC) src.setText(path) else dst.setText(freeName(File(path, "Takeout_fixed")).path)
    }

    /** Folder picker gives a content URI; with all-files access we work on the real path behind it. */
    private fun treeToPath(uri: Uri): String? {
        if (uri.authority != "com.android.externalstorage.documents") return null
        val id = DocumentsContract.getTreeDocumentId(uri) // e.g. "primary:Download/Takeout"
        val vol = id.substringBefore(':')
        val rel = id.substringAfter(':', "")
        val base = if (vol == "primary") Environment.getExternalStorageDirectory().path else "/storage/$vol"
        return if (rel.isEmpty()) base else "$base/$rel"
    }

    private fun freeName(f: File): File {
        if (!f.exists()) return f
        val dot = if (f.extension.isEmpty()) "" else "." + f.extension
        var n = 2
        while (true) {
            val c = File(f.parentFile, "${f.nameWithoutExtension} ($n)$dot")
            if (!c.exists()) return c
            n++
        }
    }

    // ---------- permission ----------

    private fun hasAccess() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun askAccess() {
        logView.text = "Allow file access, then come back and tap Start again.\n"
        if (Build.VERSION.SDK_INT >= 30) {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    // ---------- run ----------

    private fun begin() {
        val o = Opts(
            copy = mode.checkedRadioButtonId == R.id.modeCopy,
            byMonth = findViewById<RadioGroup>(R.id.layoutGroup).checkedRadioButtonId == R.id.byMonth,
            date = findViewById<CheckBox>(R.id.optDate).isChecked,
            gps = findViewById<CheckBox>(R.id.optGps).isChecked,
            desc = findViewById<CheckBox>(R.id.optDesc).isChecked,
            join = findViewById<CheckBox>(R.id.optJoin).isChecked,
        )
        val s = File(src.text.toString().trim())
        val d = File(dst.text.toString().trim())
        if (!s.isDirectory) { logView.text = "Not a folder: $s\n"; return }
        if (o.copy) {
            if (d.exists()) { logView.text = "Output already exists, pick a new folder: $d\n"; return }
            if (d.canonicalPath.startsWith(s.canonicalPath + "/")) { logView.text = "Output can't be inside the Takeout folder.\n"; return }
            run(s, d, o)
        } else {
            AlertDialog.Builder(this)
                .setTitle("Fix in place?")
                .setMessage("This overwrites the original files" + (if (o.join) " and deletes the joined motion-photo MP4s" else "") +
                    ". There is no undo.")
                .setPositiveButton("Overwrite") { _, _ -> run(s, null, o) }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun run(s: File, d: File?, o: Opts) {
        start.isEnabled = false
        logView.text = ""
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Thread { process(s, d, o) }.start()
    }

    private fun ui(block: () -> Unit) = runOnUiThread(block)

    private fun log(line: String) {
        logFile?.apply { write(line); newLine() }
        pending.append(line).append('\n')
        flush(false)
    }

    private fun flush(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastFlush < 200) return
        lastFlush = now
        val chunk = pending.toString(); pending.setLength(0)
        val c = "$done/$total · fixed $fixed · joined $joined · no JSON $noJson · dup $dups · failed $failed"
        val p = done
        ui {
            logView.append(chunk)
            if (logView.text.length > 60000) logView.text = logView.text.toString().takeLast(40000)
            counter.text = c
            bar.progress = p
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun process(srcRoot: File, dstRoot: File?, o: Opts) {
        done = 0; fixed = 0; joined = 0; noJson = 0; dups = 0; failed = 0
        val logRoot = dstRoot ?: srcRoot
        val unmatched = ArrayList<String>()
        val touched = ArrayList<String>()
        try {
            logRoot.mkdirs()
            logFile = File(logRoot, "takeout_fix_log.txt").bufferedWriter()
            val byDir = srcRoot.walkTopDown().filter { it.isFile }.groupBy { it.parentFile!! }
            total = byDir.values.sumOf { fs -> fs.count { it.extension.lowercase() in media } }
            ui { bar.max = total }
            log("$ takeout-fix ${if (o.copy) "copy" else "in-place"}${if (o.byMonth) " year/month" else ""} · $total files")

            for ((dir, files) in byDir) {
                val names = files.map { it.name }
                val jsons = names.filter { it.lowercase().endsWith(".json") }
                val pairs = if (!o.join) emptyMap<String, String>() else Motion.pairs(names).filter { (j, v) ->
                    isShortVideo(File(dir, v)) && !Motion.alreadyMotion(File(dir, j))
                }
                val pairedVideos = pairs.values.toSet()

                for (f in files) {
                    if (f.extension.lowercase() !in media) continue
                    done++
                    if (f.name in pairedVideos) { log("· ${f.name}  → joined into its photo"); continue }
                    val j = Matcher.findJson(f.name, jsons)
                    val meta = j?.let { runCatching { JSONObject(File(dir, it).readText()) }.getOrNull() }
                    val ts = meta?.optJSONObject("photoTakenTime")?.optString("timestamp")?.toLongOrNull() ?: 0L
                    try {
                        val target = if (!o.copy) f else {
                            val rel = if (o.byMonth) (if (ts > 0) SimpleDateFormat("yyyy/MM", Locale.US).format(Date(ts * 1000))
                                else "Unknown date") + "/" + f.name else f.relativeTo(srcRoot).path
                            var t = File(dstRoot, rel)
                            if (t.exists() && t.length() == f.length()) { dups++; log("= ${f.name}  duplicate, skipped"); continue }
                            if (t.exists()) t = freeName(t)
                            t.parentFile?.mkdirs()
                            f.copyTo(t)
                            t
                        }
                        val parts = ArrayList<String>()
                        if (meta != null) parts += applyMeta(target, meta, ts, o)
                        pairs[f.name]?.let { v ->
                            val vf = File(dir, v)
                            Motion.join(target, vf)
                            if (!o.copy) vf.delete()
                            joined++; parts += "motion"
                        }
                        if (o.date && ts > 0) target.setLastModified(ts * 1000)
                        touched += target.path
                        if (meta == null) {
                            noJson++; unmatched += f.path
                            log("✗ ${f.name}  ${if (j == null) "no JSON" else "bad JSON"}${if (parts.isEmpty()) "" else " · " + parts.joinToString("+")}")
                        } else {
                            fixed++
                            log("✓ ${f.name}  ${parts.joinToString("+").ifEmpty { "nothing to write" }}")
                        }
                    } catch (e: Exception) {
                        failed++; unmatched += "${f.path}  (${e.message})"
                        log("✗ ${f.name}  ERROR ${e.message}")
                    }
                }
            }
            File(logRoot, "unmatched.txt").writeText(unmatched.joinToString("\n"))
            log("$ done · unmatched list: ${File(logRoot, "unmatched.txt").path}")
        } catch (e: Exception) {
            log("$ stopped: ${e.message}")
        } finally {
            flush(true)
            logFile?.close(); logFile = null
            MediaScannerConnection.scanFile(this, touched.toTypedArray(), null, null)
            ui {
                start.isEnabled = true
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    private fun isShortVideo(f: File): Boolean {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.path)
            (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: Long.MAX_VALUE) <= 6000
        } catch (e: Exception) {
            false
        } finally {
            r.release()
        }
    }

    /** Writes the chosen fields; returns what was written, for the log. */
    private fun applyMeta(out: File, meta: JSONObject, ts: Long, o: Opts): List<String> {
        val parts = ArrayList<String>()
        var geo = meta.optJSONObject("geoData")
        if (geo == null || geo.optDouble("latitude", 0.0) == 0.0) geo = meta.optJSONObject("geoDataExif")
        val lat = geo?.optDouble("latitude", 0.0) ?: 0.0
        val lon = geo?.optDouble("longitude", 0.0) ?: 0.0
        val desc = meta.optString("description").trim()
        val writeDate = o.date && ts > 0
        val writeGps = o.gps && (lat != 0.0 || lon != 0.0)
        val writeDesc = o.desc && desc.isNotEmpty()

        if (out.extension.lowercase() in exifWritable && (writeDate || writeGps || writeDesc)) {
            val exif = ExifInterface(out.path)
            if (writeDate) {
                val date = Date(ts * 1000)
                val d = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(date) // phone's time zone
                val off = SimpleDateFormat("XXX", Locale.US).format(date)
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, d)
                exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, d)
                exif.setAttribute(ExifInterface.TAG_DATETIME, d)
                exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, off)
                exif.setAttribute(ExifInterface.TAG_OFFSET_TIME, off)
                parts += "date"
            }
            if (writeGps) {
                exif.setLatLong(lat, lon)
                exif.setAltitude(geo?.optDouble("altitude", 0.0) ?: 0.0)
                parts += "GPS"
            }
            if (writeDesc) {
                exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, desc)
                parts += "desc"
            }
            exif.saveAttributes()
        } else if (writeDate) {
            // shortcut: HEIC/videos only get the file date (ExifInterface can't write them); Gallery sorts by it
            parts += "file date"
        }
        return parts
    }

    companion object {
        private const val REQ_SRC = 1
        private const val REQ_DST = 2
    }
}
