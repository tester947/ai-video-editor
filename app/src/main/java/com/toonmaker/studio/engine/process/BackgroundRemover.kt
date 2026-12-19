package com.toonmaker.studio.engine.process

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import java.io.File
import java.nio.ByteOrder

/**
 * AI background removal for people: MediaPipe's selfie segmenter (Apache-2.0, bundled, 250 KB)
 * finds the person in each frame, then the background is replaced with blur, a colour, green
 * screen or a picture.
 */
object BackgroundRemover {
    sealed interface Fill {
        data class Blur(val amount: Int = 24) : Fill
        data class Solid(val color: Int) : Fill
        data class Picture(val file: File) : Fill
    }

    fun run(context: Context, cache: FrameCache, fill: Fill, onProgress: (Float) -> Unit) {
        val options = ImageSegmenter.ImageSegmenterOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("models/selfie_segmenter.tflite").build())
            .setRunningMode(RunningMode.VIDEO)
            .setOutputConfidenceMasks(true)
            .setOutputCategoryMask(false)
            .build()
        val seg = ImageSegmenter.createFromOptions(context, options)
        val w = cache.width; val h = cache.height
        val picture = (fill as? Fill.Picture)?.let { p -> BitmapFactory.decodeFile(p.file.absolutePath)?.let { centerCrop(it, w, h) } }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val bg = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val px = IntArray(w * h); val bgPx = IntArray(w * h)
        var prevMask: FloatArray? = null
        var reuse: Bitmap? = null
        try {
            for (i in 0 until cache.count) {
                val frame = cache.load(i, reuse) ?: continue
                reuse = frame
                val res = seg.segmentForVideo(BitmapImageBuilder(frame).build(), (i * 1_000_000L / cache.fps).toLong() / 1000)
                val mImg = res.confidenceMasks().orElse(null)?.firstOrNull() ?: continue
                val mw = mImg.width; val mh = mImg.height
                val buf = ByteBufferExtractor.extract(mImg).order(ByteOrder.nativeOrder()).asFloatBuffer()
                val raw = FloatArray(mw * mh).also { buf.get(it) }
                // selfie_segmenter outputs the person's confidence; smooth over time to stop flicker
                val mask = prevMask?.takeIf { it.size == raw.size }?.let { p -> FloatArray(raw.size) { 0.6f * raw[it] + 0.4f * p[it] } } ?: raw
                prevMask = mask
                // background layer
                when (fill) {
                    is Fill.Blur -> { val small = Bitmap.createScaledBitmap(frame, maxOf(8, w / fill.amount), maxOf(8, h / fill.amount), true); Canvas(bg).drawBitmap(small, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG)); small.recycle() }
                    is Fill.Solid -> bg.eraseColor(fill.color)
                    is Fill.Picture -> if (picture != null) Canvas(bg).drawBitmap(picture, 0f, 0f, null) else bg.eraseColor(Color.BLACK)
                }
                frame.getPixels(px, 0, w, 0, 0, w, h)
                bg.getPixels(bgPx, 0, w, 0, 0, w, h)
                for (y in 0 until h) {
                    val my = (y * mh / h).coerceIn(0, mh - 1)
                    for (x in 0 until w) {
                        val mx = (x * mw / w).coerceIn(0, mw - 1)
                        // soft edge: 0.35..0.65 confidence blends
                        val a = ((mask[my * mw + mx] - 0.35f) / 0.3f).coerceIn(0f, 1f)
                        val j = y * w + x
                        if (a >= 1f) continue
                        val f = px[j]; val b = bgPx[j]
                        val r = ((f shr 16 and 255) * a + (b shr 16 and 255) * (1 - a)).toInt()
                        val g = ((f shr 8 and 255) * a + (b shr 8 and 255) * (1 - a)).toInt()
                        val bl = ((f and 255) * a + (b and 255) * (1 - a)).toInt()
                        px[j] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
                    }
                }
                out.setPixels(px, 0, w, 0, 0, w, h)
                cache.saveProcessed(i, out)
                mImg.close()
                onProgress((i + 1f) / cache.count)
            }
        } finally {
            seg.close()
            out.recycle(); bg.recycle(); picture?.recycle()
        }
        canvas.setBitmap(null)
    }

    private fun centerCrop(src: Bitmap, w: Int, h: Int): Bitmap {
        val s = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val sw = (w / s).toInt(); val sh = (h / s).toInt()
        val x = (src.width - sw) / 2; val y = (src.height - sh) / 2
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, Rect(x, y, x + sw, y + sh), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        src.recycle()
        return out
    }
}
