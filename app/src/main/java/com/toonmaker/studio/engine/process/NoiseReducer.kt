package com.toonmaker.studio.engine.process

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Background-noise reduction by spectral gating: learns the noise floor of each frequency from the
 * quietest moments, then turns down whatever stays near that floor (hiss, hum, wind, fan noise)
 * while keeping voices and music.
 */
object NoiseReducer {
    private const val N = 1024
    private const val HOP = 256

    fun process(x: FloatArray, strength: Float = 0.7f, onProgress: (Float) -> Unit = {}): FloatArray {
        if (x.size < N * 2) return x.copyOf()
        val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
        val frames = (x.size - N) / HOP + 1
        val bins = N / 2 + 1
        // 1) magnitude spectrogram
        val mags = Array(frames) { FloatArray(bins) }
        val re = FloatArray(N); val im = FloatArray(N)
        for (f in 0 until frames) {
            val o = f * HOP
            for (i in 0 until N) { re[i] = x[o + i] * win[i]; im[i] = 0f }
            fft(re, im, false)
            for (k in 0 until bins) mags[f][k] = sqrt(re[k] * re[k] + im[k] * im[k])
            if (f % 64 == 0) onProgress(0.3f * f / frames)
        }
        // 2) noise floor per bin: 15th percentile over time
        val noise = FloatArray(bins)
        val col = FloatArray(frames)
        for (k in 0 until bins) {
            for (f in 0 until frames) col[f] = mags[f][k]
            col.sort()
            noise[k] = col[(frames * 0.15f).toInt().coerceIn(0, frames - 1)]
        }
        // 3) gains with time smoothing, 4) overlap-add resynthesis
        val over = 1.5f + 2.5f * strength.coerceIn(0f, 1f)
        val floor = 0.35f - 0.27f * strength.coerceIn(0f, 1f)
        val out = FloatArray(x.size)
        val norm = FloatArray(x.size)
        val prevGain = FloatArray(bins) { 1f }
        for (f in 0 until frames) {
            val o = f * HOP
            for (i in 0 until N) { re[i] = x[o + i] * win[i]; im[i] = 0f }
            fft(re, im, false)
            for (k in 0 until bins) {
                val m = mags[f][k]
                val g0 = if (m <= 1e-9f) floor else max(floor, 1f - over * noise[k] / m)
                val g = if (g0 < prevGain[k]) 0.6f * prevGain[k] + 0.4f * g0 else 0.2f * prevGain[k] + 0.8f * g0
                prevGain[k] = g
                re[k] *= g; im[k] *= g
                if (k in 1 until N / 2) { re[N - k] = re[k]; im[N - k] = -im[k] }
            }
            fft(re, im, true)
            for (i in 0 until N) { out[o + i] += re[i] * win[i]; norm[o + i] += win[i] * win[i] }
            if (f % 64 == 0) onProgress(0.3f + 0.7f * f / frames)
        }
        for (i in out.indices) out[i] = if (norm[i] > 1e-6f) out[i] / norm[i] else x[i]
        onProgress(1f)
        return out
    }

    /** In-place radix-2 FFT (size must be a power of two). */
    fun fft(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * (if (inverse) 1 else -1)
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val ar = re[i + k]; val ai = im[i + k]
                    val br = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val bi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ar + br; im[i + k] = ai + bi
                    re[i + k + len / 2] = ar - br; im[i + k + len / 2] = ai - bi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}
