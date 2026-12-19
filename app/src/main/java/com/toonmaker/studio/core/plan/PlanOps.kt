package com.toonmaker.studio.core.plan

import kotlin.math.max
import kotlin.math.min

/**
 * Manual editing operations on an Edit Plan. Every op returns a new plan (plans are immutable),
 * re-times the video track, and locks the items the user touched so the AI won't overwrite them.
 */
object PlanOps {
    private var counter = System.currentTimeMillis() % 100000
    fun newId(prefix: String) = "${prefix}_m${counter++}"

    fun initial(projectId: String, mediaId: String, durationMs: Long, width: Int, height: Int, aspect: String): EditPlan =
        EditPlan(
            projectId = projectId,
            source = PlanSource(mediaId, durationMs, width, height),
            output = PlanOutput(aspect = aspect, targetDurationMs = null, preset = presetFor(aspect)),
            tracks = listOf(Track("video", TrackKind.VIDEO, listOf(PlanItem("v0", srcInMs = 0, srcOutMs = durationMs, startMs = 0, endMs = durationMs)))),
        )

    fun presetFor(aspect: String) = when (aspect) { "9:16" -> "shorts_1080"; "16:9" -> "youtube_1080"; else -> "custom" }

    fun speedOf(it: PlanItem): Double = it.effect("speed")?.from ?: 1.0

    /** Recomputes start/end of video items back to back, honouring speed. */
    fun retime(plan: EditPlan): EditPlan {
        var t = 0L
        val items = plan.videoItems.map {
            val isImage = it.assetId?.startsWith("image:") == true
            val len = if (isImage) (it.end - it.start).coerceAtLeast(500) else ((it.srcOut - it.srcIn) / speedOf(it)).toLong().coerceAtLeast(100)
            val n = it.copy(startMs = t, endMs = t + len)
            t += len
            n
        }
        val total = t
        val others = plan.tracks.filter { it.kind != TrackKind.VIDEO }.map { tr ->
            tr.copy(items = tr.items.mapNotNull { i ->
                if (i.start >= total) null
                else if (tr.kind == TrackKind.MUSIC && i.fromOp != null && i.fromOp.startsWith("op_")) i.copy(endMs = total)
                else i.copy(endMs = min(i.end, total))
            })
        }
        return withTrack(plan.copy(tracks = others), Track("video", TrackKind.VIDEO, items))
    }

    fun withTrack(plan: EditPlan, track: Track): EditPlan {
        val idx = plan.tracks.indexOfFirst { it.kind == track.kind }
        val tracks = plan.tracks.toMutableList()
        if (track.items.isEmpty() && track.kind != TrackKind.VIDEO) {
            if (idx >= 0) tracks.removeAt(idx)
        } else if (idx >= 0) tracks[idx] = track else tracks += track
        val order = TrackKind.ALL
        return plan.copy(tracks = tracks.sortedBy { order.indexOf(it.kind) })
    }

    private fun lock(plan: EditPlan, vararg ids: String) = plan.copy(locks = (plan.locks + ids).distinct())

    fun mapItems(plan: EditPlan, kind: String, f: (List<PlanItem>) -> List<PlanItem>): EditPlan {
        val tr = plan.track(kind) ?: Track(kind, kind, emptyList())
        return withTrack(plan, tr.copy(items = f(tr.items)))
    }

    fun updateItem(plan: EditPlan, kind: String, id: String, f: (PlanItem) -> PlanItem): EditPlan {
        val p = mapItems(plan, kind) { items -> items.map { if (it.id == id) f(it) else it } }
        return lock(if (kind == TrackKind.VIDEO) retime(p) else p, id)
    }

    fun addItem(plan: EditPlan, kind: String, item: PlanItem): EditPlan =
        lock(mapItems(plan, kind) { (it + item).sortedBy { x -> x.start } }, item.id)

    fun removeItem(plan: EditPlan, kind: String, id: String): EditPlan {
        val p = mapItems(plan, kind) { items -> items.filterNot { it.id == id } }
        return if (kind == TrackKind.VIDEO) retime(p) else p
    }

    /**
     * Places transcript phrases (source-video times) on the timeline: each phrase is cut to the
     * source clips that are actually used, shifted to where they play and scaled by clip speed.
     * Replaces earlier automatic captions ("acap_*") and keeps manual ones.
     */
    fun autoCaptions(plan: EditPlan, phrases: List<com.toonmaker.studio.ai.director.TranscriptSegment>, style: String): EditPlan {
        val out = mutableListOf<PlanItem>()
        var n = 0
        for (v in plan.videoItems) {
            val a = v.assetId
            if (a != null && a != "source") continue // only the main video has a transcript
            val sp = speedOf(v)
            for (ph in phrases) {
                val s = maxOf(ph.startMs, v.srcIn)
                val e = minOf(ph.endMs, v.srcOut)
                if (e - s < 200) continue
                val t0 = v.start + ((s - v.srcIn) / sp).toLong()
                val t1 = minOf(v.end, v.start + ((e - v.srcIn) / sp).toLong())
                if (t1 - t0 < 150) continue
                out += PlanItem("acap_${n++}", startMs = t0, endMs = t1, text = ph.text, style = style)
            }
        }
        return mapItems(plan, TrackKind.CAPTION) { items -> (items.filterNot { it.id.startsWith("acap_") } + out).sortedBy { it.start } }
    }

    fun itemAt(plan: EditPlan, tMs: Long): PlanItem? =
        plan.videoItems.firstOrNull { tMs >= it.start && tMs < it.end } ?: plan.videoItems.lastOrNull()

    // ------------------------------------------------------------------ video track
    fun split(plan: EditPlan, tMs: Long): EditPlan {
        val it = itemAt(plan, tMs) ?: return plan
        if (it.assetId?.startsWith("image:") == true) return plan
        val local = ((tMs - it.start) * speedOf(it)).toLong()
        val cut = it.srcIn + local
        if (cut - it.srcIn < 200 || it.srcOut - cut < 200) return plan
        val a = it.copy(srcOutMs = cut)
        val b = it.copy(id = newId("v"), srcInMs = cut)
        val p = mapItems(plan, TrackKind.VIDEO) { items -> items.flatMap { x -> if (x.id == it.id) listOf(a, b) else listOf(x) } }
        return lock(retime(p), a.id, b.id)
    }

    fun trim(plan: EditPlan, id: String, srcIn: Long, srcOut: Long): EditPlan =
        updateItem(plan, TrackKind.VIDEO, id) { it.copy(srcInMs = max(0, srcIn), srcOutMs = max(srcIn + 200, srcOut)) }

    fun duplicate(plan: EditPlan, id: String): EditPlan {
        val p = mapItems(plan, TrackKind.VIDEO) { items -> items.flatMap { if (it.id == id) listOf(it, it.copy(id = newId("v"))) else listOf(it) } }
        return retime(p)
    }

    fun move(plan: EditPlan, id: String, delta: Int): EditPlan {
        val items = plan.videoItems.toMutableList()
        val i = items.indexOfFirst { it.id == id }
        val j = (i + delta).coerceIn(0, items.size - 1)
        if (i < 0 || i == j) return plan
        val x = items.removeAt(i); items.add(j, x)
        return lock(retime(withTrack(plan, Track("video", TrackKind.VIDEO, items))), id)
    }

    fun append(plan: EditPlan, item: PlanItem, afterId: String? = null): EditPlan {
        val items = plan.videoItems.toMutableList()
        val i = afterId?.let { a -> items.indexOfFirst { it.id == a } } ?: -1
        if (i >= 0) items.add(i + 1, item) else items += item
        return lock(retime(withTrack(plan, Track("video", TrackKind.VIDEO, items))), item.id)
    }

    fun setStyleKey(plan: EditPlan, id: String, key: String, value: String?): EditPlan =
        updateItem(plan, TrackKind.VIDEO, id) { it.copy(style = StyleString.build(it.styleMap() + (key to value))) }

    fun setSpeed(plan: EditPlan, id: String, speed: Double): EditPlan = updateItem(plan, TrackKind.VIDEO, id) {
        val fx = it.effects.orEmpty().filterNot { e -> e.type == "speed" } + if (speed != 1.0) listOf(ItemEffect("speed", speed, speed)) else emptyList()
        it.copy(effects = fx.ifEmpty { null })
    }

    fun setZoom(plan: EditPlan, id: String, from: Double, to: Double, anchor: String): EditPlan = updateItem(plan, TrackKind.VIDEO, id) {
        val fx = it.effects.orEmpty().filterNot { e -> e.type == "zoom" } + if (from != 1.0 || to != 1.0) listOf(ItemEffect("zoom", from, to, anchor)) else emptyList()
        it.copy(effects = fx.ifEmpty { null })
    }

    fun setZoomAll(plan: EditPlan, from: Double, to: Double, anchor: String): EditPlan =
        plan.videoItems.fold(plan) { p, it -> setZoom(p, it.id, from, to, anchor) }

    // ------------------------------------------------------------------ effects track
    fun setFilter(plan: EditPlan, look: String, intensity: Double, brightness: Double, contrast: Double, saturation: Double): EditPlan {
        val style = "filter:$look;intensity=${fmt(intensity)};brightness=${fmt(brightness)};contrast=${fmt(contrast)};saturation=${fmt(saturation)}"
        return mapItems(plan, TrackKind.EFFECT) { items ->
            val existing = items.firstOrNull { it.style?.startsWith("filter:") == true }
            if (existing != null) items.map { if (it === existing) it.copy(style = style, endMs = plan.durationMs) else it }
            else items + PlanItem("fx_filter", startMs = 0, endMs = plan.durationMs, style = style)
        }.let { lock(it, "fx_filter") }
    }

    fun filterOf(plan: EditPlan): Map<String, String> {
        val f = plan.items(TrackKind.EFFECT).firstOrNull { it.style?.startsWith("filter:") == true } ?: return emptyMap()
        return f.styleMap() + ("look" to f.style!!.substringBefore(';').removePrefix("filter:"))
    }

    fun setTransitions(plan: EditPlan, style: String, durationMs: Long): EditPlan {
        val vids = plan.videoItems
        return mapItems(plan, TrackKind.EFFECT) { items ->
            val kept = items.filterNot { it.style?.startsWith("transition:") == true }
            if (style == "cut") kept else kept + (1 until vids.size).map { k ->
                val at = vids[k].start
                PlanItem("fx_tr_m$k", startMs = max(0, at - durationMs / 2), endMs = min(plan.durationMs, at + durationMs / 2), style = "transition:$style")
            }
        }
    }

    fun currentTransition(plan: EditPlan): String =
        plan.items(TrackKind.EFFECT).firstOrNull { it.style?.startsWith("transition:") == true }?.style?.removePrefix("transition:") ?: "cut"

    fun setFrameMode(plan: EditPlan, fit: Boolean): EditPlan = mapItems(plan, TrackKind.EFFECT) { items ->
        items.filterNot { it.style?.startsWith("frame:") == true } + if (fit) listOf(PlanItem("fx_frame", startMs = 0, endMs = plan.durationMs, style = "frame:fit")) else emptyList()
    }

    fun setAspect(plan: EditPlan, aspect: String) = plan.copy(output = plan.output.copy(aspect = aspect, preset = presetFor(aspect)))

    /** Removes everything one AI intent produced (AI change review → undo this change). */
    fun removeIntent(plan: EditPlan, opId: String): EditPlan {
        val tracks = plan.tracks.map { tr ->
            if (tr.kind == TrackKind.VIDEO) tr.copy(items = tr.items.map { v ->
                v.copy(effects = v.effects?.filterNot { it.fromOp == opId }?.ifEmpty { null })
            })
            else tr.copy(items = tr.items.filterNot { it.fromOp == opId && it.id !in plan.locks })
        }.filter { it.kind == TrackKind.VIDEO || it.items.isNotEmpty() }
        return retime(plan.copy(intents = plan.intents.filterNot { it.id == opId }, tracks = tracks))
    }

    /**
     * Applies a freshly compiled AI plan on top of the current one, keeping every item the user
     * locked (manual titles, stickers, sounds...) so a chat revision never wipes manual work.
     */
    fun mergeAi(current: EditPlan?, ai: EditPlan): EditPlan {
        if (current == null) return ai
        var out = ai.copy(projectId = current.projectId, locks = current.locks)
        for (tr in current.tracks) {
            if (tr.kind == TrackKind.VIDEO) continue
            val keep = tr.items.filter { it.id in current.locks && (it.fromOp == null || !it.fromOp.startsWith("op_")) }
            if (keep.isNotEmpty()) out = mapItems(out, tr.kind) { (it + keep).distinctBy { x -> x.id }.sortedBy { x -> x.start } }
        }
        return out
    }

    private fun fmt(d: Double) = "%.2f".format(java.util.Locale.US, d)
}

/** Undo/redo history of whole-plan snapshots (plans are small JSON objects). */
class PlanHistory(private val limit: Int = 60) {
    private val undo = ArrayDeque<Pair<EditPlan, String>>()
    private val redo = ArrayDeque<Pair<EditPlan, String>>()

    fun record(before: EditPlan, label: String) {
        undo.addLast(before to label)
        if (undo.size > limit) undo.removeFirst()
        redo.clear()
    }

    fun undo(current: EditPlan): Pair<EditPlan, String>? {
        val (p, l) = undo.removeLastOrNull() ?: return null
        redo.addLast(current to l)
        return p to l
    }

    fun redo(current: EditPlan): Pair<EditPlan, String>? {
        val (p, l) = redo.removeLastOrNull() ?: return null
        undo.addLast(current to l)
        return p to l
    }

    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()
    fun clear() { undo.clear(); redo.clear() }
}
