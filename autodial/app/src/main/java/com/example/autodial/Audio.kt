package com.example.autodial

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A saved audio clip in the app's recordings folder. */
data class Clip(val file: File, val durationMs: Long) {
    val name: String get() = file.name
    val sizeBytes: Long get() = file.length()
}

/** Records clips with the microphone, imports audio files, and lists what has been saved. */
object Audio {
    var recording by mutableStateOf(false)
        private set
    var recordingName by mutableStateOf("")
        private set

    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null

    fun dir(context: Context): File = File(context.filesDir, "recordings").apply { mkdirs() }

    fun list(context: Context): List<Clip> =
        dir(context).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }
            ?.map { Clip(it, durationOf(it)) } ?: emptyList()

    private fun durationOf(f: File): Long = runCatching {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(f.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
        } finally {
            mmr.release()
        }
    }.getOrDefault(0L)

    @Suppress("DEPRECATION")
    fun startRecording(context: Context) {
        if (recording) return
        val name = "rec_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".m4a"
        val out = File(dir(context), name)
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioEncodingBitRate(96_000)
        r.setAudioSamplingRate(44_100)
        r.setOutputFile(out.absolutePath)
        r.prepare()
        r.start()
        recorder = r
        currentFile = out
        recordingName = name
        recording = true
    }

    /** Stops recording. Returns the saved file, or null if it was too short / failed. */
    fun stopRecording(): File? {
        val r = recorder ?: return null
        val f = currentFile
        recorder = null
        currentFile = null
        recording = false
        recordingName = ""
        val ok = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        if (!ok) { f?.delete(); return null }
        return f
    }

    /** Copies an audio file the user picked into the recordings folder. Returns the saved file. */
    fun import(context: Context, uri: Uri): File {
        val base = queryName(context, uri) ?: "import_${System.currentTimeMillis()}"
        var name = base.ifBlank { "import_${System.currentTimeMillis()}" }
        var target = File(dir(context), name)
        var n = 1
        while (target.exists()) {
            val dot = name.lastIndexOf('.')
            target = File(dir(context), if (dot > 0) "${name.substring(0, dot)}_$n${name.substring(dot)}" else "${name}_$n")
            n++
        }
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Cannot open the chosen file" }
            target.outputStream().use { input.copyTo(it) }
        }
        return target
    }

    fun delete(context: Context, clip: Clip) {
        clip.file.delete()
    }

    private fun queryName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull()
}
