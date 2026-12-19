package com.toonmaker.studio.ai.director

import android.util.Log

/**
 * Picks the director to use. When the on-device director model (GGUF via llama.cpp) is installed
 * from the AI Models screen it will be tried first; any failure, invalid JSON or timeout falls
 * back to the rule-based director so the user always gets an edit.
 */
class FallbackDirector(
    private val primary: DirectorModel?,
    private val fallback: DirectorModel = RuleBasedDirector(),
) : DirectorModel {
    override val name: String get() = primary?.name ?: fallback.name
    var lastUsed: String = fallback.name
        private set

    override suspend fun direct(request: DirectorRequest): DirectorDecision {
        if (primary != null) {
            try {
                return primary.direct(request).also { lastUsed = primary.name }
            } catch (t: Throwable) {
                Log.w("Director", "Primary director failed, using fallback", t)
            }
        }
        return fallback.direct(request).also { lastUsed = fallback.name }
    }
}
