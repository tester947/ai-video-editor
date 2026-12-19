package com.toonmaker.studio.engine.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import com.toonmaker.studio.core.plan.EditPlan
import com.toonmaker.studio.core.plan.PlanItem
import com.toonmaker.studio.core.plan.TrackKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws captions, titles, stickers and overlay effects (sparkles, VHS lines, watermark) for one
 * moment of the timeline onto a canvas the size of the output frame.
 */
class OverlayPainter(private val plan: EditPlan, private val watermark: Boolean) {
    private val captions = plan.items(TrackKind.CAPTION)
    private val texts = plan.items(TrackKind.TEXT)
    private val stickers = plan.items(TrackKind.STICKER)
    private val overlayFx = plan.items(TrackKind.EFFECT).filter { (it.style ?: "").substringBefore(';').substringAfter("effect:", "") in OVERLAY_EFFECTS }

    /** A key that changes whenever the drawn picture would change; used to skip redraws. */
    fun frameKey(tMs: Long): String {
        val sb = StringBuilder()
        fun vis(items: List<PlanItem>, animMs: Long) = items.forEach { if (tMs >= it.start && tMs < it.end) { sb.append(it.id); val age = tMs - it.start; if (age < animMs) sb.append('@').append(age / 33) } }
        captions.forEach { c ->
            if (tMs >= c.start && tMs < c.end) {
                sb.append(c.id)
                val preset = c.style?.split('|')?.getOrNull(0)
                val age = tMs - c.start
                if (preset == "karaoke" || preset == "typewriter") sb.append('@').append(age / 50)
                else if (age < 200) sb.append('@').append(age / 33)
            }
        }
        texts.forEach { t -> if (tMs >= t.start && tMs < t.end) { sb.append(t.id); val anim = t.styleMap()["anim"]; val age = tMs - t.start; if (anim == "typewriter" || anim == "bounce") sb.append('@').append(age / 40) else if (age < 400) sb.append('@').append(age / 33) } }
        vis(stickers, 300)
        stickers.forEach { if (tMs >= it.start && tMs < it.end && it.styleMap()["anim"] == "bounce") sb.append('b').append(tMs / 40) }
        overlayFx.forEach { if (tMs >= it.start && tMs < it.end) sb.append(it.id).append('@').append(tMs / 60) }
        if (watermark) sb.append("wm")
        return sb.toString()
    }

    fun draw(canvas: Canvas, w: Int, h: Int, tMs: Long) {
        canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        for (fx in overlayFx) if (tMs >= fx.start && tMs < fx.end) drawFx(canvas, w, h, fx, tMs)
        for (t in texts) if (tMs >= t.start && tMs < t.end) drawText(canvas, w, h, t, tMs)
        for (s in stickers) if (tMs >= s.start && tMs < s.end) drawSticker(canvas, w, h, s, tMs)
        for (c in captions) if (tMs >= c.start && tMs < c.end) drawCaption(canvas, w, h, c, tMs)
        if (watermark) drawWatermark(canvas, w, h)
    }

    // ---------------------------------------------------------------- captions
    private fun drawCaption(canvas: Canvas, w: Int, h: Int, c: PlanItem, tMs: Long) {
        val parts = (c.style ?: "bold_pop|bottom|en|plain").split('|')
        val preset = parts.getOrElse(0) { "bold_pop" }
        val pos = parts.getOrElse(1) { "bottom" }
        val kw = parts.getOrElse(3) { "plain" } == "kw"
        val color = parts.getOrNull(4)?.let { parseColor(it) } ?: Color.WHITE
        val text0 = c.text ?: return
        val age = tMs - c.start
        val dur = (c.end - c.start).coerceAtLeast(1)
        val base = min(w, h).toFloat()
        val size = when (preset) { "bold_pop" -> base * 0.075f; "subtitle" -> base * 0.05f; else -> base * 0.06f }
        val text = if (preset == "typewriter") text0.take(((age.toFloat() / (dur * 0.6f)).coerceAtMost(1f) * text0.length).toInt().coerceAtLeast(1)) else text0
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = if (preset == "clean_minimal" || preset == "subtitle") Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL) else Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            this.color = color
        }
        val display = if (preset == "bold_pop") text.uppercase() else text
        val span = SpannableString(display)
        if (preset == "karaoke") {
            val words = display.split(' ')
            val done = ((age.toFloat() / dur) * words.size).toInt().coerceIn(0, words.size)
            var idx = 0
            words.forEachIndexed { i, wd -> if (i < done) span.setSpan(ForegroundColorSpan(0xFFFACC15.toInt()), idx, idx + wd.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); idx += wd.length + 1 }
        } else if (kw) {
            val longest = display.split(' ').maxByOrNull { it.length }.orEmpty()
            val i = display.indexOf(longest)
            if (i >= 0 && longest.length >= 4) span.setSpan(ForegroundColorSpan(0xFFFACC15.toInt()), i, i + longest.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val maxW = (w * 0.86f).toInt()
        val layout = StaticLayout.Builder.obtain(span, 0, span.length, paint, maxW).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        val y = when (pos) { "top" -> 0.14f; "center" -> 0.5f; "lower_third" -> 0.7f; else -> 0.84f } * h - layout.height / 2f
        val scale = if (preset == "bold_pop" && age < 150) 0.7f + 0.3f * (age / 150f) + 0.08f * sin(PI.toFloat() * age / 150f) else 1f
        canvas.save()
        canvas.translate((w - maxW) / 2f, y)
        canvas.scale(scale, scale, maxW / 2f, layout.height / 2f)
        if (preset == "subtitle") {
            val bg = Paint().apply { this.color = 0xAA000000.toInt() }
            val lw = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) }
            canvas.drawRoundRect(RectF((maxW - lw) / 2 - size * 0.4f, -size * 0.2f, (maxW + lw) / 2 + size * 0.4f, layout.height + size * 0.2f), size * 0.3f, size * 0.3f, bg)
        }
        if (preset == "bold_pop" || preset == "karaoke" || preset == "typewriter") strokeLayout(canvas, span, paint, maxW, size * 0.16f)
        else paint.setShadowLayer(size * 0.15f, 0f, size * 0.05f, 0xCC000000.toInt())
        layout.draw(canvas)
        canvas.restore()
    }

    private fun strokeLayout(canvas: Canvas, text: CharSequence, paint: TextPaint, width: Int, stroke: Float) {
        val sp = TextPaint(paint).apply { style = Paint.Style.STROKE; strokeWidth = stroke; color = Color.BLACK; strokeJoin = Paint.Join.ROUND }
        StaticLayout.Builder.obtain(text.toString(), 0, text.length, sp, width).setAlignment(Layout.Alignment.ALIGN_CENTER).build().draw(canvas)
    }

    // ---------------------------------------------------------------- titles
    private fun drawText(canvas: Canvas, w: Int, h: Int, t: PlanItem, tMs: Long) {
        val st = t.styleMap()
        val preset = st["preset"] ?: "classic"
        val base = min(w, h).toFloat()
        val size = base * (st["size"]?.toFloatOrNull() ?: 0.09f)
        val color = parseColor(st["color"] ?: "#FFFFFF")
        val x = st["x"]?.toFloatOrNull() ?: 0.5f
        val y = st["y"]?.toFloatOrNull() ?: 0.4f
        val anim = st["anim"] ?: when (preset) { "pop" -> "pop"; "typewriter" -> "typewriter"; "slide" -> "slide"; "bounce" -> "bounce"; else -> "fade" }
        val age = tMs - t.start
        val left = t.end - tMs
        val full = t.text ?: return
        val text = if (anim == "typewriter") full.take(((age / 70).toInt() + 1).coerceAtMost(full.length)) else full
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = when (preset) {
                "serif" -> Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
                "script" -> Typeface.create("cursive", Typeface.BOLD)
                "mono" -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                "classic" -> Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                else -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
        }
        var alpha = 1f
        var scale = 1f
        var dy = 0f
        when (anim) {
            "fade" -> alpha = min(1f, min(age / 250f, left / 250f))
            "pop" -> scale = if (age < 220) 0.4f + 0.6f * (age / 220f) + 0.15f * sin(PI.toFloat() * age / 220f) else 1f
            "slide" -> { val k = (age / 350f).coerceAtMost(1f); dy = (1 - k) * (1 - k) * h * 0.08f; alpha = k }
            "bounce" -> dy = -abs(sin(age / 180.0).toFloat()) * size * 0.35f
        }
        paint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        val maxW = (w * 0.9f).toInt()
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxW).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        val lw = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) }
        canvas.save()
        canvas.translate(x * w - maxW / 2f, y * h - layout.height / 2f + dy)
        canvas.scale(scale, scale, maxW / 2f, layout.height / 2f)
        when (preset) {
            "box" -> canvas.drawRoundRect(RectF((maxW - lw) / 2 - size * 0.35f, -size * 0.15f, (maxW + lw) / 2 + size * 0.35f, layout.height + size * 0.15f), size * 0.25f, size * 0.25f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = if (color == Color.WHITE) 0xFF7C3AED.toInt() else 0xE6000000.toInt(); this.alpha = paint.alpha })
            "outline", "bold", "pop", "bounce", "slide" -> {
                val sp = TextPaint(paint).apply { style = Paint.Style.STROKE; strokeWidth = size * 0.12f; this.color = Color.BLACK; this.alpha = paint.alpha; strokeJoin = Paint.Join.ROUND }
                StaticLayout.Builder.obtain(text, 0, text.length, sp, maxW).setAlignment(Layout.Alignment.ALIGN_CENTER).build().draw(canvas)
            }
            "neon" -> paint.setShadowLayer(size * 0.45f, 0f, 0f, color)
            else -> paint.setShadowLayer(size * 0.12f, 0f, size * 0.04f, 0xAA000000.toInt())
        }
        layout.draw(canvas)
        canvas.restore()
    }

    // ---------------------------------------------------------------- stickers
    private fun drawSticker(canvas: Canvas, w: Int, h: Int, s: PlanItem, tMs: Long) {
        val st = s.styleMap()
        val txt = s.text ?: s.assetId?.substringAfter(':') ?: return
        val hash = abs(s.id.hashCode())
        val x = st["x"]?.toFloatOrNull() ?: listOf(0.78f, 0.24f, 0.72f, 0.3f)[hash % 4]
        val y = st["y"]?.toFloatOrNull() ?: listOf(0.2f, 0.28f, 0.36f, 0.16f)[(hash / 4) % 4]
        val isWord = txt.any { it.isLetter() } && txt.length > 2
        val size = min(w, h) * (st["size"]?.toFloatOrNull() ?: if (isWord) 0.09f else 0.16f)
        val age = tMs - s.start
        val left = s.end - tMs
        val scale = when {
            age < 180 -> 0.3f + 0.7f * (age / 180f) + 0.25f * sin(PI.toFloat() * age / 180f)
            left < 150 -> (left / 150f).coerceAtLeast(0.05f)
            else -> 1f
        }
        val rot = st["rot"]?.toFloatOrNull() ?: (if (isWord) -8f else ((hash % 21) - 10).toFloat())
        val bounce = if (st["anim"] == "bounce") -abs(sin(age / 160.0).toFloat()) * size * 0.3f else 0f
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
        canvas.save()
        canvas.translate(x * w, y * h + bounce)
        canvas.rotate(rot)
        canvas.scale(scale, scale)
        if (isWord) {
            val tw = paint.measureText(txt)
            val r = RectF(-tw / 2 - size * 0.35f, -size * 0.95f, tw / 2 + size * 0.35f, size * 0.3f)
            canvas.drawRoundRect(r, size * 0.3f, size * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFACC15.toInt() })
            canvas.drawRoundRect(r, size * 0.3f, size * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = size * 0.08f })
            paint.color = 0xFF1A1530.toInt()
        } else {
            paint.setShadowLayer(size * 0.08f, 0f, size * 0.04f, 0x66000000)
        }
        canvas.drawText(txt, 0f, 0f, paint)
        canvas.restore()
    }

    // ---------------------------------------------------------------- overlay effects
    private fun drawFx(canvas: Canvas, w: Int, h: Int, fx: PlanItem, tMs: Long) {
        val kind = (fx.style ?: "").substringBefore(';').substringAfter("effect:")
        val age = tMs - fx.start
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        val base = min(w, h).toFloat()
        when (kind) {
            "sparkle", "hearts", "confetti", "fire" -> {
                val glyphs = when (kind) { "sparkle" -> listOf("✨", "⭐", "✨"); "hearts" -> listOf("💖", "💕", "❤️"); "confetti" -> listOf("🎉", "🎊", "✨"); else -> listOf("🔥", "🔥", "🔥") }
                val n = if (kind == "fire") 7 else 9
                for (i in 0 until n) {
                    val seed = (i * 7919 + fx.id.hashCode()) and 0xffff
                    val px = ((seed % 1000) / 1000f)
                    val speed = 0.15f + (seed % 7) * 0.03f
                    val py = if (kind == "fire") 0.95f - ((age / 1000f * speed * 0.6f + i * 0.07f) % 0.25f)
                    else if (kind == "confetti") ((age / 1000f * speed * 2 + i * 0.11f) % 1.1f) - 0.05f
                    else 0.1f + ((seed / 1000f) % 0.8f) + ((age / 1000f * speed) % 0.1f)
                    val tw = 0.6f + 0.4f * sin((age / 180.0 + i).toFloat())
                    paint.textSize = base * (if (kind == "fire") 0.13f else 0.07f) * tw
                    paint.alpha = (255 * tw.coerceIn(0.3f, 1f)).toInt()
                    canvas.drawText(glyphs[i % glyphs.size], px * w, py * h, paint)
                }
            }
            "vhs" -> {
                val lp = Paint().apply { color = 0x22000000 }
                var yy = (age / 8 % 6).toFloat()
                while (yy < h) { canvas.drawRect(0f, yy, w.toFloat(), yy + 2f, lp); yy += 6f }
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = base * 0.045f; color = Color.WHITE; typeface = Typeface.MONOSPACE }
                canvas.drawText("▶ PLAY", w * 0.06f, h * 0.08f, tp)
                val s = age / 1000
                canvas.drawText("%02d:%02d".format(s / 60, s % 60), w * 0.06f, h * 0.94f, tp)
            }
        }
    }

    private fun drawWatermark(canvas: Canvas, w: Int, h: Int) {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = min(w, h) * 0.032f; color = Color.WHITE; alpha = 170; textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1f, 0x99000000.toInt())
        }
        canvas.drawText("✦ ToonMaker AI", w * 0.96f, h * 0.965f, p)
    }

    companion object {
        val OVERLAY_EFFECTS = setOf("sparkle", "hearts", "confetti", "fire", "vhs")
        fun parseColor(s: String): Int = try { Color.parseColor(s) } catch (_: Throwable) { Color.WHITE }
    }
}
