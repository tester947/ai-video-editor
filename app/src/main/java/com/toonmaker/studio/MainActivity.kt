package com.toonmaker.studio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.toonmaker.studio.ui.nav.AppNav
import com.toonmaker.studio.ui.theme.ToonTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val studio = (application as ToonMakerApp).studio
        sharedVideo(intent)?.let { studio.pendingImport.value = listOf(it) }
        setContent { ToonTheme { AppNav(studio) } }
    }

    private fun sharedVideo(intent: Intent?): Uri? =
        if (intent?.action == Intent.ACTION_SEND) {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        } else null
}
