package com.toonmaker.studio.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class AppSettings(
    val onboarded: Boolean = false,
    val userName: String = "Creator",
    val defaultAspect: String = "9:16",
    val defaultDurationSec: Int = 30,
    val editMode: String = "guided", // automatic | guided | manual
    val exportResolution: Int = 1080,
    val exportFps: Int = 30,
    val exportHevc: Boolean = false,
    val watermark: Boolean = true,
    val haptics: Boolean = true,
    val autoSave: Boolean = true,
    val captionLanguage: String = "en",
)

/** Small key-value settings store (SharedPreferences) exposed as a StateFlow. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AppSettings> = _state

    private fun read() = AppSettings(
        onboarded = prefs.getBoolean("onboarded", false),
        userName = prefs.getString("userName", "Creator")!!,
        defaultAspect = prefs.getString("defaultAspect", "9:16")!!,
        defaultDurationSec = prefs.getInt("defaultDurationSec", 30),
        editMode = prefs.getString("editMode", "guided")!!,
        exportResolution = prefs.getInt("exportResolution", 1080),
        exportFps = prefs.getInt("exportFps", 30),
        exportHevc = prefs.getBoolean("exportHevc", false),
        watermark = prefs.getBoolean("watermark", true),
        haptics = prefs.getBoolean("haptics", true),
        autoSave = prefs.getBoolean("autoSave", true),
        captionLanguage = prefs.getString("captionLanguage", "en")!!,
    )

    fun update(block: (AppSettings) -> AppSettings) {
        val s = block(_state.value)
        prefs.edit()
            .putBoolean("onboarded", s.onboarded)
            .putString("userName", s.userName)
            .putString("defaultAspect", s.defaultAspect)
            .putInt("defaultDurationSec", s.defaultDurationSec)
            .putString("editMode", s.editMode)
            .putInt("exportResolution", s.exportResolution)
            .putInt("exportFps", s.exportFps)
            .putBoolean("exportHevc", s.exportHevc)
            .putBoolean("watermark", s.watermark)
            .putBoolean("haptics", s.haptics)
            .putBoolean("autoSave", s.autoSave)
            .putString("captionLanguage", s.captionLanguage)
            .apply()
        _state.value = s
    }
}
