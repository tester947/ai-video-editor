package com.toonmaker.studio.ai.director

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The on-device AI director model: the stock Qwen3.5-0.8B (Apache-2.0, Q4_K_M GGUF) plus the
 * ToonMaker director LoRA fine-tuned for video editing. Downloaded once (~530 MB), then the
 * director runs fully offline through llama.cpp.
 */
class DirectorModelStore(context: Context) {
    data class ModelFile(val name: String, val url: String, val size: Long, val sha256: String)

    sealed interface State {
        data object Missing : State
        data class Downloading(val percent: Int, val label: String) : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val dir = File(context.filesDir, "models/director").apply { mkdirs() }
    val baseFile get() = File(dir, BASE.name)
    val loraFile get() = File(dir, LORA.name)
    private val _state = MutableStateFlow<State>(if (isInstalled()) State.Ready else State.Missing)
    val state: StateFlow<State> = _state

    fun isInstalled() = FILES.all { File(dir, it.name).let { f -> f.exists() && f.length() == it.size } }

    fun delete() {
        dir.listFiles()?.forEach { it.delete() }
        _state.value = State.Missing
    }

    suspend fun download(): Boolean = withContext(Dispatchers.IO) {
        if (isInstalled()) { _state.value = State.Ready; return@withContext true }
        try {
            val need = FILES.sumOf { f -> val have = File(dir, f.name).takeIf { it.exists() }?.length() ?: (File(dir, f.name + ".part").takeIf { it.exists() }?.length() ?: 0L); f.size - have }
            if (StatFs(dir.path).availableBytes < need + 100L * 1024 * 1024) {
                throw IllegalStateException("Not enough free space (needs about ${need / (1024 * 1024) + 100} MB)")
            }
            val total = FILES.sumOf { it.size }
            var before = 0L
            for (f in FILES) {
                fetch(f) { done -> _state.value = State.Downloading(((before + done) * 100 / total).toInt().coerceIn(0, 100), "Downloading AI director") }
                before += f.size
            }
            _state.value = State.Ready
            true
        } catch (t: Throwable) {
            _state.value = State.Failed(t.message ?: "Download failed")
            false
        }
    }

    private fun fetch(f: ModelFile, progress: (Long) -> Unit) {
        val target = File(dir, f.name)
        if (target.exists() && target.length() == f.size) { progress(f.size); return }
        val part = File(dir, f.name + ".part")
        var url = URL(f.url)
        var conn: HttpURLConnection
        var redirects = 0
        while (true) {
            conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            if (part.exists() && part.length() in 1 until f.size) conn.setRequestProperty("Range", "bytes=${part.length()}-") else part.delete()
            val code = conn.responseCode
            if (code in 300..399 && redirects < 8) {
                url = URL(url, conn.getHeaderField("Location")); redirects++; conn.disconnect(); continue
            }
            if (code == 416) { conn.disconnect(); break } // already complete
            if (code != 200 && code != 206) throw IllegalStateException("Server answered $code")
            if (code == 200) part.delete()
            conn.inputStream.use { input ->
                FileOutputStream(part, true).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var done = part.length()
                    var lastPct = -1L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = done * 1000 / f.size
                        if (pct != lastPct) { lastPct = pct; progress(done) }
                    }
                }
            }
            break
        }
        if (part.length() != f.size || sha256(part) != f.sha256) {
            part.delete()
            throw IllegalStateException("Download was damaged, please try again")
        }
        if (!part.renameTo(target)) throw IllegalStateException("Could not save the model")
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Stock base model, pinned revision (Apache-2.0). */
        val BASE = ModelFile(
            "Qwen3.5-0.8B-Q4_K_M.gguf",
            "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/6ab461498e2023f6e3c1baea90a8f0fe38ab64d0/Qwen3.5-0.8B-Q4_K_M.gguf",
            532_517_120L, "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
        )
        /** ToonMaker director LoRA v0.1 (ai/director in this repo), pinned commit. */
        val LORA = ModelFile(
            "director-lora-f16.gguf",
            "https://raw.githubusercontent.com/tester947/ai-video-editor/92740b15c2b493b5ada616bd61e88b6801065e62/ai/director/models/director-0.8b-v0.1/director-lora-f16.gguf",
            21_671_520L, "9e7c07d2181664202d6098202b1bd2b2bff9c28df0cbff15b58863a0adab6e77",
        )
        val FILES = listOf(BASE, LORA)
        val TOTAL_MB = FILES.sumOf { it.size } / (1024 * 1024)
        const val VERSION = "director-0.8b-v0.1"
    }
}
