package com.toonmaker.studio.ai.director

import com.toonmaker.llm.LlamaNative
import com.toonmaker.studio.core.plan.PlanJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Runs the real director model through the JNI bridge on the build machine (skipped unless
 * TM_LLM_LIB / TM_LLM_MODELS are set): prompt -> llama.cpp with grammar -> schema -> guards -> compiler.
 */
class LlmDirectorHostTest {
    @Test
    fun realModelProducesValidPlans() {
        val models = System.getenv("TM_LLM_MODELS")
        assumeTrue(!models.isNullOrEmpty() && LlamaNative.loaded)
        LlamaNative.init("/nonexistent")
        val h = LlamaNative.load("$models/${DirectorModelStore.BASE.name}", "$models/${DirectorModelStore.LORA.name}", LlmDirector.N_CTX, 4)
        assumeTrue(h != 0L)
        val grammar = File("src/main/assets/director/director-decision.gbnf").readText()
        val schema = PlanJson.parseToJsonElement(File("src/main/assets/director/director-decision.schema.json").readText()).jsonObject
        val v = SchemaValidator(schema)
        try {
            for (name in listOf("vlog_reel_en", "travel_revision_no_music", "wedding_cinematic")) {
                val g = PlanJson.parseToJsonElement(javaClass.classLoader!!.getResource("golden/$name.json")!!.readText()).jsonObject
                val a = PlanJson.decodeFromJsonElement(AnalysisIndex.serializer(), g["analysis"]!!)
                val prompt = g["user_prompt"]!!.jsonPrimitive.content
                val current = (g["current_plan"] as? JsonObject)?.let { PlanJson.decodeFromJsonElement(DirectorDecision.serializer(), it) }
                val t0 = System.currentTimeMillis()
                val raw = LlamaNative.generate(h, DirectorPrompt.chatml(DirectorPrompt.buildMessages(prompt, a, current)),
                    DirectorLimits.grammarFor(grammar, schema, DirectorLimits.forRequest(prompt, a)), LlmDirector.N_PREDICT, LlmDirector.STOP, null)!!
                val ms = System.currentTimeMillis() - t0
                val json = PlanJson.parseToJsonElement(raw.trim())
                assertEquals(name, emptyList<String>(), v.validate(json))
                val (d, fixes) = Guards.apply(PlanJson.decodeFromJsonElement(DirectorDecision.serializer(), json), prompt, a)
                val (_, report) = PlanCompiler.compile(d, a, "p_test")
                println("== $name (${ms} ms): \"$prompt\"\n$raw\nfixes=$fixes duration=${report.durationMs} clips=${report.clipsUsed} warnings=${report.warnings}")
            }
        } finally {
            LlamaNative.free(h)
        }
    }
}
