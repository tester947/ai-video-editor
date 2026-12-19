package com.toonmaker.studio.engine.speech

import android.content.Context
import android.net.Uri
import com.toonmaker.studio.ai.director.TranscriptSegment
import com.toonmaker.studio.engine.audio.AudioDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One recognised word with its time in the source video. */
@Serializable
data class TimedWord(val s: Long, val e: Long, val w: String)

/**
 * English speech-to-text with whisper.cpp. Decodes the video's audio to 16 kHz mono,
 * runs Whisper on the phone's CPU and groups the words into short caption phrases.
 */
object Transcriber {
    private const val RATE = 16_000
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    class Unavailable(msg: String) : Exception(msg)

    suspend fun transcribe(
        context: Context,
        model: SpeechModel,
        source: Uri,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): List<TimedWord> = lock.withLock {
        withContext(Dispatchers.Default) {
            if (!WhisperNative.loaded) throw Unavailable("Speech engine isn't available on this phone")
            if (!model.isInstalled()) throw Unavailable("Download the free speech model first (AI Models)")
            onProgress(0.02f, "Reading audio")
            val pcm = AudioDecoder.decode(context, source, maxSec = 1200f, targetRate = RATE)
                ?: throw Unavailable("This video has no sound to caption")
            if (pcm.samples.isEmpty()) return@withContext emptyList()
            onProgress(0.15f, "Loading speech model")
            val ctx = WhisperNative.init(model.file.absolutePath)
            if (ctx == 0L) throw Unavailable("Speech model couldn't load. Try downloading it again.")
            try {
                val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
                onProgress(0.2f, "Listening")
                val out = WhisperNative.transcribe(ctx, pcm.samples, threads, "en") { p ->
                    onProgress(0.2f + 0.78f * (p / 100f), "Listening")
                } ?: throw Unavailable("Speech recognition failed")
                val words = json.decodeFromString<List<TimedWord>>(out)
                onProgress(1f, "Done")
                cleanup(words)
            } finally {
                WhisperNative.free(ctx)
            }
        }
    }

    /** Merges sub-word pieces ("don" + "'t") and keeps timings increasing. */
    internal fun cleanup(words: List<TimedWord>): List<TimedWord> {
        val out = mutableListOf<TimedWord>()
        for (w in words) {
            val t = w.w.trim()
            if (t.isEmpty()) continue
            val prev = out.lastOrNull()
            val glue = prev != null && (t.first() in "'’.,!?;:%" || (t.first().isDigit() && prev.w.last().isDigit()))
            if (glue) out[out.size - 1] = prev!!.copy(e = maxOf(prev.e, w.e), w = prev.w + t)
            else out += TimedWord(maxOf(w.s, prev?.e ?: 0L).coerceAtMost(w.e), w.e, t)
        }
        return out
    }

    /**
     * Groups words into short phrases (max [maxWords], split on sentence ends and pauses).
     * Each phrase becomes one [TranscriptSegment] for the AI director and the caption track.
     */
    fun phrases(words: List<TimedWord>, maxWords: Int = 6, pauseMs: Long = 600): List<TranscriptSegment> {
        val out = mutableListOf<TranscriptSegment>()
        val cur = mutableListOf<TimedWord>()
        fun flush() {
            if (cur.isEmpty()) return
            out += TranscriptSegment(cur.first().s, maxOf(cur.last().e, cur.first().s + 200), cur.joinToString(" ") { it.w })
            cur.clear()
        }
        for (w in words) {
            val last = cur.lastOrNull()
            if (last != null && (w.s - last.e > pauseMs || cur.size >= maxWords)) flush()
            cur += w
            if (w.w.last() in ".!?") flush()
        }
        flush()
        return out
    }

    /** Share of the video that has speech, for the AI director. */
    fun speechRatio(words: List<TimedWord>, durationMs: Long): Double =
        if (durationMs <= 0) 0.0 else (words.sumOf { (it.e - it.s).coerceAtLeast(0) }.toDouble() / durationMs).coerceIn(0.0, 1.0)
}
