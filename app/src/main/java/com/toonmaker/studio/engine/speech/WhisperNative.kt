package com.toonmaker.studio.engine.speech

/** Thin JNI wrapper over whisper.cpp (MIT). See app/src/main/cpp/whisper_jni.cpp. */
internal object WhisperNative {
    fun interface Progress { fun onProgress(percent: Int) }

    val loaded: Boolean = runCatching { System.loadLibrary("toonmaker_whisper") }.isSuccess

    external fun init(modelPath: String): Long
    external fun free(ctx: Long)
    external fun transcribe(ctx: Long, pcm: FloatArray, threads: Int, language: String, listener: Progress?): String?
    external fun systemInfo(): String
}
