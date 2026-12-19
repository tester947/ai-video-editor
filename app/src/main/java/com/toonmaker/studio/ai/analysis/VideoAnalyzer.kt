package com.toonmaker.studio.ai.analysis

import android.content.Context
import android.graphics.Bitmap
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.toonmaker.studio.ai.director.AnalysisIndex
import com.toonmaker.studio.ai.director.Highlight
import com.toonmaker.studio.ai.director.Scene
import com.toonmaker.studio.ai.director.TimeRange
import com.toonmaker.studio.engine.audio.AudioDecoder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class MediaInfo(val durationMs: Long, val width: Int, val height: Int, val fps: Double?, val hasAudio: Boolean)

/**
 * On-device video analysis, all with Android's built-in decoders (no models needed):
 * - scene cuts and motion from low-res frame differences,
 * - faces per scene with android.media.FaceDetector,
 * - silences and loudness from the decoded audio track,
 * - a per-second highlight score from motion, loudness and faces.
 * Speech transcription (whisper.cpp) plugs into [AnalysisIndex.transcript] when that model is installed.
 */
object VideoAnalyzer {

    fun info(context: Context, uri: Uri): MediaInfo {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            val frames = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toDoubleOrNull()
            val fps = if (frames != null && dur > 0) frames * 1000.0 / dur else null
            val hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            return MediaInfo(dur, max(1, w), max(1, h), fps, hasAudio)
        } finally {
            r.release()
        }
    }

    fun analyze(context: Context, uri: Uri, mediaId: String, onProgress: (Float, String) -> Unit = { _, _ -> }): AnalysisIndex {
        val info = info(context, uri)
        val dur = info.durationMs.coerceAtLeast(1)

        // ---------------- frames: motion, cuts, faces
        onProgress(0.05f, "Reading video")
        val samples = (dur / 500).coerceIn(8, 90).toInt()
        val step = dur / samples
        val r = MediaMetadataRetriever()
        val motion = FloatArray(samples)
        val cutAt = BooleanArray(samples)
        val faces = IntArray(samples)
        try {
            r.setDataSource(context, uri)
            var prev: IntArray? = null
            for (i in 0 until samples) {
                val tUs = (i * step + step / 2) * 1000
                val bmp = try { r.getScaledFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 96, 96) } catch (_: Throwable) { null }
                if (bmp != null) {
                    val grid = lumaGrid(bmp)
                    if (prev != null) {
                        val d = diff(prev, grid)
                        motion[i] = d
                        cutAt[i] = d > 0.28f
                    }
                    prev = grid
                    if (i % 3 == 0) faces[i] = countFaces(r, tUs)
                    bmp.recycle()
                }
                onProgress(0.05f + 0.5f * (i + 1) / samples, "Detecting scenes")
            }
        } catch (_: Throwable) {
        } finally {
            r.release()
        }
        for (i in 1 until samples) if (faces[i] == 0 && i % 3 != 0) faces[i] = faces[i - i % 3]

        // ---------------- scenes
        val scenes = mutableListOf<Scene>()
        var sStart = 0
        for (i in 1..samples) {
            if (i == samples || (cutAt[i] && i - sStart >= 2)) {
                val m = motion.slice(sStart until i).filterIndexed { k, _ -> !(k == 0 && cutAt[sStart]) }
                val mot = if (m.isEmpty()) 0f else m.average().toFloat()
                scenes += Scene(
                    startMs = sStart * step, endMs = if (i == samples) dur else i * step,
                    motion = round1((mot / 0.15f).coerceIn(0f, 1f)),
                    faces = faces.slice(sStart until i).maxOrNull() ?: 0,
                )
                sStart = i
            }
        }

        // ---------------- audio: loudness + silences
        onProgress(0.6f, "Reading audio")
        val windowMs = 100
        val loud = mutableListOf<Float>()
        if (info.hasAudio) {
            AudioDecoder.decode(context, uri, maxSec = 900f, targetRate = 16_000)?.let { pcm ->
                val win = pcm.sampleRate * windowMs / 1000
                var i = 0
                while (i + win <= pcm.samples.size) {
                    var acc = 0.0
                    for (k in i until i + win) acc += pcm.samples[k] * pcm.samples[k]
                    val rms = sqrt(acc / win)
                    loud += (20 * log10(rms + 1e-9)).toFloat()
                    i += win
                }
            }
        }
        onProgress(0.85f, "Finding highlights")
        val silences = mutableListOf<TimeRange>()
        var noise = 0.0
        if (loud.isNotEmpty()) {
            val sorted = loud.sorted()
            val floor = sorted[(sorted.size * 0.1).toInt()]
            val peak = sorted[(sorted.size * 0.95).toInt().coerceAtMost(sorted.size - 1)]
            val thr = max(floor + 6f, min(-38f, peak - 25f))
            var sil = -1
            for (i in 0..loud.size) {
                val quiet = i < loud.size && loud[i] < thr
                if (quiet && sil < 0) sil = i
                if (!quiet && sil >= 0) {
                    if ((i - sil) * windowMs >= 300) silences += TimeRange(sil.toLong() * windowMs, min(dur, i.toLong() * windowMs))
                    sil = -1
                }
            }
            noise = ((floor + 60f) / 40f).toDouble().coerceIn(0.0, 1.0)
        }

        // ---------------- highlights per second
        val highlights = mutableListOf<Highlight>()
        val loudMin = loud.minOrNull() ?: -60f
        val loudMax = loud.maxOrNull() ?: -10f
        var t = 0L
        while (t < dur) {
            val e = min(dur, t + 1000)
            val fi = ((t + e) / 2 / step).toInt().coerceIn(0, samples - 1)
            val mo = (motion[fi] / 0.15f).coerceIn(0f, 1f)
            val l0 = (t / windowMs).toInt(); val l1 = (e / windowMs).toInt()
            val lv = if (loud.isNotEmpty() && l0 < loud.size) loud.subList(l0, min(l1, loud.size)).maxOrNull() ?: loudMin else loudMin
            val ln = if (loudMax - loudMin > 1f) ((lv - loudMin) / (loudMax - loudMin)) else 0.3f
            val fc = if (faces[fi] > 0) 0.15f else 0f
            highlights += Highlight(t, e, round2((0.45f * mo + 0.45f * ln + fc).coerceIn(0f, 1f)))
            t = e
        }
        onProgress(1f, "Done")
        return AnalysisIndex(
            mediaId = mediaId, durationMs = dur, width = info.width, height = info.height, fps = info.fps?.let { round1(it.toFloat()).toDouble() },
            language = null,
            speechRatio = null,
            hasMusic = null,
            noiseLevel = round2(noise.toFloat()).toDouble(),
            scenes = scenes, transcript = emptyList(), audioEvents = emptyList(),
            silences = silences, highlights = highlights,
        )
    }

    private fun lumaGrid(b: Bitmap): IntArray {
        val g = IntArray(16 * 16)
        val sx = b.width / 16f; val sy = b.height / 16f
        for (y in 0 until 16) for (x in 0 until 16) {
            val p = b.getPixel((x * sx + sx / 2).toInt().coerceAtMost(b.width - 1), (y * sy + sy / 2).toInt().coerceAtMost(b.height - 1))
            g[y * 16 + x] = ((p shr 16 and 0xff) * 299 + (p shr 8 and 0xff) * 587 + (p and 0xff) * 114) / 1000
        }
        return g
    }

    private fun diff(a: IntArray, b: IntArray): Float {
        var s = 0L
        for (i in a.indices) s += abs(a[i] - b[i])
        return s / (a.size * 255f)
    }

    private fun countFaces(r: MediaMetadataRetriever, tUs: Long): Int = try {
        val bmp = r.getScaledFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320)
        if (bmp == null) 0 else {
            val w = bmp.width and 1.inv()
            val c = bmp.copy(Bitmap.Config.RGB_565, false)
            val scaled = if (c.width != w) Bitmap.createScaledBitmap(c, w, c.height, true) else c
            val found = FaceDetector(scaled.width, scaled.height, 4).findFaces(scaled, arrayOfNulls(4))
            bmp.recycle(); c.recycle(); found
        }
    } catch (_: Throwable) { 0 }

    private fun round1(x: Float) = (Math.round(x * 10) / 10.0)
    private fun round2(x: Float) = (Math.round(x * 100) / 100.0)
}
