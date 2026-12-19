package com.toonmaker.studio.engine.audio

import android.content.Context
import android.net.Uri
import com.toonmaker.studio.core.plan.EditPlan
import com.toonmaker.studio.core.plan.PlanItem
import com.toonmaker.studio.core.plan.TrackKind
import java.io.File
import kotlin.math.pow

/**
 * Mixes every added-audio track of a plan (music, sound effects, voice-overs) into one WAV the
 * length of the timeline. The renderer plays it as a second audio sequence next to the video's own
 * sound, so preview and export hear exactly the same mix.
 */
object AudioBed {
    private val cache = HashMap<String, FloatArray>()

    fun hasAudio(plan: EditPlan): Boolean =
        plan.items(TrackKind.MUSIC).isNotEmpty() || plan.items(TrackKind.SFX).isNotEmpty() ||
            plan.items(TrackKind.VOICE).any { it.assetId?.startsWith("file:") == true }

    /** Returns the WAV file for this plan's audio, building it if needed; null when there is nothing to mix. */
    fun build(context: Context, plan: EditPlan): File? {
        if (!hasAudio(plan)) return null
        val total = plan.durationMs
        if (total <= 0) return null
        val key = (listOf(total.toString()) + listOf(TrackKind.MUSIC, TrackKind.SFX, TrackKind.VOICE).flatMap { k ->
            plan.items(k).map { "${it.assetId}|${it.start}|${it.end}|${it.style}|${it.srcIn}" }
        }).joinToString("#").hashCode().toUInt().toString(16)
        val file = File(context.cacheDir, "beds/bed_$key.wav")
        if (file.exists() && file.length() > 44) return file

        val n = (total / 1000.0 * SAMPLE_RATE).toInt() + 1
        val mix = FloatArray(n)
        val speechish = plan.items(TrackKind.VOICE).filter { it.assetId?.startsWith("file:") == true }
        for (it in plan.items(TrackKind.MUSIC)) addMusic(context, mix, it, total, duckRanges = speechish)
        for (it in plan.items(TrackKind.SFX)) {
            val id = it.assetId?.removePrefix("sfx:") ?: continue
            val sfx = if (id.startsWith("file:")) loadFile(context, id.removePrefix("file:")) else cache.getOrPut("sfx:$id") { Synth.sfx(id) }
            val vol = (it.styleMap()["volume"]?.toFloatOrNull() ?: 0.8f)
            mixIn(mix, sfx, it.start, vol)
        }
        for (it in speechish) {
            val raw = loadFile(context, it.assetId!!.removePrefix("file:"))
            val fx = it.styleMap()["fx"] ?: "normal"
            val voice = cache.getOrPut("voice:${it.assetId}:$fx") { Synth.voiceFx(raw, fx) }
            val start = (it.srcIn * SAMPLE_RATE / 1000).toInt().coerceIn(0, voice.size)
            val vol = it.styleMap()["volume"]?.toFloatOrNull() ?: 1f
            val len = ((it.end - it.start) * SAMPLE_RATE / 1000).toInt().coerceAtMost(voice.size - start)
            if (len > 0) mixIn(mix, voice.copyOfRange(start, start + len), it.start, vol)
        }
        // limiter
        for (i in mix.indices) { val x = mix[i]; mix[i] = if (x > 0.95f || x < -0.95f) x / (1 + kotlin.math.abs(x) - 0.95f) else x }
        file.parentFile?.listFiles()?.filter { it.name.startsWith("bed_") }?.sortedBy { it.lastModified() }?.dropLast(8)?.forEach { it.delete() }
        Wav.write(file, mix)
        return file
    }

    private fun loadFile(context: Context, path: String): FloatArray = cache.getOrPut("file:$path") {
        val f = File(path)
        if (f.exists() && path.endsWith(".wav")) Wav.readMono(f)
        else AudioDecoder.decode(context, if (f.exists()) Uri.fromFile(f) else Uri.parse(path))?.samples ?: FloatArray(0)
    }

    private fun addMusic(context: Context, mix: FloatArray, item: PlanItem, total: Long, duckRanges: List<PlanItem>) {
        val st = item.styleMap()
        val volDb = st["volume_db"]?.toFloatOrNull() ?: -14f
        val gain = 10f.pow(volDb / 20f) * 2.2f // synth tracks are normalised to -1.4 dBFS; lift to a musical level
        val fadeOut = (st["fade_out_ms"]?.toLongOrNull() ?: 1500L)
        val lenMs = (minOf(item.end, total) - item.start).coerceAtLeast(0)
        if (lenMs == 0L) return
        val asset = item.assetId ?: "music:upbeat"
        val src: FloatArray = when {
            asset.startsWith("music:") -> {
                val mood = asset.removePrefix("music:")
                // generate a little longer than needed and cache by mood+length bucket
                val sec = ((lenMs / 1000f) / 10f).toInt() * 10f + 10f
                cache.getOrPut("music:$mood:$sec") { Synth.music(mood, sec) }
            }
            asset.startsWith("file:") -> loadFile(context, asset.removePrefix("file:"))
            else -> return
        }
        if (src.isEmpty()) return
        val start = (item.start * SAMPLE_RATE / 1000).toInt()
        val len = (lenMs * SAMPLE_RATE / 1000).toInt()
        val fo = (fadeOut * SAMPLE_RATE / 1000).toInt().coerceAtMost(len)
        val duck = st["duck"] == "1"
        for (i in 0 until len) {
            val idx = start + i
            if (idx >= mix.size) break
            var g = gain
            if (i > len - fo) g *= (len - i).toFloat() / fo
            if (duck) {
                val tMs = idx * 1000L / SAMPLE_RATE
                if (duckRanges.any { tMs in it.start until it.end }) g *= 0.35f
            }
            mix[idx] += src[i % src.size] * g
        }
    }

    private fun mixIn(mix: FloatArray, src: FloatArray, startMs: Long, vol: Float) {
        val s0 = (startMs * SAMPLE_RATE / 1000).toInt()
        for (i in src.indices) {
            val idx = s0 + i
            if (idx >= mix.size) break
            if (idx >= 0) mix[idx] += src[i] * vol
        }
    }
}
