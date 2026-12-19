package com.toonmaker.studio.ai.director

import kotlin.math.max
import kotlin.math.min

/**
 * Port of ai/director/director/clips.py. Candidate clips are the units the director chooses from:
 * a small on-device model is bad at inventing timestamps, so it picks clips by id (c00..c39).
 * Must produce the same clips as the Python reference for the golden vectors.
 */
data class Clip(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val kind: String, // talk | action | broll | quiet
    val score: Double = 0.0,
    val motion: Double = 0.0,
    val faces: Int = 0,
    val events: List<String> = emptyList(),
    val text: String = "",
    val speakers: List<Int> = emptyList(),
) {
    val durMs: Long get() = endMs - startMs
}

object Clips {
    const val MAX_CLIPS = 30
    const val MIN_CLIP_MS = 1500L
    const val MAX_SPEECH_CLIP_MS = 9000L
    const val MAX_VISUAL_CLIP_MS = 4000L

    fun overlap(a0: Long, a1: Long, b0: Long, b1: Long): Long = max(0L, min(a1, b1) - max(a0, b0))

    /** Python round(x, n) uses banker's rounding on the binary value; HALF_EVEN on the decimal is close enough. */
    fun round(x: Double, digits: Int): Double =
        java.math.BigDecimal(x).setScale(digits, java.math.RoundingMode.HALF_EVEN).toDouble()

    fun meanScore(highlights: List<Highlight>, s: Long, e: Long): Double {
        var tot = 0.0
        var w = 0L
        for (h in highlights) {
            val o = overlap(s, e, h.startMs, h.endMs)
            if (o > 0) {
                tot += h.score * o
                w += o
            }
        }
        return if (w > 0) round(tot / w, 2) else 0.0
    }

    private fun splitVisual(s: Long, e: Long, cuts: List<Long>): List<Pair<Long, Long>> {
        val points = listOf(s) + cuts.filter { it in (s + 1) until e } + listOf(e)
        val out = mutableListOf<Pair<Long, Long>>()
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val n = max(1L, -Math.floorDiv(-(b - a), MAX_VISUAL_CLIP_MS))
            val step = (b - a).toDouble() / n
            for (k in 0 until n) {
                val ka = (a + k * step).toLong()
                val kb = if (k < n - 1) (a + (k + 1) * step).toLong() else b
                out += ka to kb
            }
        }
        return out
    }

    private data class Piece(var s: Long, var e: Long, var k: String)

    fun build(analysis: AnalysisIndex): List<Clip> {
        val dur = analysis.durationMs
        val transcript = analysis.transcript.sortedBy { it.startMs }
        val scenes = analysis.scenes.sortedBy { it.startMs }
        val cuts = scenes.map { it.startMs }.filter { it > 0 }

        // 1. speech units
        val ranges = mutableListOf<Triple<Long, Long, String>>()
        val cur = mutableListOf<TranscriptSegment>()
        for (seg in transcript) {
            if (cur.isNotEmpty() && (seg.endMs - cur.first().startMs > MAX_SPEECH_CLIP_MS ||
                    seg.startMs - cur.last().endMs > 1200)
            ) {
                ranges += Triple(cur.first().startMs, cur.last().endMs, "talk")
                cur.clear()
            }
            cur += seg
        }
        if (cur.isNotEmpty()) ranges += Triple(cur.first().startMs, cur.last().endMs, "talk")

        // 2. gaps become visual units
        val full = mutableListOf<Triple<Long, Long, String>>()
        var t = 0L
        for ((s0, e, k) in ranges) {
            val s = max(s0, t)
            if (s - t >= 1) full += splitVisual(t, s, cuts).map { Triple(it.first, it.second, "visual") }
            if (e > s) {
                full += Triple(s, e, k)
                t = e
            }
        }
        if (dur - t >= 1) full += splitVisual(t, dur, cuts).map { Triple(it.first, it.second, "visual") }

        // 3. merge tiny pieces
        val merged = mutableListOf<Piece>()
        for ((s, e, k) in full) {
            val last = merged.lastOrNull()
            if (last != null && (e - s < MIN_CLIP_MS || last.e - last.s < MIN_CLIP_MS)) {
                last.e = e
                if (k == "talk") last.k = "talk"
            } else {
                merged += Piece(s, e, k)
            }
        }

        // 4. enforce cap
        val scorer = Scorer(analysis.highlights)
        fun score(p: Piece) = scorer.mean(p.s, p.e)
        while (merged.size > MAX_CLIPS) {
            var bestI = 0
            var bestV = 9e9
            for (i in 0 until merged.size - 1) {
                val v = score(merged[i]) + score(merged[i + 1]) + (merged[i + 1].e - merged[i].s) / 60000.0
                if (v < bestV) {
                    bestI = i
                    bestV = v
                }
            }
            val a = merged[bestI]
            val b = merged[bestI + 1]
            val k = if (a.k == "talk" || b.k == "talk") "talk" else a.k
            merged[bestI] = Piece(a.s, b.e, k)
            merged.removeAt(bestI + 1)
        }

        // 5. describe
        val clips = mutableListOf<Clip>()
        merged.forEachIndexed { i, p ->
            val s = p.s
            val e = p.e
            var k = p.k
            val scOver = scenes.filter { overlap(s, e, it.startMs, it.endMs) > 0 }
            val wsum = scOver.sumOf { overlap(s, e, it.startMs, it.endMs) }.let { if (it == 0L) 1L else it }
            val motion = round(scOver.sumOf { it.motion * overlap(s, e, it.startMs, it.endMs) } / wsum, 1)
            val faces = scOver.maxOfOrNull { it.faces } ?: 0
            val evs = mutableListOf<String>()
            for (ev in analysis.audioEvents) {
                if (overlap(s, e, ev.startMs, ev.endMs) > 0 && ev.type !in evs && ev.type != "music") evs += ev.type
            }
            val segs = transcript.filter { overlap(s, e, it.startMs, it.endMs) > (it.endMs - it.startMs) / 2 }
            val text = segs.joinToString(" ") { it.text.trim() }
            val speakers = segs.mapNotNull { it.speaker }.toSortedSet().toList()
            if (k == "visual") {
                val silent = analysis.silences.sumOf { overlap(s, e, it.startMs, it.endMs) }
                k = when {
                    motion >= 0.6 || evs.any { it in setOf("cheer", "scream", "explosion", "applause", "crowd") } -> "action"
                    silent > (e - s) * 0.6 && motion < 0.3 -> "quiet"
                    else -> "broll"
                }
            }
            clips += Clip(
                id = "c%02d".format(i), startMs = s, endMs = e, kind = k,
                score = scorer.mean(s, e), motion = motion, faces = faces,
                events = evs, text = text, speakers = speakers,
            )
        }
        return clips
    }

    /** Port of clips._Scorer: mean highlight score over a range via prefix sums (same float order as Python). */
    class Scorer(highlights: List<Highlight>) {
        private val hs = highlights.sortedBy { it.startMs }
        private val starts = hs.map { it.startMs }
        private val preW = LongArray(hs.size + 1)
        private val preS = DoubleArray(hs.size + 1)

        init {
            hs.forEachIndexed { i, h ->
                val len = h.endMs - h.startMs
                preW[i + 1] = preW[i] + len
                preS[i + 1] = preS[i] + h.score * len
            }
        }

        private fun bisectRight(x: Long): Int { var lo = 0; var hi = starts.size; while (lo < hi) { val m = (lo + hi) / 2; if (x < starts[m]) hi = m else lo = m + 1 }; return lo }
        private fun bisectLeft(x: Long): Int { var lo = 0; var hi = starts.size; while (lo < hi) { val m = (lo + hi) / 2; if (starts[m] < x) lo = m + 1 else hi = m }; return lo }

        fun mean(s: Long, e: Long): Double {
            if (hs.isEmpty()) return 0.0
            val i = max(0, bisectRight(s) - 1)
            val j = bisectLeft(e)
            var tot = 0.0
            var w = 0L
            if (j - i <= 2) {
                for (k in i until j) { val h = hs[k]; val o = overlap(s, e, h.startMs, h.endMs); tot += h.score * o; w += o }
            } else {
                for (h in listOf(hs[i], hs[j - 1])) { val o = overlap(s, e, h.startMs, h.endMs); tot += h.score * o; w += o }
                tot += preS[j - 1] - preS[i + 1]
                w += preW[j - 1] - preW[i + 1]
            }
            return if (w > 0) round(tot / w, 2) else 0.0
        }
    }
}
