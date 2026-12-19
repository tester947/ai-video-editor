package com.toonmaker.studio.engine.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.ConvolutionFunction1D
import androidx.media3.effect.GaussianFunction
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.SeparableConvolution
import com.toonmaker.studio.core.plan.EditPlan
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** A time window on the output timeline that drives a time-based effect. */
data class FxWindow(val kind: String, val startUs: Long, val endUs: Long) {
    fun progress(t: Long): Float = ((t - startUs).toFloat() / (endUs - startUs).coerceAtLeast(1)).coerceIn(0f, 1f)
    fun contains(t: Long) = t in startUs until endUs
}

/** Colour transitions/effects (fades, flashes, glitch colour, tints) as one time-varying RGB matrix. */
@UnstableApi
class TimedColor(private val windows: List<FxWindow>) : RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        var m = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        for (w in windows) {
            if (!w.contains(presentationTimeUs)) continue
            val p = w.progress(presentationTimeUs)
            val tri = 1f - abs(p * 2f - 1f) // 0 -> 1 (middle) -> 0
            val k: FloatArray? = when (w.kind) {
                "crossfade", "dip_to_black", "fade" -> scale(1f - tri * (if (w.kind == "crossfade") 0.85f else 1f))
                "flash", "light" -> scale(1f + tri * 1.6f)
                "glitch" -> if (((presentationTimeUs / 70_000) % 3).toInt() == 0) floatArrayOf(0f, 1f, 0f, 0f, 0f, 1f, 1f, 0f, 0f) else null
                "light_leak" -> floatArrayOf(1f + 0.35f * (0.5f + 0.5f * sin(p * PI.toFloat() * 4)), 0f, 0f, 0f, 1.12f, 0f, 0f, 0f, 0.95f)
                "fire" -> floatArrayOf(1.2f, 0f, 0f, 0f, 1.0f, 0f, 0f, 0f, 0.8f)
                "retro" -> floatArrayOf(0.393f, 0.769f, 0.189f, 0.349f, 0.686f, 0.168f, 0.272f, 0.534f, 0.131f)
                "vhs" -> Looks.mul(floatArrayOf(1.08f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1.1f), Looks.saturation(0.75f))
                else -> null
            }
            if (k != null) m = Looks.mul(k, m)
        }
        return Looks.toGl(m)
    }

    private fun scale(s: Float) = floatArrayOf(s, 0f, 0f, 0f, s, 0f, 0f, 0f, s)

    companion object {
        val KINDS = setOf("crossfade", "dip_to_black", "fade", "flash", "light", "glitch", "light_leak", "fire", "retro", "vhs")
    }
}

/** Motion transitions/effects (zoom, whip, slide, spin, shake, glitch jitter) in NDC space. */
@UnstableApi
class TimedMotion(private val windows: List<FxWindow>) : MatrixTransformation {
    override fun getMatrix(presentationTimeUs: Long): Matrix {
        val m = Matrix()
        for (w in windows) {
            if (!w.contains(presentationTimeUs)) continue
            val p = w.progress(presentationTimeUs)
            val tri = 1f - abs(p * 2f - 1f)
            when (w.kind) {
                "zoom" -> m.postScale(1f + tri * 0.6f, 1f + tri * 0.6f)
                "zoom_pulse" -> { val s = 1f + 0.08f * abs(sin(p * PI.toFloat() * 6)); m.postScale(s, s) }
                "whip" -> m.postTranslate(if (p < 0.5f) p * 2f * 1.6f else (p - 1f) * 2f * 1.6f, 0f)
                "slide" -> m.postTranslate(if (p < 0.5f) -p * 2f * 2f else (1f - p) * 2f * 2f, 0f)
                "spin" -> { m.postRotate(p * 360f); m.postScale(1f - tri * 0.4f, 1f - tri * 0.4f) }
                "shake" -> {
                    val seed = presentationTimeUs / 40_000
                    m.postScale(1.08f, 1.08f)
                    m.postTranslate(((seed * 7919 % 13) - 6) / 150f, ((seed * 104729 % 11) - 5) / 150f)
                }
                "glitch" -> if (((presentationTimeUs / 70_000) % 3).toInt() == 0) m.postTranslate(((presentationTimeUs / 70_000) % 5 - 2) / 40f, 0f)
            }
        }
        return m
    }

    companion object {
        val KINDS = setOf("zoom", "zoom_pulse", "whip", "slide", "spin", "shake", "glitch")
    }
}

/** Blur limited to time windows (blur effect and blur transition). */
@UnstableApi
class TimedBlur(private val windows: List<FxWindow>) : SeparableConvolution() {
    private val none = GaussianFunction(0.01f, 1f)
    override fun getConvolution(presentationTimeUs: Long): ConvolutionFunction1D {
        val w = windows.firstOrNull { it.contains(presentationTimeUs) } ?: return none
        val p = w.progress(presentationTimeUs)
        val amount = if (w.kind == "blur_transition") 1f - abs(p * 2f - 1f) else 1f
        val sigma = (amount * 9f).coerceAtLeast(0.01f)
        return GaussianFunction(sigma, 2f)
    }
}

/** Animated zoom for one timeline item (Ken Burns / zoom in / zoom out). */
@UnstableApi
class ItemZoom(private val from: Float, private val to: Float, private val durationUs: Long, private val anchorY: Float = 0f) : MatrixTransformation {
    private var firstUs = -1L
    override fun getMatrix(presentationTimeUs: Long): Matrix {
        if (firstUs < 0 || presentationTimeUs < firstUs) firstUs = presentationTimeUs
        val p = ((presentationTimeUs - firstUs).toFloat() / durationUs.coerceAtLeast(1)).coerceIn(0f, 1f)
        val e = p * p * (3 - 2 * p)
        val s = from + (to - from) * e
        return Matrix().apply { postScale(s, s, 0f, anchorY) }
    }
}

/** Draws captions, text, stickers and overlay effects through [OverlayPainter]. */
@UnstableApi
class PlanOverlay(plan: EditPlan, watermark: Boolean, private val width: Int, private val height: Int) : BitmapOverlay() {
    private val painter = OverlayPainter(plan, watermark)
    private val bitmaps = arrayOf(
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888),
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888),
    )
    private var current = 0
    private var lastKey: String? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val tMs = presentationTimeUs / 1000
        val key = painter.frameKey(tMs)
        if (key != lastKey) {
            current = 1 - current
            painter.draw(Canvas(bitmaps[current]), width, height, tMs)
            lastKey = key
        }
        return bitmaps[current]
    }
}
