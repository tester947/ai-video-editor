package com.toonmaker.studio.ai.director

import com.toonmaker.studio.core.plan.EditPlan
import com.toonmaker.studio.core.plan.PlanJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Checks the Kotlin ports of build_clips() and compile_plan() against the golden vectors produced
 * by the Python reference in ai/director/ (model thread).
 */
class GoldenVectorsTest {
    private val cases = listOf("cooking_keep_all", "podcast_short_hi", "sports_slowmo", "travel_revision_no_music", "vlog_reel_en", "wedding_cinematic")

    private fun load(name: String): JsonObject {
        val text = javaClass.classLoader!!.getResource("golden/$name.json")!!.readText()
        return PlanJson.parseToJsonElement(text).jsonObject
    }

    @Test
    fun clipsMatchReference() {
        for (name in cases) {
            val g = load(name)
            val analysis = PlanJson.decodeFromJsonElement(AnalysisIndex.serializer(), g["analysis"]!!)
            val clips = Clips.build(analysis)
            val expected = g["clips"]!!.jsonArray
            assertEquals("$name clip count", expected.size, clips.size)
            expected.forEachIndexed { i, e ->
                val o = e.jsonObject
                val c = clips[i]
                assertEquals("$name ${c.id} id", o["id"]!!.jsonPrimitive.content, c.id)
                assertEquals("$name ${c.id} start", o["start_ms"]!!.jsonPrimitive.long, c.startMs)
                assertEquals("$name ${c.id} end", o["end_ms"]!!.jsonPrimitive.long, c.endMs)
                assertEquals("$name ${c.id} kind", o["kind"]!!.jsonPrimitive.content, c.kind)
                assertEquals("$name ${c.id} score", o["score"]!!.jsonPrimitive.double, c.score, 1e-9)
                assertEquals("$name ${c.id} motion", o["motion"]!!.jsonPrimitive.double, c.motion, 1e-9)
                assertEquals("$name ${c.id} faces", o["faces"]!!.jsonPrimitive.int, c.faces)
                assertEquals("$name ${c.id} events", (o["events"] as JsonArray).map { it.jsonPrimitive.content }, c.events)
                assertEquals("$name ${c.id} text", o["text"]!!.jsonPrimitive.content, c.text)
            }
        }
    }

    @Test
    fun compiledPlanMatchesReference() {
        for (name in cases) {
            val g = load(name)
            val analysis = PlanJson.decodeFromJsonElement(AnalysisIndex.serializer(), g["analysis"]!!)
            val decision = PlanJson.decodeFromJsonElement(DirectorDecision.serializer(), g["decision"]!!)
            val expected = PlanJson.decodeFromJsonElement(EditPlan.serializer(), g["edit_plan"]!!)
            val (plan, report) = PlanCompiler.compile(decision, analysis, expected.projectId)
            val er = g["compile_report"]!!.jsonObject
            assertEquals("$name duration", er["duration_ms"]!!.jsonPrimitive.long, report.durationMs)
            assertEquals("$name clips used", er["clips_used"]!!.jsonArray.map { it.jsonPrimitive.content }, report.clipsUsed)
            assertEquals("$name warnings", er["warnings"]!!.jsonArray.map { it.jsonPrimitive.content }, report.warnings)
            assertEquals("$name output", expected.output, plan.output)
            assertEquals("$name track kinds", expected.tracks.map { it.kind }, plan.tracks.map { it.kind })
            expected.tracks.zip(plan.tracks).forEach { (e, a) ->
                assertEquals("$name ${e.kind} count", e.items.size, a.items.size)
                e.items.zip(a.items).forEach { (ei, ai) -> assertEquals("$name ${e.kind} ${ei.id}", ei, ai) }
            }
            assertEquals("$name plan", expected, plan)
        }
    }

    @Test
    fun ruleDirectorProducesValidDecisions() {
        val rd = RuleBasedDirector()
        for (name in cases) {
            val g = load(name)
            val analysis = PlanJson.decodeFromJsonElement(AnalysisIndex.serializer(), g["analysis"]!!)
            val prompt = g["user_prompt"]!!.jsonPrimitive.content
            val d = rd.decide(DirectorRequest(prompt, analysis))
            assert(d.intents.isNotEmpty())
            assert(d.intents.size <= 12)
            assert(d.output.aspect in setOf("9:16", "16:9", "1:1", "4:5"))
            val known = Clips.build(analysis).map { it.id }.toSet()
            d.intent("select_highlights")!!.params.strList("clips").forEach { assert(it in known) }
            val (plan, _) = PlanCompiler.compile(d, analysis)
            assert(plan.videoItems.isNotEmpty())
            println("$name: \"$prompt\" -> ${d.style} ${d.output.aspect} ${d.output.targetDurationMs}ms ${d.intents.map { it.type }} => ${plan.durationMs}ms")
        }
    }
}
