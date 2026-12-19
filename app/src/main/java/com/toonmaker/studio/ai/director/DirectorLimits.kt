package com.toonmaker.studio.ai.director

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Port of ai/director/director/limits.py: caps how many clips, emoji and sound effects the model
 * may list for the requested length, so a phone spends fewer tokens. The caps go into the grammar
 * exactly as llama.cpp's json_schema_to_grammar would write them for the tightened schema.
 */
object DirectorLimits {
    data class Limits(val clips: Int, val emoji: Int, val sfx: Int, val zoom: Int)

    private val KEEP_ALL = Regex("keep (?:everything|the whole|all)|don'?t cut anything|kuch mat kaato|pura video|full video|emi cut", RegexOption.IGNORE_CASE)
    private val LONG_FORM = Regex("youtube(?!\\s*shorts?)", RegexOption.IGNORE_CASE)
    private val PLATFORM_CAPS = listOf(
        Regex("whats\\s*app|\\bstatus\\b", RegexOption.IGNORE_CASE) to 30,
        Regex("insta(?:gram)?\\s*(?:feed\\s*)?post|insta feed", RegexOption.IGNORE_CASE) to 60,
        Regex("\\breels?\\b|tik\\s*tok", RegexOption.IGNORE_CASE) to 180,
        Regex("youtube(?!\\s*shorts?)(?:\\s*video)?|\\byt video", RegexOption.IGNORE_CASE) to 1200,
    )

    fun estimateTargetMs(userPrompt: String, analysis: AnalysisIndex, clips: List<Clip> = Clips.build(analysis)): Pair<Long, Boolean> {
        val usable = clips.filter { it.kind != "quiet" }.sumOf { it.durMs }.takeIf { it != 0L } ?: analysis.durationMs
        if (KEEP_ALL.containsMatchIn(userPrompt)) return usable to true
        var t = Guards.explicitLengthMs(userPrompt)
            ?: if (LONG_FORM.containsMatchIn(userPrompt)) min(max(30000.0, usable * 0.5), 300000.0).toLong() else 30000L
        PLATFORM_CAPS.firstOrNull { it.first.containsMatchIn(userPrompt) }?.let { t = min(t, it.second * 1000L) }
        return min(t, usable) to false
    }

    fun forRequest(userPrompt: String, analysis: AnalysisIndex): Limits {
        val clips = Clips.build(analysis)
        val (target, keepAll) = estimateTargetMs(userPrompt, analysis, clips)
        val usableClips = clips.filter { it.kind != "quiet" }.ifEmpty { clips }
        val lens = usableClips.map { it.durMs }.sorted()
        val shortLen = lens[(0.25 * (lens.size - 1)).toInt()]
        var n = if (keepAll) usableClips.size else ceil(1.5 * target / shortLen).toInt() + 1
        n = max(3, min(clips.size, n))
        return Limits(
            clips = n,
            emoji = max(1L, min(12L, target / 5000)).toInt(),
            sfx = max(1L, min(12L, target / 6000 + 1)).toInt(),
            zoom = max(1, min(20, n)),
        )
    }

    /**
     * Applies [lim] to the static grammar (generated from the base schema with json_schema_to_grammar).
     * [schema] is the base decision schema, used to find each intent's rule index and its own maxItems.
     */
    fun grammarFor(baseGrammar: String, schema: JsonObject, lim: Limits): String {
        var g = baseGrammar
        val alts = schema["properties"]!!.jsonObject["intents"]!!.jsonObject["items"]!!.jsonObject["anyOf"] as JsonArray
        alts.forEachIndexed { i, a ->
            val props = a.jsonObject["properties"]!!.jsonObject
            val type = props["type"]!!.jsonObject["const"]!!.jsonPrimitive.content
            val params = props["params"]!!.jsonObject["properties"]!!.jsonObject
            val (field, maxItems) = when (type) {
                "select_highlights" -> "clips" to lim.clips
                "smart_zoom", "speed" -> "clips" to min(params["clips"]!!.jsonObject["maxItems"]!!.jsonPrimitive.int, lim.zoom)
                "add_emoji" -> "items" to lim.emoji
                "add_sound_effect" -> "items" to lim.sfx
                else -> return@forEachIndexed
            }
            val rule = "intents-item-$i-params-$field"
            val item = Regex.escape("$rule-item")
            val rx = Regex("(?m)^(${Regex.escape(rule)} ::= \"\\[\" space $item )\\(\",\" space $item\\)(?:\\{0,\\d+\\}|\\?)?( space \"\\]\")$")
            val m = maxItems - 1
            val rep = when { m <= 0 -> ""; m == 1 -> "(\",\" space $rule-item)?"; else -> "(\",\" space $rule-item){0,$m}" }
            g = rx.replace(g) { it.groupValues[1] + rep + it.groupValues[2] }
        }
        return g
    }
}
