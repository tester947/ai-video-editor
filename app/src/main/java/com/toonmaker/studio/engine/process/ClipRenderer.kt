package com.toonmaker.studio.engine.process

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/** Where the audio of a processed clip comes from. */
sealed interface ClipAudio {
    data object None : ClipAudio
    /** The original audio of [uri] between [startMs] and [endMs]. */
    data class Source(val uri: Uri, val startMs: Long, val endMs: Long) : ClipAudio
    /** A ready WAV file (reversed or cleaned audio). */
    data class Wav(val file: File) : ClipAudio
}

/**
 * Encodes frames from a [FrameCache] (optionally re-ordered) into an MP4 with Media3 Transformer.
 * A black still image is the base and a full-frame bitmap overlay paints each frame on it.
 */
@UnstableApi
object ClipRenderer {

    private class FrameOverlay(private val cache: FrameCache, private val order: (Int) -> Int, private val processed: Boolean) : BitmapOverlay() {
        private var last = -1
        private var bmp: Bitmap? = null
        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            val i = (presentationTimeUs * cache.fps / 1_000_000f).roundToInt().coerceIn(0, cache.count - 1)
            val src = order(i).coerceIn(0, cache.count - 1)
            if (src != last || bmp == null) {
                bmp = cache.load(src, bmp, processed) ?: bmp ?: Bitmap.createBitmap(cache.width, cache.height, Bitmap.Config.ARGB_8888)
                last = src
            }
            return bmp!!
        }
    }

    suspend fun render(
        context: Context, cache: FrameCache, audio: ClipAudio, out: File,
        processed: Boolean = false, order: (Int) -> Int = { it },
        onProgress: (Float) -> Unit = {},
    ): File {
        val base = File(cache.dir, "base.png")
        Bitmap.createBitmap(cache.width, cache.height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
            base.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
            recycle()
        }
        val durMs = (cache.count * 1000f / cache.fps).roundToInt().toLong()
        val video = EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(base)).setImageDurationMs(durMs).build())
            .setFrameRate(cache.fps.roundToInt())
            .setDurationUs(durMs * 1000)
            .setEffects(Effects(emptyList(), listOf(
                Presentation.createForWidthAndHeight(cache.width, cache.height, Presentation.LAYOUT_SCALE_TO_FIT),
                OverlayEffect(listOf(FrameOverlay(cache, order, processed))),
            )))
            .build()
        val seqs = mutableListOf(EditedMediaItemSequence.Builder(video).build())
        when (audio) {
            is ClipAudio.Source -> {
                val item = EditedMediaItem.Builder(
                    MediaItem.Builder().setUri(audio.uri).setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(audio.startMs).setEndPositionMs(audio.endMs).build(),
                    ).build(),
                ).setRemoveVideo(true).build()
                seqs += EditedMediaItemSequence.Builder(item).build()
            }
            is ClipAudio.Wav -> seqs += EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(audio.file))).build()).build()
            ClipAudio.None -> {}
        }
        val composition = Composition.Builder(seqs).build()
        out.parentFile?.mkdirs()
        return export(context, composition, out, onProgress)
    }

    /** Re-encodes [uri] between [startMs] and [endMs] with the audio replaced by [wav] (noise reduction). */
    suspend fun replaceAudio(context: Context, uri: Uri, startMs: Long, endMs: Long, wav: File, out: File, onProgress: (Float) -> Unit = {}): File {
        val v = EditedMediaItem.Builder(
            MediaItem.Builder().setUri(uri).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build(),
            ).build(),
        ).setRemoveAudio(true).build()
        val a = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wav))).build()
        val composition = Composition.Builder(listOf(EditedMediaItemSequence.Builder(v).build(), EditedMediaItemSequence.Builder(a).build())).build()
        out.parentFile?.mkdirs()
        return export(context, composition, out, onProgress)
    }

    private suspend fun export(context: Context, composition: Composition, out: File, onProgress: (Float) -> Unit): File =
        suspendCancellableCoroutine { cont ->
            val main = Handler(Looper.getMainLooper())
            main.post {
                val holder = ProgressHolder()
                var done = false
                val t = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            done = true
                            if (cont.isActive) cont.resume(out)
                        }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            done = true
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    .build()
                cont.invokeOnCancellation { main.post { if (!done) t.cancel() } }
                t.start(composition, out.absolutePath)
                val poll = object : Runnable {
                    override fun run() {
                        if (done || !cont.isActive) return
                        if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        main.postDelayed(this, 300)
                    }
                }
                main.post(poll)
            }
        }
}
