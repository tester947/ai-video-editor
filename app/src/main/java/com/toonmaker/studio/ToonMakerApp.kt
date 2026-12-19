package com.toonmaker.studio

import android.app.Application
import com.toonmaker.studio.data.AppDatabase
import com.toonmaker.studio.data.SettingsStore

class ToonMakerApp : Application() {
    lateinit var studio: Studio
        private set

    override fun onCreate() {
        super.onCreate()
        studio = Studio(this, AppDatabase.create(this), SettingsStore(this))
    }
}
