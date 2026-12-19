package com.toonmaker.studio.ai.director

import com.toonmaker.studio.core.plan.EditPlan
import com.toonmaker.studio.core.plan.Intent
import com.toonmaker.studio.core.plan.ItemEffect
import com.toonmaker.studio.core.plan.PlanItem
import com.toonmaker.studio.core.plan.PlanOutput
import com.toonmaker.studio.core.plan.PlanSource
import com.toonmaker.studio.core.plan.Track
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Small helpers for reading intent params (JSON objects). */
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.strList(key: String): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
internal fun JsonObject.objList(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

data class CompileReport(val durationMs: Long, val clipsUsed: List<String>, val warnings: List<String>)

/**
 * Port of ai/director/director/compiler.py: Director Decision + Analysis Index -> Edit Plan.
 * The model makes creative choices; this turns them into exact timeline items, drops unknown
 * clip ids, and trims the cut to the target length.
 */
object PlanCompiler {
    private const val MIN_PIECE_MS = 300L
    private const val LENGTH_TOLERANCE = 1.15

    private fun fmt2(x: Double) = "%.2f".format(java.util.Locale.US, x)

    /** Python str(float) for the values we emit in style strings. */
    private fun pyNum(x: Double): String = if (x == Math.floor(x) && abs(x) < 1e15) "${x.toLong()}.0" else x.toString()

    fun resolveSelection(decision: DirectorDecision, clips: List<Clip>): Pair<List<Clip>, List<String>> {
        val cmap = clips.associateBy { it.id }
        val warnings = mutableListOf<String>()
        val sel = decision.intent("select_highlights")
        var chosen: List<Clip> = if (sel == null) {
            clips.filter { it.kind != "quiet" }.ifEmpty { clips }
        } else {
            val ids = mutableListOf<String>()
            val hook = sel.params.str("hook")
            if (hook != null && hook in cmap) ids += hook
            for (cid in sel.params.strList("clips")) {
                if (cid !in cmap) warnings += "unknown clip $cid dropped"
                else if (cid !in ids) ids += cid
            }
            ids.map { cmap.getValue(it) }.ifEmpty { clips.filter { it.kind != "quiet" }.ifEmpty { clips } }
        }

        val speed = decision.intent("speed")
        val f = speed?.params?.num("factor") ?: 1.0
        val factors = speed?.params?.strList("clips").orEmpty().associateWith { f }
        fun outLen(cs: List<Clip>) = cs.sumOf { it.durMs / (factors[it.id] ?: 1.0) }

        val target = decision.output.targetDurationMs
        if (target > 0 && outLen(chosen) > target * LENGTH_TOLERANCE && chosen.size > 1) {
            val keep = chosen.toMutableList()
            while (keep.size > 1 && outLen(keep) > target * LENGTH_TOLERANCE) {
                val victim = keep.drop(1).minWith(compareBy<Clip> { it.score }.thenBy { -it.startMs })
                keep.remove(victim)
                warnings += "${victim.id} dropped to fit target length"
            }
            chosen = keep
        }
        return chosen to warnings
    }

    private fun cutSilences(c: Clip, silences: List<TimeRange>, minMs: Long, pad: Long): List<Pair<Long, Long>> {
        var pieces = listOf(c.startMs to c.endMs)
        for (s in silences.sortedBy { it.startMs }) {
            if (s.endMs - s.startMs < minMs) continue
            val a = s.startMs + pad
            val b = s.endMs - pad
            if (b <= a) continue
            val nxt = mutableListOf<Pair<Long, Long>>()
            for ((p0, p1) in pieces) {
                if (b <= p0 || a >= p1) {
                    nxt += p0 to p1; continue
                }
                if (a - p0 >= MIN_PIECE_MS) nxt += p0 to a
                if (p1 - b >= MIN_PIECE_MS) nxt += b to p1
            }
            pieces = nxt
        }
        return pieces.ifEmpty { listOf(c.startMs to c.endMs) }
    }

    private data class Line(val text: String, val s: Long, val e: Long)

    private fun captionLines(a: AnalysisIndex, src0: Long, src1: Long, out0: Long, speed: Double, maxWords: Int): List<Line> {
        val lines = mutableListOf<Line>()
        for (seg in a.transcript) {
            if (seg.endMs <= src0 || seg.startMs >= src1) continue
            val words = seg.text.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) continue
            val step = (seg.endMs - seg.startMs).toDouble() / words.size
            val timed = words.mapIndexed { i, w ->
                Triple(w, (seg.startMs + i * step).toLong(), (seg.startMs + (i + 1) * step).toLong())
            }.filter { (it.second + it.third) / 2 in src0 until src1 }
            var i = 0
            while (i < timed.size) {
                val grp = timed.subList(i, min(i + maxWords, timed.size))
                i += maxWords
                val aa = max(grp.first().second, src0)
                val bb = min(grp.last().third, src1)
                if (bb - aa < 150) continue
                lines += Line(grp.joinToString(" ") { it.first }, out0 + ((aa - src0) / speed).toLong(), out0 + ((bb - src0) / speed).toLong())
            }
        }
        return lines
    }

    fun compile(decision: DirectorDecision, analysis: AnalysisIndex, projectId: String = "proj_local"): Pair<EditPlan, CompileReport> {
        val clips = Clips.build(analysis)
        val (chosen, warns) = resolveSelection(decision, clips)
        val warnings = warns.toMutableList()

        val sel = decision.intent("select_highlights")
        val ts = decision.intent("trim_silence")
        val zoom = decision.intent("smart_zoom")
        val speed = decision.intent("speed")
        val trans = decision.intent("transitions")
        val caps = decision.intent("auto_captions")
        val emoji = decision.intent("add_emoji")
        val sfx = decision.intent("add_sound_effect")
        val music = decision.intent("background_music")
        val filt = decision.intent("filter")
        val refr = decision.intent("reframe")
        val voice = decision.intent("voice_enhance")

        val zoomIds = zoom?.params?.strList("clips").orEmpty().toSet()
        val speedIds = speed?.params?.strList("clips").orEmpty().toSet()
        val factor = speed?.params?.num("factor") ?: 1.0

        val videoItems = mutableListOf<PlanItem>()
        val captionItems = mutableListOf<PlanItem>()
        val clipOutStart = mutableMapOf<String, Long>()
        val pieceMap = mutableMapOf<String, MutableList<LongArrayPiece>>()
        var t = 0L
        var n = 0
        for (c in chosen) {
            val pieces = if (ts != null && c.kind == "talk") {
                cutSilences(c, analysis.silences, ts.params.long("min_silence_ms") ?: 400, ts.params.long("padding_ms") ?: 120)
            } else listOf(c.startMs to c.endMs)
            val sp = if (c.id in speedIds) factor else 1.0
            clipOutStart[c.id] = t
            pieces.forEachIndexed { k, (a, b) ->
                val length = ((b - a) / sp).toLong()
                val effects = mutableListOf<ItemEffect>()
                if (zoom != null && c.id in zoomIds && k % 2 == 0) {
                    val sc = zoom.params.num("scale") ?: 1.15
                    effects += ItemEffect("zoom", sc, sc, zoom.params.str("anchor") ?: "face", zoom.id)
                }
                if (sp != 1.0) effects += ItemEffect("speed", sp, sp, null, speed!!.id)
                videoItems += PlanItem(
                    id = "v$n", fromOp = sel?.id ?: "auto",
                    srcInMs = a, srcOutMs = b, startMs = t, endMs = t + length,
                    confidence = Clips.round(min(1.0, 0.5 + c.score / 2), 2),
                    reason = "${c.id} ${c.kind} score ${fmt2(c.score)}" + if (c === chosen.first()) " hook" else "",
                    effects = effects.ifEmpty { null },
                )
                pieceMap.getOrPut(c.id) { mutableListOf() } += LongArrayPiece(a, b, t, sp)
                if (caps != null) {
                    val mw = (caps.params.long("max_words") ?: 3).toInt()
                    for (line in captionLines(analysis, a, b, t, sp, mw)) {
                        val p = caps.params
                        captionItems += PlanItem(
                            id = "cap${captionItems.size}", fromOp = caps.id, startMs = line.s, endMs = line.e, text = line.text,
                            style = "${p.str("style") ?: "bold_pop"}|${p.str("position") ?: "bottom"}|${p.str("language") ?: "en"}|" +
                                if (p.bool("highlight_keywords") == true) "kw" else "plain",
                        )
                    }
                }
                t += length
                n++
            }
        }
        val total = t

        fun atClip(cid: String?, prefer: Set<String>): Long? {
            val ps = pieceMap[cid] ?: return null
            for (ev in analysis.audioEvents) {
                if (ev.type in prefer) {
                    for (p in ps) if (ev.startMs >= p.a && ev.startMs < p.b) return p.o + ((ev.startMs - p.a) / p.sp).toLong()
                }
            }
            return ps.first().o + 200
        }

        val tracks = mutableListOf(Track("video", "video", videoItems))
        if (captionItems.isNotEmpty()) tracks += Track("captions", "caption", captionItems)
        if (emoji != null) {
            val items = mutableListOf<PlanItem>()
            emoji.params.objList("items").forEachIndexed { k, e ->
                val s0 = atClip(e.str("clip"), setOf("laughter", "cheer", "gasp", "scream", "applause"))
                if (s0 == null) {
                    warnings += "emoji on unused clip ${e.str("clip")} dropped"
                } else {
                    val em = e.str("emoji") ?: "🔥"
                    items += PlanItem(id = "st$k", fromOp = emoji.id, startMs = s0, endMs = min(total, s0 + 1500), assetId = "emoji:$em", text = em, style = "pop_in")
                }
            }
            if (items.isNotEmpty()) tracks += Track("stickers", "sticker", items)
        }
        if (sfx != null) {
            val items = mutableListOf<PlanItem>()
            sfx.params.objList("items").forEachIndexed { k, e ->
                val name = e.str("sfx") ?: "pop"
                val boundary = name in setOf("whoosh", "swoosh_up", "record_scratch", "camera_shutter")
                var s0 = if (boundary) clipOutStart[e.str("clip")] else atClip(e.str("clip"), setOf("laughter", "cheer", "applause", "explosion"))
                if (s0 == null) {
                    warnings += "sfx on unused clip ${e.str("clip")} dropped"
                } else {
                    s0 = max(0, s0 - if (boundary) 150 else 0)
                    items += PlanItem(id = "sfx$k", fromOp = sfx.id, startMs = s0, endMs = min(total, s0 + 800), assetId = "sfx:$name")
                }
            }
            if (items.isNotEmpty()) tracks += Track("sfx", "sfx", items)
        }
        if (music != null && total > 0) {
            val mp = music.params
            tracks += Track("music", "music", listOf(PlanItem(
                id = "mus0", fromOp = music.id, startMs = 0, endMs = total, assetId = "music:${mp.str("mood") ?: "upbeat"}",
                style = "volume_db=${mp.long("volume_db") ?: -20};duck=${if (mp.bool("duck_under_speech") != false) "1" else "0"};fade_out_ms=1500",
            )))
        }
        if (voice != null && total > 0) {
            val vp = voice.params
            tracks += Track("voice", "voice", listOf(PlanItem(
                id = "vox0", fromOp = voice.id, startMs = 0, endMs = total,
                style = "denoise=${pyNum(vp.num("denoise") ?: 0.5)};loudness_lufs=${vp.long("loudness_lufs") ?: -14}",
            )))
        }
        val fx = mutableListOf<PlanItem>()
        if (filt != null && total > 0) {
            fx += PlanItem(id = "fx_filter", fromOp = filt.id, startMs = 0, endMs = total,
                style = "filter:${filt.params.str("look") ?: "natural"};intensity=${pyNum(filt.params.num("intensity") ?: 0.5)}")
        }
        val srcAr = analysis.width.toDouble() / analysis.height
        val outAspect = decision.output.aspect
        val (aw, ah) = outAspect.split(":").map { it.toInt() }
        if (refr != null && total > 0 && abs(srcAr - aw.toDouble() / ah) > 0.05) {
            fx += PlanItem(id = "fx_reframe", fromOp = refr.id, startMs = 0, endMs = total,
                style = "reframe:${refr.params.str("mode") ?: "center"};aspect=$outAspect")
        }
        if (trans != null && (trans.params.str("style") ?: "cut") != "cut") {
            val d = trans.params.long("duration_ms") ?: 300
            for (k in 0 until videoItems.size - 1) {
                val prev = videoItems[k]
                val it = videoItems[k + 1]
                if (prev.reason!!.split(" ")[0] != it.reason!!.split(" ")[0]) {
                    fx += PlanItem(id = "fx_tr$k", fromOp = trans.id, startMs = max(0, it.start - d / 2),
                        endMs = min(total, it.start + d / 2), style = "transition:${trans.params.str("style")}")
                }
            }
        }
        if (fx.isNotEmpty()) tracks += Track("effects", "effect", fx)

        val plan = EditPlan(
            projectId = projectId,
            source = PlanSource(analysis.mediaId, analysis.durationMs, analysis.width, analysis.height),
            output = PlanOutput(decision.output.aspect, decision.output.targetDurationMs, decision.output.preset),
            intents = decision.intents.map { Intent(it.id, it.type, it.params) },
            tracks = tracks,
            locks = emptyList(),
        )
        return plan to CompileReport(total, chosen.map { it.id }, warnings)
    }

    private data class LongArrayPiece(val a: Long, val b: Long, val o: Long, val sp: Double)
}
