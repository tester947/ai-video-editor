package com.toonmaker.studio.engine.process

import android.graphics.Bitmap

/**
 * Removes the painted area of a frame by filling it from its edges inwards (onion-peel fill),
 * then smoothing the fill so no streaks remain. Works best for logos, text, small objects and
 * blemishes on simple backgrounds.
 */
object Inpainter {
    /**
     * Fills pixels where [mask] is true. [px] is ARGB, row-major [w] x [h]. Pure Kotlin for testing.
     */
    fun fill(px: IntArray, w: Int, h: Int, mask: BooleanArray, smoothPasses: Int = 30) {
        val known = BooleanArray(w * h) { !mask[it] }
        val r = FloatArray(w * h); val g = FloatArray(w * h); val b = FloatArray(w * h)
        for (i in px.indices) { val c = px[i]; r[i] = (c shr 16 and 255).toFloat(); g[i] = (c shr 8 and 255).toFloat(); b[i] = (c and 255).toFloat() }
        var todo = (0 until w * h).filter { mask[it] }
        if (todo.isEmpty()) return
        val dx = intArrayOf(-1, 0, 1, -1, 1, -1, 0, 1); val dy = intArrayOf(-1, -1, -1, 0, 0, 1, 1, 1)
        val wt = floatArrayOf(0.7f, 1f, 0.7f, 1f, 1f, 0.7f, 1f, 0.7f)
        while (todo.isNotEmpty()) {
            val layer = ArrayList<Int>()
            val rest = ArrayList<Int>()
            for (i in todo) {
                val x = i % w; val y = i / w
                var any = false
                for (k in 0 until 8) { val xx = x + dx[k]; val yy = y + dy[k]; if (xx in 0 until w && yy in 0 until h && known[yy * w + xx]) { any = true; break } }
                if (any) layer += i else rest += i
            }
            if (layer.isEmpty()) break // nothing known at all
            val nr = FloatArray(layer.size); val ng = FloatArray(layer.size); val nb = FloatArray(layer.size)
            for ((li, i) in layer.withIndex()) {
                val x = i % w; val y = i / w
                var sr = 0f; var sg = 0f; var sb = 0f; var sw = 0f
                for (k in 0 until 8) {
                    val xx = x + dx[k]; val yy = y + dy[k]
                    if (xx in 0 until w && yy in 0 until h) { val j = yy * w + xx; if (known[j]) { sr += r[j] * wt[k]; sg += g[j] * wt[k]; sb += b[j] * wt[k]; sw += wt[k] } }
                }
                nr[li] = sr / sw; ng[li] = sg / sw; nb[li] = sb / sw
            }
            for ((li, i) in layer.withIndex()) { r[i] = nr[li]; g[i] = ng[li]; b[i] = nb[li]; known[i] = true }
            todo = rest
        }
        // diffusion smoothing inside the hole only
        val hole = (0 until w * h).filter { mask[it] }
        repeat(smoothPasses) {
            for (i in hole) {
                val x = i % w; val y = i / w
                var sr = 0f; var sg = 0f; var sb = 0f; var n = 0
                if (x > 0) { sr += r[i - 1]; sg += g[i - 1]; sb += b[i - 1]; n++ }
                if (x < w - 1) { sr += r[i + 1]; sg += g[i + 1]; sb += b[i + 1]; n++ }
                if (y > 0) { sr += r[i - w]; sg += g[i - w]; sb += b[i - w]; n++ }
                if (y < h - 1) { sr += r[i + w]; sg += g[i + w]; sb += b[i + w]; n++ }
                r[i] = sr / n; g[i] = sg / n; b[i] = sb / n
            }
        }
        for (i in hole) px[i] = (0xFF shl 24) or (r[i].toInt().coerceIn(0, 255) shl 16) or (g[i].toInt().coerceIn(0, 255) shl 8) or b[i].toInt().coerceIn(0, 255)
    }

    /**
     * Removes the area of [mask] (values in 0..1 at [mw] x [mh], any size) from every frame.
     */
    fun run(cache: FrameCache, mask: BooleanArray, mw: Int, mh: Int, onProgress: (Float) -> Unit) {
        val w = cache.width; val h = cache.height
        // scale mask to frame size and grow it by 2 px so edges of the object go too
        val m = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val sx = x * mw / w; val sy = y * mh / h
            if (mask[sy.coerceIn(0, mh - 1) * mw + sx.coerceIn(0, mw - 1)]) m[y * w + x] = true
        }
        val grown = m.copyOf()
        for (y in 0 until h) for (x in 0 until w) if (m[y * w + x]) {
            for (yy in maxOf(0, y - 2)..minOf(h - 1, y + 2)) for (xx in maxOf(0, x - 2)..minOf(w - 1, x + 2)) grown[yy * w + xx] = true
        }
        // work only on the bounding box (+ margin) for speed
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) if (grown[y * w + x]) { x0 = minOf(x0, x); y0 = minOf(y0, y); x1 = maxOf(x1, x); y1 = maxOf(y1, y) }
        if (x1 < 0) return
        x0 = maxOf(0, x0 - 12); y0 = maxOf(0, y0 - 12); x1 = minOf(w - 1, x1 + 12); y1 = minOf(h - 1, y1 + 12)
        val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
        val sub = BooleanArray(bw * bh) { grown[(y0 + it / bw) * w + x0 + it % bw] }
        val px = IntArray(bw * bh)
        var reuse: Bitmap? = null
        for (i in 0 until cache.count) {
            val b = cache.load(i, reuse) ?: continue
            reuse = b
            b.getPixels(px, 0, bw, x0, y0, bw, bh)
            fill(px, bw, bh, sub)
            b.setPixels(px, 0, bw, x0, y0, bw, bh)
            cache.saveProcessed(i, b)
            onProgress((i + 1f) / cache.count)
        }
    }
}
