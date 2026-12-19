package com.toonmaker.studio.ai.director

import android.util.Log

/**
 * Picks the director to use. When the on-device director model (GGUF via llama.cpp) is installed
 * from the AI Models screen it will be tried first; any failure, invalid JSON or timeout falls
 * back to the rule-based director so the user always gets an edit.
 */
class FallbackDirector(
    var primary: DirectorModel?,
    private val fallback: DirectorModel = RuleBasedDirector(),
) : DirectorModel {
    override val name: String get() = primary?.takeIf { it !is LlmDirector || it.available }?.name ?: fallback.name
    var lastUsed: String = fallback.name
        private set
    /** Why the primary director was skipped on the last request, or null. */
    var lastFailure: String? = null
        private set

    override suspend fun direct(request: DirectorRequest): DirectorDecision {
        lastFailure = null
        val p = primary
        if (p != null && (p !is LlmDirector || p.available)) {
            try {
                return p.direct(request).also { lastUsed = p.name }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w("Director", "Primary director failed, using fallback", t)
                lastFailure = t.message ?: t.javaClass.simpleName
            }
        }
        return fallback.direct(request).also { lastUsed = fallback.name }
    }
}
