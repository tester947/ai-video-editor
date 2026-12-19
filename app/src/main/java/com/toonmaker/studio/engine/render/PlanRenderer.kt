package com.toonmaker.studio.engine.render

import android.content.Context
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.Crop
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.toonmaker.studio.core.plan.EditPlan
import com.toonmaker.studio.core.plan.PlanItem
import com.toonmaker.studio.core.plan.TrackKind
import com.toonmaker.studio.engine.audio.AudioBed
import java.io.File

data class RenderSpec(
    val shortSide: Int = 1080,
    val fps: Int = 30,
    val watermark: Boolean = true,
    /** Exports only the mixed sound (Extract audio). */
    val audioOnly: Boolean = false,
    /** Preview players drop the watermark and use a lighter size. */
    val preview: Boolean = false,
)

/**
 * Turns an Edit Plan into a Media3 [Composition]. The same composition drives the in-app preview
 * (CompositionPlayer) and the export (Transformer), so what you see is what you get.
 */
@UnstableApi
object PlanRenderer {

    fun outputSize(plan: EditPlan, shortSide: Int): Pair<Int, Int> {
        val (aw, ah) = aspectOf(plan)
        val (w, h) = if (aw <= ah) shortSide to (shortSide * ah / aw) else (shortSide * aw / ah) to shortSide
        return (w / 2 * 2) to (h / 2 * 2)
    }

    fun aspectOf(plan: EditPlan): Pair<Int, Int> = when (val a = plan.output.aspect) {
        "original" -> plan.source.width.coerceAtLeast(1) to plan.source.height.coerceAtLeast(1)
        else -> a.split(":").let { (it.getOrNull(0)?.toIntOrNull() ?: 9) to (it.getOrNull(1)?.toIntOrNull() ?: 16) }
    }

    fun uriFor(item: PlanItem, sourceUri: String, media: Map<String, String>): Uri {
        val a = item.assetId
        return when {
            a == null || a == "source" -> Uri.parse(sourceUri)
            a.startsWith("image:") -> Uri.fromFile(File(a.removePrefix("image:")))
            a.startsWith("media:") -> Uri.parse(media[a.removePrefix("media:")] ?: sourceUri)
            else -> Uri.parse(sourceUri)
        }
    }

    fun build(context: Context, plan: EditPlan, sourceUri: String, media: Map<String, String>, spec: RenderSpec): Composition {
        val (outW, outH) = outputSize(plan, spec.shortSide)
        val boost = if (plan.intents.any { it.type == "voice_enhance" }) 1.35f else 1f

        val videoItems = plan.videoItems.ifEmpty {
            listOf(PlanItem("v0", srcInMs = 0, srcOutMs = plan.source.durationMs, startMs = 0, endMs = plan.source.durationMs))
        }
        val edited = videoItems.map { item -> editedItem(context, plan, item, sourceUri, media, boost, spec.audioOnly) }
        val videoSeq = EditedMediaItemSequence.Builder(edited).experimentalSetForceAudioTrack(true).build()
        val sequences = mutableListOf(videoSeq)

        AudioBed.build(context, plan)?.let { bed ->
            val bedItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(bed))).setDurationUs(probeDurationUs(context, Uri.fromFile(bed))).build()
            sequences += EditedMediaItemSequence.Builder(bedItem).build()
        }

        if (spec.audioOnly) return Composition.Builder(sequences).build()

        val effects = mutableListOf<Effect>()
        if (spec.fps in 1..29) effects += androidx.media3.effect.FrameDropEffect.createDefaultFrameDropEffect(spec.fps.toFloat())
        val fitMode = plan.items(TrackKind.EFFECT).firstOrNull { it.style?.startsWith("frame:") == true }?.style?.removePrefix("frame:")
        effects += Presentation.createForWidthAndHeight(
            outW, outH,
            if (fitMode == "fit") Presentation.LAYOUT_SCALE_TO_FIT else Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP,
        )
        effects += colourEffects(plan)

        val windows = plan.items(TrackKind.EFFECT).mapNotNull { fxWindow(it) }
        val colour = windows.filter { it.kind in TimedColor.KINDS }
        if (colour.isNotEmpty()) effects += TimedColor(colour)
        val motion = windows.filter { it.kind in TimedMotion.KINDS }
        if (motion.isNotEmpty()) effects += TimedMotion(motion)
        val blur = windows.filter { it.kind == "blur" || it.kind == "blur_transition" }
        if (blur.isNotEmpty()) effects += TimedBlur(blur)

        val hasOverlay = spec.watermark || listOf(TrackKind.CAPTION, TrackKind.TEXT, TrackKind.STICKER).any { plan.items(it).isNotEmpty() } ||
            windows.any { it.kind in OverlayPainter.OVERLAY_EFFECTS }
        if (hasOverlay) effects += OverlayEffect(listOf(PlanOverlay(plan, spec.watermark, outW, outH)))

        return Composition.Builder(sequences)
            .setEffects(Effects(emptyList(), effects))
            .build()
    }

    private fun fxWindow(it: PlanItem): FxWindow? {
        val st = it.style ?: return null
        val head = st.substringBefore(';')
        val kind = when {
            head.startsWith("transition:") -> head.removePrefix("transition:").let { k -> if (k == "blur") "blur_transition" else k }
            head.startsWith("effect:") -> head.removePrefix("effect:")
            else -> return null
        }
        if (kind == "cut") return null
        return FxWindow(kind, it.start * 1000, it.end * 1000)
    }

    /** Filter look + manual brightness/contrast/saturation from the effects track. */
    fun colourEffects(plan: EditPlan): List<Effect> {
        val f = plan.items(TrackKind.EFFECT).firstOrNull { it.style?.startsWith("filter:") == true } ?: return emptyList()
        val head = f.style!!.substringBefore(';').removePrefix("filter:")
        val st = f.styleMap()
        val intensity = st["intensity"]?.toFloatOrNull() ?: 0.6f
        val look = Looks.get(head)
        val out = mutableListOf<Effect>()
        val m = Looks.toGl(Looks.matrix(head, intensity))
        out += RgbMatrix { _, _ -> m }
        val b = (look.brightness * intensity) + (st["brightness"]?.toFloatOrNull() ?: 0f) * 0.5f
        val c = (look.contrast * intensity) + (st["contrast"]?.toFloatOrNull() ?: 0f) * 0.6f
        val s = st["saturation"]?.toFloatOrNull() ?: 0f
        if (b != 0f) out += Brightness(b.coerceIn(-1f, 1f))
        if (c != 0f) out += Contrast(c.coerceIn(-1f, 1f))
        if (s != 0f) out += HslAdjustment.Builder().adjustSaturation((s * 100f).coerceIn(-100f, 100f)).build()
        return out
    }

    private val durations = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Full length of a media file in microseconds. CompositionPlayer needs it for every item. */
    fun probeDurationUs(context: Context, uri: Uri): Long {
        val key = if (uri.scheme == "file") "${uri}#${File(uri.path ?: "").lastModified()}" else uri.toString()
        return durations.getOrPut(key) {
            val r = android.media.MediaMetadataRetriever()
            try {
                if (uri.scheme == "file") r.setDataSource(uri.path) else r.setDataSource(context, uri)
                (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000
            } catch (t: Throwable) {
                0L
            } finally {
                runCatching { r.release() }
            }
        }
    }

    private fun editedItem(context: Context, plan: EditPlan, item: PlanItem, sourceUri: String, media: Map<String, String>, boost: Float, audioOnly: Boolean): EditedMediaItem {
        val uri = uriFor(item, sourceUri, media)
        val st = item.styleMap()
        val isImage = item.assetId?.startsWith("image:") == true
        val durMs = (item.end - item.start).coerceAtLeast(100)
        val mediaItem = if (isImage) {
            MediaItem.Builder().setUri(uri).setImageDurationMs(durMs).build()
        } else {
            MediaItem.Builder().setUri(uri).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(item.srcIn)
                    .setEndPositionMs(if (item.srcOut > item.srcIn) item.srcOut else androidx.media3.common.C.TIME_END_OF_SOURCE)
                    .build(),
            ).build()
        }
        val video = mutableListOf<Effect>()
        val audio = mutableListOf<AudioProcessor>()

        st["crop"]?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 }?.let { (l, t, r, b) ->
            if (!(l == 0f && t == 0f && r == 1f && b == 1f)) video += Crop(l * 2 - 1, r * 2 - 1, 1 - b * 2, 1 - t * 2)
        }
        val rot = st["rotate"]?.toFloatOrNull() ?: 0f
        val fh = st["flip_h"] == "1"
        val fv = st["flip_v"] == "1"
        if (rot != 0f || fh || fv) {
            video += ScaleAndRotateTransformation.Builder()
                .setScale(if (fh) -1f else 1f, if (fv) -1f else 1f)
                .setRotationDegrees(-rot) // Media3 rotates counter-clockwise
                .build()
        }
        item.effect("zoom")?.let { z ->
            val from = (z.from ?: 1.15).toFloat()
            val to = (z.to ?: from.toDouble()).toFloat()
            val anchorY = if (z.anchor == "face") 0.3f else 0f
            video += ItemZoom(from, to, durMs * 1000, anchorY)
        }
        item.effect("speed")?.let { s ->
            val speed = (s.from ?: 1.0).toFloat().coerceIn(0.25f, 4f)
            if (speed != 1f && !isImage) {
                val pair = Effects.createExperimentalSpeedChangingEffect(ConstantSpeed(speed))
                audio += pair.first
                video += pair.second
            }
        }
        val vol = (st["volume"]?.toFloatOrNull() ?: 1f) * boost
        if (vol != 1f) {
            audio += ChannelMixingAudioProcessor().apply {
                putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(1, 1).scaleBy(vol))
                putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(2, 2).scaleBy(vol))
            }
        }
        return EditedMediaItem.Builder(mediaItem)
            .apply {
                if (isImage) { setFrameRate(30); setDurationUs(durMs * 1000) }
                else {
                    val isSource = item.assetId == null || item.assetId == "source"
                    val us = probeDurationUs(context, uri).takeIf { it > 0 }
                        ?: if (isSource) plan.source.durationMs * 1000 else 0L
                    if (us > 0) setDurationUs(us)
                }
            }
            .setRemoveAudio(vol == 0f && !isImage && !audioOnly)
            .setRemoveVideo(audioOnly)
            .setEffects(Effects(audio, video))
            .build()
    }

    private class ConstantSpeed(private val speed: Float) : SpeedProvider {
        override fun getSpeed(timeUs: Long): Float = speed
        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = androidx.media3.common.C.TIME_UNSET
    }
}
