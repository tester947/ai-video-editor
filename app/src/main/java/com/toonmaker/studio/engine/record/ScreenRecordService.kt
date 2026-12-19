package com.toonmaker.studio.engine.record

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.toonmaker.studio.MainActivity
import com.toonmaker.studio.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/** Screen recording state shared between the service and the app's screens. */
object ScreenRecorder {
    sealed interface State {
        data object Idle : State
        data class Recording(val startedAt: Long, val withMic: Boolean) : State
        data class Saved(val uri: Uri, val durationMs: Long) : State
        data class Failed(val message: String) : State
    }
    internal val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    fun consentIntent(context: Context): Intent =
        (context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).createScreenCaptureIntent()

    fun start(context: Context, resultCode: Int, data: Intent, withMic: Boolean) {
        val i = Intent(context, ScreenRecordService::class.java)
            .putExtra("code", resultCode).putExtra("data", data).putExtra("mic", withMic)
        ContextCompat.startForegroundService(context, i)
    }

    fun stop(context: Context) {
        context.startService(Intent(context, ScreenRecordService::class.java).setAction(ScreenRecordService.ACTION_STOP))
    }

    fun clear() { if (_state.value !is State.Recording) _state.value = State.Idle }
}

/**
 * Records the phone screen (and the microphone if allowed) with MediaProjection + MediaRecorder,
 * then saves the video to Movies/ToonMaker so it can be edited.
 */
class ScreenRecordService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var started = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { finish(); return START_NOT_STICKY }
        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra("data", Intent::class.java) else intent?.getParcelableExtra("data")
        val mic = (intent?.getBooleanExtra("mic", false) ?: false) &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (data == null) { fail("Screen recording was not allowed"); return START_NOT_STICKY }
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
            (if (mic && Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, notification(), type) else startForeground(NOTIF_ID, notification())
            begin(code, data, mic)
        } catch (t: Throwable) {
            fail(t.message ?: "Couldn't start recording")
        }
        return START_NOT_STICKY
    }

    private fun begin(code: Int, data: Intent, mic: Boolean) {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("Screen recording was not allowed")
        projection = p
        p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { finish() } }, Handler(Looper.getMainLooper()))
        val dm = resources.displayMetrics
        val scale = min(1f, 1080f / min(dm.widthPixels, dm.heightPixels))
        val w = ((dm.widthPixels * scale).roundToInt() / 2) * 2
        val h = ((dm.heightPixels * scale).roundToInt() / 2) * 2
        val f = File(cacheDir, "screen_${System.currentTimeMillis()}.mp4")
        file = f
        val r = (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()).apply {
            if (mic) setAudioSource(MediaRecorder.AudioSource.MIC)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(f.absolutePath)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setVideoSize(w, h)
            setVideoFrameRate(30)
            setVideoEncodingBitRate(8_000_000)
            if (mic) { setAudioEncoder(MediaRecorder.AudioEncoder.AAC); setAudioEncodingBitRate(128_000); setAudioSamplingRate(44_100) }
            prepare()
        }
        recorder = r
        display = p.createVirtualDisplay("ToonMakerRecord", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)
        r.start()
        started = System.currentTimeMillis()
        ScreenRecorder._state.value = ScreenRecorder.State.Recording(started, mic)
    }

    private fun finish() {
        val r = recorder ?: run { stopSelfClean(); return }
        recorder = null
        val dur = System.currentTimeMillis() - started
        val ok = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        runCatching { display?.release() }; display = null
        runCatching { projection?.stop() }; projection = null
        val f = file
        if (!ok || f == null || !f.exists() || f.length() == 0L) { fail("The recording was too short"); return }
        val uri = runCatching { saveToGallery(f) }.getOrNull()
        f.delete()
        ScreenRecorder._state.value = if (uri != null) ScreenRecorder.State.Saved(uri, dur) else ScreenRecorder.State.Failed("Couldn't save the recording")
        stopSelfClean()
    }

    private fun saveToGallery(f: File): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Screen_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ToonMaker")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
        contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        return uri
    }

    private fun fail(msg: String) {
        runCatching { recorder?.release() }; recorder = null
        runCatching { display?.release() }; display = null
        runCatching { projection?.stop() }; projection = null
        ScreenRecorder._state.value = ScreenRecorder.State.Failed(msg)
        stopSelfClean()
    }

    private fun stopSelfClean() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Screen recording", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, ScreenRecordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_play_glyph)
            .setContentTitle("Recording your screen")
            .setContentText("Tap Stop when you're done")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    override fun onDestroy() {
        if (recorder != null) finish()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.toonmaker.studio.STOP_RECORDING"
        private const val CHANNEL = "screen_record"
        private const val NOTIF_ID = 42
    }
}
