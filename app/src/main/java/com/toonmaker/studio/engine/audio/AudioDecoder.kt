package com.toonmaker.studio.engine.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/** Decodes the first audio track of any file Android can read into mono float PCM. */
object AudioDecoder {
    class Pcm(val samples: FloatArray, val sampleRate: Int)

    /**
     * @param maxSec stop after this many seconds of audio.
     * @param targetRate resample to this rate (0 keeps the native rate).
     */
    fun decode(context: Context, uri: Uri, maxSec: Float = 600f, targetRate: Int = SAMPLE_RATE): Pcm? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val out = FloatArrayBuilder((rate * minOf(maxSec, 60f)).toInt())
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxFrames = (maxSec * rate).toLong()
            while (!outputDone) {
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val ib = codec.getInputBuffer(ii)!!
                        val n = ex.readSampleData(ib, 0)
                        if (n < 0 || out.size >= maxFrames) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 5_000)
                when {
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    oi >= 0 -> {
                        val ob = codec.getOutputBuffer(oi)!!
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        val sb = ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val frames = sb.remaining() / channels
                        for (f in 0 until frames) {
                            var acc = 0
                            for (c in 0 until channels) acc += sb.get(f * channels + c)
                            out.add(acc / (32768f * channels))
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            codec.stop(); codec.release()
            val mono = out.toArray()
            return if (targetRate > 0 && targetRate != rate) Pcm(Wav.resample(mono, rate, targetRate), targetRate) else Pcm(mono, rate)
        } catch (t: Throwable) {
            return null
        } finally {
            ex.release()
        }
    }
}

class FloatArrayBuilder(initial: Int) {
    private var data = FloatArray(initial.coerceAtLeast(1024))
    var size = 0
        private set

    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    fun toArray(): FloatArray = data.copyOf(size)
}
