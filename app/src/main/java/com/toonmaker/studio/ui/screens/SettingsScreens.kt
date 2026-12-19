package com.toonmaker.studio.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.theme.Tm
import java.io.File

/** 34. Settings */
@Composable
fun SettingsScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val s by studio.settings.state.collectAsState()
    var cacheMb by remember { mutableStateOf(dirSize(ctx.cacheDir) / 1_048_576.0) }
    Screen("Settings", onBack = { nav.popBackStack() }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SectionTitle("AI editing")
            Text("Edit mode", color = Tm.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("automatic" to "Automatic", "guided" to "Guided (review plan)", "manual" to "Manual").forEach { (k, l) -> Chip(l, s.editMode == k, { studio.settings.update { it.copy(editMode = k) } }) }
            }
            Text("Default size", color = Tm.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("9:16", "16:9", "1:1", "4:5").forEach { a -> Chip(a, s.defaultAspect == a, { studio.settings.update { it.copy(defaultAspect = a) } }) }
            }
            LabeledSlider("Default length", s.defaultDurationSec.toFloat(), { v -> studio.settings.update { it.copy(defaultDurationSec = v.toInt()) } }, 10f..120f, { "${it.toInt()} s" })
            Text("Caption & voice language", color = Tm.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("en" to "English", "hi" to "हिन्दी", "te" to "తెలుగు").forEach { (k, l) -> Chip(l, s.captionLanguage == k, { studio.settings.update { it.copy(captionLanguage = k) } }) }
            }
            SectionTitle("Export")
            ToggleRow("Watermark", s.watermark, { v -> studio.settings.update { it.copy(watermark = v) } })
            ToggleRow("Use H.265 (smaller files)", s.exportHevc, { v -> studio.settings.update { it.copy(exportHevc = v) } }, "Some older phones can't play H.265")
            SectionTitle("App")
            ToggleRow("Auto-save projects", s.autoSave, { v -> studio.settings.update { it.copy(autoSave = v) } })
            MenuRow(Icons.Filled.DeleteSweep, "Clear cache", "%.1f MB of previews and audio".format(cacheMb)) {
                ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                cacheMb = dirSize(ctx.cacheDir) / 1_048_576.0
                Toast.makeText(ctx, "Cache cleared", Toast.LENGTH_SHORT).show()
            }
            MenuRow(Icons.Filled.Replay, "Show onboarding again") { studio.settings.update { it.copy(onboarded = false) }; Toast.makeText(ctx, "Shown on next launch", Toast.LENGTH_SHORT).show() }
            SectionTitle("About")
            Hint("ToonMaker AI Studio ${com.toonmaker.studio.BuildConfig.VERSION_NAME} • free and open source. Built with Jetpack Compose, Media3, Room and Coil (Apache-2.0). All music and sound effects are generated on the device.")
        }
    }
}

private fun dirSize(f: File): Long = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

/** 35. AI models */
@Composable
fun AiModelsScreen() {
    val nav = LocalNav.current
    val studio = LocalStudio.current
    Screen("AI Models", onBack = { nav.popBackStack() }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Hint("All AI runs on your phone with free, open-source models. Nothing is uploaded.")
            Text("AI Director (Qwen3.5-0.8B + ToonMaker director, Apache-2.0)", color = Tm.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
            DirectorModelCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), showDelete = true)
            ModelRow("Backup director (rule-based)", "Built in • always available", "Used when the AI model isn't downloaded, or if it ever fails, so you always get an edit.", installed = true)
            ModelRow("Scene & highlight detection", "Built in", "Finds cuts, motion, loud moments and the best parts.", installed = true)
            ModelRow("Face detection", "Built in (Android)", "Keeps faces in frame for zooms and reframing.", installed = true)
            ModelRow("Silence detection", "Built in", "Finds pauses to cut.", installed = true)
            Text("Speech to text (Whisper base.en, MIT)", color = Tm.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
            SpeechModelCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), showDelete = true)
            ModelRow("Background removal (MediaPipe, Apache-2.0)", "Built in", "Finds the person in each frame and swaps the background.", installed = true)
            Hint("Director in use: ${studio.director.name}")
        }
    }
}

@Composable
private fun ModelRow(title: String, size: String, body: String, installed: Boolean) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Tm.Surface).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (installed) Icons.Filled.CheckCircle else Icons.Filled.CloudDownload, null, tint = if (installed) Tm.Success else Tm.Muted)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) { Text(title, color = Tm.Text, fontWeight = FontWeight.SemiBold); Text(size, color = if (installed) Tm.Success else Tm.Warning, fontSize = 12.sp) }
        }
        Spacer(Modifier.height(6.dp))
        Text(body, color = Tm.Muted, fontSize = 12.sp)
    }
}

/** 38. Help & tips */
@Composable
fun HelpScreen() {
    val nav = LocalNav.current
    val faq = listOf(
        "How do I make an AI edit?" to "Tap AI Edit on Home, pick a video, choose a size, then type what you want, for example \"30-second funny short with captions, emojis and music\". Review the plan, preview before/after, and apply.",
        "Can I change what the AI did?" to "Yes. Ask in chat (\"remove the music\", \"make it 15 seconds\"), open AI changes to undo one change, or edit anything on the timeline. Your manual edits are locked so the AI won't overwrite them.",
        "How do I add captions?" to "Text → Captions → Auto: download the free English speech model once (57 MB), then tap Generate captions. Fix any word in Manual, and pick a look in Style. You can also ask the AI: \"add captions\".",
        "How do I split, trim or delete?" to "Move the timeline so the white line is where you want, then tap the scissors. Tap a clip to select it for trim, speed, zoom, crop, duplicate, move, mute or delete.",
        "Where are my exports?" to "In your gallery under Movies/ToonMaker (audio in Music/ToonMaker).",
        "Is it really free?" to "Yes. No account, no subscription, no ads. Music and sound effects are generated by the app, so there are no licence costs.",
        "Does it work offline?" to "Yes, everything including the AI director runs on your phone.",
    )
    var openIdx by remember { mutableIntStateOf(0) }
    Screen("Help & Tips", onBack = { nav.popBackStack() }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            faq.forEachIndexed { i, (q, a) ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(Tm.Surface).clickable { openIdx = if (openIdx == i) -1 else i }.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(q, color = Tm.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Icon(if (openIdx == i) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Tm.Muted)
                    }
                    if (openIdx == i) { Spacer(Modifier.height(6.dp)); Text(a, color = Tm.Muted, fontSize = 13.sp) }
                }
            }
        }
    }
}
