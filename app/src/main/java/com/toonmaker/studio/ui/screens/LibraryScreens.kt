package com.toonmaker.studio.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.toonmaker.studio.core.plan.EditPlan
import com.toonmaker.studio.core.plan.PlanItem
import com.toonmaker.studio.core.plan.PlanOps
import com.toonmaker.studio.core.plan.TrackKind
import com.toonmaker.studio.engine.audio.SoundPreview
import com.toonmaker.studio.engine.audio.Speech
import com.toonmaker.studio.engine.audio.Synth
import com.toonmaker.studio.engine.audio.VoiceRecorder
import com.toonmaker.studio.engine.audio.Wav
import com.toonmaker.studio.engine.render.Catalog
import com.toonmaker.studio.engine.render.Looks
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.nav.R
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 21. Effects library */
@Composable
fun EffectsScreen() {
    val studio = LocalStudio.current
    var tab by remember { mutableIntStateOf(0) }
    var pick by remember { mutableStateOf<String?>(null) }
    var dur by remember { mutableFloatStateOf(2f) }
    var whole by remember { mutableStateOf(false) }
    val start = studio.playheadMs
    fun item(p: EditPlan, id: String, k: String) = if (whole) PlanItem(id, startMs = 0, endMs = p.durationMs, style = "effect:$k")
        else PlanItem(id, startMs = start, endMs = (start + (dur * 1000).toLong()).coerceAtMost(p.durationMs.coerceAtLeast(start + 300)), style = "effect:$k")
    ToolScreen("Effects", previewPlan = { o -> pick?.let { PlanOps.addItem(o.plan, TrackKind.EFFECT, item(o.plan, "fx_preview", it)) } ?: o.plan },
        onApply = { pick?.let { k -> studio.edit("Effect $k") { PlanOps.addItem(it, TrackKind.EFFECT, item(it, PlanOps.newId("fx"), k)) } } }) { o, _ ->
        val tabs = listOf("All", "Trending", "Funny", "Glow")
        PillTabs(tabs, tab, { tab = it })
        val list = Catalog.EFFECTS.filter { tab == 0 || it.group == tabs[tab] }
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.height(250.dp), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list) { e ->
                Column(Modifier.clip(RoundedCornerShape(12.dp)).border(2.dp, if (pick == e.id) Tm.Ai else Color.Transparent, RoundedCornerShape(12.dp)).clickable { pick = e.id }) {
                    Box(Modifier.fillMaxWidth().height(64.dp).background(Tm.tile(Catalog.EFFECTS.indexOf(e))), contentAlignment = Alignment.Center) { Text(e.icon, fontSize = 28.sp) }
                    Text(e.title, color = Tm.Text, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().background(Tm.Surface).padding(6.dp))
                }
            }
        }
        ToggleRow("Whole video", whole, { whole = it })
        if (!whole) LabeledSlider("Length from playhead", dur, { dur = it }, 0.5f..10f, { "%.1fs".format(it) })
        o.plan.items(TrackKind.EFFECT).filter { it.style?.startsWith("effect:") == true }.forEach { fx ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${fmtTime(fx.start)}–${fmtTime(fx.end)}  ${fx.style!!.removePrefix("effect:")}", color = Tm.Text, modifier = Modifier.weight(1f))
                IconButton(onClick = { studio.edit("Remove effect") { PlanOps.removeItem(it, TrackKind.EFFECT, fx.id) } }) { Icon(Icons.Filled.Delete, "Delete", tint = Tm.Muted) }
            }
        }
    }
}

/** 22. Filters & LUTs */
@Composable
fun FiltersScreen() {
    val studio = LocalStudio.current
    val o0 = studio.open.value ?: return
    val cur = PlanOps.filterOf(o0.plan)
    var tab by remember { mutableIntStateOf(0) }
    var look by remember { mutableStateOf(cur["look"] ?: "natural") }
    var intensity by remember { mutableFloatStateOf(cur["intensity"]?.toFloatOrNull() ?: 0.7f) }
    var b by remember { mutableFloatStateOf(cur["brightness"]?.toFloatOrNull() ?: 0f) }
    var c by remember { mutableFloatStateOf(cur["contrast"]?.toFloatOrNull() ?: 0f) }
    var s by remember { mutableFloatStateOf(cur["saturation"]?.toFloatOrNull() ?: 0f) }
    fun apply(p: EditPlan) = PlanOps.setFilter(p, look, intensity.toDouble(), b.toDouble(), c.toDouble(), s.toDouble())
    var frame by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(Unit) { frame = withContext(Dispatchers.IO) { studio.frameAt(o0.entity.sourceUri, studio.playheadMs.coerceAtLeast(500), 160) } }
    ToolScreen("Filters", previewPlan = { apply(it.plan) }, onApply = { studio.edit("Filter $look") { apply(it) } }) { _, _ ->
        PillTabs(listOf("Filters", "LUTs", "Color"), tab, { tab = it })
        if (tab < 2) {
            val group = if (tab == 0) "Filters" else "LUTs"
            LazyVerticalGrid(GridCells.Fixed(4), Modifier.height(220.dp), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Looks.ALL.filter { it.group == group || (tab == 0 && it.id == "natural") }) { l ->
                    Column(Modifier.clickable { look = l.id }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).border(2.dp, if (look == l.id) Tm.Ai else Color.Transparent, RoundedCornerShape(10.dp))) {
                            val f = frame
                            if (f != null) Image(f.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                                colorFilter = ColorFilter.colorMatrix(ColorMatrix(Looks.toColorMatrix(l.m, l.brightness, l.contrast))))
                            else Box(Modifier.fillMaxSize().background(Tm.tile(Looks.ALL.indexOf(l))))
                        }
                        Text(l.title, color = if (look == l.id) Tm.Ai else Tm.Text, fontSize = 11.sp)
                    }
                }
            }
            LabeledSlider("Intensity", intensity, { intensity = it })
        } else {
            LabeledSlider("Brightness", b, { b = it }, -0.5f..0.5f, { "${(it * 100).toInt()}" })
            LabeledSlider("Contrast", c, { c = it }, -0.5f..0.5f, { "${(it * 100).toInt()}" })
            LabeledSlider("Saturation", s, { s = it }, -1f..1f, { "${(it * 100).toInt()}" })
            OutlineButton("Reset", { b = 0f; c = 0f; s = 0f }, Modifier.padding(16.dp))
        }
    }
}

/** 23. Transitions */
@Composable
fun TransitionsScreen() {
    val studio = LocalStudio.current
    val o0 = studio.open.value ?: return
    var tab by remember { mutableIntStateOf(0) }
    var pick by remember { mutableStateOf(PlanOps.currentTransition(o0.plan)) }
    var dur by remember { mutableFloatStateOf(0.5f) }
    fun apply(p: EditPlan) = PlanOps.setTransitions(p, pick, (dur * 1000).toLong())
    ToolScreen("Transitions", previewPlan = { apply(it.plan) }, onApply = { studio.edit("Transition $pick") { apply(it) } }) { o, ctl ->
        val tabs = listOf("Popular", "3D", "Movement")
        PillTabs(tabs, tab, { tab = it })
        if (o.plan.videoItems.size < 2) {
            SoonBanner("Transitions go between clips. Your video is one clip: split it or merge another clip first.")
            OutlineButton("Split at playhead", { studio.edit("Split") { PlanOps.split(it, ctl.positionMs) } }, Modifier.padding(horizontal = 16.dp), Icons.Filled.ContentCut)
        }
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.height(230.dp), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Catalog.TRANSITIONS.filter { it.group == tabs[tab] || it.id == "cut" }) { t ->
                Column(Modifier.clip(RoundedCornerShape(12.dp)).border(2.dp, if (pick == t.id) Tm.Ai else Color.Transparent, RoundedCornerShape(12.dp)).clickable {
                    pick = t.id
                    o.plan.videoItems.getOrNull(1)?.let { v -> ctl.seek((v.start - 800).coerceAtLeast(0)); ctl.player?.play() }
                }) {
                    Box(Modifier.fillMaxWidth().height(56.dp).background(Tm.tile(Catalog.TRANSITIONS.indexOf(t))), contentAlignment = Alignment.Center) { Text(t.icon, fontSize = 24.sp) }
                    Text(t.title, color = Tm.Text, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().background(Tm.Surface).padding(6.dp))
                }
            }
        }
        LabeledSlider("Duration", dur, { dur = it }, 0.2f..1.5f, { "%.1fs".format(it) })
        Hint("Applies to every cut between clips (${(o.plan.videoItems.size - 1).coerceAtLeast(0)} cuts).")
    }
}

@Composable
private fun FavButton(id: String) {
    val studio = LocalStudio.current
    val favs by studio.favorites.collectAsState(initial = emptyList())
    val fav = favs.any { it.assetId == id }
    IconButton(onClick = { studio.toggleAssetFavorite(id, !fav) }) { Icon(if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, "Favourite", tint = if (fav) Tm.Accent else Tm.Muted) }
}

@Composable
private fun Waveform(seed: Int, color: Color, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val n = 28
        val w = size.width / n
        for (i in 0 until n) {
            val h = (0.25f + 0.75f * (((seed * 31 + i * 17) % 13) / 13f)) * size.height
            drawRoundRect(color, androidx.compose.ui.geometry.Offset(i * w + w * 0.2f, (size.height - h) / 2), androidx.compose.ui.geometry.Size(w * 0.6f, h), androidx.compose.ui.geometry.CornerRadius(3f))
        }
    }
}

/** 24. Sound effects */
@Composable
fun SoundFxScreen() {
    val studio = LocalStudio.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var pick by remember { mutableStateOf<String?>(null) }
    var vol by remember { mutableFloatStateOf(0.8f) }
    val favs by studio.favorites.collectAsState(initial = emptyList())
    val nav = LocalNav.current
    DisposableEffect(Unit) { onDispose { SoundPreview.stop() } }
    val tabs = listOf("Funny", "Cartoon", "Action", "UI", "Favourites")
    Screen("Sound Effects", onBack = { nav.popBackStack() }, bottom = {
        GradientButton("+ Add to Timeline", enabled = pick != null && studio.open.value != null, onClick = {
            val id = pick ?: return@GradientButton
            val start = studio.playheadMs
            val len = (Synth.sfx(id).size * 1000L / 44100).coerceAtLeast(300)
            studio.edit("Add sound $id") { PlanOps.addItem(it, TrackKind.SFX, PlanItem(PlanOps.newId("sfx"), startMs = start, endMs = (start + len).coerceAtMost(it.durationMs), assetId = "sfx:$id", style = "volume=%.2f".format(java.util.Locale.US, vol))) }
            Toast.makeText(ctx, "Added at ${fmtTime(start)}", Toast.LENGTH_SHORT).show()
        })
    }) {
        PillTabs(tabs, tab, { tab = it })
        val list = if (tab == 4) Catalog.SFX.filter { s -> favs.any { it.assetId == "sfx:${s.id}" } } else Catalog.SFX.filter { it.group == tabs[tab] }
        Column(Modifier.weight(1f).verticalScrollCompat()) {
            if (list.isEmpty()) Hint("Tap the heart on a sound to keep it here.")
            list.forEach { s ->
                Row(Modifier.fillMaxWidth().clickable { pick = s.id }.background(if (pick == s.id) Tm.Primary.copy(alpha = 0.2f) else Color.Transparent).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(Tm.Gradient).clickable { pick = s.id; scope.launch { val b = withContext(Dispatchers.Default) { Synth.sfx(s.id) }; SoundPreview.play(b) } }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.PlayArrow, "Play ${s.title}", tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${s.icon}  ${s.title}", color = Tm.Text, fontWeight = FontWeight.SemiBold)
                        Waveform(s.id.hashCode(), Tm.Primary.copy(alpha = 0.7f), Modifier.fillMaxWidth().height(18.dp))
                    }
                    FavButton("sfx:${s.id}")
                }
            }
        }
        LabeledSlider("Volume", vol, { vol = it }, 0.1f..1.5f)
    }
}


/** 25. Background music */
@Composable
fun MusicScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    val o0 = studio.open.value
    val current = o0?.plan?.items(TrackKind.MUSIC)?.firstOrNull()
    var pick by remember { mutableStateOf(current?.assetId ?: "music:upbeat") }
    var vol by remember { mutableFloatStateOf(current?.styleMap()?.get("volume_db")?.toFloatOrNull() ?: -14f) }
    var duck by remember { mutableStateOf(current?.styleMap()?.get("duck") == "1") }
    var playing by remember { mutableStateOf<String?>(null) }
    val device = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) { runCatching { ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }; pick = "file:$u" }
    }
    DisposableEffect(Unit) { onDispose { SoundPreview.stop() } }
    val groups = listOf(
        "Trending" to listOf("upbeat", "hype", "lofi", "funny"), "Happy" to listOf("upbeat", "funny", "corporate"),
        "Cinematic" to listOf("epic", "emotional", "suspense", "romantic"), "Travel" to listOf("lofi", "chill", "devotional", "upbeat"),
    )
    Screen("Music Library", onBack = { nav.popBackStack() }, actions = {
        TextButton(onClick = { device.launch(arrayOf("audio/*")) }) { Icon(Icons.Filled.LibraryMusic, null); Spacer(Modifier.width(4.dp)); Text("My music") }
    }, bottom = {
        if (o0 != null && current != null) TextButton(onClick = { studio.edit("Remove music") { p -> p.items(TrackKind.MUSIC).fold(p) { acc, it -> PlanOps.removeItem(acc, TrackKind.MUSIC, it.id) } }; nav.popBackStack() }) { Text("Remove music", color = Tm.Error) }
        GradientButton("+ Use Music", enabled = o0 != null, onClick = {
            val style = "volume_db=${vol.toInt()};duck=${if (duck) 1 else 0};fade_out_ms=1500"
            studio.edit("Music") { p ->
                val cleared = p.items(TrackKind.MUSIC).fold(p) { acc, it -> PlanOps.removeItem(acc, TrackKind.MUSIC, it.id) }
                PlanOps.addItem(cleared, TrackKind.MUSIC, PlanItem(PlanOps.newId("mus"), startMs = 0, endMs = p.durationMs, assetId = if (pick.startsWith("file:")) pick else pick, style = style))
            }
            nav.popBackStack()
        })
    }) {
        PillTabs(groups.map { it.first }, tab, { tab = it })
        Column(Modifier.weight(1f).verticalScrollCompat()) {
            if (pick.startsWith("file:")) Row(Modifier.fillMaxWidth().background(Tm.Primary.copy(alpha = 0.2f)).padding(16.dp)) { Icon(Icons.Filled.LibraryMusic, null, tint = Tm.Ai); Spacer(Modifier.width(8.dp)); Text("Your song is selected", color = Tm.Text) }
            groups[tab].second.forEach { id ->
                val m = Synth.mood(id)
                val asset = "music:$id"
                Row(Modifier.fillMaxWidth().clickable { pick = asset }.background(if (pick == asset) Tm.Primary.copy(alpha = 0.2f) else Color.Transparent).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(Tm.tile(Synth.MOODS.indexOf(m))).clickable {
                        pick = asset
                        if (playing == id) { SoundPreview.stop(); playing = null } else { playing = id; scope.launch { val b = withContext(Dispatchers.Default) { Synth.music(id, 12f) }; SoundPreview.play(b) } }
                    }, contentAlignment = Alignment.Center) { Icon(if (playing == id) Icons.Filled.Stop else Icons.Filled.PlayArrow, "Preview", tint = Color.White) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.title, color = Tm.Text, fontWeight = FontWeight.SemiBold)
                        Text("${m.bpm} BPM • ${id.replaceFirstChar { it.uppercase() }} • fits any length", color = Tm.Muted, fontSize = 12.sp)
                        Waveform(id.hashCode(), Tm.TrackMusic.copy(alpha = 0.7f), Modifier.fillMaxWidth().height(16.dp))
                    }
                    FavButton(asset)
                }
            }
        }
        LabeledSlider("Music volume", vol, { vol = it }, -30f..-4f, { "${it.toInt()} dB" })
        ToggleRow("Lower under voice-overs", duck, { duck = it })
    }
}

/** 26. Voice tools: record, text to speech, voice effects */
@Composable
fun VoiceScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var recorder by remember { mutableStateOf<VoiceRecorder?>(null) }
    var recFile by remember { mutableStateOf<File?>(null) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var tts by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var fx by remember { mutableStateOf("normal") }
    var muteOriginal by remember { mutableStateOf(studio.open.value?.plan?.videoItems?.all { it.styleMap()["volume"] == "0" } == true) }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) Toast.makeText(ctx, "Microphone permission is needed to record", Toast.LENGTH_SHORT).show() }
    LaunchedEffect(recorder) { while (recorder != null) { elapsed = System.currentTimeMillis() - recorder!!.startedAt; delay(100) } }
    DisposableEffect(Unit) { onDispose { recorder?.stop(); SoundPreview.stop() } }

    fun addVoice(file: File) {
        val len = (Wav.readMono(file).size * 1000L / 44100)
        val start = studio.playheadMs
        studio.edit("Voice-over") { PlanOps.addItem(it, TrackKind.VOICE, PlanItem(PlanOps.newId("vo"), startMs = start, endMs = (start + len).coerceAtMost(it.durationMs), srcInMs = 0, assetId = "file:${file.absolutePath}", style = "fx=$fx;volume=1.0")) }
        Toast.makeText(ctx, "Voice added at ${fmtTime(start)}", Toast.LENGTH_SHORT).show()
    }
    Screen("Voice Tools", onBack = { nav.popBackStack() }) {
        Column(Modifier.weight(1f).verticalScrollCompat()) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Card(Modifier.weight(1f), brush = if (recorder != null) androidx.compose.ui.graphics.Brush.linearGradient(listOf(Tm.Error, Tm.Accent)) else Tm.Gradient, onClick = {
                    if (recorder != null) {
                        recorder!!.stop(); recorder = null
                        recFile?.let { addVoice(it) }
                    } else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        mic.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        studio.open.value?.let { _ ->
                            val f = File(ctx.filesDir, "voice/rec_${System.currentTimeMillis()}.wav")
                            recFile = f
                            recorder = VoiceRecorder(f).also { it.start() }
                        }
                    }
                }) {
                    Icon(if (recorder != null) Icons.Filled.Stop else Icons.Filled.Mic, null, tint = Color.White, modifier = Modifier.size(32.dp))
                    Spacer(Modifier.height(8.dp))
                    Text(if (recorder != null) "Stop  ${fmtTimeFine(elapsed)}" else "Record Voice", color = Color.White, fontWeight = FontWeight.Bold)
                }
                Card(Modifier.weight(1f), brush = Tm.tile(2)) {
                    Icon(Icons.Filled.RecordVoiceOver, null, tint = Color.White, modifier = Modifier.size(32.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("Text to Speech", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
            OutlinedTextField(tts, { tts = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text("Type what the voice should say") }, maxLines = 3)
            OutlineButton(if (busy) "Generating..." else "Generate speech", {
                if (tts.isBlank() || busy) return@OutlineButton
                busy = true
                scope.launch {
                    val f = File(ctx.filesDir, "voice/tts_${System.currentTimeMillis()}.wav")
                    val ok = Speech.synthesize(ctx, tts, f, studio.settings.state.value.captionLanguage)
                    busy = false
                    if (ok && f.length() > 100) addVoice(f) else Toast.makeText(ctx, "No text-to-speech voice is installed on this phone", Toast.LENGTH_LONG).show()
                }
            }, Modifier.padding(16.dp), Icons.Filled.Campaign, enabled = tts.isNotBlank())
            SectionTitle("Voice Effects")
            Hint("Picked effect applies to the next recording or speech, and to the selected voice-over below.")
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.height(200.dp), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), userScrollEnabled = false) {
                items(listOf("normal" to "🙂", "child" to "🧒", "robot" to "🤖", "deep" to "🧔", "funny" to "🤪", "echo" to "🗣️")) { (k, e) ->
                    Column(Modifier.clip(RoundedCornerShape(12.dp)).background(if (fx == k) Tm.Primary else Tm.Surface).clickable { fx = k }.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(e, fontSize = 28.sp); Text(k.replaceFirstChar { it.uppercase() }, color = Tm.Text, fontSize = 12.sp)
                    }
                }
            }
            val voices = studio.open.collectAsState().value?.plan?.items(TrackKind.VOICE).orEmpty().filter { it.assetId != null }
            voices.forEach { v ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${fmtTime(v.start)}  voice • ${v.styleMap()["fx"]}", color = Tm.Text, modifier = Modifier.weight(1f))
                    IconButton(onClick = { scope.launch { val raw = withContext(Dispatchers.IO) { Wav.readMono(File(v.assetId!!.removePrefix("file:"))) }; SoundPreview.play(Synth.voiceFx(raw, v.styleMap()["fx"] ?: "normal")) } }) { Icon(Icons.Filled.PlayArrow, "Play", tint = Tm.Ai) }
                    TextButton(onClick = { studio.edit("Voice effect $fx") { p -> PlanOps.updateItem(p, TrackKind.VOICE, v.id) { it.copy(style = "fx=$fx;volume=1.0") } } }) { Text("Use $fx") }
                    IconButton(onClick = { studio.edit("Delete voice") { PlanOps.removeItem(it, TrackKind.VOICE, v.id) } }) { Icon(Icons.Filled.Delete, "Delete", tint = Tm.Muted) }
                }
            }
            ToggleRow("Mute original video sound", muteOriginal, { m ->
                muteOriginal = m
                studio.edit(if (m) "Mute original" else "Unmute original") { p -> p.videoItems.fold(p) { acc, it -> PlanOps.setStyleKey(acc, it.id, "volume", if (m) "0" else null) } }
            })
        }
    }
}

/** 27. AI tools (advanced) */
@Composable
fun AiToolsScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    var soon by remember { mutableStateOf<String?>(null) }
    val open by studio.open.collectAsState()
    Screen("AI Tools", onBack = { nav.popBackStack() }) {
        Column(Modifier.weight(1f).verticalScrollCompat()) {
            AiToolRow("AI Director chat", "Describe any edit in your words", Icons.Filled.AutoAwesome, 0) { nav.navigate(R.PROMPT) }
            AiToolRow("Video Enhance", "Sharper colours, cleaner, brighter", Icons.Filled.AutoFixHigh, 1) {
                studio.edit("Video enhance") { PlanOps.setFilter(it, "bright_clean", 0.8, 0.05, 0.12, 0.15) }
                Toast.makeText(ctx, "Enhance applied (undo any time)", Toast.LENGTH_SHORT).show()
            }
            AiToolRow("Auto Reframe", "Fit for Shorts / Reels (9:16)", Icons.Filled.CropPortrait, 2) {
                studio.edit("Auto reframe 9:16") { p -> PlanOps.setFrameMode(PlanOps.setAspect(p, "9:16"), false) }
                Toast.makeText(ctx, "Reframed to 9:16", Toast.LENGTH_SHORT).show()
            }
            AiToolRow("Remove Silences", "Cut pauses automatically", Icons.Filled.VolumeOff, 3) { studio.pendingPrompt = "Remove silent parts"; nav.navigate(R.ANALYZE) }
            AiToolRow("Review AI changes", "Keep or undo each change", Icons.Filled.FactCheck, 4) { nav.navigate(R.AI_REVIEW) }
            AiToolRow("Remove Background", "AI cutout", Icons.Filled.PersonRemove, 5, soon = true) { soon = "Remove Background" }
            AiToolRow("Remove Object", "Erase unwanted things", Icons.Filled.CleaningServices, 0, soon = true) { soon = "Remove Object" }
            AiToolRow("Noise Reduction", "Clear audio", Icons.Filled.GraphicEq, 1, soon = true) { soon = "Noise Reduction" }
            if (open == null) Hint("Open a project to use these tools.")
        }
    }
    soon?.let { s ->
        AlertDialog(onDismissRequest = { soon = null }, confirmButton = { TextButton(onClick = { soon = null }) { Text("OK") } },
            title = { Text("$s needs an AI model pack") },
            text = { Text("$s runs on free, open-source on-device models that will be added as an optional download in AI Models. Nothing is uploaded and it will stay free.") })
    }
}

@Composable
private fun AiToolRow(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tile: Int, soon: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Tm.Surface).clickable(onClick = onClick).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconCircle(icon, Tm.tile(tile), 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { Text(title, color = Tm.Text, fontWeight = FontWeight.SemiBold); Text(sub, color = Tm.Muted, fontSize = 12.sp) }
        if (soon) Text("Soon", color = Tm.Warning, fontSize = 12.sp) else Icon(Icons.Filled.ChevronRight, null, tint = Tm.Muted)
    }
}

/** 28. Templates */
@Composable
fun TemplatesScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    var tab by remember { mutableIntStateOf(0) }
    val open by studio.open.collectAsState()
    val all = listOf(
        Triple("vlog", "Vlog Style", "Vlog"), Triple("funny", "Funny", "Shorts"), Triple("travel", "Travel", "Reels"), Triple("food", "Food", "Shorts"),
        Triple("news", "News", "Vlog"), Triple("social", "Social", "Reels"), Triple("intro", "Intro", "Intro"), Triple("reels", "Reels Hype", "Reels"),
        Triple("cinematic", "Cinematic", "Intro"), Triple("birthday", "Birthday", "Shorts"),
    )
    val icons = mapOf("vlog" to "🎒", "funny" to "🤣", "travel" to "✈️", "food" to "🍜", "news" to "📰", "social" to "📱", "intro" to "🎬", "reels" to "⚡", "cinematic" to "🎥", "birthday" to "🎂")
    Screen("Templates", onBack = { nav.popBackStack() }) {
        val tabs = listOf("Shorts", "Vlog", "Reels", "Intro")
        PillTabs(tabs, tab, { tab = it })
        if (open != null) Hint("Tap a template to restyle \"${open!!.entity.name}\" with the AI director.") else Hint("Tap a template, then pick your video.")
        LazyVerticalGrid(GridCells.Fixed(3), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(all.filter { it.third == tabs[tab] }) { (id, title, _) ->
                Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable {
                    if (open != null) { studio.pendingTemplate = id; studio.pendingPrompt = templatePrompt(id); nav.navigate(R.ANALYZE) }
                    else startFlow(studio, nav, "template", id)
                }) {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.75f).background(Tm.tile(all.indexOfFirst { it.first == id })), contentAlignment = Alignment.Center) {
                        Text(icons[id] ?: "✨", fontSize = 40.sp)
                        Text(title.uppercase(), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp))
                    }
                    Text(title, color = Tm.Text, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().background(Tm.Surface).padding(6.dp))
                }
            }
        }
    }
}

@Composable
fun Modifier.verticalScrollCompat(): Modifier = this.verticalScroll(androidx.compose.foundation.rememberScrollState())
