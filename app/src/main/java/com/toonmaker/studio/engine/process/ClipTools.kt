package com.toonmaker.studio.engine.process

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import com.toonmaker.studio.engine.audio.AudioDecoder
import com.toonmaker.studio.engine.audio.SAMPLE_RATE
import com.toonmaker.studio.engine.audio.Wav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/** A frame-by-frame or audio tool that turns one clip into a new processed video file. */
sealed interface ClipTool {
    val title: String
    data object Reverse : ClipTool { override val title = "Reverse" }
    data class Stabilize(val strength: Float) : ClipTool { override val title = "Stabilize" }
    data class Denoise(val strength: Float) : ClipTool { override val title = "Noise reduction" }
    data class RemoveBackground(val fill: BackgroundRemover.Fill) : ClipTool { override val title = "Remove background" }
    /** [mask] is [mw] x [mh], true where the object to erase is. */
    data class RemoveObject(val mask: BooleanArray, val mw: Int, val mh: Int) : ClipTool { override val title = "Remove object" }
}

/**
 * Runs a [ClipTool] on the [startMs]..[endMs] range of [uri] and returns the new MP4 file.
 * Everything runs on the phone.
 */
@UnstableApi
object ClipTools {
    class NoAudio : Exception("This clip has no sound to clean")

    suspend fun run(
        context: Context, tool: ClipTool, uri: Uri, startMs: Long, endMs: Long, outDir: File,
        onProgress: (Float, String) -> Unit,
    ): File = withContext(Dispatchers.Default) {
        val work = File(context.cacheDir, "cliptool_${System.currentTimeMillis()}")
        val out = File(outDir, "fx_${tool.title.lowercase().replace(' ', '_')}_${System.currentTimeMillis()}.mp4")
        try {
            if (tool is ClipTool.Denoise) {
                onProgress(0.02f, "Reading audio")
                val pcm = decodeRange(context, uri, startMs, endMs) ?: throw NoAudio()
                onProgress(0.15f, "Cleaning audio")
                val clean = NoiseReducer.process(pcm, tool.strength) { onProgress(0.15f + 0.5f * it, "Cleaning audio") }
                val wav = File(work, "clean.wav").also { Wav.write(it, clean, SAMPLE_RATE) }
                coroutineContext.ensureActive()
                return@withContext ClipRenderer.replaceAudio(context, uri, startMs, endMs, wav, out) { onProgress(0.65f + 0.35f * it, "Saving") }
            }
            val processed = tool !is ClipTool.Reverse
            val shareExtract = if (processed) 0.25f else 0.45f
            val shareProcess = if (processed) 0.5f else 0f
            onProgress(0f, "Reading frames")
            val cache = FrameCache.extract(context, uri, startMs, endMs, work) { onProgress(shareExtract * it, "Reading frames") }
            coroutineContext.ensureActive()
            val step = when (tool) {
                is ClipTool.Stabilize -> "Steadying the camera"
                is ClipTool.RemoveBackground -> "Cutting out the person"
                is ClipTool.RemoveObject -> "Erasing the object"
                else -> ""
            }
            val prog: (Float) -> Unit = { onProgress(shareExtract + shareProcess * it, step) }
            when (tool) {
                is ClipTool.Stabilize -> Stabilizer.run(cache, tool.strength, prog)
                is ClipTool.RemoveBackground -> BackgroundRemover.run(context, cache, tool.fill, prog)
                is ClipTool.RemoveObject -> Inpainter.run(cache, tool.mask, tool.mw, tool.mh, prog)
                else -> {}
            }
            coroutineContext.ensureActive()
            val audio: ClipAudio = if (tool is ClipTool.Reverse) {
                onProgress(shareExtract, "Reversing sound")
                decodeRange(context, uri, startMs, endMs)?.let { pcm ->
                    pcm.reverse()
                    ClipAudio.Wav(File(work, "rev.wav").also { Wav.write(it, pcm, SAMPLE_RATE) })
                } ?: ClipAudio.None
            } else if (hasAudio(context, uri)) ClipAudio.Source(uri, startMs, endMs) else ClipAudio.None
            val base = shareExtract + shareProcess
            val n = cache.count
            ClipRenderer.render(context, cache, audio, out, processed = processed, order = if (tool is ClipTool.Reverse) ({ n - 1 - it }) else ({ it })) {
                onProgress(base + (1 - base) * it, "Saving")
            }
        } catch (t: Throwable) {
            out.delete()
            throw t
        } finally {
            work.deleteRecursively()
        }
    }

    private fun decodeRange(context: Context, uri: Uri, startMs: Long, endMs: Long): FloatArray? {
        val pcm = AudioDecoder.decode(context, uri, maxSec = endMs / 1000f + 1f, targetRate = SAMPLE_RATE) ?: return null
        val a = (startMs * SAMPLE_RATE / 1000).toInt().coerceIn(0, pcm.samples.size)
        val b = (endMs * SAMPLE_RATE / 1000).toInt().coerceIn(a, pcm.samples.size)
        return if (b > a) pcm.samples.copyOfRange(a, b) else null
    }

    private fun hasAudio(context: Context, uri: Uri): Boolean {
        val ex = android.media.MediaExtractor()
        return try {
            ex.setDataSource(context, uri, null)
            (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        } catch (t: Throwable) { false } finally { ex.release() }
    }
}
