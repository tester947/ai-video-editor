package com.toonmaker.studio.core.plan

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Kotlin mirror of docs/edit-plan.schema.json (version 1.0).
 *
 * The Edit Plan is the single source of truth for a project: AI edits and manual edits both
 * write to it, and the renderer reads only it, so preview always matches export.
 * Times are milliseconds. src_* are source-media times, start/end are output-timeline times.
 */
@Serializable
data class EditPlan(
    @SerialName("schema_version") val schemaVersion: String = "1.0",
    @SerialName("project_id") val projectId: String,
    val source: PlanSource,
    val output: PlanOutput = PlanOutput(),
    val intents: List<Intent> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val locks: List<String> = emptyList(),
) {
    fun track(kind: String): Track? = tracks.firstOrNull { it.kind == kind }
    fun items(kind: String): List<PlanItem> = track(kind)?.items.orEmpty()
    val videoItems: List<PlanItem> get() = items(TrackKind.VIDEO)
    val durationMs: Long get() = videoItems.maxOfOrNull { it.endMs ?: 0L } ?: 0L

    fun toJson(): String = PlanJson.encodeToString(serializer(), this)

    companion object {
        fun fromJson(json: String): EditPlan = PlanJson.decodeFromString(serializer(), json)
    }
}

@Serializable
data class PlanSource(
    @SerialName("media_id") val mediaId: String,
    @SerialName("duration_ms") val durationMs: Long,
    val width: Int,
    val height: Int,
)

@Serializable
data class PlanOutput(
    val aspect: String = "9:16",
    @SerialName("target_duration_ms") val targetDurationMs: Long? = null,
    val preset: String? = null,
)

@Serializable
data class Intent(
    val id: String,
    val type: String,
    val params: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class Track(
    val id: String,
    val kind: String,
    val items: List<PlanItem> = emptyList(),
)

@Serializable
data class PlanItem(
    val id: String,
    @SerialName("from_op") val fromOp: String? = null,
    @SerialName("src_in_ms") val srcInMs: Long? = null,
    @SerialName("src_out_ms") val srcOutMs: Long? = null,
    @SerialName("start_ms") val startMs: Long? = null,
    @SerialName("end_ms") val endMs: Long? = null,
    @SerialName("asset_id") val assetId: String? = null,
    val text: String? = null,
    val style: String? = null,
    val confidence: Double? = null,
    val reason: String? = null,
    val effects: List<ItemEffect>? = null,
) {
    val start: Long get() = startMs ?: 0L
    val end: Long get() = endMs ?: 0L
    val srcIn: Long get() = srcInMs ?: 0L
    val srcOut: Long get() = srcOutMs ?: 0L
    /** True when the AI made this item (it records the intent that produced it). */
    val isAi: Boolean get() = fromOp != null && fromOp.startsWith("op_")
    fun effect(type: String): ItemEffect? = effects?.firstOrNull { it.type == type }

    /** style strings use `key=value;key=value` (compiler convention). */
    fun styleMap(): Map<String, String> = StyleString.parse(style)
}

@Serializable
data class ItemEffect(
    val type: String,
    val from: Double? = null,
    val to: Double? = null,
    val anchor: String? = null,
    @SerialName("from_op") val fromOp: String? = null,
)

object TrackKind {
    const val VIDEO = "video"
    const val CAPTION = "caption"
    const val TEXT = "text"
    const val STICKER = "sticker"
    const val SFX = "sfx"
    const val MUSIC = "music"
    const val VOICE = "voice"
    const val EFFECT = "effect"
    val ALL = listOf(VIDEO, CAPTION, TEXT, STICKER, SFX, MUSIC, VOICE, EFFECT)
}

val PlanJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    prettyPrint = false
}

object StyleString {
    fun parse(style: String?): Map<String, String> {
        if (style.isNullOrBlank()) return emptyMap()
        return style.split(';').mapNotNull { part ->
            val i = part.indexOf('=')
            if (i <= 0) null else part.substring(0, i).trim() to part.substring(i + 1).trim()
        }.toMap()
    }

    fun build(map: Map<String, Any?>): String =
        map.entries.filter { it.value != null }.joinToString(";") { "${it.key}=${it.value}" }
}
