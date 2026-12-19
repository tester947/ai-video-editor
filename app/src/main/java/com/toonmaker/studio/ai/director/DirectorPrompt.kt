package com.toonmaker.studio.ai.director

import com.toonmaker.studio.core.plan.PlanJson
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Port of ai/director/director/prompt.py. The on-device model was trained on exactly this text,
 * so it must match the Python reference byte for byte (checked against golden prompt_text).
 */
object DirectorPrompt {
    const val PROMPT_VERSION = "1.0"

    /** The fine-tuned model has the craft rules in its weights, so it gets this short system prompt. */
    const val SYSTEM_PROMPT_TUNED = "You are Director, the AI film editor in a mobile video app. Make every creative decision yourself " +
        "like a professional director and answer with one Director Decision JSON object only."

    data class Message(val role: String, val content: String)

    /** Python's f"{x:.Nf}": round half-even on the exact binary value. */
    private fun fixed(x: Double, digits: Int): String = BigDecimal(x).setScale(digits, RoundingMode.HALF_EVEN).toPlainString()

    private fun fmtS(ms: Long): String = fixed(ms / 1000.0, 1)

    private fun fmtLen(ms: Long): String {
        val s = Math.rint(ms / 1000.0).toLong()
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }

    private fun level(x: Double?): String = when {
        x == null -> "unknown"
        x < 0.34 -> "low"
        x < 0.67 -> "medium"
        else -> "high"
    }

    private fun orientation(w: Int, h: Int): String {
        val r = w.toDouble() / h
        return if (r < 0.9) "portrait" else if (r < 1.1) "square" else "landscape"
    }

    fun clipLine(c: Clip, maxWords: Int = 10): String {
        val parts = mutableListOf(c.id, fmtS(c.startMs), fixed(c.durMs / 1000.0, 1) + "s", c.kind, fixed(c.score, 2).trimStart('0'))
        if (c.faces != 0) parts += "f${c.faces}"
        if (c.motion >= 0.3) parts += ("m" + fixed(c.motion, 1)).replace("0.", ".")
        if (c.speakers.size > 1) parts += "spk" + c.speakers.joinToString("+")
        if (c.events.isNotEmpty()) parts += "[" + c.events.joinToString(",") + "]"
        var line = parts.joinToString(" ")
        if (c.text.isNotEmpty()) {
            val words = c.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val txt = words.take(maxWords).joinToString(" ") + if (words.size > maxWords) " ..." else ""
            line += " \"$txt\""
        }
        return line
    }

    fun formatRequest(userPrompt: String, analysis: AnalysisIndex, current: DirectorDecision? = null, clips: List<Clip>? = null): String {
        val cl = clips ?: Clips.build(analysis)
        val w = analysis.width
        val h = analysis.height
        val maxFaces = analysis.scenes.maxOfOrNull { it.faces } ?: 0
        val speech = analysis.speechRatio ?: 0.0
        var head = "VIDEO: ${fmtLen(analysis.durationMs)} (${fmtS(analysis.durationMs)}s) ${w}x$h ${orientation(w, h)}" +
            " | speech ${Math.rint(speech * 100).toInt()}% lang ${analysis.language ?: "unknown"}" +
            " | music ${if (analysis.hasMusic == true) "yes" else "no"}" +
            " | noise ${level(analysis.noiseLevel)}" +
            " | faces up to $maxFaces"
        val labels = mutableListOf<String>()
        for (s in analysis.scenes.sortedBy { it.startMs - it.endMs }) {
            val l = s.label
            if (!l.isNullOrEmpty() && l !in labels) labels += l
        }
        if (labels.isNotEmpty()) head += " | scenes " + labels.take(4).joinToString(",")
        val usable = cl.filter { it.kind != "quiet" }.sumOf { it.durMs }
        val lines = mutableListOf(
            "REQUEST: ${userPrompt.trim()}", head,
            "USABLE: ${fmtS(usable)}s in ${cl.size} clips",
            "CLIPS (id start len kind score faces motion [events] \"speech\"):",
        )
        cl.forEach { lines += clipLine(it) }
        if (current != null) {
            lines += "CURRENT PLAN: " + PlanJson.encodeToString(DirectorDecision.serializer(), current)
            lines += "Revise the current plan to follow the new request; keep everything the user did not ask to change."
        }
        return lines.joinToString("\n")
    }

    fun buildMessages(userPrompt: String, analysis: AnalysisIndex, current: DirectorDecision? = null): List<Message> = listOf(
        Message("system", SYSTEM_PROMPT_TUNED),
        Message("user", formatRequest(userPrompt, analysis, current)),
    )

    /** Raw prompt for llama.cpp, identical to Qwen3.5's chat template with thinking disabled. */
    fun chatml(messages: List<Message>): String =
        messages.joinToString("") { "<|im_start|>${it.role}\n${it.content}<|im_end|>\n" } + "<|im_start|>assistant\n<think>\n\n</think>\n\n"
}
