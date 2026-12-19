package com.toonmaker.studio.engine.process

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Decodes one clip range of a video into numbered JPEG frames (short side <= [maxShort], <= 30 fps),
 * so frame-by-frame tools (reverse, stabilise, background and object removal) can work on it.
 */
class FrameCache(val dir: File, val count: Int, val fps: Float, val width: Int, val height: Int) {
    fun file(i: Int) = File(dir, "f%05d.jpg".format(i))
    fun processedFile(i: Int) = File(dir, "p%05d.jpg".format(i))

    fun load(i: Int, reuse: Bitmap? = null, processed: Boolean = false): Bitmap? {
        val f = if (processed && processedFile(i).exists()) processedFile(i) else file(i)
        val o = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
            if (reuse != null && !reuse.isRecycled) inBitmap = reuse
        }
        return runCatching { BitmapFactory.decodeFile(f.absolutePath, o) }.getOrNull()
            ?: runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
    }

    fun saveProcessed(i: Int, bmp: Bitmap) = processedFile(i).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }

    fun clear() { dir.deleteRecursively() }

    companion object {
        const val MAX_CLIP_MS = 90_000L

        class TooLong : Exception("This clip is longer than 90 seconds. Split it first, then apply the tool to each part.")

        fun extract(
            context: Context, uri: Uri, startMs: Long, endMs: Long, dir: File,
            maxShort: Int = 720, maxFps: Float = 30f,
            onProgress: (Float) -> Unit = {},
        ): FrameCache {
            if (endMs - startMs > MAX_CLIP_MS) throw TooLong()
            dir.deleteRecursively(); dir.mkdirs()
            val r = MediaMetadataRetriever()
            try {
                if (uri.scheme == "file") r.setDataSource(uri.path) else r.setDataSource(context, uri)
                val total = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: 0
                val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val srcFps = if (total > 0 && durMs > 0) total * 1000f / durMs else 30f
                val fps = min(maxFps, srcFps).coerceAtLeast(10f)
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val n = max(1, ((endMs - startMs) * fps / 1000f).roundToInt())
                var w = 0; var h = 0
                val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
                var i = 0
                while (i < n) {
                    val tMs = startMs + (i * 1000f / fps).toLong()
                    val srcIdx = if (total > 0) ((tMs * srcFps / 1000f).roundToInt()).coerceIn(0, total - 1) else -1
                    // Batch consecutive source frames when the output rate equals the source rate.
                    val batch = if (srcIdx >= 0 && fps >= srcFps - 0.5f) min(6, min(n - i, total - srcIdx)) else 1
                    val frames: List<Bitmap?> = if (srcIdx >= 0) {
                        runCatching { if (batch > 1) r.getFramesAtIndex(srcIdx, batch, params) else listOf(r.getFrameAtIndex(srcIdx, params)) }.getOrNull()
                            ?: listOf(r.getFrameAtTime(tMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST))
                    } else listOf(r.getFrameAtTime(tMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST))
                    for (bmp in frames) {
                        if (i >= n) { bmp?.recycle(); continue }
                        val raw = bmp ?: (if (i > 0) BitmapFactory.decodeFile(File(dir, "f%05d.jpg".format(i - 1)).absolutePath) else null)
                            ?: throw IllegalStateException("Couldn't read the video frames")
                        // Some decoders return frames without the video's rotation applied.
                        val src = if ((rot == 90 || rot == 270) && vw > vh && raw.width > raw.height) {
                            val m = android.graphics.Matrix().apply { postRotate(rot.toFloat()) }
                            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { raw.recycle() }
                        } else raw
                        val s = min(1f, maxShort.toFloat() / min(src.width, src.height))
                        if (w == 0) { w = ((src.width * s).roundToInt() / 2) * 2; h = ((src.height * s).roundToInt() / 2) * 2 }
                        val scaled = if (src.width != w || src.height != h) Bitmap.createScaledBitmap(src, w, h, true) else src
                        File(dir, "f%05d.jpg".format(i)).outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                        if (scaled !== src) scaled.recycle()
                        src.recycle()
                        i++
                        onProgress(i.toFloat() / n)
                    }
                }
                return FrameCache(dir, n, fps, w, h)
            } finally {
                runCatching { r.release() }
            }
        }
    }
}
