package com.toonmaker.studio.ui.screens

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toonmaker.studio.engine.cloud.GoogleAccount
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.launch

/**
 * Starts Google sign-in (with the Drive app-data permission). Calls [onToken] with an access
 * token once the user has agreed; shows a toast if it fails.
 */
@Composable
fun rememberGoogleSignIn(onToken: (String) -> Unit): () -> Unit {
    val studio = LocalStudio.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val t = if (r.resultCode == Activity.RESULT_OK) studio.account.tokenFrom(r.data) else null
        if (t != null) scope.launch { runCatching { studio.account.completeSignIn(t) }.onSuccess { onToken(t) }.onFailure { Toast.makeText(ctx, it.message, Toast.LENGTH_LONG).show() } }
        else Toast.makeText(ctx, "Sign-in was cancelled", Toast.LENGTH_SHORT).show()
    }
    return {
        scope.launch {
            try {
                when (val step = studio.account.authorize(ctx as? Activity)) {
                    is GoogleAccount.Step.Token -> { studio.account.completeSignIn(step.accessToken); onToken(step.accessToken) }
                    is GoogleAccount.Step.NeedsConsent -> consent.launch(IntentSenderRequest.Builder(step.intent.intentSender).build())
                }
            } catch (t: Throwable) {
                Toast.makeText(ctx, t.message ?: "Google sign-in failed", Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** Google account + Drive backup and restore. */
@Composable
fun BackupScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val profile by studio.account.profile.collectAsState()
    val prefs by studio.cloud.collectAsState()
    val job by studio.cloudJob.collectAsState()
    val signIn = rememberGoogleSignIn { token -> studio.restoreFromDrive(token) }
    DisposableEffect(Unit) { onDispose { if (studio.cloudJob.value?.let { it.done || it.error != null } == true) studio.cloudJob.value = null } }
    Screen("Google Drive Backup", onBack = { nav.popBackStack() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val p = profile
            if (p == null) {
                IconCircle(Icons.Filled.CloudUpload, Tm.tile(1), 72.dp)
                Text("Keep your projects safe in your own Google Drive", color = Tm.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Backups go to a private app folder in your Drive that only ToonMaker can see. Project data is tiny (about 10–50 KB per project), so it fits easily in Google's free 15 GB. Free, no server, no subscription.", color = Tm.Muted, fontSize = 13.sp)
                GradientButton("Sign in with Google", onClick = signIn, icon = Icons.Filled.AccountCircle)
            } else {
                Card(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(Tm.Gradient), contentAlignment = Alignment.Center) {
                            Text((p.name.ifBlank { p.email }).take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.name.ifBlank { "Google account" }, color = Tm.Text, fontWeight = FontWeight.SemiBold)
                            Text(p.email, color = Tm.Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(if (prefs.lastBackup > 0) "Last backup: ${java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(prefs.lastBackup)}" else "Not backed up yet", color = Tm.Muted, fontSize = 12.sp)
                }
                ToggleRow("Back up automatically", prefs.autoBackup, { studio.setCloudPrefs(auto = it) }, sub = "A minute after you change a project")
                ToggleRow("Include video files", prefs.includeVideos, { studio.setCloudPrefs(videos = it) }, sub = "Uses as much Drive space as your videos. Off: only project data (KBs)")
                val j = job
                if (j != null && !j.done && j.error == null) {
                    Card(Modifier.fillMaxWidth()) {
                        Text("${j.label}… ${(j.progress * 100).toInt()}%", color = Tm.Text, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { j.progress }, Modifier.fillMaxWidth(), color = Tm.Ai, trackColor = Tm.Raised)
                    }
                } else {
                    GradientButton("Back up now", onClick = { studio.backupNow() }, icon = Icons.Filled.CloudUpload)
                    OutlineButton("Restore from Drive", { studio.restoreFromDrive() }, Modifier.fillMaxWidth(), icon = Icons.Filled.CloudDownload)
                }
                if (j?.done == true) Text(j.label, color = Tm.Success, fontSize = 13.sp)
                if (j?.error != null) {
                    Text(j.error, color = Tm.Warning, fontSize = 13.sp)
                    if ("again" in j.error) OutlineButton("Sign in again", signIn, Modifier.fillMaxWidth(), icon = Icons.Filled.AccountCircle)
                }
                Spacer(Modifier.height(8.dp))
                OutlineButton("Sign out", { studio.account.signOut() }, Modifier.fillMaxWidth(), icon = Icons.Filled.Logout)
                Text("Signing out keeps your projects on this phone and in Drive.", color = Tm.Muted, fontSize = 12.sp)
            }
        }
    }
}
