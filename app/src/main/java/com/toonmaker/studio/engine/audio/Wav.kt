package com.toonmaker.studio.engine.audio

import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

const val SAMPLE_RATE = 44_100

/** Minimal 16-bit PCM WAV reader/writer (mono float buffers in -1..1). */
object Wav {
    fun write(file: File, samples: FloatArray, sampleRate: Int = SAMPLE_RATE) {
        file.parentFile?.mkdirs()
        val dataLen = samples.size * 2
        val buf = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()); buf.putInt(36 + dataLen); buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()); buf.putInt(16); buf.putShort(1); buf.putShort(1)
        buf.putInt(sampleRate); buf.putInt(sampleRate * 2); buf.putShort(2); buf.putShort(16)
        buf.put("data".toByteArray()); buf.putInt(dataLen)
        for (s in samples) buf.putShort((s.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
        file.writeBytes(buf.array())
    }

    /** Reads PCM16 WAV (mono or stereo, any rate) and returns mono samples resampled to [SAMPLE_RATE]. */
    fun readMono(file: File): FloatArray {
        DataInputStream(FileInputStream(file).buffered()).use { inp ->
            val header = ByteArray(12); inp.readFully(header)
            var channels = 1
            var rate = SAMPLE_RATE
            var bits = 16
            while (true) {
                val idBytes = ByteArray(4)
                if (inp.read(idBytes) < 4) return FloatArray(0)
                val id = String(idBytes)
                val lenBytes = ByteArray(4); inp.readFully(lenBytes)
                val len = ByteBuffer.wrap(lenBytes).order(ByteOrder.LITTLE_ENDIAN).int
                if (id == "fmt ") {
                    val fmt = ByteArray(len); inp.readFully(fmt)
                    val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                    bb.short; channels = bb.short.toInt(); rate = bb.int; bb.int; bb.short; bits = bb.short.toInt()
                } else if (id == "data") {
                    val dataLen = if (len <= 0 || len > file.length()) (file.length() - 44).toInt() else len
                    val data = ByteArray(dataLen); inp.readFully(data, 0, dataLen)
                    if (bits != 16) return FloatArray(0)
                    val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val frames = bb.remaining() / channels
                    val mono = FloatArray(frames)
                    for (i in 0 until frames) {
                        var acc = 0f
                        for (c in 0 until channels) acc += bb.get(i * channels + c) / 32768f
                        mono[i] = acc / channels
                    }
                    return resample(mono, rate, SAMPLE_RATE)
                } else {
                    inp.skipBytes(len)
                }
            }
        }
    }

    fun resample(input: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to || input.isEmpty()) return input
        val ratio = from.toDouble() / to
        val out = FloatArray((input.size / ratio).toInt())
        for (i in out.indices) {
            val x = i * ratio
            val i0 = x.toInt().coerceAtMost(input.size - 1)
            val i1 = (i0 + 1).coerceAtMost(input.size - 1)
            val f = (x - i0).toFloat()
            out[i] = input[i0] * (1 - f) + input[i1] * f
        }
        return out
    }

    /** Patches the RIFF/data sizes of a WAV whose header was written before the length was known. */
    fun fixHeader(file: File) {
        RandomAccessFile(file, "rw").use { raf ->
            val total = raf.length()
            raf.seek(4); raf.write(le(total - 8))
            raf.seek(40); raf.write(le(total - 44))
        }
    }

    fun header(sampleRate: Int): ByteArray {
        val buf = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()); buf.putInt(0); buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()); buf.putInt(16); buf.putShort(1); buf.putShort(1)
        buf.putInt(sampleRate); buf.putInt(sampleRate * 2); buf.putShort(2); buf.putShort(16)
        buf.put("data".toByteArray()); buf.putInt(0)
        return buf.array()
    }

    private fun le(v: Long) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array()
}
