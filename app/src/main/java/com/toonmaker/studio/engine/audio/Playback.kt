package com.toonmaker.studio.engine.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.resume

/** Plays a generated sound once (library previews). */
object SoundPreview {
    private var track: AudioTrack? = null

    fun play(samples: FloatArray) {
        stop()
        val pcm = ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(SAMPLE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        t.write(pcm, 0, pcm.size)
        t.play()
        track = t
    }

    fun stop() {
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
    }
}

/** Records the microphone to a 44.1 kHz mono WAV file. Needs RECORD_AUDIO permission. */
class VoiceRecorder(private val file: File) {
    @Volatile private var running = false
    private var thread: Thread? = null
    var startedAt = 0L
        private set

    @android.annotation.SuppressLint("MissingPermission")
    fun start() {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2)
        file.parentFile?.mkdirs()
        running = true
        startedAt = System.currentTimeMillis()
        thread = Thread {
            FileOutputStream(file).use { out ->
                out.write(Wav.header(SAMPLE_RATE))
                val buf = ByteArray(min)
                rec.startRecording()
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) out.write(buf, 0, n)
                }
                rec.stop(); rec.release()
            }
            Wav.fixHeader(file)
        }.also { it.start() }
    }

    fun stop(): Long {
        running = false
        thread?.join(2000)
        return System.currentTimeMillis() - startedAt
    }
}

/** Android's built-in text-to-speech, rendered to a WAV file (works offline with on-device voices). */
object Speech {
    suspend fun synthesize(context: Context, text: String, out: File, lang: String = "en", pitch: Float = 1f, rate: Float = 1f): Boolean {
        val tts = suspendCancellableCoroutine<TextToSpeech?> { cont ->
            var engine: TextToSpeech? = null
            engine = TextToSpeech(context.applicationContext) { status -> if (cont.isActive) cont.resume(if (status == TextToSpeech.SUCCESS) engine else null) }
        } ?: return false
        return try {
            tts.language = when (lang) { "hi" -> Locale("hi", "IN"); "te" -> Locale("te", "IN"); else -> Locale.US }
            tts.setPitch(pitch); tts.setSpeechRate(rate)
            out.parentFile?.mkdirs()
            suspendCancellableCoroutine { cont ->
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { if (cont.isActive) cont.resume(true) }
                    @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) { if (cont.isActive) cont.resume(false) }
                    override fun onError(utteranceId: String?, errorCode: Int) { if (cont.isActive) cont.resume(false) }
                })
                val r = tts.synthesizeToFile(text, null, out, "tm_tts")
                if (r != TextToSpeech.SUCCESS && cont.isActive) cont.resume(false)
            }
        } finally {
            tts.shutdown()
        }
    }
}
