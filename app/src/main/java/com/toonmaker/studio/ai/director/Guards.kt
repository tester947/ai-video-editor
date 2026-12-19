package com.toonmaker.studio.ai.director

import com.toonmaker.studio.core.plan.Intent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Port of ai/director/director/guards.py. Explicit, unambiguous asks (stated length, platform,
 * "no music", "no emoji", "no captions", caption language) are enforced in code after the model
 * answers. The model still makes every creative decision; guards only fix contradictions of what
 * the user literally said.
 */
object Guards {
    private const val NUM = "(\\d{1,3})"
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private val LEN_S = rx(NUM + "\\s*-?\\s*(?:s|sec|secs|second|seconds)\\b")
    private val LEN_M = rx(NUM + "\\s*-?\\s*(?:m|min|mins|minute|minutes)\\b")
    private val NO_MUSIC = rx("no music|don'?t add music|without music|music nahi|music vaddu|music hatao|music teeseyyi|remove the music|original audio only")
    private val NO_EMOJI = rx("no emojis?|emoji nahi|emoji hatao|no stickers|remove the emojis")
    private val NO_SFX = rx("no sound effects|no stickers or sound effects")
    private val NO_CAPS = rx("no captions|no subtitles|don'?t add text|captions mat|captions vaddu|captions hatao|remove the captions")
    private val LANGS = mapOf("english" to "en", "hindi" to "hi", "telugu" to "te")
    private val CAP_LANG = rx("(english|hindi|telugu)\\s*(?:lo\\s*)?(?:captions|subtitles|text)|(?:captions|subtitles)\\s*(?:in|to)\\s*(english|hindi|telugu)")

    private data class Platform(val rx: Regex, val aspect: String, val preset: String?, val capS: Int)
    private val PLATFORM_ASPECT = listOf(
        Platform(rx("whats\\s*app|\\bstatus\\b"), "9:16", "whatsapp_720", 30),
        Platform(rx("insta(?:gram)?\\s*(?:feed\\s*)?post|insta feed"), "4:5", "custom", 60),
        Platform(rx("\\breels?\\b|tik\\s*tok"), "9:16", null, 180),
        Platform(rx("youtube(?!\\s*shorts?)(?:\\s*video)?|\\byt video"), "16:9", "youtube_1080", 1200),
    )

    fun explicitLengthMs(text: String): Long? {
        LEN_M.find(text)?.let { m -> val n = m.groupValues[1].toInt(); if (n <= 20) return n * 60_000L }
        LEN_S.find(text)?.let { s -> val n = s.groupValues[1].toInt(); if (n in 3..600) return n * 1000L }
        return null
    }

    fun apply(decision: DirectorDecision, userPrompt: String, analysis: AnalysisIndex): Pair<DirectorDecision, List<String>> {
        val fixes = mutableListOf<String>()
        var out = decision.output
        var intents = decision.intents.toMutableList()

        var capS: Int? = null
        for (p in PLATFORM_ASPECT) {
            if (p.rx.containsMatchIn(userPrompt)) {
                if (out.aspect != p.aspect) {
                    fixes += "aspect ${out.aspect} -> ${p.aspect}"
                    out = out.copy(aspect = p.aspect)
                }
                if (p.preset != null && out.preset != p.preset) out = out.copy(preset = p.preset)
                capS = p.capS
                break
            }
        }

        var want = explicitLengthMs(userPrompt)
        val usable = Clips.build(analysis).filter { it.kind != "quiet" }.sumOf { it.durMs }
        var tgt = out.targetDurationMs
        if (want != null && want <= usable) tgt = want else want = null
        if (capS != null) tgt = min(tgt, capS * 1000L)
        tgt = max(1000L, Math.floorDiv(min(tgt, usable), 1000L) * 1000L)
        if (want != null && abs(tgt - out.targetDurationMs) > 0.1 * tgt) {
            fixes += "target ${out.targetDurationMs} -> $tgt"
            out = out.copy(targetDurationMs = tgt)
        } else if (capS != null && out.targetDurationMs > capS * 1000L) {
            fixes += "target capped to $capS s"
            out = out.copy(targetDurationMs = tgt)
        }

        fun drop(t: String, why: String) {
            if (intents.any { it.type == t }) {
                intents = intents.filter { it.type != t }.toMutableList()
                fixes += why
            }
        }
        if (NO_MUSIC.containsMatchIn(userPrompt)) drop("background_music", "removed music (user said no music)")
        if (NO_EMOJI.containsMatchIn(userPrompt)) drop("add_emoji", "removed emoji (user said no emoji)")
        if (NO_SFX.containsMatchIn(userPrompt)) drop("add_sound_effect", "removed sound effects")
        if (NO_CAPS.containsMatchIn(userPrompt)) {
            drop("auto_captions", "removed captions (user said no captions)")
        } else {
            CAP_LANG.find(userPrompt)?.let { m ->
                val word = m.groupValues[1].ifEmpty { m.groupValues[2] }.lowercase()
                val lang = LANGS.getValue(word)
                val idx = intents.indexOfFirst { it.type == "auto_captions" }
                if (idx < 0) {
                    val vertical = out.aspect == "9:16" || out.aspect == "4:5"
                    intents += Intent("op_x", "auto_captions", JsonObject(linkedMapOf(
                        "style" to JsonPrimitive("clean_minimal"),
                        "position" to JsonPrimitive(if (vertical) "lower_third" else "bottom"),
                        "language" to JsonPrimitive(lang),
                        "max_words" to JsonPrimitive(if (vertical) 4 else 7),
                        "highlight_keywords" to JsonPrimitive(false),
                    )))
                    fixes += "added $lang captions"
                } else {
                    val cap = intents[idx]
                    if (cap.params["language"]?.jsonPrimitive?.contentOrNull != lang) {
                        intents[idx] = cap.copy(params = JsonObject(LinkedHashMap(cap.params).apply { put("language", JsonPrimitive(lang)) }))
                        fixes += "caption language -> $lang"
                    }
                }
            }
        }
        val renumbered = intents.mapIndexed { k, it -> it.copy(id = "op_${k + 1}") }
        return decision.copy(output = out, intents = renumbered) to fixes
    }
}
