package com.toonmaker.studio.ai.director

import com.toonmaker.studio.core.plan.PlanJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Checks the Kotlin ports of prompt.py, guards.py and the decision schema check against the Python reference. */
class DirectorPromptTest {
    private val cases = listOf("cooking_keep_all", "podcast_short_hi", "sports_slowmo", "travel_revision_no_music", "vlog_reel_en", "wedding_cinematic")

    private fun res(path: String) = javaClass.classLoader!!.getResource(path)!!.readText()
    private fun load(name: String) = PlanJson.parseToJsonElement(res("golden/$name.json")).jsonObject
    private fun analysis(g: JsonObject) = PlanJson.decodeFromJsonElement(AnalysisIndex.serializer(), g["analysis"]!!)
    private fun decision(e: kotlinx.serialization.json.JsonElement) = PlanJson.decodeFromJsonElement(DirectorDecision.serializer(), e)

    @Test
    fun promptTextMatchesReference() {
        for (name in cases) {
            val g = load(name)
            val current = g["current_plan"]?.takeIf { it !is JsonNull }?.let { decision(it) }
            val text = DirectorPrompt.chatml(DirectorPrompt.buildMessages(g["user_prompt"]!!.jsonPrimitive.content, analysis(g), current))
            assertEquals(name, g["prompt_text"]!!.jsonPrimitive.content, text)
        }
    }

    @Test
    fun guardsMatchReference() {
        val expected = PlanJson.parseToJsonElement(res("golden/guards_expected.json")).jsonArray
        for (e in expected) {
            val o = e.jsonObject
            val name = o["case"]!!.jsonPrimitive.content
            val prompt = o["prompt"]!!.jsonPrimitive.content
            val g = load(name)
            val (d, fixes) = Guards.apply(decision(g["decision"]!!), prompt, analysis(g))
            assertEquals("$name / $prompt fixes", (o["fixes"] as JsonArray).map { it.jsonPrimitive.content }, fixes)
            assertEquals("$name / $prompt decision", decision(o["decision"]!!), d)
        }
    }

    @Test
    fun schemaAcceptsGoldenAndRejectsBroken() {
        val schema = PlanJson.parseToJsonElement(File("src/main/assets/director/director-decision.schema.json").readText()).jsonObject
        val v = SchemaValidator(schema)
        for (name in cases) assertEquals(name, emptyList<String>(), v.validate(load(name)["decision"]!!))
        val good = load("vlog_reel_en")["decision"]!!.jsonObject
        val badStyle = JsonObject(good + ("style" to kotlinx.serialization.json.JsonPrimitive("weird")))
        assertTrue(v.validate(badStyle).isNotEmpty())
        val noIntents = JsonObject(good + ("intents" to JsonArray(emptyList())))
        assertTrue(v.validate(noIntents).isNotEmpty())
        val extra = JsonObject(good + ("extra" to kotlinx.serialization.json.JsonPrimitive(1)))
        assertTrue(v.validate(extra).isNotEmpty())
    }

    @Test
    fun limitsAndGrammarMatchReference() {
        val schema = PlanJson.parseToJsonElement(File("src/main/assets/director/director-decision.schema.json").readText()).jsonObject
        val base = File("src/main/assets/director/director-decision.gbnf").readText()
        for (name in cases) {
            val g = load(name)
            val lim = DirectorLimits.forRequest(g["user_prompt"]!!.jsonPrimitive.content, analysis(g))
            val e = g["limits"]!!.jsonObject
            assertEquals(name, DirectorLimits.Limits(e["clips"]!!.jsonPrimitive.content.toInt(), e["emoji"]!!.jsonPrimitive.content.toInt(),
                e["sfx"]!!.jsonPrimitive.content.toInt(), e["zoom"]!!.jsonPrimitive.content.toInt()), lim)
            assertEquals("$name grammar", res("golden/grammar_$name.gbnf"), DirectorLimits.grammarFor(base, schema, lim))
        }
        // Lists capped at 1 or 2 items are written the way json_schema_to_grammar writes them.
        val one = DirectorLimits.grammarFor(base, schema, DirectorLimits.Limits(3, 1, 1, 2))
        assertTrue(one.contains("intents-item-8-params-items ::= \"[\" space intents-item-8-params-items-item  space \"]\""))
        assertTrue(one.contains("intents-item-4-params-clips ::= \"[\" space intents-item-4-params-clips-item (\",\" space intents-item-4-params-clips-item)? space \"]\""))
    }

    @Test
    fun explicitLength() {
        assertEquals(30_000L, Guards.explicitLengthMs("make a 30 sec funny reel"))
        assertEquals(120_000L, Guards.explicitLengthMs("2 min youtube video"))
        assertEquals(null, Guards.explicitLengthMs("make it short"))
    }
}
