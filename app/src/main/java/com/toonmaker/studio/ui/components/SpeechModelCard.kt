package com.toonmaker.studio.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toonmaker.studio.engine.speech.SpeechModel
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.launch

/** Download / status card for the free English speech model used by auto captions. */
@Composable
fun SpeechModelCard(modifier: Modifier = Modifier, showDelete: Boolean = false) {
    val studio = LocalStudio.current
    val st by studio.speech.state.collectAsState()
    Card(modifier.fillMaxWidth(), brush = Tm.GradientSoft) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (st) { is SpeechModel.State.Ready -> Icons.Filled.CheckCircle; is SpeechModel.State.Failed -> Icons.Filled.ErrorOutline; else -> Icons.Filled.CloudDownload },
                null, tint = when (st) { is SpeechModel.State.Ready -> Tm.Success; is SpeechModel.State.Failed -> Tm.Warning; else -> Tm.Ai },
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("English speech model", color = Tm.Text, fontWeight = FontWeight.Bold)
                Text(
                    when (val s = st) {
                        SpeechModel.State.Missing -> "Free download, 57 MB, one time. Works offline after that."
                        is SpeechModel.State.Downloading -> "Downloading… ${s.percent}%"
                        SpeechModel.State.Ready -> "Installed. Captions are made on your phone."
                        is SpeechModel.State.Failed -> "${s.message}. Check your internet and try again."
                    },
                    color = Tm.Muted, fontSize = 12.sp,
                )
            }
        }
        val s = st
        if (s is SpeechModel.State.Downloading) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(progress = { s.percent / 100f }, Modifier.fillMaxWidth(), color = Tm.Ai, trackColor = Tm.Raised)
        }
        if (s is SpeechModel.State.Missing || s is SpeechModel.State.Failed) {
            Spacer(Modifier.height(10.dp))
            GradientButton(if (s is SpeechModel.State.Failed) "Try again" else "Download (57 MB)", onClick = { studio.scope.launch { studio.speech.download() } }, icon = Icons.Filled.CloudDownload)
        }
        if (showDelete && s is SpeechModel.State.Ready) {
            Spacer(Modifier.height(10.dp))
            OutlineButton("Remove to free 57 MB", { studio.speech.delete() })
        }
    }
}
