package com.toonmaker.llm

/**
 * Thin JNI wrapper over llama.cpp (MIT). See src/main/cpp/llama_jni.cpp.
 * One loaded model = one handle; calls on a handle must not overlap.
 */
object LlamaNative {
    fun interface TokenListener {
        /** Called after each generated token with the number generated so far. Return false to stop. */
        fun onToken(generated: Int): Boolean
    }

    val loaded: Boolean = runCatching { System.loadLibrary("toonmaker_llm") }.isSuccess

    /** Loads the CPU backends (the best one for this phone's CPU is picked at run time). Call once. */
    external fun init(nativeLibDir: String)

    /** Returns a handle, or 0 on failure. [loraPath] may be null. */
    external fun load(modelPath: String, loraPath: String?, nCtx: Int, nThreads: Int): Long

    /**
     * Greedy generation from a raw prompt (special tokens like <|im_start|> are parsed), constrained
     * by a GBNF [grammar] (may be null). Stops at end-of-generation, [stop] text or [nPredict] tokens.
     * Returns the generated text, or null on error.
     */
    external fun generate(handle: Long, prompt: String, grammar: String?, nPredict: Int, stop: String?, listener: TokenListener?): String?

    external fun free(handle: Long)

    external fun systemInfo(): String
}
