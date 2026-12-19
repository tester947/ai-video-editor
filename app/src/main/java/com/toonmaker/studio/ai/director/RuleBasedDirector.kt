package com.toonmaker.studio.ai.director

import com.toonmaker.studio.core.plan.Intent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.min

/**
 * Offline fallback director. Reads the prompt with keyword rules, looks at the Analysis Index like
 * an editor would (strongest moment first as the hook, the rest in story order, cut to length) and
 * writes a Director Decision in the same shape the LLM director produces. Also handles chat
 * revisions ("remove the music", "make it 15 seconds") on top of the current plan's intents.
 */
class RuleBasedDirector : DirectorModel {
    override val name: String = "Rule-based director (offline)"

    override suspend fun direct(request: DirectorRequest): DirectorDecision = decide(request)

    fun decide(request: DirectorRequest): DirectorDecision {
        val p = request.prompt.lowercase()
        val a = request.analysis
        val clips = Clips.build(a)
        val revising = request.currentPlan != null && request.currentPlan.intents.isNotEmpty()
        val notes = mutableListOf<String>()

        // ---------- output ----------
        val aspect = when {
            p.has("9:16", "short", "reel", "tiktok", "vertical", "story", "status") -> "9:16"
            p.has("16:9", "youtube", "landscape", "horizontal", "widescreen") -> "16:9"
            p.has("1:1", "square") -> "1:1"
            p.has("4:5", "portrait post", "instagram post") -> "4:5"
            revising -> request.currentPlan!!.output.aspect
            else -> request.preferredAspect ?: "9:16"
        }
        val askedMs = parseDurationMs(p)
        val keepAll = p.has("keep everything", "keep all", "whole video", "full video", "entire video", "all of it", "don't cut", "dont cut")
        val baseTarget = when {
            askedMs != null -> askedMs
            keepAll -> a.durationMs
            revising && p.has("shorter") -> ((request.currentPlan!!.output.targetDurationMs ?: 30_000) * 0.66).toLong()
            revising && p.has("longer") -> ((request.currentPlan!!.output.targetDurationMs ?: 30_000) * 1.5).toLong()
            revising -> request.currentPlan!!.output.targetDurationMs ?: 30_000
            else -> request.preferredDurationMs ?: 30_000
        }
        val target = min(baseTarget, a.durationMs).coerceIn(1000, 600_000)
        val preset = when (aspect) {
            "16:9" -> "youtube_1080"
            "1:1", "4:5" -> "custom"
            else -> if (p.has("instagram", "reel")) "reels_1080" else "shorts_1080"
        }

        // ---------- style ----------
        val template = request.template?.lowercase().orEmpty()
        val style = when {
            p.has("funny", "comedy", "meme", "hilarious", "lol") || template == "funny" -> "funny"
            p.has("cinematic", "movie", "film") -> "cinematic"
            p.has("hype", "epic", "intense", "gaming") -> "hype"
            p.has("energetic", "energy", "fast", "dynamic", "exciting", "action", "sport", "match", "goal", "slow motion", "slowmo") || template in setOf("reels", "shorts", "social") -> "energetic"
            p.has("emotional", "sad", "heart", "wedding", "love", "romantic") -> "emotional"
            p.has("calm", "relax", "peaceful", "chill") -> "calm"
            p.has("tutorial", "explain", "informative", "educational", "lesson", "news", "podcast", "interview") || template == "news" -> "informative"
            p.has("aesthetic", "travel", "vlog", "food", "beautiful") || template in setOf("vlog", "travel", "food") -> "aesthetic"
            p.has("professional", "business", "corporate", "product", "brand") -> "professional"
            (a.speechRatio ?: 0.0) > 0.5 -> "informative"
            clips.count { it.kind == "action" } * 2 >= clips.size && clips.isNotEmpty() -> "energetic"
            else -> "aesthetic"
        }

        // ---------- intents ----------
        val prior = if (revising) request.currentPlan!!.intents.associateBy { it.type }.toMutableMap() else mutableMapOf()
        val out = LinkedHashMap<String, JsonObject>()
        for ((type, it) in prior) out[type] = it.params

        fun want(type: String, vararg words: String) = p.has(*words) && !negated(p, words.toList())
        fun drop(type: String, vararg words: String) = negated(p, words.toList()) || p.hasRemove(words.toList())

        val removals = mapOf(
            "background_music" to listOf("music", "song", "bgm"),
            "add_emoji" to listOf("emoji", "sticker"),
            "auto_captions" to listOf("caption", "subtitle"),
            "add_sound_effect" to listOf("sound effect", "sfx"),
            "transitions" to listOf("transition"),
            "smart_zoom" to listOf("zoom"),
            "filter" to listOf("filter", "color grade"),
            "speed" to listOf("slow motion", "slowmo", "speed"),
        )
        val removed = mutableSetOf<String>()
        for ((type, words) in removals) if (drop(type, *words.toTypedArray())) { out.remove(type); removed += type }

        val fresh = !revising
        val talky = (a.speechRatio ?: 0.0) > 0.3 || a.transcript.isNotEmpty()

        // highlights: always (re)select so the cut fits the target length
        val ranked = clips.filter { it.kind != "quiet" }.ifEmpty { clips }
        if (ranked.isNotEmpty()) {
            val hook = ranked.maxWith(compareBy<Clip> { it.score }.thenBy { -it.startMs })
            val picked = mutableListOf(hook)
            var len = hook.durMs
            val byScore = ranked.filter { it !== hook }.sortedWith(compareByDescending<Clip> { it.score }.thenBy { it.startMs })
            for (c in byScore) {
                if (len >= target) break
                picked += c
                len += c.durMs
            }
            val rest = picked.drop(1).sortedBy { it.startMs }
            out["select_highlights"] = obj("hook" to hook.id, "clips" to (listOf(hook) + rest).map { it.id })
            notes += "Opened on the strongest moment as the hook, then kept the story in order"
        }

        if ((fresh && (talky || style == "informative")) || want("trim_silence", "silence", "silent", "pause", "dead air", "boring part", "remove gaps")) {
            if ("trim_silence" !in removed) out["trim_silence"] = obj("min_silence_ms" to 450, "padding_ms" to 120)
        }

        val zoomWanted = want("smart_zoom", "zoom") || (fresh && style in setOf("energetic", "funny", "hype", "informative"))
        if (zoomWanted && "smart_zoom" !in removed) {
            val zc = clips.filter { it.kind == "talk" || it.kind == "action" || it.faces > 0 }.sortedByDescending { it.score }.take(8)
                .ifEmpty { clips.sortedByDescending { it.score }.take(4) }
            if (zc.isNotEmpty()) {
                out["smart_zoom"] = obj(
                    "clips" to zc.map { it.id },
                    "scale" to if (style == "hype" || p.has("strong zoom", "big zoom")) 1.3 else 1.15,
                    "anchor" to if (zc.any { it.faces > 0 }) "face" else "center",
                )
                notes += "Punch-in zooms on ${zc.size} key moments"
            }
        }

        val slow = want("speed", "slow motion", "slowmo", "slow-mo")
        val fast = want("speed", "speed up", "timelapse", "time-lapse", "faster", "2x")
        if (slow || fast) {
            val sc = (if (slow) clips.filter { it.kind == "action" || it.motion >= 0.5 } else clips.filter { it.kind == "broll" || it.kind == "quiet" })
                .sortedByDescending { it.score }.take(3).ifEmpty { clips.sortedByDescending { it.score }.take(1) }
            if (sc.isNotEmpty()) out["speed"] = obj("clips" to sc.map { it.id }, "factor" to if (slow) 0.5 else 2.0)
        }

        val transStyle = when {
            p.has("crossfade", "fade") -> "crossfade"
            p.has("whip") -> "whip"
            p.has("glitch") -> "glitch"
            p.has("slide") -> "slide"
            p.has("dip", "black") -> "dip_to_black"
            style == "cinematic" || style == "emotional" || style == "calm" -> "crossfade"
            style == "energetic" || style == "hype" -> "whip"
            style == "funny" -> "zoom"
            else -> "crossfade"
        }
        if ((want("transitions", "transition") || (fresh && style != "informative")) && "transitions" !in removed) {
            out["transitions"] = obj("style" to transStyle, "duration_ms" to if (transStyle == "crossfade" || transStyle == "dip_to_black") 450 else 300)
        }

        val look = when {
            p.has("black and white", "b&w", "black & white", "monochrome") -> "black_white"
            p.has("vintage", "retro", "old") -> "vintage"
            p.has("warm", "sunset", "golden") -> "warm"
            p.has("cool", "blue", "cold") -> "cool"
            p.has("moody", "dark") -> "moody"
            p.has("pastel", "soft") -> "pastel"
            p.has("vibrant", "colorful", "colourful", "pop") -> "vibrant"
            p.has("clear", "clean", "bright", "sharp") -> "bright_clean"
            style == "cinematic" -> "cinematic"
            style == "aesthetic" -> "warm"
            style in setOf("energetic", "hype", "funny") -> "vibrant"
            style == "emotional" -> "moody"
            else -> "bright_clean"
        }
        if ((want("filter", "color", "colour", "filter", "look", "grade", "clear", "vintage", "warm", "cool", "vibrant", "black and white", "b&w") || fresh) && "filter" !in removed) {
            out["filter"] = obj("look" to look, "intensity" to if (p.has("strong", "heavy")) 0.8 else 0.55)
        }

        if ((want("auto_captions", "caption", "subtitle", "text on screen") || (fresh && talky)) && "auto_captions" !in removed) {
            val lang = when {
                p.has("telugu") -> "te"
                p.has("hindi") -> "hi"
                else -> a.language?.takeIf { it.length == 2 } ?: "en"
            }
            out["auto_captions"] = obj(
                "style" to when (style) { "funny", "hype", "energetic" -> "bold_pop"; "cinematic", "calm", "aesthetic" -> "clean_minimal"; "informative", "professional" -> "subtitle"; else -> "karaoke" },
                "position" to if (aspect == "9:16") "lower_third" else "bottom",
                "language" to lang,
                "max_words" to if (aspect == "9:16") 3 else 6,
                "highlight_keywords" to (style in setOf("funny", "hype", "energetic", "informative")),
            )
            if (a.transcript.isEmpty()) notes += CAPTIONS_PENDING_NOTE
        }

        val sel = out["select_highlights"]?.strList("clips").orEmpty()
        val selClips = clips.filter { it.id in sel }
        if ((want("add_emoji", "emoji", "sticker") || (fresh && style == "funny")) && "add_emoji" !in removed && selClips.isNotEmpty()) {
            val items = selClips.sortedByDescending { it.score }.take(if (style == "funny") 5 else 3).map { c ->
                val e = when {
                    "laughter" in c.events -> "😂"
                    "applause" in c.events || "cheer" in c.events -> "👏"
                    "gasp" in c.events || "scream" in c.events -> "😱"
                    c.kind == "action" -> "🔥"
                    style == "funny" -> listOf("🤣", "😅", "😂")[c.id.takeLast(1).toInt() % 3]
                    style == "emotional" -> "❤️"
                    style == "aesthetic" -> "✨"
                    else -> listOf("🔥", "💯", "😎", "✨")[c.id.takeLast(1).toInt() % 4]
                }
                obj("clip" to c.id, "emoji" to e)
            }
            out["add_emoji"] = obj("items" to items)
        }

        if ((want("add_sound_effect", "sound effect", "sfx", "whoosh", "funny sound") || (fresh && style in setOf("funny", "hype", "energetic"))) && "add_sound_effect" !in removed && selClips.size > 1) {
            val items = mutableListOf<JsonObject>()
            selClips.drop(1).take(3).forEach { items += obj("clip" to it.id, "sfx" to if (style == "funny") "pop" else "whoosh") }
            selClips.firstOrNull { "laughter" in it.events }?.let { items += obj("clip" to it.id, "sfx" to "laugh_track") }
            if (style == "hype") selClips.firstOrNull()?.let { items += obj("clip" to it.id, "sfx" to "bass_drop") }
            out["add_sound_effect"] = obj("items" to items.take(12))
        }

        val musicWanted = want("background_music", "music", "song", "bgm", "beat") || (fresh && a.hasMusic != true)
        if (musicWanted && "background_music" !in removed) {
            val mood = when {
                p.has("lofi", "lo-fi") -> "lofi"
                p.has("devotional", "bhakti") -> "devotional"
                p.has("romantic", "love") -> "romantic"
                p.has("suspense", "thriller") -> "suspense"
                p.has("epic") -> "epic"
                else -> when (style) {
                    "funny" -> "funny"; "cinematic" -> "epic"; "hype" -> "hype"; "energetic" -> "upbeat"; "emotional" -> "emotional"
                    "calm" -> "chill"; "informative" -> "corporate"; "professional" -> "corporate"; else -> "lofi"
                }
            }
            out["background_music"] = obj("mood" to mood, "volume_db" to if (talky) -22 else -14, "duck_under_speech" to talky)
            notes += "Added $mood music" + if (talky) ", kept low under speech" else ""
        }

        if (want("voice_enhance", "noise", "clear audio", "clear voice", "enhance audio", "voice") || (fresh && (a.noiseLevel ?: 0.0) > 0.5 && talky)) {
            out["voice_enhance"] = obj("denoise" to 0.6, "loudness_lufs" to -14)
        }

        val srcAr = a.width.toDouble() / a.height
        val (aw, ah) = aspect.split(":").map { it.toDouble() }
        if (abs(srcAr - aw / ah) > 0.05) {
            out["reframe"] = obj("mode" to if (clips.any { it.faces > 0 }) "face_track" else "center")
        } else out.remove("reframe")

        val order = listOf("select_highlights", "trim_silence", "reframe", "speed", "smart_zoom", "transitions", "filter",
            "auto_captions", "add_emoji", "add_sound_effect", "background_music", "voice_enhance")
        val intents = order.filter { it in out }.take(12).mapIndexed { i, type -> Intent("op_${i + 1}", type, out.getValue(type)) }

        val understanding = buildString {
            append(if (revising) "Revise the edit: " else "Make a ")
            append("${target / 1000}s $style $aspect video")
            if (request.prompt.isNotBlank()) append(" as asked")
        }.take(160)
        if (removed.isNotEmpty()) notes += "Removed ${removed.joinToString { it.replace('_', ' ') }}"
        return DirectorDecision(
            understanding = understanding,
            style = style,
            output = DecisionOutput(aspect, target, preset),
            intents = intents,
            notes = notes.joinToString(". ").ifBlank { "Kept it simple and clean" }.take(320),
        )
    }

    companion object {
        fun parseDurationMs(p: String): Long? {
            Regex("(\\d+(?:\\.\\d+)?)\\s*(?:-\\s*)?(min|minute|minutes|m)\\b").find(p)?.let { return (it.groupValues[1].toDouble() * 60_000).toLong() }
            Regex("(\\d+(?:\\.\\d+)?)\\s*(?:-\\s*)?(s|sec|secs|second|seconds)\\b").find(p)?.let { return (it.groupValues[1].toDouble() * 1000).toLong() }
            return null
        }

        private fun String.has(vararg words: String) = words.any { contains(it) }

        private val NEG = listOf("no ", "without ", "don't add ", "dont add ", "remove ", "delete ", "no more ", "turn off ", "stop ")
        fun negated(p: String, words: List<String>): Boolean = words.any { w -> NEG.any { n -> p.contains(n + w) || p.contains(n + "the " + w) || p.contains(n + "all " + w) } }
        private fun String.hasRemove(words: List<String>) = words.any { w -> Regex("(remove|delete|drop|get rid of)[a-z ]{0,12}$w").containsMatchIn(this) }

        fun obj(vararg pairs: Pair<String, Any>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to toJson(v) })

        private fun toJson(v: Any): JsonElement = when (v) {
            is JsonElement -> v
            is String -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is List<*> -> JsonArray(v.map { toJson(it!!) })
            else -> JsonPrimitive(v.toString())
        }
    }
}

/** Shown when captions were asked for before the speech model has listened to the video. */
const val CAPTIONS_PENDING_NOTE = "Captions need the free speech model (Settings → AI Models)"
