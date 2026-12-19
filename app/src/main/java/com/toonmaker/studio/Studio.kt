package com.toonmaker.studio

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import com.toonmaker.studio.ai.analysis.VideoAnalyzer
import com.toonmaker.studio.ai.director.AnalysisIndex
import com.toonmaker.studio.ai.director.CompileReport
import com.toonmaker.studio.ai.director.DirectorDecision
import com.toonmaker.studio.ai.director.DirectorRequest
import com.toonmaker.studio.ai.director.FallbackDirector
import com.toonmaker.studio.ai.director.PlanCompiler
import com.toonmaker.studio.core.plan.EditPlan
import com.toonmaker.studio.core.plan.PlanHistory
import com.toonmaker.studio.core.plan.PlanItem
import com.toonmaker.studio.core.plan.PlanOps
import com.toonmaker.studio.core.plan.PlanJson
import com.toonmaker.studio.data.AppDatabase
import com.toonmaker.studio.data.FavoriteAsset
import com.toonmaker.studio.data.ProjectEntity
import com.toonmaker.studio.data.SettingsStore
import com.toonmaker.studio.engine.render.Exporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.util.UUID

/** One open project: its row, its plan and the extra media it uses. */
data class OpenProject(
    val entity: ProjectEntity,
    val plan: EditPlan,
    val media: Map<String, String>,
    val analysis: AnalysisIndex?,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val lastChange: String? = null,
)

/** A pending AI result shown on the plan / preview / review screens before it is applied. */
data class AiDraft(
    val prompt: String,
    val decision: DirectorDecision,
    val plan: EditPlan,
    val report: CompileReport,
    val director: String,
    val before: EditPlan,
    val original: DirectorDecision = decision,
)

data class ChatMessage(val fromUser: Boolean, val text: String, val time: Long = System.currentTimeMillis())

/**
 * App-wide state holder: projects, the open project and its undo history, the AI director, and the
 * exporter. Screens observe its StateFlows and call its methods; it persists everything to Room.
 */
@UnstableApi
class Studio(val context: Context, val db: AppDatabase, val settings: SettingsStore) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val projects = db.projects().observeAll()
    val favorites = db.projects().observeFavorites()
    val exporter = Exporter(context)
    val directorModel = com.toonmaker.studio.ai.director.DirectorModelStore(context)
    val llmDirector = com.toonmaker.studio.ai.director.LlmDirector(context, directorModel)
    val director = FallbackDirector(primary = llmDirector)
    /** Last AI decision applied per project, sent back to the model for chat revisions. */
    private val lastDecisions = mutableMapOf<String, DirectorDecision>()
    val speech = com.toonmaker.studio.engine.speech.SpeechModel(context)
    /** Progress of speech-to-text: null when idle, else 0..1 and a label. */
    val listenProgress = MutableStateFlow<Pair<Float, String>?>(null)

    private val _open = MutableStateFlow<OpenProject?>(null)
    val open: StateFlow<OpenProject?> = _open
    private val history = PlanHistory()

    private val _draft = MutableStateFlow<AiDraft?>(null)
    val draft: StateFlow<AiDraft?> = _draft
    val chat = MutableStateFlow<List<ChatMessage>>(emptyList())

    /** Progress of analysis + planning: 0..1 and a label per step. */
    val aiProgress = MutableStateFlow(0f to "")
    val aiSteps = MutableStateFlow<List<Pair<String, Boolean>>>(emptyList())
    val aiError = MutableStateFlow<String?>(null)

    /** Media picked on the import screen and waiting for the next step. */
    val pendingImport = MutableStateFlow<List<Uri>>(emptyList())
    var pendingTrim: Pair<Long, Long>? = null
    /** Optional cut-out range (remove the middle) chosen on the trim screen. */
    var pendingCut: Pair<Long, Long>? = null
    var pendingAudio: Uri? = null
    var pendingPrompt: String? = null
    var pendingAspect: String? = null
    var pendingTemplate: String? = null
    var pendingFlow: String = "ai" // ai | manual | template | short
    var exportAudioOnly = false
    /** Editor playhead and selected clip, shared with the tool screens. */
    var playheadMs = 0L
    var selectedClipId: String? = null

    private var saveJob: Job? = null

    // ------------------------------------------------------------------ projects
    suspend fun createProject(uris: List<Uri>, name: String?, aspect: String, trim: Pair<Long, Long>?): String = withContext(Dispatchers.IO) {
        val id = "p_" + UUID.randomUUID().toString().take(8)
        val first = keepAccess(uris.first(), id, 0)
        val info = VideoAnalyzer.info(context, Uri.parse(first))
        val media = mutableMapOf<String, String>()
        var plan = PlanOps.initial(id, "m0", info.durationMs, info.width, info.height, aspect)
        if (trim != null && trim.second > trim.first) plan = PlanOps.trim(plan, "v0", trim.first, trim.second).copy(locks = emptyList())
        uris.drop(1).forEachIndexed { i, u ->
            val kept = keepAccess(u, id, i + 1)
            val inf = VideoAnalyzer.info(context, Uri.parse(kept))
            val key = "m${i + 1}"
            media[key] = kept
            val isImage = context.contentResolver.getType(u)?.startsWith("image/") == true
            plan = PlanOps.append(plan, if (isImage) PlanItem(PlanOps.newId("v"), assetId = "media:$key", srcInMs = 0, srcOutMs = 3000, startMs = 0, endMs = 3000)
            else PlanItem(PlanOps.newId("v"), assetId = "media:$key", srcInMs = 0, srcOutMs = inf.durationMs)).copy(locks = emptyList())
        }
        val now = System.currentTimeMillis()
        val entity = ProjectEntity(
            id = id, name = name ?: "Project ${java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(now)}",
            createdAt = now, updatedAt = now, sourceUri = first, durationMs = info.durationMs, width = info.width, height = info.height,
            planJson = plan.toJson(), mediaJson = PlanJson.encodeToString(MEDIA_SER, media),
        )
        db.projects().upsert(entity)
        id
    }

    /** Keeps read access to picked media across restarts: persist the grant, or copy the file in. */
    private fun keepAccess(uri: Uri, projectId: String, index: Int): String {
        if (uri.scheme == "file") return uri.toString()
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            return uri.toString()
        } catch (_: Throwable) {
        }
        val type = context.contentResolver.getType(uri).orEmpty()
        val ext = when { type.startsWith("image/") -> "jpg"; type.startsWith("audio/") -> "m4a"; else -> "mp4" }
        val dest = File(context.filesDir, "media/${projectId}_$index.$ext")
        dest.parentFile?.mkdirs()
        context.contentResolver.openInputStream(uri)?.use { inp -> dest.outputStream().use { inp.copyTo(it) } }
        return Uri.fromFile(dest).toString()
    }

    suspend fun openProject(id: String): Boolean {
        val e = withContext(Dispatchers.IO) { db.projects().get(id) } ?: return false
        history.clear()
        _draft.value = null
        chat.value = emptyList()
        _open.value = OpenProject(
            entity = e, plan = EditPlan.fromJson(e.planJson),
            media = runCatching { PlanJson.decodeFromString(MEDIA_SER, e.mediaJson) }.getOrDefault(emptyMap()),
            analysis = e.analysisJson?.let { runCatching { AnalysisIndex.fromJson(it) }.getOrNull() },
        )
        return true
    }

    fun close() { _open.value = null; history.clear() }

    fun deleteProject(id: String) = scope.launch(Dispatchers.IO) {
        db.projects().delete(id)
        File(context.filesDir, "media").listFiles()?.filter { it.name.startsWith(id) }?.forEach { it.delete() }
    }

    fun renameProject(id: String, name: String) = scope.launch(Dispatchers.IO) {
        db.projects().get(id)?.let { db.projects().upsert(it.copy(name = name, updatedAt = System.currentTimeMillis())) }
        _open.value?.takeIf { it.entity.id == id }?.let { _open.value = it.copy(entity = it.entity.copy(name = name)) }
    }

    fun duplicateProject(id: String) = scope.launch(Dispatchers.IO) {
        db.projects().get(id)?.let {
            val nid = "p_" + UUID.randomUUID().toString().take(8)
            db.projects().upsert(it.copy(id = nid, name = it.name + " copy", createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
        }
    }

    fun toggleFavorite(id: String) = scope.launch(Dispatchers.IO) {
        db.projects().get(id)?.let { db.projects().upsert(it.copy(favorite = !it.favorite)) }
    }

    fun toggleAssetFavorite(assetId: String, fav: Boolean) = scope.launch(Dispatchers.IO) {
        if (fav) db.projects().addFavorite(FavoriteAsset(assetId, System.currentTimeMillis())) else db.projects().removeFavorite(assetId)
    }

    // ------------------------------------------------------------------ editing
    fun edit(label: String, f: (EditPlan) -> EditPlan) {
        val cur = _open.value ?: return
        val next = try { f(cur.plan) } catch (t: Throwable) { return }
        if (next == cur.plan) return
        history.record(cur.plan, label)
        _open.value = cur.copy(plan = next, canUndo = history.canUndo, canRedo = history.canRedo, lastChange = label)
        scheduleSave()
    }

    fun addMedia(uri: Uri, asImage: Boolean, afterId: String?) = scope.launch {
        val cur = _open.value ?: return@launch
        val key = "m" + (cur.media.size + 1 + (System.currentTimeMillis() % 1000))
        val kept = withContext(Dispatchers.IO) { keepAccess(uri, cur.entity.id, cur.media.size + 1) }
        val dur = if (asImage) 3000L else withContext(Dispatchers.IO) { VideoAnalyzer.info(context, Uri.parse(kept)).durationMs }
        val media = cur.media + (key to kept)
        _open.value = cur.copy(media = media)
        edit(if (asImage) "Add photo" else "Merge clip") {
            PlanOps.append(it, PlanItem(PlanOps.newId("v"), assetId = "media:$key", srcInMs = 0, srcOutMs = dur, startMs = 0, endMs = dur), afterId)
        }
    }

    // ------------------------------------------------------------------ Google Drive backup
    val account = com.toonmaker.studio.engine.cloud.GoogleAccount(context)
    private val drive = com.toonmaker.studio.engine.cloud.DriveBackup(context)
    private val cloudPrefs = context.getSharedPreferences("cloud", Context.MODE_PRIVATE)
    data class CloudPrefs(val autoBackup: Boolean, val includeVideos: Boolean, val lastBackup: Long)
    val cloud = MutableStateFlow(CloudPrefs(cloudPrefs.getBoolean("auto", true), cloudPrefs.getBoolean("videos", false), cloudPrefs.getLong("last", 0)))
    /** null when idle; else progress 0..1 and a label, or a finished message. */
    data class CloudJob(val progress: Float, val label: String, val done: Boolean = false, val error: String? = null)
    val cloudJob = MutableStateFlow<CloudJob?>(null)
    private var autoBackupJob: Job? = null

    fun setCloudPrefs(auto: Boolean = cloud.value.autoBackup, videos: Boolean = cloud.value.includeVideos) {
        cloudPrefs.edit().putBoolean("auto", auto).putBoolean("videos", videos).apply()
        cloud.value = cloud.value.copy(autoBackup = auto, includeVideos = videos)
    }

    /** Backs up all projects (or only [onlyId]). Silent runs never show errors. */
    fun backupNow(token: String? = null, onlyId: String? = null, silent: Boolean = false) = scope.launch {
        if (account.profile.value == null) return@launch
        if (!silent) cloudJob.value = CloudJob(0f, "Connecting to Google")
        try {
            val t = token ?: account.silentToken() ?: throw IllegalStateException("Sign in with Google again to back up")
            saveNow()
            val all = withContext(Dispatchers.IO) { db.projects().all() }.filter { onlyId == null || it.id == onlyId }
            val r = drive.backup(t, all, cloud.value.includeVideos) { p, l -> if (!silent) cloudJob.value = CloudJob(p, l) }
            val now = System.currentTimeMillis()
            cloudPrefs.edit().putLong("last", now).apply()
            cloud.value = cloud.value.copy(lastBackup = now)
            if (!silent) cloudJob.value = CloudJob(1f, "Backed up ${r.projects} project${if (r.projects == 1) "" else "s"}" +
                (if (r.videos > 0) " and ${r.videos} video${if (r.videos == 1) "" else "s"}" else ""), done = true)
        } catch (t: Throwable) {
            android.util.Log.w("ToonMaker", "backup failed", t)
            if (!silent) cloudJob.value = CloudJob(0f, "", error = t.message ?: "Backup failed")
        }
    }

    /** Restores projects from Drive; keeps whichever copy of a project was changed last. */
    fun restoreFromDrive(token: String? = null) = scope.launch {
        cloudJob.value = CloudJob(0f, "Connecting to Google")
        try {
            val t = token ?: account.silentToken() ?: throw IllegalStateException("Sign in with Google again to restore")
            val got = drive.restore(t) { p, l -> cloudJob.value = CloudJob(p, l) }
            var n = 0
            withContext(Dispatchers.IO) {
                for (p in got) {
                    val local = db.projects().get(p.id)
                    if (local == null || local.updatedAt < p.updatedAt) { db.projects().upsert(p); n++ }
                }
            }
            cloudJob.value = CloudJob(1f, if (n == 0) "Everything is already up to date" else "Restored $n project${if (n == 1) "" else "s"}", done = true)
        } catch (t: Throwable) {
            cloudJob.value = CloudJob(0f, "", error = t.message ?: "Restore failed")
        }
    }

    private fun scheduleAutoBackup(projectId: String) {
        if (account.profile.value == null || !cloud.value.autoBackup) return
        autoBackupJob?.cancel()
        autoBackupJob = scope.launch { delay(60_000); backupNow(onlyId = projectId, silent = true) }
    }

    // ------------------------------------------------------------------ clip tools
    data class ClipJob(val title: String, val itemId: String, val progress: Float = 0f, val label: String = "Starting",
                       val error: String? = null, val done: Boolean = false)
    val clipJob = MutableStateFlow<ClipJob?>(null)
    private var clipJobHandle: Job? = null

    /** Runs a frame/audio tool on one video clip and swaps the clip for the processed file. */
    fun runClipTool(itemId: String, tool: com.toonmaker.studio.engine.process.ClipTool) {
        val cur = _open.value ?: return
        val item = cur.plan.videoItems.firstOrNull { it.id == itemId } ?: return
        if (item.assetId?.startsWith("image:") == true) { clipJob.value = ClipJob(tool.title, itemId, error = "This works on video clips, not photos."); return }
        clipJobHandle?.cancel()
        clipJob.value = ClipJob(tool.title, itemId)
        clipJobHandle = scope.launch {
            try {
                val uri = com.toonmaker.studio.engine.render.PlanRenderer.uriFor(item, cur.entity.sourceUri, cur.media)
                val end = if (item.srcOut > item.srcIn) item.srcOut else withContext(Dispatchers.IO) { VideoAnalyzer.info(context, uri).durationMs }
                val out = com.toonmaker.studio.engine.process.ClipTools.run(context, tool, uri, item.srcIn, end, File(context.filesDir, "media")) { p, l ->
                    clipJob.value = clipJob.value?.copy(progress = p, label = l)
                }
                val dur = withContext(Dispatchers.IO) { com.toonmaker.studio.engine.render.PlanRenderer.probeDurationUs(context, Uri.fromFile(out)) / 1000 }
                val now = _open.value ?: return@launch
                val key = "fx" + System.currentTimeMillis()
                _open.value = now.copy(media = now.media + (key to Uri.fromFile(out).toString()))
                edit(tool.title) { p ->
                    PlanOps.updateItem(p, com.toonmaker.studio.core.plan.TrackKind.VIDEO, itemId) {
                        it.copy(assetId = "media:$key", srcInMs = 0, srcOutMs = if (dur > 0) dur else end - item.srcIn)
                    }
                }
                clipJob.value = clipJob.value?.copy(progress = 1f, label = "Done", done = true)
            } catch (c: kotlinx.coroutines.CancellationException) {
                clipJob.value = null
                throw c
            } catch (t: Throwable) {
                android.util.Log.w("ToonMaker", "clip tool failed", t)
                clipJob.value = clipJob.value?.copy(error = t.message ?: "Something went wrong")
            }
        }
    }

    fun cancelClipTool() { clipJobHandle?.cancel(); clipJob.value = null }
    fun clearClipJob() { if (clipJob.value?.let { it.done || it.error != null } == true) clipJob.value = null }

    fun undo() {
        val cur = _open.value ?: return
        val (p, l) = history.undo(cur.plan) ?: return
        _open.value = cur.copy(plan = p, canUndo = history.canUndo, canRedo = history.canRedo, lastChange = "Undid: $l")
        scheduleSave()
    }

    fun redo() {
        val cur = _open.value ?: return
        val (p, l) = history.redo(cur.plan) ?: return
        _open.value = cur.copy(plan = p, canUndo = history.canUndo, canRedo = history.canRedo, lastChange = "Redid: $l")
        scheduleSave()
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(400)
            saveNow()
            _open.value?.entity?.id?.let { scheduleAutoBackup(it) }
        }
    }

    suspend fun saveNow() {
        val cur = _open.value ?: return
        val e = cur.entity.copy(
            planJson = cur.plan.toJson(), mediaJson = PlanJson.encodeToString(MEDIA_SER, cur.media),
            analysisJson = cur.analysis?.toJson() ?: cur.entity.analysisJson, updatedAt = System.currentTimeMillis(),
        )
        withContext(Dispatchers.IO) { db.projects().upsert(e) }
        _open.value = _open.value?.copy(entity = e)
    }

    fun setLastExport(uri: String) = scope.launch {
        val cur = _open.value ?: return@launch
        _open.value = cur.copy(entity = cur.entity.copy(lastExportUri = uri))
        saveNow()
    }

    // ------------------------------------------------------------------ AI
    suspend fun ensureAnalysis(): AnalysisIndex? {
        val cur = _open.value ?: return null
        cur.analysis?.let { return it }
        val idx = withContext(Dispatchers.Default) {
            VideoAnalyzer.analyze(context, Uri.parse(cur.entity.sourceUri), cur.plan.source.mediaId) { p, label ->
                aiProgress.value = (p * 0.8f) to label
                updateSteps(label)
            }
        }
        _open.value = _open.value?.copy(analysis = idx)
        saveNow()
        return idx
    }

    /**
     * Transcribes the project's video once (English, on-device Whisper) and caches the result in
     * the analysis. Returns the phrases, or throws [Transcriber.Unavailable] with a friendly reason.
     */
    suspend fun ensureTranscript(onProgress: (Float, String) -> Unit = { _, _ -> }): List<com.toonmaker.studio.ai.director.TranscriptSegment> {
        val analysis = ensureAnalysis() ?: return emptyList()
        if (analysis.transcript.isNotEmpty()) return analysis.transcript
        val cur = _open.value ?: return emptyList()
        val T = com.toonmaker.studio.engine.speech.Transcriber
        listenProgress.value = 0f to "Reading audio"
        try {
            val words = T.transcribe(context, speech, Uri.parse(cur.entity.sourceUri)) { p, l ->
                listenProgress.value = p to l
                onProgress(p, l)
            }
            val phrases = T.phrases(words)
            val updated = analysis.copy(
                transcript = phrases, language = "en",
                speechRatio = T.speechRatio(words, analysis.durationMs),
            )
            _open.value = _open.value?.copy(analysis = updated)
            saveNow()
            return phrases
        } finally {
            listenProgress.value = null
        }
    }

    private val stepNames = listOf("Reading video", "Detecting scenes", "Reading audio", "Finding highlights", "Directing the edit", "Preparing edit plan")
    private fun updateSteps(current: String) {
        val idx = stepNames.indexOf(current).let { if (it < 0) stepNames.size else it }
        aiSteps.value = stepNames.mapIndexed { i, s -> s to (i < idx) }
    }

    /** Runs analysis (cached) + the director + the compiler and stores the result as a draft. */
    suspend fun runDirector(prompt: String, revise: Boolean): AiDraft? {
        aiError.value = null
        aiProgress.value = 0f to "Reading video"
        updateSteps("Reading video")
        val cur = _open.value ?: return null
        val s = settings.state.value
        return try {
            val analysis = ensureAnalysis() ?: return null
            aiProgress.value = 0.6f to "Directing the edit"
            updateSteps("Directing the edit")
            val revisePlan = if (revise) cur.plan.takeIf { it.intents.isNotEmpty() } else null
            llmDirector.progress = { p -> aiProgress.value = (0.6f + 0.25f * p) to "AI director is deciding" }
            val request = DirectorRequest(
                prompt = prompt, analysis = analysis,
                currentPlan = revisePlan,
                currentDecision = revisePlan?.let { pl -> lastDecisions[cur.entity.id] ?: DirectorDecision(
                    understanding = "Current edit", style = "energetic",
                    output = com.toonmaker.studio.ai.director.DecisionOutput(pl.output.aspect, pl.output.targetDurationMs ?: 30_000, pl.output.preset ?: "custom"),
                    intents = pl.intents, notes = "") },
                preferredAspect = pendingAspect ?: cur.plan.output.aspect,
                preferredDurationMs = s.defaultDurationSec * 1000L,
                template = pendingTemplate,
            )
            val decision = director.direct(request)
            // Captions asked for and the speech model is installed: listen to the video first.
            var used = analysis
            if (decision.intents.any { it.type == "auto_captions" } && analysis.transcript.isEmpty() && speech.isInstalled()) {
                runCatching {
                    ensureTranscript { p, _ -> aiProgress.value = (0.85f + 0.1f * p) to "Listening to speech" }
                }.onFailure { android.util.Log.w("ToonMaker", "captions skipped", it) }
                used = _open.value?.analysis ?: analysis
            }
            val finalDecision = if (used.transcript.isNotEmpty() && decision.notes.contains(com.toonmaker.studio.ai.director.CAPTIONS_PENDING_NOTE))
                decision.copy(notes = decision.notes.replace(com.toonmaker.studio.ai.director.CAPTIONS_PENDING_NOTE, "Captions made from the speech").trim()) else decision
            aiProgress.value = 0.95f to "Preparing edit plan"
            updateSteps("Preparing edit plan")
            val (compiled, report) = withContext(Dispatchers.Default) { PlanCompiler.compile(finalDecision, used, cur.entity.id) }
            val merged = PlanOps.mergeAi(cur.plan, compiled)
            val d = AiDraft(prompt, finalDecision, merged, report, director.lastUsed, cur.plan)
            _draft.value = d
            aiProgress.value = 1f to "Done"
            aiSteps.value = stepNames.map { it to true }
            d
        } catch (t: Throwable) {
            aiError.value = t.message ?: t.javaClass.simpleName
            null
        }
    }

    fun setDraft(d: AiDraft?) { _draft.value = d }

    /** Toggling an item on the plan screen recompiles with or without that intent. */
    fun toggleDraftIntent(type: String, enabled: Boolean) {
        val d = _draft.value ?: return
        val a = _open.value?.analysis ?: return
        val types = d.decision.intents.map { it.type }.toMutableSet()
        if (enabled) types += type else types -= type
        val dec = d.original.copy(intents = d.original.intents.filter { it.type in types })
        val (p, r) = PlanCompiler.compile(dec, a, d.plan.projectId)
        _draft.value = d.copy(decision = dec, plan = PlanOps.mergeAi(d.before, p), report = r)
    }

    fun applyDraft() {
        val d = _draft.value ?: return
        _open.value?.entity?.id?.let { lastDecisions[it] = d.decision }
        edit("AI edit: ${d.prompt.take(40)}") { d.plan }
        _draft.value = null
    }

    // ------------------------------------------------------------------ helpers
    fun frameAt(uri: String, ms: Long, size: Int = 512): Bitmap? = try {
        val r = MediaMetadataRetriever()
        r.setDataSource(context, Uri.parse(uri))
        val b = r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, size, size)
        r.release(); b
    } catch (_: Throwable) { null }

    /** Saves the current frame as a PNG and returns its path (freeze frame). */
    suspend fun saveFrame(uri: String, ms: Long): String? = withContext(Dispatchers.IO) {
        val b = frameAt(uri, ms, 1920) ?: return@withContext null
        val f = File(context.filesDir, "frames/frame_${System.currentTimeMillis()}.png")
        f.parentFile?.mkdirs()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        f.absolutePath
    }

    companion object {
        val MEDIA_SER = MapSerializer(String.serializer(), String.serializer())
    }
}
