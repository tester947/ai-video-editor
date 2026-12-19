package com.toonmaker.studio.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.toonmaker.studio.engine.record.ScreenRecorder
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.nav.R
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.delay

/** Record the phone screen (with the microphone if wanted), then edit the recording. */
@Composable
fun ScreenRecordScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val state by ScreenRecorder.state.collectAsState()
    var mic by remember { mutableStateOf(true) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) {
            ScreenRecorder.start(ctx, r.resultCode, r.data!!, mic)
            (ctx as? Activity)?.moveTaskToBack(true) // get out of the way so the user can record other apps
        }
    }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        mic = mic && ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        consent.launch(ScreenRecorder.consentIntent(ctx))
    }
    fun begin() {
        val need = buildList {
            if (mic && ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isEmpty()) consent.launch(ScreenRecorder.consentIntent(ctx)) else perms.launch(need.toTypedArray())
    }
    Screen("Record Screen", onBack = { nav.popBackStack() }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val s = state) {
                is ScreenRecorder.State.Recording -> {
                    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
                    Card(Modifier.fillMaxWidth(), brush = Tm.GradientSoft) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.FiberManualRecord, null, tint = Tm.Warning)
                            Spacer(Modifier.width(8.dp))
                            Text("Recording ${fmtTime(now - s.startedAt)}", color = Tm.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        }
                        Text(if (s.withMic) "Screen and microphone" else "Screen only", color = Tm.Muted, fontSize = 13.sp)
                        Text("You can also stop from the notification.", color = Tm.Muted, fontSize = 13.sp)
                    }
                    GradientButton("Stop recording", onClick = { ScreenRecorder.stop(ctx) }, icon = Icons.Filled.Stop)
                }
                is ScreenRecorder.State.Saved -> {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Recording saved ✓", color = Tm.Success, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("${fmtTime(s.durationMs)} • in your gallery under Movies/ToonMaker", color = Tm.Muted, fontSize = 13.sp)
                    }
                    MediaThumb(s.uri.toString(), Modifier.fillMaxWidth().height(220.dp))
                    GradientButton("Edit with AI", onClick = {
                        studio.pendingImport.value = listOf(s.uri); studio.pendingFlow = "ai"; studio.pendingAspect = null
                        ScreenRecorder.clear(); nav.navigate(R.TRIM)
                    }, icon = Icons.Filled.AutoAwesome)
                    OutlineButton("Edit manually", {
                        studio.pendingImport.value = listOf(s.uri); studio.pendingFlow = "manual"; studio.pendingAspect = null
                        ScreenRecorder.clear(); nav.navigate(R.TRIM)
                    }, Modifier.fillMaxWidth(), icon = Icons.Filled.Edit)
                    OutlineButton("Record again", { ScreenRecorder.clear() }, Modifier.fillMaxWidth(), icon = Icons.Filled.Refresh)
                }
                else -> {
                    IconCircle(Icons.Filled.ScreenshotMonitor, Tm.tile(2), 72.dp)
                    Text("Record anything on your screen: games, tutorials, app demos.", color = Tm.Text, fontSize = 16.sp)
                    Text("After you tap Start, Android asks for permission, then this app steps aside. Stop from the notification or come back here.", color = Tm.Muted, fontSize = 13.sp)
                    ToggleRow("Record my voice (microphone)", mic, { mic = it })
                    if (s is ScreenRecorder.State.Failed) Text(s.message, color = Tm.Warning, fontSize = 13.sp)
                    GradientButton("Start recording", onClick = { begin() }, icon = Icons.Filled.FiberManualRecord)
                }
            }
        }
    }
}
