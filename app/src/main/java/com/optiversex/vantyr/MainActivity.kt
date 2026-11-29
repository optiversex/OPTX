package com.optiversex.vantyr

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor()

    private var uri: Uri? = null
    private var source: Source? = null
    private var displayName = "video.mp4"
    private var running = false
    private var transformer: Transformer? = null

    private lateinit var info: TextView
    private lateinit var status: TextView
    private lateinit var bar: ProgressBar
    private lateinit var pick: Button
    private lateinit var start: Button
    private lateinit var modes: RadioGroup
    private lateinit var custom: EditText

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(20))
            setBackgroundColor(Color.parseColor("#0E0E10"))
        }
        fun tv(text: String, size: Float, color: String = "#FFFFFF") = TextView(this).apply {
            this.text = text; textSize = size; setTextColor(Color.parseColor(color))
        }
        root.addView(tv("Vantyr", 28f))
        root.addView(tv("Optiverse X Method \u00B7 offline", 13f, "#9A9AA2"))

        pick = Button(this).apply { text = "Choose video"; setOnClickListener { choose() } }
        root.addView(pick, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })

        info = tv("No video selected.", 14f, "#C8C8D0")
        root.addView(info, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        modes = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        fun rb(id: Int, label: String) = RadioButton(this).apply {
            this.id = 100 + id; text = label; setTextColor(Color.WHITE)
        }
        modes.addView(rb(Plan.AUTO, "Auto (recommended)"))
        modes.addView(rb(Plan.ORIGINAL, "Original (video untouched)"))
        modes.addView(rb(Plan.CUSTOM, "Custom bitrate (Mbps)"))
        modes.check(100 + Plan.AUTO)
        root.addView(modes, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        custom = EditText(this).apply {
            hint = "e.g. 12"; inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
        }
        root.addView(custom, LinearLayout.LayoutParams(-1, -2))

        start = Button(this).apply { text = "Start"; isEnabled = false; setOnClickListener { go() } }
        root.addView(start, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        status = tv("", 14f, "#C8C8D0").apply { gravity = Gravity.START }
        root.addView(status)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0E0E10"))
            addView(root, ViewGroup.LayoutParams(-1, -2))
        })
    }

    private fun choose() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "video/*"
        }
        startActivityForResult(i, 1)
    }

    @Deprecated("simple picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1 || resultCode != RESULT_OK) return
        val u = data?.data ?: return
        uri = u
        displayName = queryName(u)
        info.text = "Reading video\u2026"
        start.isEnabled = false
        bg.execute {
            try {
                val s = probe(u)
                main.post {
                    source = s
                    info.text = "$displayName\n${s.width}\u00D7${s.height} \u00B7 " +
                        (if (s.mime == "video/hevc") "HEVC" else s.mime.removePrefix("video/").uppercase()) +
                        " \u00B7 " + (if (s.bitrate > 0) "%.1f Mbps".format(s.bitrate / 1e6) else "bitrate unknown") +
                        (if (s.hdr) " \u00B7 HDR (kept untouched)" else "")
                    start.isEnabled = true
                }
            } catch (e: Exception) {
                main.post { info.text = "Can't read this video: ${e.message}" }
            }
        }
    }

    private fun queryName(u: Uri): String {
        contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0) ?: "video.mp4"
        }
        return "video.mp4"
    }

    private fun probe(u: Uri): Source {
        var w = 0; var h = 0; var mime = ""; var br = 0L; var hdr = false
        val ex = MediaExtractor()
        try {
            ex.setDataSource(this, u, null)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("video/")) {
                    mime = m
                    w = f.getInteger(MediaFormat.KEY_WIDTH); h = f.getInteger(MediaFormat.KEY_HEIGHT)
                    if (f.containsKey(MediaFormat.KEY_BIT_RATE)) br = f.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                    if (f.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                        val t = f.getInteger(MediaFormat.KEY_COLOR_TRANSFER)
                        hdr = t == MediaFormat.COLOR_TRANSFER_ST2084 || t == MediaFormat.COLOR_TRANSFER_HLG
                    }
                    break
                }
            }
        } finally { ex.release() }
        if (mime.isEmpty()) throw IllegalStateException("no video track")
        if (br <= 0) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(this, u)
                br = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            } finally { r.release() }
        }
        return Source(w, h, br, mime, hdr)
    }

    private fun go() {
        val u = uri ?: return
        val s = source ?: return
        if (running) return
        val mode = modes.checkedRadioButtonId - 100
        val action = try {
            Plan.decide(s, mode, custom.text.toString().toDoubleOrNull() ?: 0.0)
        } catch (e: IllegalArgumentException) {
            status.text = e.message; return
        }
        if (mode == Plan.CUSTOM && (custom.text.toString().toDoubleOrNull() ?: 0.0) <= 0.0) {
            status.text = "Enter a bitrate in Mbps."; return
        }
        running = true; start.isEnabled = false; pick.isEnabled = false; bar.progress = 0
        val raw = File(cacheDir, "vt_raw.mp4").apply { delete() }

        when (action) {
            is Action.Untouched -> {
                status.text = "HDR video: keeping the file exactly as it is\u2026"
                bg.execute {
                    try {
                        contentResolver.openInputStream(u)!!.use { i -> raw.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
                        save(raw)
                    } catch (e: Exception) { fail(e.message) }
                }
            }
            is Action.Copy -> { status.text = "Processing (video copied, no quality loss)\u2026"; export(u, raw, null) }
            is Action.Encode -> {
                status.text = "Encoding HEVC on the GPU at %.1f Mbps\u2026".format(action.bps / 1e6)
                export(u, raw, action.bps)
            }
        }
    }

    private fun export(u: Uri, out: File, bps: Long?) {
        val b = Transformer.Builder(this)
        if (bps != null) {
            b.setVideoMimeType(MimeTypes.VIDEO_H265)
            b.setEncoderFactory(
                DefaultEncoderFactory.Builder(this)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder()
                            .setBitrate(bps.toInt())
                            .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                            .build()
                    )
                    .setEnableFallback(false)
                    .build()
            )
        }
        b.addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                bg.execute { try { save(out) } catch (e: Exception) { fail(e.message) } }
            }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                fail(
                    if (bps != null) "This phone can't encode HEVC at that setting (${exportException.errorCodeName})."
                    else exportException.message
                )
            }
        })
        val t = b.build()
        transformer = t
        t.start(MediaItem.fromUri(u), out.absolutePath)
        val holder = ProgressHolder()
        main.postDelayed(object : Runnable {
            override fun run() {
                if (!running) return
                if (t.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) bar.progress = holder.progress
                main.postDelayed(this, 300)
            }
        }, 300)
    }

    /** Tag the file, then save it to Movies/Vantyr in the gallery. */
    private fun save(raw: File) {
        main.post { status.text = "Writing tags and saving\u2026"; bar.progress = 100 }
        val src = if (source?.hdr == true) raw else File(cacheDir, "vt_tagged.mp4").also {
            it.delete(); Mp4Tagger.inject(raw, it)
        }
        val base = displayName.substringBeforeLast('.', displayName)
        val name = "Vantyr Optimized - $base.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Vantyr")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val dest = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("can't create the output file")
        contentResolver.openOutputStream(dest)!!.use { o -> FileInputStream(src).use { it.copyTo(o, 1 shl 16) } }
        values.clear(); values.put(MediaStore.Video.Media.IS_PENDING, 0)
        contentResolver.update(dest, values, null, null)
        raw.delete(); File(cacheDir, "vt_tagged.mp4").delete()
        main.post {
            running = false; pick.isEnabled = true; start.isEnabled = true
            status.text = "Done. Saved in Movies/Vantyr:\n$name"
        }
    }

    private fun fail(msg: String?) {
        main.post {
            running = false; pick.isEnabled = true; start.isEnabled = true
            status.text = "Failed: ${msg ?: "unknown error"}"
        }
    }

    override fun onDestroy() {
        running = false
        transformer?.cancel()
        super.onDestroy()
    }
}
