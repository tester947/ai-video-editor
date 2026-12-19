package com.toonmaker.studio.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toonmaker.studio.core.plan.PlanItem
import com.toonmaker.studio.core.plan.PlanOps
import com.toonmaker.studio.core.plan.TrackKind
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.nav.R
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.launch

private data class Sel(val kind: String, val id: String)

private fun trackColor(kind: String) = when (kind) {
    TrackKind.VIDEO -> Tm.TrackVideo; TrackKind.CAPTION, TrackKind.TEXT -> Tm.TrackText; TrackKind.STICKER -> Tm.TrackSticker
    TrackKind.SFX -> Tm.TrackSfx; TrackKind.MUSIC -> Tm.TrackMusic; TrackKind.VOICE -> Tm.TrackVoice; else -> Tm.TrackFx
}

private fun trackIcon(kind: String) = when (kind) {
    TrackKind.CAPTION -> Icons.Filled.ClosedCaption; TrackKind.TEXT -> Icons.Filled.TextFields; TrackKind.STICKER -> Icons.Filled.EmojiEmotions
    TrackKind.SFX -> Icons.Filled.GraphicEq; TrackKind.MUSIC -> Icons.Filled.MusicNote; TrackKind.VOICE -> Icons.Filled.Mic; else -> Icons.Filled.AutoFixHigh
}

private fun itemLabel(kind: String, it: PlanItem): String = when (kind) {
    TrackKind.MUSIC -> it.assetId?.substringAfter("music:")?.let { a -> if (a.startsWith("file:")) "Your song" else a.replaceFirstChar { c -> c.uppercase() } } ?: "Music"
    TrackKind.SFX -> it.assetId?.removePrefix("sfx:")?.replace('_', ' ') ?: "Sound"
    TrackKind.VOICE -> if (it.assetId == null) "Voice enhance" else "Voice ${it.styleMap()["fx"] ?: ""}"
    TrackKind.EFFECT -> (it.style ?: "").substringBefore(';').substringAfter(':').replace('_', ' ')
    else -> it.text ?: it.assetId ?: kind
}

/** 15. Main editor (timeline) */
@Composable
fun EditorScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val open by studio.open.collectAsState()
    val settings by studio.settings.state.collectAsState()
    val o = open ?: run { LaunchedEffect(Unit) { nav.popBackStack() }; return }
    val plan = o.plan
    val ctl = rememberPreview()
    var sel by remember { mutableStateOf<Sel?>(null) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var full by remember { mutableStateOf(false) }
    var pxPerSec by remember { mutableFloatStateOf(56f) }
    LaunchedEffect(ctl.positionMs) { studio.playheadMs = ctl.positionMs }
    LaunchedEffect(sel) { studio.selectedClipId = sel?.takeIf { it.kind == TrackKind.VIDEO }?.id }
    LaunchedEffect(o.lastChange) { o.lastChange?.let { if (it.startsWith("Undid") || it.startsWith("Redid")) Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() } }
    DisposableEffect(Unit) { onDispose { scope.launch { studio.saveNow() } } }

    Column(Modifier.fillMaxSize().background(Tm.Bg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack(R.HOME, false).let { if (!it) nav.navigate(R.HOME) } }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Tm.Text) }
            Text(o.entity.name, color = Tm.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(onClick = { studio.undo() }, enabled = o.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo", tint = if (o.canUndo) Tm.Text else Tm.Line) }
            IconButton(onClick = { studio.redo() }, enabled = o.canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo", tint = if (o.canRedo) Tm.Text else Tm.Line) }
            Row(Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(Tm.Gradient).clickable { studio.exportAudioOnly = false; nav.navigate(R.EXPORT) }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${settings.exportResolution}p", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Icon(Icons.AutoMirrored.Filled.ArrowForward, "Export", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
        PlanPlayer(ctl, plan, o.entity.sourceUri, o.media, Modifier.fillMaxWidth().weight(if (full) 1f else 0.9f).padding(horizontal = 12.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${fmtTime(ctl.positionMs)} / ${fmtTime(plan.durationMs)}", color = Tm.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = { ctl.seek((ctl.positionMs - 3000).coerceAtLeast(0)) }) { Icon(Icons.Filled.Replay, "Back 3 s", tint = Tm.Text) }
            IconButton(onClick = { ctl.toggle() }) { Icon(if (ctl.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play", tint = Tm.Text, modifier = Modifier.size(32.dp)) }
            IconButton(onClick = { studio.edit("Split") { PlanOps.split(it, ctl.positionMs) } }) { Icon(Icons.Filled.ContentCut, "Split at playhead", tint = Tm.Text) }
            IconButton(onClick = { full = !full }) { Icon(if (full) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, "Full screen", tint = Tm.Text) }
        }
        if (!full) {
            Timeline(plan, ctl, pxPerSec, sel, { sel = it }, Modifier.fillMaxWidth().weight(0.75f))
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Zoom", color = Tm.Muted, fontSize = 11.sp)
                IconButton(onClick = { pxPerSec = (pxPerSec / 1.5f).coerceAtLeast(8f) }) { Icon(Icons.Filled.ZoomOut, "Zoom timeline out", tint = Tm.Muted) }
                IconButton(onClick = { pxPerSec = (pxPerSec * 1.5f).coerceAtMost(400f) }) { Icon(Icons.Filled.ZoomIn, "Zoom timeline in", tint = Tm.Muted) }
                Spacer(Modifier.weight(1f))
                if (plan.intents.isNotEmpty()) AiBadge("${plan.intents.size} AI changes")
            }
            val s = sel
            if (s != null) SelectionBar(s, plan, ctl.positionMs, onDone = { sel = null })
            Row(Modifier.fillMaxWidth().background(Tm.Surface).padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                BottomTool(Icons.Filled.ContentCut, "Edit") { nav.navigate(R.TOOLS) }
                BottomTool(Icons.Filled.MusicNote, "Audio") { sheet = "audio" }
                BottomTool(Icons.Filled.TextFields, "Text") { sheet = "text" }
                BottomTool(Icons.Filled.EmojiEmotions, "Stickers") { nav.navigate(R.STICKERS) }
                BottomTool(Icons.Filled.AutoFixHigh, "Effects") { sheet = "effects" }
                BottomTool(Icons.Filled.AutoAwesome, "AI", Tm.Ai) { sheet = "ai" }
            }
        }
    }
    sheet?.let { which -> HubSheet(which) { sheet = null } }
}

@Composable
private fun BottomTool(icon: ImageVector, label: String, tint: Color = Tm.Text, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, label, tint = tint)
        Text(label, color = Tm.Text, fontSize = 11.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HubSheet(which: String, onDismiss: () -> Unit) {
    val nav = LocalNav.current
    val studio = LocalStudio.current
    val entries: List<Triple<String, ImageVector, () -> Unit>> = when (which) {
        "audio" -> listOf(
            Triple("Music", Icons.Filled.MusicNote) { nav.navigate(R.MUSIC) }, Triple("Sound FX", Icons.Filled.GraphicEq) { nav.navigate(R.SFX) },
            Triple("Voice", Icons.Filled.Mic) { nav.navigate(R.VOICE) }, Triple("Extract audio", Icons.Filled.AudioFile) { studio.exportAudioOnly = true; nav.navigate(R.EXPORT) },
        )
        "text" -> listOf(Triple("Add text", Icons.Filled.TextFields) { nav.navigate(R.TEXT) }, Triple("Captions", Icons.Filled.ClosedCaption) { nav.navigate(R.CAPTIONS) })
        "effects" -> listOf(
            Triple("Effects", Icons.Filled.AutoFixHigh) { nav.navigate(R.EFFECTS) }, Triple("Filters", Icons.Filled.Tune) { nav.navigate(R.FILTERS) },
            Triple("Transitions", Icons.Filled.SwapHoriz) { nav.navigate(R.TRANSITIONS) }, Triple("Zoom & Motion", Icons.Filled.ZoomIn) { nav.navigate(R.ZOOM) },
        )
        else -> listOf(
            Triple("AI chat edit", Icons.Filled.Chat) { nav.navigate(R.PROMPT) }, Triple("AI tools", Icons.Filled.AutoAwesome) { nav.navigate(R.AI_TOOLS) },
            Triple("AI changes", Icons.Filled.FactCheck) { nav.navigate(R.AI_REVIEW) }, Triple("Templates", Icons.Filled.Dashboard) { nav.navigate(R.TEMPLATES) },
        )
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Tm.Surface) {
        Row(Modifier.fillMaxWidth().padding(16.dp).padding(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            entries.forEach { (label, icon, go) -> ToolTile(icon, label, { onDismiss(); go() }, Modifier.weight(1f), tint = if (which == "ai") Tm.Ai else Tm.Text) }
        }
    }
}

@Composable
private fun Timeline(plan: com.toonmaker.studio.core.plan.EditPlan, ctl: PreviewController, pxPerSec: Float, sel: Sel?, onSelect: (Sel?) -> Unit, modifier: Modifier) {
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    var widthPx by remember { mutableIntStateOf(0) }
    val pxPerMs = with(density) { pxPerSec.dp.toPx() } / 1000f
    val dpPerMs = pxPerSec / 1000f
    val total = plan.durationMs.coerceAtLeast(1)
    // follow playback; seek when the user drags the timeline
    LaunchedEffect(ctl.positionMs, pxPerSec) { if (!scroll.isScrollInProgress) scroll.scrollTo((ctl.positionMs * pxPerMs).toInt()) }
    LaunchedEffect(scroll.value, scroll.isScrollInProgress) {
        if (scroll.isScrollInProgress) { ctl.pause(); ctl.seek((scroll.value / pxPerMs).toLong().coerceIn(0, total)) }
    }
    val half = with(density) { (widthPx / 2).toDp() }
    val kinds = listOf(TrackKind.CAPTION, TrackKind.TEXT, TrackKind.STICKER, TrackKind.EFFECT, TrackKind.VOICE, TrackKind.SFX, TrackKind.MUSIC).filter { plan.items(it).isNotEmpty() }
    Box(modifier.onSizeChanged { widthPx = it.width }.background(Tm.Bg)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.horizontalScroll(scroll)) {
                Spacer(Modifier.width(half))
                Column(Modifier.width((total * dpPerMs).dp)) {
                    // ruler
                    Box(Modifier.fillMaxWidth().height(18.dp)) {
                        val stepMs = when { pxPerSec >= 100 -> 1000L; pxPerSec >= 30 -> 2000L; pxPerSec >= 15 -> 5000L; else -> 10000L }
                        var t = 0L
                        while (t <= total) { Text(fmtTime(t), color = Tm.Muted, fontSize = 9.sp, modifier = Modifier.offset(x = (t * dpPerMs).dp)); t += stepMs }
                    }
                    // video track with thumbnails
                    Box(Modifier.fillMaxWidth().height(56.dp)) {
                        plan.videoItems.forEach { v ->
                            val w = ((v.end - v.start) * dpPerMs).dp
                            val selected = sel?.id == v.id
                            Box(Modifier.offset(x = (v.start * dpPerMs).dp).width(w).fillMaxHeight().padding(horizontal = 1.dp).clip(RoundedCornerShape(8.dp))
                                .border(2.dp, if (selected) Color.White else if (v.isAi) Tm.Ai.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(8.dp))
                                .clickable { onSelect(if (selected) null else Sel(TrackKind.VIDEO, v.id)) }) {
                                val o = LocalStudio.current.open.value
                                val uri = if (o != null) com.toonmaker.studio.engine.render.PlanRenderer.uriFor(v, o.entity.sourceUri, o.media).toString() else null
                                val n = (w.value / 56f).toInt().coerceIn(1, 12)
                                Row(Modifier.fillMaxSize()) {
                                    repeat(n) { k ->
                                        if (v.assetId?.startsWith("image:") == true || v.assetId?.let { a -> o?.media?.get(a.removePrefix("media:"))?.let { m -> m.endsWith(".jpg") || m.contains("image") } } == true) ImageThumb(uri ?: "", Modifier.weight(1f).fillMaxHeight())
                                        else MediaThumb(uri, Modifier.weight(1f).fillMaxHeight(), atMs = v.srcIn + (v.srcOut - v.srcIn) * k / n)
                                    }
                                }
                                val sp = PlanOps.speedOf(v)
                                Row(Modifier.align(Alignment.TopStart).padding(3.dp)) {
                                    if (sp != 1.0) Tag("${sp}x")
                                    if (v.effect("zoom") != null) Tag("🔍")
                                    if (v.isAi) Tag("✦")
                                }
                            }
                        }
                    }
                    kinds.forEach { kind ->
                        Box(Modifier.fillMaxWidth().height(30.dp).padding(top = 3.dp)) {
                            plan.items(kind).forEach { it ->
                                val selected = sel?.id == it.id && sel.kind == kind
                                Row(Modifier.offset(x = (it.start * dpPerMs).dp).width(((it.end - it.start).coerceAtLeast(100) * dpPerMs).dp).fillMaxHeight()
                                    .clip(RoundedCornerShape(6.dp)).background(trackColor(kind).copy(alpha = if (selected) 1f else 0.75f))
                                    .border(1.5.dp, if (selected) Color.White else Color.Transparent, RoundedCornerShape(6.dp))
                                    .clickable { onSelect(if (selected) null else Sel(kind, it.id)) }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(trackIcon(kind), null, tint = Color.White, modifier = Modifier.size(12.dp))
                                    if (it.isAi) Text("✦", color = Tm.Ai, fontSize = 10.sp)
                                    Text(itemLabel(kind, it), color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.width(half))
            }
        }
        // playhead
        Box(Modifier.align(Alignment.TopCenter).width(2.dp).fillMaxHeight().background(Color.White))
    }
}

@Composable
private fun Tag(t: String) { Text(t, color = Color.White, fontSize = 9.sp, modifier = Modifier.padding(end = 2.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 3.dp)) }

@Composable
private fun SelectionBar(s: Sel, plan: com.toonmaker.studio.core.plan.EditPlan, playhead: Long, onDone: () -> Unit) {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val item = plan.items(s.kind).firstOrNull { it.id == s.id } ?: run { LaunchedEffect(s) { onDone() }; return }
    Row(Modifier.fillMaxWidth().background(Tm.Raised).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (item.isAi) { AiBadge(item.reason?.take(28) ?: "AI"); Spacer(Modifier.width(6.dp)) }
        if (s.kind == TrackKind.VIDEO) {
            SelAction(Icons.Filled.ContentCut, "Split") { studio.edit("Split") { PlanOps.split(it, playhead) } }
            SelAction(Icons.Filled.Speed, "Speed") { nav.navigate(R.SPEED) }
            SelAction(Icons.Filled.ZoomIn, "Zoom") { nav.navigate(R.ZOOM) }
            SelAction(Icons.Filled.Crop, "Crop") { nav.navigate(R.CROP) }
            SelAction(Icons.Filled.ContentCopy, "Duplicate") { studio.edit("Duplicate") { PlanOps.duplicate(it, s.id) } }
            SelAction(Icons.Filled.ChevronLeft, "Move left") { studio.edit("Move") { PlanOps.move(it, s.id, -1) } }
            SelAction(Icons.Filled.ChevronRight, "Move right") { studio.edit("Move") { PlanOps.move(it, s.id, 1) } }
            val muted = item.styleMap()["volume"] == "0"
            SelAction(if (muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp, if (muted) "Unmute" else "Mute") { studio.edit(if (muted) "Unmute" else "Mute") { PlanOps.setStyleKey(it, s.id, "volume", if (muted) null else "0") } }
            if (plan.videoItems.size > 1) SelAction(Icons.Filled.Delete, "Delete", Tm.Error) { studio.edit("Delete clip") { PlanOps.removeItem(it, TrackKind.VIDEO, s.id) }; onDone() }
        } else {
            SelAction(Icons.Filled.Edit, "Edit") {
                nav.navigate(when (s.kind) { TrackKind.CAPTION -> R.CAPTIONS; TrackKind.TEXT -> R.TEXT; TrackKind.STICKER -> R.STICKERS; TrackKind.SFX -> R.SFX; TrackKind.MUSIC -> R.MUSIC; TrackKind.VOICE -> R.VOICE; else -> R.EFFECTS })
            }
            SelAction(Icons.Filled.FirstPage, "Start here") { studio.edit("Move item") { p -> PlanOps.updateItem(p, s.kind, s.id) { val d = it.end - it.start; it.copy(startMs = playhead, endMs = (playhead + d).coerceAtMost(p.durationMs)) } } }
            SelAction(Icons.Filled.LastPage, "End here") { studio.edit("Trim item") { p -> PlanOps.updateItem(p, s.kind, s.id) { it.copy(endMs = playhead.coerceAtLeast(it.start + 200)) } } }
            SelAction(Icons.Filled.Delete, "Delete", Tm.Error) { studio.edit("Delete") { PlanOps.removeItem(it, s.kind, s.id) }; onDone() }
        }
        SelAction(Icons.Filled.Close, "Close") { onDone() }
    }
}

@Composable
private fun SelAction(icon: ImageVector, label: String, tint: Color = Tm.Text, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, color = Tm.Muted, fontSize = 10.sp)
    }
}

@Suppress("unused") private val unusedDp: Dp = 0.dp
