package com.toonmaker.studio.engine.process

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Video stabiliser: measures the camera shake between frames (global shift found by block
 * matching on small grayscale copies), smooths the camera path, and moves + slightly zooms each
 * frame to follow the smooth path.
 */
object Stabilizer {
    private const val W = 160

    /** Grayscale copy of [b] scaled to width [W]. */
    fun gray(b: Bitmap): Pair<IntArray, Int> {
        val h = max(8, (b.height * W.toFloat() / b.width).roundToInt())
        val s = Bitmap.createScaledBitmap(b, W, h, true)
        val px = IntArray(W * h)
        s.getPixels(px, 0, W, 0, 0, W, h)
        if (s !== b) s.recycle()
        for (i in px.indices) { val c = px[i]; px[i] = ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 }
        return px to h
    }

    /** Shift (dx, dy) in small-image pixels that best maps [a] onto [b]. Pure Kotlin, so it is unit-testable. */
    fun shift(a: IntArray, b: IntArray, w: Int, h: Int, radius: Int = 10): Pair<Float, Float> {
        val m = radius + 4
        var best = Long.MAX_VALUE; var bx = 0; var by = 0
        for (dy in -radius..radius) for (dx in -radius..radius) {
            var sad = 0L
            var y = m
            while (y < h - m) {
                val ra = y * w; val rb = (y + dy) * w
                var x = m
                while (x < w - m) { sad += abs(a[ra + x] - b[rb + x + dx]); x += 2 }
                y += 2
            }
            if (sad < best) { best = sad; bx = dx; by = dy }
        }
        return bx.toFloat() to by.toFloat()
    }

    /** Gaussian-smoothed copy of [v]. */
    fun smooth(v: FloatArray, sigma: Float): FloatArray {
        val r = (sigma * 3).roundToInt()
        val k = FloatArray(2 * r + 1) { exp(-((it - r) * (it - r)) / (2 * sigma * sigma)) }
        return FloatArray(v.size) { i ->
            var s = 0f; var ws = 0f
            for (j in -r..r) { val t = i + j; if (t in v.indices) { s += v[t] * k[j + r]; ws += k[j + r] } }
            s / ws
        }
    }

    /**
     * Stabilises every frame of [cache] into its processed slot.
     * @param strength 0..1, how smooth the camera path becomes.
     */
    fun run(cache: FrameCache, strength: Float, onProgress: (Float) -> Unit) {
        val n = cache.count
        val tx = FloatArray(n); val ty = FloatArray(n)
        var prev: IntArray? = null
        var reuse: Bitmap? = null
        for (i in 0 until n) {
            val b = cache.load(i, reuse) ?: continue
            reuse = b
            val (g, h) = gray(b)
            if (prev != null && i > 0) {
                val (dx, dy) = shift(prev, g, W, h)
                tx[i] = tx[i - 1] + dx; ty[i] = ty[i - 1] + dy
            }
            prev = g
            onProgress(0.5f * (i + 1) / n)
        }
        val sigma = 4f + 26f * strength.coerceIn(0f, 1f)
        val sx = smooth(tx, sigma); val sy = smooth(ty, sigma)
        val scale = cache.width.toFloat() / W
        val zoom = 1.08f + 0.06f * strength
        val maxX = cache.width * (zoom - 1) / 2; val maxY = cache.height * (zoom - 1) / 2
        val out = Bitmap.createBitmap(cache.width, cache.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val mtx = Matrix()
        for (i in 0 until n) {
            val b = cache.load(i, reuse) ?: continue
            reuse = b
            val cx = ((sx[i] - tx[i]) * scale).coerceIn(-maxX, maxX)
            val cy = ((sy[i] - ty[i]) * scale).coerceIn(-maxY, maxY)
            mtx.reset()
            mtx.postScale(zoom, zoom, cache.width / 2f, cache.height / 2f)
            mtx.postTranslate(-cx, -cy)
            canvas.drawColor(android.graphics.Color.BLACK)
            canvas.drawBitmap(b, mtx, paint)
            cache.saveProcessed(i, out)
            onProgress(0.5f + 0.5f * (i + 1) / n)
        }
        out.recycle()
    }
}
