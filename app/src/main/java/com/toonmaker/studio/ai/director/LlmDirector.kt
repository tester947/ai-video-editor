package com.toonmaker.studio.ai.director

import android.content.Context
import android.util.Log
import com.toonmaker.llm.LlamaNative
import com.toonmaker.studio.core.plan.PlanJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * The AI director: the fine-tuned Qwen3.5-0.8B (+ LoRA) running on the phone through llama.cpp,
 * following ai/director/INTERFACE.md: prompt -> grammar-constrained greedy generation ->
 * schema check -> guards. Any failure throws, so [FallbackDirector] uses the rule-based director.
 */
class LlmDirector(private val context: Context, private val store: DirectorModelStore) : DirectorModel {
    override val name: String = "AI director (on-device model)"

    /** 0..1 while generating, for the progress screen. */
    @Volatile var progress: ((Float) -> Unit)? = null

    private val lock = Mutex()
    private var handle = 0L
    private val grammar by lazy { context.assets.open("director/director-decision.gbnf").bufferedReader().readText() }
    private val schema by lazy { PlanJson.parseToJsonElement(context.assets.open("director/director-decision.schema.json").bufferedReader().readText()).jsonObject }
    private val validator by lazy { SchemaValidator(schema) }

    val available: Boolean get() = LlamaNative.loaded && store.isInstalled()

    override suspend fun direct(request: DirectorRequest): DirectorDecision = withContext(Dispatchers.Default) {
        check(LlamaNative.loaded) { "AI model engine not available on this phone" }
        check(store.isInstalled()) { "AI director model not downloaded" }
        lock.withLock {
            val h = ensureLoaded()
            val prompt = DirectorPrompt.chatml(DirectorPrompt.buildMessages(request.prompt, request.analysis, request.currentDecision))
            val ctx = currentCoroutineContext()
            val t0 = System.currentTimeMillis()
            // Cap list lengths for the requested length (ai/director/director/limits.py): fewer tokens, faster.
            val limits = DirectorLimits.forRequest(request.prompt, request.analysis)
            val g = DirectorLimits.grammarFor(grammar, schema, limits)
            val raw = LlamaNative.generate(h, prompt, g, N_PREDICT, STOP) { n ->
                progress?.invoke((n / EXPECTED_TOKENS).coerceAtMost(0.98f))
                ctx.isActive
            } ?: error("The AI model stopped before finishing")
            Log.i(TAG, "generated ${raw.length} chars in ${System.currentTimeMillis() - t0} ms")
            val json = PlanJson.parseToJsonElement(raw.trim())
            val problems = validator.validate(json)
            if (problems.isNotEmpty()) error("AI answer failed the schema check: ${problems.take(3)}")
            val decision = PlanJson.decodeFromJsonElement(DirectorDecision.serializer(), json as JsonObject)
            val (guarded, fixes) = Guards.apply(decision, request.prompt, request.analysis)
            if (fixes.isNotEmpty()) Log.i(TAG, "guards: $fixes")
            guarded
        }
    }

    private fun ensureLoaded(): Long {
        if (handle != 0L) return handle
        LlamaNative.init(context.applicationInfo.nativeLibraryDir)
        val cores = Runtime.getRuntime().availableProcessors()
        val threads = (cores - 2).coerceIn(2, 6)
        handle = LlamaNative.load(store.baseFile.path, store.loraFile.path, N_CTX, threads)
        check(handle != 0L) { "Could not load the AI director model" }
        return handle
    }

    /** Frees the ~600 MB the model holds (e.g. before exporting or when the model is deleted). */
    suspend fun unload() = lock.withLock {
        if (handle != 0L) { LlamaNative.free(handle); handle = 0L }
    }

    companion object {
        private const val TAG = "LlmDirector"
        const val N_CTX = 4096
        const val N_PREDICT = 900
        const val STOP = "<|im_end|>"
        private const val EXPECTED_TOKENS = 450f
    }
}
