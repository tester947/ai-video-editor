package com.toonmaker.studio.engine.process

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class ProcessTest {
    @Test fun stabilizerFindsCameraShift() {
        val w = 160; val h = 90
        val rnd = Random(1)
        val big = IntArray((w + 40) * (h + 40)) { rnd.nextInt(256) }
        fun crop(ox: Int, oy: Int) = IntArray(w * h) { val x = it % w; val y = it / w; big[(y + oy) * (w + 40) + x + ox] }
        val a = crop(20, 20); val b = crop(23, 18) // camera moved right 3, up 2
        val (dx, dy) = Stabilizer.shift(a, b, w, h)
        assertEquals(-3f, dx, 0.01f); assertEquals(2f, dy, 0.01f)
    }

    @Test fun smoothingKeepsLengthAndFlattensJitter() {
        val v = FloatArray(100) { if (it % 2 == 0) 5f else -5f }
        val s = Stabilizer.smooth(v, 6f)
        assertEquals(100, s.size)
        assertTrue(s.drop(20).take(60).all { abs(it) < 0.5f })
    }

    @Test fun noiseReducerLowersHissAndKeepsTone() {
        val rate = 44_100
        val rnd = Random(7)
        val n = rate * 2
        val tone = FloatArray(n) { if (it in rate / 2 until rate * 3 / 2) (0.5 * sin(2 * PI * 440 * it / rate)).toFloat() else 0f }
        val noisy = FloatArray(n) { tone[it] + (rnd.nextFloat() - 0.5f) * 0.1f }
        val out = NoiseReducer.process(noisy, 0.8f)
        fun rms(x: FloatArray, a: Int, b: Int) = kotlin.math.sqrt((a until b).sumOf { (x[it] * x[it]).toDouble() } / (b - a))
        val noiseBefore = rms(noisy, 2000, rate / 2 - 2000); val noiseAfter = rms(out, 2000, rate / 2 - 2000)
        assertTrue("noise $noiseBefore -> $noiseAfter", noiseAfter < noiseBefore * 0.4)
        val toneBefore = rms(noisy, rate * 3 / 4, rate * 5 / 4); val toneAfter = rms(out, rate * 3 / 4, rate * 5 / 4)
        assertTrue("tone $toneBefore -> $toneAfter", toneAfter > toneBefore * 0.8)
    }

    @Test fun fftRoundTrips() {
        val re = FloatArray(64) { sin(it * 0.3f) }; val im = FloatArray(64)
        val orig = re.copyOf()
        NoiseReducer.fft(re, im, false); NoiseReducer.fft(re, im, true)
        for (i in re.indices) assertEquals(orig[i], re[i], 1e-4f)
    }

    @Test fun inpainterFillsHoleFromSurroundings() {
        val w = 40; val h = 30
        val grey = (0xFF shl 24) or (120 shl 16) or (120 shl 8) or 120
        val px = IntArray(w * h) { grey }
        val mask = BooleanArray(w * h)
        for (y in 10 until 20) for (x in 15 until 25) { px[y * w + x] = 0xFFFF0000.toInt(); mask[y * w + x] = true } // red logo
        Inpainter.fill(px, w, h, mask)
        for (y in 10 until 20) for (x in 15 until 25) {
            val c = px[y * w + x]
            assertEquals(120, c shr 16 and 255); assertEquals(120, c and 255)
        }
    }
}
