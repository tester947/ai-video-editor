package com.toonmaker.studio.engine.speech

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The English Whisper speech model (base.en, 5-bit, ~57 MB, MIT licence) downloaded once
 * from Hugging Face into app storage. Captions then run fully offline.
 */
class SpeechModel(private val context: Context) {
    sealed interface State {
        data object Missing : State
        data class Downloading(val percent: Int) : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val dir = File(context.filesDir, "models").apply { mkdirs() }
    val file = File(dir, FILE_NAME)
    private val _state = MutableStateFlow<State>(if (isInstalled()) State.Ready else State.Missing)
    val state: StateFlow<State> = _state

    fun isInstalled() = file.exists() && file.length() == SIZE_BYTES

    fun delete() { file.delete(); _state.value = State.Missing }

    /** Downloads with resume support and checks the SHA-256. */
    suspend fun download(): Boolean = withContext(Dispatchers.IO) {
        if (isInstalled()) { _state.value = State.Ready; return@withContext true }
        val part = File(dir, "$FILE_NAME.part")
        try {
            var url = URL(URL_STR)
            var conn: HttpURLConnection
            var redirects = 0
            while (true) {
                conn = url.openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 20_000
                conn.readTimeout = 30_000
                if (part.exists() && part.length() > 0) conn.setRequestProperty("Range", "bytes=${part.length()}-")
                val code = conn.responseCode
                if (code in 300..399 && redirects < 5) {
                    url = URL(url, conn.getHeaderField("Location")); redirects++; conn.disconnect(); continue
                }
                if (code != 200 && code != 206) throw IllegalStateException("Server answered $code")
                if (code == 200) part.delete()
                break
            }
            val total = SIZE_BYTES
            conn.inputStream.use { input ->
                java.io.FileOutputStream(part, true).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var done = part.length()
                    var last = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                        if (pct != last) { last = pct; _state.value = State.Downloading(pct) }
                    }
                }
            }
            if (part.length() != SIZE_BYTES || sha256(part) != SHA256) {
                part.delete()
                throw IllegalStateException("Download was damaged, please try again")
            }
            part.renameTo(file)
            _state.value = State.Ready
            true
        } catch (t: Throwable) {
            _state.value = State.Failed(t.message ?: "Download failed")
            false
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val FILE_NAME = "ggml-base.en-q5_1.bin"
        const val URL_STR = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en-q5_1.bin"
        const val SIZE_BYTES = 59_721_011L
        const val SHA256 = "4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f"
    }
}
