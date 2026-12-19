package com.toonmaker.studio.engine.cloud

import android.content.Context
import android.net.Uri
import com.toonmaker.studio.data.ProjectEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Backs projects up to the user's own Google Drive, in the hidden app-data folder.
 * By default only project data (edit plan, captions, settings: a few KB each) is uploaded;
 * with [includeVideos] the video files are uploaded too.
 */
class DriveBackup(private val context: Context) {
    data class Report(val projects: Int, val videos: Int, val bytes: Long)

    private val api = "https://www.googleapis.com/drive/v3"
    private val upload = "https://www.googleapis.com/upload/drive/v3"

    private data class RemoteFile(val id: String, val name: String, val modified: String, val size: Long)

    private fun open(url: String, token: String, method: String = "GET"): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            setRequestProperty("Authorization", "Bearer $token")
            connectTimeout = 20_000; readTimeout = 60_000
        }

    private fun HttpURLConnection.text(): String {
        val code = responseCode
        val s = (if (code in 200..299) inputStream else errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw IllegalStateException(if (code == 401) "Google sign-in expired, sign in again" else "Drive error $code")
        return s
    }

    private fun list(token: String): List<RemoteFile> {
        val out = mutableListOf<RemoteFile>()
        var page: String? = null
        do {
            val q = "spaces=appDataFolder&pageSize=1000&fields=" + URLEncoder.encode("nextPageToken,files(id,name,modifiedTime,size)", "UTF-8") +
                (page?.let { "&pageToken=$it" } ?: "")
            val j = JSONObject(open("$api/files?$q", token).text())
            val arr = j.optJSONArray("files") ?: JSONArray()
            for (i in 0 until arr.length()) arr.getJSONObject(i).let { out += RemoteFile(it.getString("id"), it.getString("name"), it.optString("modifiedTime"), it.optLong("size")) }
            page = j.optString("nextPageToken").ifEmpty { null }
        } while (page != null)
        return out
    }

    /** Creates or replaces [name] in the app-data folder with [length] bytes from [data]. */
    private fun put(token: String, name: String, existingId: String?, mime: String, length: Long, data: () -> InputStream) {
        // resumable upload: works for small JSON and for big videos alike
        val start = if (existingId == null) open("$upload/files?uploadType=resumable", token, "POST") else open("$upload/files/$existingId?uploadType=resumable", token, "PATCH")
        start.doOutput = true
        start.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        start.setRequestProperty("X-Upload-Content-Type", mime)
        start.setRequestProperty("X-Upload-Content-Length", length.toString())
        val meta = JSONObject().put("name", name).apply { if (existingId == null) put("parents", JSONArray().put("appDataFolder")) }
        start.outputStream.use { it.write(meta.toString().toByteArray()) }
        if (start.responseCode !in 200..299) start.text()
        val session = start.getHeaderField("Location") ?: throw IllegalStateException("Drive didn't start the upload")
        val up = (URL(session).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"; doOutput = true
            setFixedLengthStreamingMode(length)
            setRequestProperty("Content-Type", mime)
            connectTimeout = 20_000; readTimeout = 120_000
        }
        data().use { input -> up.outputStream.use { input.copyTo(it, 1 shl 16) } }
        up.text()
    }

    private fun download(token: String, id: String, dest: File) {
        dest.parentFile?.mkdirs()
        val c = open("$api/files/$id?alt=media", token)
        if (c.responseCode !in 200..299) c.text()
        c.inputStream.use { i -> dest.outputStream().use { i.copyTo(it) } }
    }

    suspend fun backup(token: String, projects: List<ProjectEntity>, includeVideos: Boolean, onProgress: (Float, String) -> Unit): Report = withContext(Dispatchers.IO) {
        onProgress(0.02f, "Checking Drive")
        val remote = list(token).associateBy { it.name }
        var bytes = 0L; var videos = 0
        projects.forEachIndexed { i, p ->
            onProgress(0.05f + 0.9f * i / projects.size.coerceAtLeast(1), "Backing up ${p.name}")
            val json = toJson(p).toString().toByteArray()
            put(token, "project_${p.id}.json", remote["project_${p.id}.json"]?.id, "application/json", json.size.toLong()) { json.inputStream() }
            bytes += json.size
            if (includeVideos) {
                val media = listOf("source" to p.sourceUri) + JSONObject(p.mediaJson).let { m -> m.keys().asSequence().map { it to m.getString(it) }.toList() }
                for ((key, uriStr) in media) {
                    val name = "media_${p.id}_$key"
                    val uri = Uri.parse(uriStr)
                    val len = sizeOf(uri) ?: continue
                    if (remote[name]?.size == len) continue // already there
                    put(token, name, remote[name]?.id, "application/octet-stream", len) { openStream(uri) }
                    bytes += len; videos++
                }
            }
        }
        onProgress(1f, "Done")
        Report(projects.size, videos, bytes)
    }

    /** Returns projects found in Drive (videos restored into app storage when they were backed up). */
    suspend fun restore(token: String, onProgress: (Float, String) -> Unit): List<ProjectEntity> = withContext(Dispatchers.IO) {
        onProgress(0.02f, "Checking Drive")
        val remote = list(token)
        val byName = remote.associateBy { it.name }
        val projects = remote.filter { it.name.startsWith("project_") && it.name.endsWith(".json") }
        projects.mapIndexed { i, f ->
            onProgress(0.05f + 0.9f * i / projects.size.coerceAtLeast(1), "Restoring")
            val tmp = File(context.cacheDir, f.name).also { download(token, f.id, it) }
            var p = fromJson(JSONObject(tmp.readText())).also { tmp.delete() }
            // bring back videos that are missing on this phone
            fun local(key: String, uriStr: String): String {
                if (exists(Uri.parse(uriStr))) return uriStr
                val rf = byName["media_${p.id}_$key"] ?: return uriStr
                val dest = File(context.filesDir, "media/${p.id}_restored_$key.mp4")
                if (!dest.exists() || dest.length() != rf.size) download(token, rf.id, dest)
                return Uri.fromFile(dest).toString()
            }
            val media = JSONObject(p.mediaJson)
            val newMedia = JSONObject()
            media.keys().forEach { k -> newMedia.put(k, local(k, media.getString(k))) }
            p = p.copy(sourceUri = local("source", p.sourceUri), mediaJson = newMedia.toString())
            p
        }.also { onProgress(1f, "Done") }
    }

    private fun sizeOf(uri: Uri): Long? = runCatching {
        if (uri.scheme == "file") File(uri.path!!).takeIf { it.exists() }?.length()
        else context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.takeIf { l -> l > 0 } }
    }.getOrNull()

    private fun openStream(uri: Uri): InputStream =
        if (uri.scheme == "file") File(uri.path!!).inputStream() else context.contentResolver.openInputStream(uri)!!

    private fun exists(uri: Uri): Boolean = sizeOf(uri) != null

    companion object {
        fun toJson(p: ProjectEntity): JSONObject = JSONObject()
            .put("version", 1).put("id", p.id).put("name", p.name).put("createdAt", p.createdAt).put("updatedAt", p.updatedAt)
            .put("sourceUri", p.sourceUri).put("durationMs", p.durationMs).put("width", p.width).put("height", p.height)
            .put("planJson", p.planJson).put("mediaJson", p.mediaJson).put("analysisJson", p.analysisJson ?: JSONObject.NULL)
            .put("favorite", p.favorite)

        fun fromJson(j: JSONObject) = ProjectEntity(
            id = j.getString("id"), name = j.getString("name"), createdAt = j.getLong("createdAt"), updatedAt = j.getLong("updatedAt"),
            sourceUri = j.getString("sourceUri"), durationMs = j.getLong("durationMs"), width = j.getInt("width"), height = j.getInt("height"),
            planJson = j.getString("planJson"), mediaJson = j.optString("mediaJson", "{}"),
            analysisJson = if (j.isNull("analysisJson")) null else j.optString("analysisJson"), favorite = j.optBoolean("favorite"),
        )
    }
}
