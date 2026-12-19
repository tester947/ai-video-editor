package com.toonmaker.studio.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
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
import com.toonmaker.llm.LlamaNative
import com.toonmaker.studio.ai.director.DirectorModelStore
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.launch

/** Download / status card for the on-device AI director model (Qwen3.5-0.8B + ToonMaker LoRA). */
@Composable
fun DirectorModelCard(modifier: Modifier = Modifier, showDelete: Boolean = false) {
    val studio = LocalStudio.current
    val st by studio.directorModel.state.collectAsState()
    val mb = DirectorModelStore.TOTAL_MB
    val supported = LlamaNative.loaded
    Card(modifier.fillMaxWidth(), brush = Tm.GradientSoft) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when {
                    !supported -> Icons.Filled.ErrorOutline
                    st is DirectorModelStore.State.Ready -> Icons.Filled.CheckCircle
                    st is DirectorModelStore.State.Failed -> Icons.Filled.ErrorOutline
                    else -> Icons.Filled.AutoAwesome
                },
                null, tint = when { !supported -> Tm.Warning; st is DirectorModelStore.State.Ready -> Tm.Success; st is DirectorModelStore.State.Failed -> Tm.Warning; else -> Tm.Ai },
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("AI Director model", color = Tm.Text, fontWeight = FontWeight.Bold)
                Text(
                    if (!supported) "Needs a 64-bit phone. The built-in director is used instead."
                    else when (val s = st) {
                        DirectorModelStore.State.Missing -> "Free download, $mb MB, one time. Makes its own creative choices like a professional director, offline."
                        is DirectorModelStore.State.Downloading -> "Downloading… ${s.percent}%"
                        DirectorModelStore.State.Ready -> "Installed and in use. Runs on your phone."
                        is DirectorModelStore.State.Failed -> "${s.message}. Check your internet and try again."
                    },
                    color = Tm.Muted, fontSize = 12.sp,
                )
            }
        }
        if (!supported) return@Card
        val s = st
        if (s is DirectorModelStore.State.Downloading) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(progress = { s.percent / 100f }, Modifier.fillMaxWidth(), color = Tm.Ai, trackColor = Tm.Raised)
            Spacer(Modifier.height(4.dp))
            Text("Wi-Fi recommended. You can keep editing while it downloads.", color = Tm.Muted, fontSize = 11.sp)
        }
        if (s is DirectorModelStore.State.Missing || s is DirectorModelStore.State.Failed) {
            Spacer(Modifier.height(10.dp))
            GradientButton(if (s is DirectorModelStore.State.Failed) "Try again" else "Download ($mb MB)", onClick = { studio.scope.launch { studio.directorModel.download() } }, icon = Icons.Filled.CloudDownload)
        }
        if (showDelete && s is DirectorModelStore.State.Ready) {
            Spacer(Modifier.height(10.dp))
            OutlineButton("Remove to free $mb MB", { studio.scope.launch { studio.llmDirector.unload(); studio.directorModel.delete() } })
        }
    }
}
