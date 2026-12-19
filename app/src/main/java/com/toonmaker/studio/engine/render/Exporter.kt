package com.toonmaker.studio.engine.render

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.toonmaker.studio.core.plan.EditPlan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class ExportOptions(
    val shortSide: Int = 1080,
    val fps: Int = 30,
    val hevc: Boolean = false,
    val watermark: Boolean = true,
    val audioOnly: Boolean = false,
)

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val progress: Int, val stage: String) : ExportState
    data class Done(val file: File, val galleryUri: Uri?, val sizeBytes: Long, val durationMs: Long) : ExportState
    data class Failed(val message: String) : ExportState
}

/** Runs one export at a time with Media3 Transformer and saves the result to the gallery. */
@UnstableApi
class Exporter(private val context: Context) {
    private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = _state
    private var transformer: Transformer? = null
    private val main = Handler(Looper.getMainLooper())

    fun reset() { if (_state.value !is ExportState.Running) _state.value = ExportState.Idle }

    /** Must be called on the main thread. */
    fun start(plan: EditPlan, sourceUri: String, media: Map<String, String>, opts: ExportOptions, title: String) {
        cancel()
        _state.value = ExportState.Running(0, "Preparing audio and effects")
        Thread {
            try {
                val composition = PlanRenderer.build(context, plan, sourceUri, media, RenderSpec(opts.shortSide, opts.fps, opts.watermark, opts.audioOnly))
                main.post { run(composition, opts, title) }
            } catch (t: Throwable) {
                _state.value = ExportState.Failed(t.message ?: "Could not prepare export")
            }
        }.start()
    }

    private fun run(composition: Composition, opts: ExportOptions, title: String) {
        val ext = if (opts.audioOnly) "m4a" else "mp4"
        val out = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "${safe(title)}_${System.currentTimeMillis()}.$ext")
        val t = Transformer.Builder(context)
            .setVideoMimeType(if (opts.hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null
                    _state.value = ExportState.Running(100, "Saving to gallery")
                    Thread {
                        val uri = runCatching { saveToGallery(out, opts.audioOnly) }.getOrNull()
                        _state.value = ExportState.Done(out, uri, out.length(), exportResult.durationMs)
                    }.start()
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    transformer = null
                    _state.value = ExportState.Failed(exportException.message ?: "Export failed (${exportException.errorCodeName})")
                }
            })
            .build()
        transformer = t
        t.start(composition, out.absolutePath)
        poll()
    }

    private fun poll() {
        val t = transformer ?: return
        val holder = ProgressHolder()
        val s = t.getProgress(holder)
        if (s == Transformer.PROGRESS_STATE_AVAILABLE) _state.value = ExportState.Running(holder.progress, "Rendering video")
        main.postDelayed({ poll() }, 250)
    }

    fun cancel() {
        transformer?.cancel()
        transformer = null
        if (_state.value is ExportState.Running) _state.value = ExportState.Idle
    }

    private fun saveToGallery(file: File, audio: Boolean): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (audio) "audio/mp4" else "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (audio) "${Environment.DIRECTORY_MUSIC}/ToonMaker" else "${Environment.DIRECTORY_MOVIES}/ToonMaker")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (audio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return null
        resolver.openOutputStream(uri)?.use { os -> file.inputStream().use { it.copyTo(os) } }
        values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9_-]+"), "_").take(40).ifBlank { "ToonMaker" }
}
