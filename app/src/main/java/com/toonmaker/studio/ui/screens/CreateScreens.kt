package com.toonmaker.studio.ui.screens

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.toonmaker.studio.ai.analysis.VideoAnalyzer
import com.toonmaker.studio.core.plan.PlanItem
import com.toonmaker.studio.core.plan.PlanOps
import com.toonmaker.studio.core.plan.TrackKind
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.nav.R
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 7. Project type */
@Composable
fun ProjectTypeScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    var sel by remember { mutableIntStateOf(0) }
    val options = listOf(
        Triple("AI Auto Edit", "Describe it and let the AI director edit", Icons.Filled.AutoAwesome) to "ai",
        Triple("Manual Edit", "Full control on the timeline", Icons.Filled.Edit) to "manual",
        Triple("From Template", "Ready-made styles", Icons.Filled.Dashboard) to "template",
        Triple("AI Short Video", "Long video to a short", Icons.Filled.ContentCut) to "short",
        Triple("Record Screen", "Record your phone screen, then edit", Icons.Filled.ScreenshotMonitor) to "screen",
    )
    Screen("Create Project", onBack = { nav.popBackStack() }, bottom = {
        GradientButton("Continue", onClick = {
            val flow = options[sel].second
            if (flow == "template") nav.navigate(R.TEMPLATES)
            else if (flow == "screen") nav.navigate(R.SCREEN_RECORD)
            else if (studio.pendingImport.value.isNotEmpty()) { studio.pendingFlow = flow; nav.navigate(R.TRIM) }
            else startFlow(studio, nav, flow)
        }, icon = Icons.AutoMirrored.Filled.ArrowForward)
    }) {
        options.forEachIndexed { i, (o, _) ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (sel == i) Tm.Primary.copy(alpha = 0.18f) else Tm.Surface)
                    .border(1.5.dp, if (sel == i) Tm.Primary else Tm.Line, RoundedCornerShape(16.dp))
                    .clickable { sel = i }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconCircle(o.third, Tm.tile(i), 44.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(o.first, color = Tm.Text, fontWeight = FontWeight.Bold)
                    Text(o.second, color = Tm.Muted, fontSize = 12.sp)
                }
                RadioButton(selected = sel == i, onClick = { sel = i }, colors = RadioButtonDefaults.colors(selectedColor = Tm.Ai))
            }
        }
    }
}

private data class DeviceMedia(val uri: Uri, val durationMs: Long, val name: String)

private fun queryMedia(ctx: android.content.Context, kind: Int): List<DeviceMedia> {
    val (collection, durCol) = when (kind) {
        0 -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to MediaStore.Video.Media.DURATION
        1 -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to null
        else -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to MediaStore.Audio.Media.DURATION
    }
    val proj = listOfNotNull(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, durCol).toTypedArray()
    val out = mutableListOf<DeviceMedia>()
    runCatching {
        ctx.contentResolver.query(collection, proj, null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
            while (c.moveToNext() && out.size < 300) {
                val id = c.getLong(0)
                out += DeviceMedia(ContentUris.withAppendedId(collection, id), if (durCol != null) c.getLong(2) else 0L, c.getString(1) ?: "")
            }
        }
    }.onFailure { android.util.Log.w("ToonMaker", "media query failed", it) }
    android.util.Log.i("ToonMaker", "media query kind=$kind found=${out.size}")
    return out
}

/** 8. Import media */
@Composable
fun ImportScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var granted by remember { mutableStateOf(hasMediaPermission(ctx)) }
    var items by remember { mutableStateOf<List<DeviceMedia>>(emptyList()) }
    val selected = remember { mutableStateListOf<Uri>() }
    var audio by remember { mutableStateOf<Uri?>(null) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = hasMediaPermission(ctx) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris -> uris.forEach { if (it !in selected) selected += it } }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u -> if (u != null) audio = u }
    LaunchedEffect(tab, granted) { items = if (granted) withContext(Dispatchers.IO) { queryMedia(ctx, tab) } else emptyList() }
    LaunchedEffect(Unit) { if (!granted) perms.launch(mediaPermissions()) }

    fun proceed() {
        studio.pendingImport.value = selected.toList()
        studio.pendingAudio = audio
        val single = selected.size == 1 && ctx.contentResolver.getType(selected[0])?.startsWith("video/") == true
        nav.navigate(if (single) R.TRIM else R.ASPECT)
    }
    Screen("Import Media", onBack = { nav.popBackStack() }, actions = {
        TextButton(onClick = {
            if (tab == 2) audioPicker.launch("audio/*")
            else picker.launch(PickVisualMediaRequest(if (tab == 0) ActivityResultContracts.PickVisualMedia.VideoOnly else ActivityResultContracts.PickVisualMedia.ImageOnly))
        }) { Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(4.dp)); Text("Browse") }
    }, bottom = {
        val label = buildString { append("Selected: ${selected.size}"); if (audio != null) append(" + music") }
        Text(label, color = Tm.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
        GradientButton("Import", onClick = { proceed() }, enabled = selected.isNotEmpty(), icon = Icons.AutoMirrored.Filled.ArrowForward)
    }) {
        PillTabs(listOf("Video", "Photo", "Audio"), tab, { tab = it })
        if (!granted) {
            Card(Modifier.padding(16.dp).fillMaxWidth(), brush = Tm.GradientSoft) {
                Text("Show your gallery here", color = Tm.Text, fontWeight = FontWeight.Bold)
                Text("Allow access to see your videos in a grid, or tap Browse to pick files without giving access.", color = Tm.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton("Allow access", { perms.launch(mediaPermissions()) })
                    OutlineButton("Browse", {
                        if (tab == 2) audioPicker.launch("audio/*") else picker.launch(PickVisualMediaRequest(if (tab == 0) ActivityResultContracts.PickVisualMedia.VideoOnly else ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                }
            }
        }
        if (tab == 2) {
            Hint("Pick a song to use as background music (optional).")
            LazyColumn(Modifier.weight(1f)) {
                items(items) { m ->
                    Row(Modifier.fillMaxWidth().clickable { audio = if (audio == m.uri) null else m.uri }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconCircle(Icons.Filled.MusicNote, Tm.tile(3), 36.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text(m.name, color = Tm.Text, maxLines = 1); Text(fmtTime(m.durationMs), color = Tm.Muted, fontSize = 12.sp) }
                        if (audio == m.uri) Icon(Icons.Filled.CheckCircle, null, tint = Tm.Ai)
                    }
                }
            }
        } else {
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f), contentPadding = PaddingValues(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val extra = selected.filter { s -> items.none { it.uri == s } && (tab == 0) == (ctx.contentResolver.getType(s)?.startsWith("video/") == true) }
                items(extra.map { DeviceMedia(it, 0, "") } + items, key = { it.uri.toString() }) { m ->
                    val idx = selected.indexOf(m.uri)
                    Box(Modifier.aspectRatio(0.8f).clip(RoundedCornerShape(10.dp)).clickable { if (idx >= 0) selected.remove(m.uri) else selected += m.uri }
                        .border(2.dp, if (idx >= 0) Tm.Ai else Color.Transparent, RoundedCornerShape(10.dp))) {
                        if (tab == 0) MediaThumb(m.uri.toString(), Modifier.fillMaxSize()) else ImageThumb(m.uri.toString(), Modifier.fillMaxSize())
                        if (m.durationMs > 0) Text(fmtTime(m.durationMs), color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 4.dp))
                        if (idx >= 0) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(CircleShape).background(Tm.Ai), contentAlignment = Alignment.Center) {
                            Text("${idx + 1}", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

private fun mediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_AUDIO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun hasMediaPermission(ctx: android.content.Context): Boolean {
    val p = when {
        Build.VERSION.SDK_INT >= 34 -> listOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> listOf(Manifest.permission.READ_MEDIA_VIDEO)
        else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    return p.any { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
}

/** 9. Trim & cut (before the project is created) */
@Composable
fun TrimScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val uris by studio.pendingImport.collectAsState()
    val uri = uris.firstOrNull()?.toString()
    if (uri == null) { LaunchedEffect(Unit) { nav.popBackStack() }; return }
    val ctl = rememberPreview()
    val ctx = LocalContext.current
    var info by remember { mutableStateOf<com.toonmaker.studio.ai.analysis.MediaInfo?>(null) }
    LaunchedEffect(uri) { info = withContext(Dispatchers.IO) { runCatching { VideoAnalyzer.info(ctx, Uri.parse(uri)) }.getOrNull() } }
    val dur = (info?.durationMs ?: ctl.durationMs).coerceAtLeast(1)
    var range by remember(dur) { mutableStateOf(0f..dur.toFloat()) }
    var mode by remember { mutableIntStateOf(0) } // 0 keep selection, 1 delete selection
    Screen("Trim / Cut", onBack = { nav.popBackStack() }, bottom = {
        GradientButton("Apply", onClick = {
            val a = range.start.toLong(); val b = range.endInclusive.toLong()
            if (mode == 0) { studio.pendingTrim = if (a > 0 || b < dur) a to b else null; studio.pendingCut = null }
            else { studio.pendingTrim = null; studio.pendingCut = if (b - a > 200) a to b else null }
            nav.navigate(R.ASPECT)
        }, icon = Icons.Filled.Check)
    }) {
        val aspect = info?.let { it.width.toFloat() / it.height } ?: (16f / 9f)
        SourcePlayer(ctl, uri, Modifier.fillMaxWidth().weight(1f).padding(16.dp), aspect)
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${fmtTime(ctl.positionMs)} / ${fmtTime(dur)}", color = Tm.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("Selected ${fmtTimeFine((range.endInclusive - range.start).toLong())}", color = Tm.Ai, fontSize = 13.sp)
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(56.dp).clip(RoundedCornerShape(10.dp))) {
            Row(Modifier.fillMaxSize()) { repeat(8) { i -> MediaThumb(uri, Modifier.weight(1f).fillMaxHeight(), atMs = dur * i / 8) } }
            // shade the parts that will be removed
            Row(Modifier.fillMaxSize()) {
                val l = range.start / dur; val r = range.endInclusive / dur
                if (mode == 0) {
                    if (l > 0f) Box(Modifier.weight(l).fillMaxHeight().background(Color.Black.copy(alpha = 0.6f)))
                    Box(Modifier.weight((r - l).coerceAtLeast(0.001f)).fillMaxHeight().border(2.dp, Tm.Ai))
                    if (r < 1f) Box(Modifier.weight(1f - r).fillMaxHeight().background(Color.Black.copy(alpha = 0.6f)))
                } else {
                    if (l > 0f) Spacer(Modifier.weight(l))
                    Box(Modifier.weight((r - l).coerceAtLeast(0.001f)).fillMaxHeight().background(Tm.Error.copy(alpha = 0.45f)))
                    if (r < 1f) Spacer(Modifier.weight(1f - r))
                }
            }
        }
        RangeSlider(value = range, onValueChange = { range = it; ctl.seek(if (it.start != range.start) it.start.toLong() else it.endInclusive.toLong()) }, valueRange = 0f..dur.toFloat(),
            modifier = Modifier.padding(horizontal = 16.dp), colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Tm.Ai))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ToolTile(Icons.Filled.ContentCut, "Split here", { val p = ctl.positionMs.toFloat(); range = range.start..p.coerceAtLeast(range.start + 500f) }, Modifier.weight(1f))
            ToolTile(Icons.Filled.Delete, "Delete part", { mode = 1 }, Modifier.weight(1f), selected = mode == 1)
            ToolTile(Icons.Filled.ContentCut, "Keep part", { mode = 0 }, Modifier.weight(1f), selected = mode == 0)
        }
        Hint(if (mode == 0) "Drag the handles to keep only the selected part." else "The red part will be cut out of the video.")
    }
}

/** 10. Aspect ratio — then the project is created. */
@Composable
fun AspectScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by studio.settings.state.collectAsState()
    val uris by studio.pendingImport.collectAsState()
    val open by studio.open.collectAsState()
    val editing = uris.isEmpty() && open != null
    var sel by remember { mutableStateOf(if (editing) open!!.plan.output.aspect else s.defaultAspect) }
    var fit by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val options = listOf(
        Triple("16:9", "YouTube", Icons.Filled.Tv), Triple("9:16", "Shorts", Icons.Filled.StayCurrentPortrait), Triple("1:1", "Post", Icons.Filled.CropSquare),
        Triple("4:5", "Social", Icons.Filled.Crop54), Triple("3:4", "Post", Icons.Filled.CropPortrait), Triple("21:9", "Cinema", Icons.Filled.Theaters),
    )
    val thumb = if (editing) open!!.entity.sourceUri else uris.firstOrNull()?.toString()
    Screen("Aspect Ratio", onBack = { nav.popBackStack() }, bottom = {
        GradientButton(if (busy) "Creating..." else "Apply", enabled = !busy && (editing || uris.isNotEmpty()), onClick = {
            if (editing) {
                studio.edit("Aspect $sel") { PlanOps.setFrameMode(PlanOps.setAspect(it, sel), fit) }
                nav.popBackStack(); return@GradientButton
            }
            busy = true
            scope.launch {
                try {
                    val id = studio.createProject(uris, null, sel, studio.pendingTrim)
                    studio.openProject(id)
                    studio.pendingCut?.let { (a, b) ->
                        studio.edit("Cut part") { p -> val sp = PlanOps.split(PlanOps.split(p, b), a); val mid = sp.videoItems.firstOrNull { it.srcIn == a }; if (mid != null) PlanOps.removeItem(sp, TrackKind.VIDEO, mid.id) else sp }
                    }
                    if (fit) studio.edit("Fit frame") { PlanOps.setFrameMode(it, true) }
                    studio.pendingAudio?.let { au ->
                        runCatching { ctx.contentResolver.takePersistableUriPermission(au, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        studio.edit("Add music") { p -> PlanOps.addItem(p, TrackKind.MUSIC, PlanItem(PlanOps.newId("mus"), startMs = 0, endMs = p.durationMs, assetId = "file:$au", style = "volume_db=-14;duck=0;fade_out_ms=1500")) }
                    }
                    studio.saveNow()
                    studio.pendingImport.value = emptyList(); studio.pendingAudio = null
                    studio.pendingAspect = sel
                    val dest = when (studio.pendingFlow) {
                        "manual" -> R.EDITOR
                        "template" -> { studio.pendingPrompt = templatePrompt(studio.pendingTemplate); R.ANALYZE }
                        "short" -> { studio.pendingPrompt = "Make a ${s.defaultDurationSec}-second $sel short with the best moments, captions, zooms and music"; R.PROMPT }
                        else -> R.PROMPT
                    }
                    nav.navigate(dest) { popUpTo(R.HOME) }
                } catch (t: Throwable) {
                    Toast.makeText(ctx, "Could not open this video: ${t.message}", Toast.LENGTH_LONG).show()
                } finally { busy = false }
            }
        }, icon = Icons.Filled.Check)
    }) {
        val (aw, ah) = sel.split(":").map { it.toFloat() }
        Box(Modifier.fillMaxWidth().weight(1f).padding(24.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.aspectRatio(aw / ah, matchHeightConstraintsFirst = ah > aw).clip(RoundedCornerShape(12.dp)).border(2.dp, Tm.Ai, RoundedCornerShape(12.dp)).background(Color.Black)) {
                MediaThumb(thumb, Modifier.fillMaxSize(), contentScale = if (fit) androidx.compose.ui.layout.ContentScale.Fit else androidx.compose.ui.layout.ContentScale.Crop)
            }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Fill (crop)", !fit, { fit = false }); Chip("Fit (bars)", fit, { fit = true })
        }
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.height(190.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(options) { (r, l, icon) -> ToolTile(icon, "$r $l", { sel = r }, selected = sel == r) }
        }
    }
}

fun templatePrompt(t: String?): String = when (t?.lowercase()) {
    "vlog" -> "Make a 30-second aesthetic vlog with warm colours, smooth crossfades, captions and lofi music"
    "funny" -> "Make it funny: 20 seconds, emojis, pop sound effects, zoom on reactions and funny music"
    "travel" -> "Travel reel: 30 seconds, vibrant colours, whip transitions, upbeat music, no captions"
    "food" -> "Food video: 20 seconds, warm look, zooms on the best moments, ding sounds and chill music"
    "news" -> "News style: 45 seconds, clean subtitles, remove silences, corporate music low"
    "social" -> "Social post 1:1, 15 seconds, vibrant, bold captions, emojis and upbeat music"
    "intro" -> "Intro: 10 seconds, epic music, zoom transitions, cinematic look, bass drop at the start"
    "reels" -> "Instagram reel 9:16, 30 seconds, energetic, captions, whoosh on cuts and hype music"
    "cinematic" -> "Cinematic 16:9 film, 45 seconds, cinematic look, slow crossfades and epic music"
    "birthday" -> "Birthday video: 30 seconds, confetti emojis, applause, upbeat music and warm colours"
    else -> "Make a 30-second short with the best moments, captions and music"
}

@Suppress("unused") private fun iconOf(v: ImageVector) = v
