package com.toonmaker.studio.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toonmaker.studio.OpenProject
import com.toonmaker.studio.core.plan.EditPlan
import com.toonmaker.studio.core.plan.PlanItem
import com.toonmaker.studio.core.plan.PlanOps
import com.toonmaker.studio.core.plan.StyleString
import com.toonmaker.studio.core.plan.TrackKind
import com.toonmaker.studio.engine.render.Catalog
import com.toonmaker.studio.engine.render.OverlayPainter
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.nav.R
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.launch

/** Common layout of the editor tools: live preview on top, controls below, Apply at the bottom. */
@Composable
fun ToolScreen(
    title: String,
    previewPlan: (OpenProject) -> EditPlan = { it.plan },
    applyLabel: String? = "Apply",
    onApply: (() -> Unit)? = null,
    previewWeight: Float = 0.8f,
    content: @Composable ColumnScope.(OpenProject, PreviewController) -> Unit,
) {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val open by studio.open.collectAsState()
    val o = open ?: run { LaunchedEffect(Unit) { nav.popBackStack() }; return }
    val ctl = rememberPreview()
    LaunchedEffect(Unit) { ctl.positionMs = studio.playheadMs }
    var seeked by remember { mutableStateOf(false) }
    LaunchedEffect(ctl.loading) { if (!ctl.loading && !seeked) { ctl.seek(studio.playheadMs); seeked = true } }
    Screen(title, onBack = { nav.popBackStack() }, bottom = if (applyLabel != null && onApply != null) ({
        GradientButton(applyLabel, onClick = { onApply(); nav.popBackStack() }, icon = Icons.Filled.Check)
    }) else null) {
        PlanPlayer(ctl, previewPlan(o), o.entity.sourceUri, o.media, Modifier.fillMaxWidth().weight(previewWeight).padding(horizontal = 16.dp))
        Text("${fmtTime(ctl.positionMs)} / ${fmtTime(o.plan.durationMs)}", color = Tm.Muted, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { content(o, ctl) }
    }
}

fun targetClip(studio: com.toonmaker.studio.Studio, plan: EditPlan): PlanItem? =
    plan.videoItems.firstOrNull { it.id == studio.selectedClipId } ?: PlanOps.itemAt(plan, studio.playheadMs)

/** 16. Edit tools (basic) */
@Composable
fun EditToolsScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var soon by remember { mutableStateOf<String?>(null) }
    var trim by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(false) }
    val merge = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) {
            val isImage = ctx.contentResolver.getType(u)?.startsWith("image/") == true
            studio.addMedia(u, isImage, studio.open.value?.let { targetClip(studio, it.plan)?.id })
            Toast.makeText(ctx, if (isImage) "Photo added after the clip" else "Clip merged after the selected clip", Toast.LENGTH_SHORT).show()
        }
    }
    ToolScreen("Edit") { o, ctl ->
        val clip = targetClip(studio, o.plan)
        Hint(if (clip != null) "Editing clip ${o.plan.videoItems.indexOf(clip) + 1} of ${o.plan.videoItems.size} (tap a clip on the timeline to choose)" else "")
        val tools: List<Triple<String, androidx.compose.ui.graphics.vector.ImageVector, () -> Unit>> = listOf(
            Triple("Trim", Icons.Filled.ContentCut) { trim = true },
            Triple("Split", Icons.Filled.CallSplit) { studio.edit("Split") { PlanOps.split(it, ctl.positionMs) }; Toast.makeText(ctx, "Split at ${fmtTime(ctl.positionMs)}", Toast.LENGTH_SHORT).show() },
            Triple("Merge", Icons.Filled.MergeType) { merge.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
            Triple("Crop", Icons.Filled.Crop) { nav.navigate(R.CROP) },
            Triple("Rotate", Icons.Filled.RotateRight) { clip?.let { c -> val r = ((c.styleMap()["rotate"]?.toIntOrNull() ?: 0) + 90) % 360; studio.edit("Rotate") { PlanOps.setStyleKey(it, c.id, "rotate", if (r == 0) null else r.toString()) } } },
            Triple("Flip", Icons.Filled.Flip) { clip?.let { c -> val f = c.styleMap()["flip_h"] == "1"; studio.edit("Flip") { PlanOps.setStyleKey(it, c.id, "flip_h", if (f) null else "1") } } },
            Triple("Speed", Icons.Filled.Speed) { nav.navigate(R.SPEED) },
            Triple("Reverse", Icons.Filled.FastRewind) { soon = "Reverse" },
            Triple("Stabilize", Icons.Filled.Vibration) { soon = "Stabilize" },
            Triple("Frame", Icons.Filled.AspectRatio) { nav.navigate(R.ASPECT) },
            Triple("Freeze", Icons.Filled.AcUnit) {
                val c = clip ?: return@Triple
                scope.launch {
                    val uri = com.toonmaker.studio.engine.render.PlanRenderer.uriFor(c, o.entity.sourceUri, o.media).toString()
                    val local = c.srcIn + ((ctl.positionMs - c.start).coerceAtLeast(0) * PlanOps.speedOf(c)).toLong()
                    val path = studio.saveFrame(uri, local)
                    if (path == null) { Toast.makeText(ctx, "Could not grab this frame", Toast.LENGTH_SHORT).show(); return@launch }
                    studio.edit("Freeze frame") { p ->
                        val s = PlanOps.split(p, ctl.positionMs)
                        val before = PlanOps.itemAt(s, (ctl.positionMs - 1).coerceAtLeast(0))
                        PlanOps.append(s, PlanItem(PlanOps.newId("v"), assetId = "image:$path", startMs = 0, endMs = 2000), before?.id)
                    }
                    Toast.makeText(ctx, "2-second freeze frame added", Toast.LENGTH_SHORT).show()
                }
            },
            Triple("Extract", Icons.Filled.AudioFile) { studio.exportAudioOnly = true; nav.navigate(R.EXPORT) },
            Triple("Volume", Icons.Filled.VolumeUp) { volume = true },
            Triple("Duplicate", Icons.Filled.ContentCopy) { clip?.let { c -> studio.edit("Duplicate") { PlanOps.duplicate(it, c.id) } } },
            Triple("Delete", Icons.Filled.Delete) { clip?.let { c -> if (o.plan.videoItems.size > 1) studio.edit("Delete clip") { PlanOps.removeItem(it, TrackKind.VIDEO, c.id) } else Toast.makeText(ctx, "Can't delete the only clip", Toast.LENGTH_SHORT).show() } },
        )
        LazyVerticalGrid(GridCells.Fixed(4), Modifier.height(330.dp), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), userScrollEnabled = false) {
            items(tools) { (label, icon, go) -> ToolTile(icon, label, go, badge = if (label == "Reverse" || label == "Stabilize") "Soon" else null) }
        }
        if (trim && clip != null) TrimClipDialog(o, clip) { trim = false }
        if (volume && clip != null) VolumeDialog(clip) { volume = false }
    }
    soon?.let { s ->
        AlertDialog(onDismissRequest = { soon = null }, confirmButton = { TextButton(onClick = { soon = null }) { Text("OK") } },
            title = { Text("$s is coming soon") },
            text = { Text("$s needs a frame-by-frame processor that isn't in this first version. Everything else on this screen works now.") })
    }
}

@Composable
private fun TrimClipDialog(o: OpenProject, clip: PlanItem, onDismiss: () -> Unit) {
    val studio = LocalStudio.current
    val ctx = LocalContext.current
    val isImage = clip.assetId?.startsWith("image:") == true
    var srcDur by remember { mutableLongStateOf(clip.srcOut) }
    LaunchedEffect(clip.id) {
        if (!isImage) srcDur = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.toonmaker.studio.ai.analysis.VideoAnalyzer.info(ctx, com.toonmaker.studio.engine.render.PlanRenderer.uriFor(clip, o.entity.sourceUri, o.media)).durationMs }.getOrDefault(clip.srcOut)
        }.coerceAtLeast(clip.srcOut)
    }
    var range by remember(srcDur) { mutableStateOf(clip.srcIn.toFloat()..clip.srcOut.toFloat().coerceAtMost(srcDur.toFloat())) }
    var dur by remember { mutableFloatStateOf(((clip.end - clip.start) / 1000f).coerceIn(0.5f, 10f)) }
    AlertDialog(onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = {
            if (isImage) studio.edit("Photo length") { p -> PlanOps.updateItem(p, TrackKind.VIDEO, clip.id) { it.copy(startMs = 0, endMs = (dur * 1000).toLong()) } }
            else studio.edit("Trim") { PlanOps.trim(it, clip.id, range.start.toLong(), range.endInclusive.toLong()) }
            onDismiss()
        }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text(if (isImage) "Photo duration" else "Trim clip") },
        text = {
            Column {
                if (isImage) LabeledSlider("Duration", dur, { dur = it }, 0.5f..10f, { "%.1fs".format(it) })
                else {
                    Text("${fmtTimeFine(range.start.toLong())} → ${fmtTimeFine(range.endInclusive.toLong())}  (${fmtTimeFine((range.endInclusive - range.start).toLong())})", color = Tm.Ai)
                    RangeSlider(range, { range = it }, valueRange = 0f..srcDur.toFloat().coerceAtLeast(1f), colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Tm.Ai))
                }
            }
        })
}

@Composable
private fun VolumeDialog(clip: PlanItem, onDismiss: () -> Unit) {
    val studio = LocalStudio.current
    var v by remember { mutableFloatStateOf(clip.styleMap()["volume"]?.toFloatOrNull() ?: 1f) }
    AlertDialog(onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { studio.edit("Volume") { PlanOps.setStyleKey(it, clip.id, "volume", if (v == 1f) null else "%.2f".format(java.util.Locale.US, v)) }; onDismiss() }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Clip volume") },
        text = { LabeledSlider("Volume", v, { v = it }, 0f..2f, { "${(it * 100).toInt()}%" }) })
}

/** Crop (from edit tools) */
@Composable
fun CropScreen() {
    val studio = LocalStudio.current
    val o0 = studio.open.value ?: return
    val clip = targetClip(studio, o0.plan) ?: return
    val init = clip.styleMap()["crop"]?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 } ?: listOf(0f, 0f, 1f, 1f)
    var l by remember { mutableFloatStateOf(init[0]) }; var t by remember { mutableFloatStateOf(init[1]) }
    var r by remember { mutableFloatStateOf(init[2]) }; var b by remember { mutableFloatStateOf(init[3]) }
    val value = if (l == 0f && t == 0f && r == 1f && b == 1f) null else "%.3f,%.3f,%.3f,%.3f".format(java.util.Locale.US, l, t, r, b)
    ToolScreen("Crop", previewPlan = { PlanOps.setStyleKey(it.plan, clip.id, "crop", value) }, onApply = { studio.edit("Crop") { PlanOps.setStyleKey(it, clip.id, "crop", value) } }) { _, _ ->
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Reset", onClick = { l = 0f; t = 0f; r = 1f; b = 1f })
            Chip("Center 80%", onClick = { l = 0.1f; t = 0.1f; r = 0.9f; b = 0.9f })
            Chip("Center 60%", onClick = { l = 0.2f; t = 0.2f; r = 0.8f; b = 0.8f })
            Chip("Top half", onClick = { l = 0f; t = 0f; r = 1f; b = 0.5f })
            Chip("Bottom half", onClick = { l = 0f; t = 0.5f; r = 1f; b = 1f })
        }
        LabeledSlider("Left", l, { l = it.coerceAtMost(r - 0.1f) }, 0f..0.9f)
        LabeledSlider("Right", r, { r = it.coerceAtLeast(l + 0.1f) }, 0.1f..1f)
        LabeledSlider("Top", t, { t = it.coerceAtMost(b - 0.1f) }, 0f..0.9f)
        LabeledSlider("Bottom", b, { b = it.coerceAtLeast(t + 0.1f) }, 0.1f..1f)
    }
}

/** Speed (from edit tools / selection) */
@Composable
fun SpeedScreen() {
    val studio = LocalStudio.current
    val o0 = studio.open.value ?: return
    val clip = targetClip(studio, o0.plan) ?: return
    var sp by remember { mutableFloatStateOf(PlanOps.speedOf(clip).toFloat()) }
    var all by remember { mutableStateOf(false) }
    fun apply(p: EditPlan): EditPlan = if (all) p.videoItems.fold(p) { acc, it -> PlanOps.setSpeed(acc, it.id, sp.toDouble()) } else PlanOps.setSpeed(p, clip.id, sp.toDouble())
    ToolScreen("Speed", previewPlan = { apply(it.plan) }, onApply = { studio.edit("Speed ${"%.2f".format(sp)}x") { apply(it) } }) { _, _ ->
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f).forEach { v -> Chip("${v}x", sp == v, { sp = v }) }
        }
        LabeledSlider("Speed", sp, { sp = (Math.round(it * 20) / 20f) }, 0.25f..4f, { "%.2fx".format(it) })
        ToggleRow("Apply to all clips", all, { all = it })
        Hint("Slow motion below 1x, fast forward above. Sound changes speed too.")
    }
}

/** 17. Zoom & motion */
@Composable
fun ZoomScreen() {
    val studio = LocalStudio.current
    val o0 = studio.open.value ?: return
    val clip = targetClip(studio, o0.plan) ?: return
    val z = clip.effect("zoom")
    var tab by remember { mutableIntStateOf(0) }
    var from by remember { mutableFloatStateOf((z?.from ?: 1.0).toFloat()) }
    var to by remember { mutableFloatStateOf((z?.to ?: 1.0).toFloat()) }
    var anchor by remember { mutableStateOf(z?.anchor ?: "center") }
    var all by remember { mutableStateOf(false) }
    var preset by remember { mutableStateOf("") }
    fun apply(p: EditPlan) = if (all) PlanOps.setZoomAll(p, from.toDouble(), to.toDouble(), anchor) else PlanOps.setZoom(p, clip.id, from.toDouble(), to.toDouble(), anchor)
    ToolScreen("Zoom & Motion", previewPlan = { apply(it.plan) }, onApply = { studio.edit("Zoom") { apply(it) } }) { _, _ ->
        PillTabs(listOf("Zoom", "Move", "Keyframe"), tab, { tab = it })
        when (tab) {
            0 -> {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Zoom In" to (1f to 1.3f), "Zoom Out" to (1.3f to 1f), "Punch" to (1.25f to 1.25f), "Slow push" to (1f to 1.12f), "None" to (1f to 1f)).forEach { (n, v) ->
                        Chip(n, preset == n, { preset = n; from = v.first; to = v.second })
                    }
                }
                LabeledSlider("Zoom intensity", maxOf(from, to), { v -> if (to >= from) to = v else from = v }, 1f..1.6f, { "%.0f%%".format((it - 1) * 100) })
            }
            1 -> {
                Hint("Choose what the zoom centres on.")
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("center" to "Center", "face" to "Faces (upper)", "object" to "Object").forEach { (k, n) -> Chip(n, anchor == k, { anchor = k }) }
                }
            }
            else -> {
                LabeledSlider("Start scale", from, { from = it }, 1f..1.6f, { "%.2fx".format(it) })
                LabeledSlider("End scale", to, { to = it }, 1f..1.6f, { "%.2fx".format(it) })
            }
        }
        ToggleRow("Apply to all clips", all, { all = it })
    }
}

/** 18. Captions / subtitles */
@Composable
fun CaptionsScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    var tab by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("") }
    var dur by remember { mutableFloatStateOf(2f) }
    val o0 = studio.open.value ?: return
    val first = o0.plan.items(TrackKind.CAPTION).firstOrNull()?.style?.split('|')
    var preset by remember { mutableStateOf(first?.getOrNull(0) ?: "bold_pop") }
    var pos by remember { mutableStateOf(first?.getOrNull(1) ?: "bottom") }
    var lang by remember { mutableStateOf(first?.getOrNull(2) ?: studio.settings.state.value.captionLanguage) }
    var kw by remember { mutableStateOf(first?.getOrNull(3) == "kw") }
    var color by remember { mutableStateOf(first?.getOrNull(4) ?: "#FFFFFF") }
    val style = "$preset|$pos|$lang|${if (kw) "kw" else "plain"}|$color"
    fun restyle(p: EditPlan) = PlanOps.mapItems(p, TrackKind.CAPTION) { it.map { c -> c.copy(style = style) } }
    ToolScreen("Captions", previewPlan = { restyle(it.plan) }, applyLabel = if (tab == 2) "Apply style" else null, onApply = { studio.edit("Caption style") { restyle(it) } }) { o, ctl ->
        PillTabs(listOf("Auto", "Manual", "Style"), tab, { tab = it })
        when (tab) {
            0 -> {
                AutoCaptionsTab(style) { tab = 2 }
            }
            1 -> {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text("Caption text at ${fmtTime(ctl.positionMs)}") }, maxLines = 3)
                LabeledSlider("Show for", dur, { dur = it }, 0.5f..8f, { "%.1fs".format(it) })
                GradientButton("Add caption at playhead", onClick = {
                    if (text.isBlank()) return@GradientButton
                    val start = ctl.positionMs
                    studio.edit("Add caption") { PlanOps.addItem(it, TrackKind.CAPTION, PlanItem(PlanOps.newId("cap"), startMs = start, endMs = (start + (dur * 1000).toLong()).coerceAtMost(it.durationMs), text = text.trim(), style = style)) }
                    text = ""; ctl.seek(start + (dur * 1000).toLong())
                }, Modifier.padding(16.dp), enabled = text.isNotBlank(), icon = Icons.Filled.Add)
                o.plan.items(TrackKind.CAPTION).forEach { c ->
                    var editing by remember(c.id) { mutableStateOf(false) }
                    var draft by remember(c.id, c.text) { mutableStateOf(c.text ?: "") }
                    Row(Modifier.fillMaxWidth().clickable { ctl.seek(c.start) }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(fmtTimeFine(c.start), color = Tm.Ai, fontSize = 12.sp, modifier = Modifier.width(56.dp))
                        if (editing) {
                            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), singleLine = true)
                            IconButton(onClick = {
                                editing = false
                                if (draft.isNotBlank() && draft != c.text) studio.edit("Edit caption") { PlanOps.updateItem(it, TrackKind.CAPTION, c.id) { x -> x.copy(text = draft.trim()) } }
                            }) { Icon(Icons.Filled.Check, "Save", tint = Tm.Success) }
                        } else {
                            Text(c.text ?: "", color = Tm.Text, modifier = Modifier.weight(1f))
                            if (c.isAi) AiBadge()
                            IconButton(onClick = { ctl.seek(c.start); editing = true }) { Icon(Icons.Filled.Edit, "Edit", tint = Tm.Muted) }
                        }
                        IconButton(onClick = { studio.edit("Delete caption") { PlanOps.removeItem(it, TrackKind.CAPTION, c.id) } }) { Icon(Icons.Filled.Delete, "Delete", tint = Tm.Muted) }
                    }
                }
            }
            else -> {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Catalog.CAPTION_STYLES.forEach { s -> Chip(s.title, preset == s.id, { preset = s.id }) }
                }
                Text("Language", color = Tm.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("en" to "English", "hi" to "हिन्दी", "te" to "తెలుగు").forEach { (k, n) -> Chip(n, lang == k, { lang = k }) }
                }
                Text("Position", color = Tm.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("top" to "Top", "center" to "Center", "lower_third" to "Lower third", "bottom" to "Bottom").forEach { (k, n) -> Chip(n, pos == k, { pos = k }) }
                }
                ColorRow(color) { color = it }
                ToggleRow("Word highlight", kw, { kw = it }, "Highlights the key word in yellow")
                if (o.plan.items(TrackKind.CAPTION).isEmpty()) Hint("Add captions in Manual first; the style applies to all of them.")
            }
        }
    }
}

@Composable
fun ColorRow(selected: String, onPick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Catalog.TEXT_COLORS.forEach { c ->
            Box(Modifier.size(34.dp).clip(CircleShape).background(Color(OverlayPainter.parseColor(c))).border(3.dp, if (c == selected) Tm.Ai else Tm.Line, CircleShape).clickable { onPick(c) })
        }
    }
}

/** 19. Text & title */
@Composable
fun TextScreen() {
    val studio = LocalStudio.current
    var tab by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("Travel Vlog") }
    var preset by remember { mutableStateOf("bold") }
    var color by remember { mutableStateOf("#FACC15") }
    var size by remember { mutableFloatStateOf(0.1f) }
    var y by remember { mutableFloatStateOf(0.4f) }
    var dur by remember { mutableFloatStateOf(3f) }
    var editing by remember { mutableStateOf<String?>(null) }
    val start = studio.playheadMs
    fun item(p: EditPlan, id: String) = PlanItem(id, startMs = start, endMs = (start + (dur * 1000).toLong()).coerceAtMost(p.durationMs.coerceAtLeast(start + 500)), text = text,
        style = StyleString.build(mapOf("preset" to preset, "color" to color, "size" to "%.3f".format(java.util.Locale.US, size), "x" to "0.5", "y" to "%.2f".format(java.util.Locale.US, y))))
    fun apply(p: EditPlan): EditPlan {
        if (text.isBlank()) return p
        val id = editing
        return if (id != null) PlanOps.updateItem(p, TrackKind.TEXT, id) { old -> item(p, id).copy(startMs = old.startMs, endMs = old.endMs) } else PlanOps.addItem(p, TrackKind.TEXT, item(p, "txt_preview"))
    }
    ToolScreen("Add Text", previewPlan = { apply(it.plan) }, applyLabel = if (editing != null) "Save text" else "Apply", onApply = {
        if (text.isNotBlank()) studio.edit(if (editing != null) "Edit text" else "Add text") { p -> val id = editing; if (id != null) apply(p) else PlanOps.addItem(p, TrackKind.TEXT, item(p, PlanOps.newId("txt"))) }
    }) { o, _ ->
        PillTabs(listOf("Basic", "Stylish", "Animated"), tab, { tab = it })
        val group = listOf("Basic", "Stylish", "Animated")[tab]
        LazyVerticalGrid(GridCells.Fixed(4), Modifier.height(150.dp), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Catalog.TEXT_STYLES.filter { it.group == group }) { s ->
                Column(Modifier.clip(RoundedCornerShape(12.dp)).background(if (preset == s.id) Tm.Primary else Tm.Surface).clickable { preset = s.id }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Aa", color = Color(OverlayPainter.parseColor(color)), fontSize = 24.sp, fontWeight = if (s.id == "classic") FontWeight.Normal else FontWeight.ExtraBold,
                        fontFamily = when (s.id) { "serif" -> FontFamily.Serif; "mono" -> FontFamily.Monospace; "script" -> FontFamily.Cursive; else -> FontFamily.SansSerif },
                        fontStyle = if (s.id == "serif") FontStyle.Italic else FontStyle.Normal)
                    Text(s.title, color = Tm.Muted, fontSize = 10.sp, textAlign = TextAlign.Center)
                }
            }
        }
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(16.dp), label = { Text("Text") }, maxLines = 3)
        ColorRow(color) { color = it }
        LabeledSlider("Size", size, { size = it }, 0.04f..0.2f, { "${(it * 1000).toInt() / 10}" })
        LabeledSlider("Position (top → bottom)", y, { y = it }, 0.08f..0.92f)
        if (editing == null) LabeledSlider("Show for", dur, { dur = it }, 1f..10f, { "%.1fs".format(it) })
        o.plan.items(TrackKind.TEXT).forEach { t ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${fmtTime(t.start)}  ${t.text}", color = Tm.Text, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    editing = t.id; text = t.text ?: ""; val st = t.styleMap()
                    preset = st["preset"] ?: "classic"; color = st["color"] ?: "#FFFFFF"; size = st["size"]?.toFloatOrNull() ?: 0.09f; y = st["y"]?.toFloatOrNull() ?: 0.4f
                }) { Text("Edit") }
                IconButton(onClick = { studio.edit("Delete text") { PlanOps.removeItem(it, TrackKind.TEXT, t.id) }; if (editing == t.id) editing = null }) { Icon(Icons.Filled.Delete, "Delete", tint = Tm.Muted) }
            }
        }
    }
}

/** 20. Emojis & stickers */
@Composable
fun StickersScreen() {
    val studio = LocalStudio.current
    var tab by remember { mutableIntStateOf(0) }
    var pick by remember { mutableStateOf<String?>(null) }
    var x by remember { mutableFloatStateOf(0.75f) }
    var y by remember { mutableFloatStateOf(0.22f) }
    var size by remember { mutableFloatStateOf(0.16f) }
    var dur by remember { mutableFloatStateOf(2f) }
    val start = studio.playheadMs
    fun item(p: EditPlan, id: String, s: String) = PlanItem(id, startMs = start, endMs = (start + (dur * 1000).toLong()).coerceAtMost(p.durationMs.coerceAtLeast(start + 500)), text = s,
        assetId = "emoji:$s", style = StyleString.build(mapOf("x" to "%.2f".format(java.util.Locale.US, x), "y" to "%.2f".format(java.util.Locale.US, y),
            "size" to "%.3f".format(java.util.Locale.US, if (s.any { it.isLetter() }) size * 0.55f else size), "anim" to if (tab == 2) "bounce" else "pop")))
    ToolScreen("Emojis & Stickers", previewPlan = { o -> pick?.let { PlanOps.addItem(o.plan, TrackKind.STICKER, item(o.plan, "st_preview", it)) } ?: o.plan },
        applyLabel = "Apply", onApply = { pick?.let { s -> studio.edit("Add sticker") { PlanOps.addItem(it, TrackKind.STICKER, item(it, PlanOps.newId("st"), s)) } } }) { o, _ ->
        PillTabs(listOf("Emoji", "Stickers", "GIF"), tab, { tab = it })
        val list = when (tab) { 0 -> Catalog.EMOJIS; 1 -> Catalog.STICKERS; else -> Catalog.GIFS }
        LazyVerticalGrid(GridCells.Fixed(if (tab == 1) 3 else 6), Modifier.height(200.dp), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list) { e ->
                Box(Modifier.aspectRatio(if (tab == 1) 2f else 1f).clip(RoundedCornerShape(10.dp)).background(if (pick == e) Tm.Primary else Tm.Surface).clickable { pick = e }, contentAlignment = Alignment.Center) {
                    if (tab == 1) Text(e, color = Color(0xFF1A1530), fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Tm.Premium).padding(horizontal = 6.dp, vertical = 2.dp))
                    else Text(e, fontSize = 26.sp)
                }
            }
        }
        LabeledSlider("Left ↔ right", x, { x = it }, 0.1f..0.9f)
        LabeledSlider("Top ↕ bottom", y, { y = it }, 0.08f..0.92f)
        LabeledSlider("Size", size, { size = it }, 0.08f..0.35f)
        LabeledSlider("Show for", dur, { dur = it }, 0.5f..8f, { "%.1fs".format(it) })
        if (o.plan.items(TrackKind.STICKER).isNotEmpty()) SectionTitle("On the timeline")
        o.plan.items(TrackKind.STICKER).forEach { s ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${fmtTime(s.start)}   ${s.text}", color = Tm.Text, modifier = Modifier.weight(1f))
                if (s.isAi) AiBadge()
                IconButton(onClick = { studio.edit("Delete sticker") { PlanOps.removeItem(it, TrackKind.STICKER, s.id) } }) { Icon(Icons.Filled.Delete, "Delete", tint = Tm.Muted) }
            }
        }
    }
}


/** Captions → Auto: listens to the video with on-device Whisper (English) and fills the caption track. */
@Composable
private fun AutoCaptionsTab(style: String, openStyle: () -> Unit) {
    val studio = LocalStudio.current
    val ctx = LocalContext.current
    val model by studio.speech.state.collectAsState()
    val listening by studio.listenProgress.collectAsState()
    val open by studio.open.collectAsState()
    val autoCount = open?.plan?.items(TrackKind.CAPTION)?.count { it.id.startsWith("acap_") } ?: 0
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hint("Turns the speech in your video into English captions, timed word by word. Runs on your phone, nothing is uploaded.")
        if (model !is com.toonmaker.studio.engine.speech.SpeechModel.State.Ready) {
            SpeechModelCard()
        } else {
            val l = listening
            if (l != null) {
                Card(Modifier.fillMaxWidth()) {
                    Text("${l.second}… ${(l.first * 100).toInt()}%", color = Tm.Text, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { l.first }, Modifier.fillMaxWidth(), color = Tm.Ai, trackColor = Tm.Raised)
                    Text("Long videos take a while. Keep the app open.", color = Tm.Muted, fontSize = 12.sp)
                }
            } else {
                GradientButton(if (autoCount > 0) "Generate again" else "Generate captions", onClick = {
                    error = null
                    studio.scope.launch {
                        try {
                            val phrases = studio.ensureTranscript()
                            if (phrases.isEmpty()) error = "No speech found in this video."
                            else {
                                studio.edit("Auto captions") { PlanOps.autoCaptions(it, phrases, style) }
                                Toast.makeText(ctx, "Captions added", Toast.LENGTH_SHORT).show()
                            }
                        } catch (t: Throwable) {
                            error = t.message ?: "Couldn't make captions"
                        }
                    }
                }, icon = Icons.Filled.ClosedCaption)
                if (autoCount > 0) {
                    Text("$autoCount captions on the timeline. Tap Style to change the look, or Manual to fix a word.", color = Tm.Success, fontSize = 13.sp)
                    OutlineButton("Change style", openStyle)
                }
            }
            error?.let { Text(it, color = Tm.Warning, fontSize = 13.sp) }
        }
    }
}
