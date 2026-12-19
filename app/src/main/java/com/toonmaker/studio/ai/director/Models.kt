package com.toonmaker.studio.ai.director

import com.toonmaker.studio.core.plan.EditPlan
import com.toonmaker.studio.core.plan.Intent
import com.toonmaker.studio.core.plan.PlanJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Mirrors ai/director/schemas/analysis-index.schema.json: what on-device analysis knows about one
 * imported video. Built once per import and cached; the input to the AI director.
 */
@Serializable
data class AnalysisIndex(
    @SerialName("media_id") val mediaId: String,
    @SerialName("duration_ms") val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Double? = null,
    val language: String? = null,
    @SerialName("speech_ratio") val speechRatio: Double? = null,
    @SerialName("has_music") val hasMusic: Boolean? = null,
    @SerialName("noise_level") val noiseLevel: Double? = null,
    val scenes: List<Scene> = emptyList(),
    val transcript: List<TranscriptSegment> = emptyList(),
    @SerialName("audio_events") val audioEvents: List<AudioEvent> = emptyList(),
    val silences: List<TimeRange> = emptyList(),
    val highlights: List<Highlight> = emptyList(),
) {
    fun toJson(): String = PlanJson.encodeToString(serializer(), this)

    companion object {
        fun fromJson(json: String): AnalysisIndex = PlanJson.decodeFromString(serializer(), json)
    }
}

@Serializable
data class Scene(
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    val motion: Double = 0.0,
    val faces: Int = 0,
    val label: String? = null,
)

@Serializable
data class TranscriptSegment(
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    val text: String,
    val speaker: Int? = null,
)

@Serializable
data class AudioEvent(
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    val type: String,
)

@Serializable
data class TimeRange(
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
)

@Serializable
data class Highlight(
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    val score: Double,
)

/** Mirrors ai/director/schemas/director-decision.schema.json: what the director model outputs. */
@Serializable
data class DirectorDecision(
    val understanding: String,
    val style: String,
    val output: DecisionOutput,
    val intents: List<Intent>,
    val notes: String,
) {
    fun intent(type: String): Intent? = intents.firstOrNull { it.type == type }
    fun toJson(): String = PlanJson.encodeToString(serializer(), this)

    companion object {
        fun fromJson(json: String): DirectorDecision = PlanJson.decodeFromString(serializer(), json)
    }
}

@Serializable
data class DecisionOutput(
    val aspect: String = "9:16",
    @SerialName("target_duration_ms") val targetDurationMs: Long = 30_000,
    val preset: String = "shorts_1080",
)

/** Everything the director gets for one request. */
data class DirectorRequest(
    val prompt: String,
    val analysis: AnalysisIndex,
    val currentPlan: EditPlan? = null,
    /** The last decision behind [currentPlan], sent to the model on chat revisions (INTERFACE.md step 8). */
    val currentDecision: DirectorDecision? = null,
    /** Defaults the user picked in the UI (aspect screen, template), used when the prompt is silent. */
    val preferredAspect: String? = null,
    val preferredDurationMs: Long? = null,
    val template: String? = null,
)

/**
 * The seam to the AI director. The on-device LLM (llama.cpp + the fine-tuned director model built
 * in ai/director/) and the rule-based fallback both implement this.
 */
interface DirectorModel {
    val name: String
    suspend fun direct(request: DirectorRequest): DirectorDecision
}
