package com.toonmaker.studio.ui.screens

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import com.toonmaker.studio.core.plan.PlanOps
import com.toonmaker.studio.engine.process.BackgroundRemover
import com.toonmaker.studio.engine.process.ClipTool
import com.toonmaker.studio.engine.render.OverlayPainter
import com.toonmaker.studio.engine.render.PlanRenderer
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object ClipToolKind {
    const val REVERSE = "reverse"; const val STABILIZE = "stabilize"; const val DENOISE = "denoise"
    const val BACKGROUND = "background"; const val OBJECT = "object"
    fun title(k: String) = when (k) {
        REVERSE -> "Reverse"; STABILIZE -> "Stabilize"; DENOISE -> "Noise Reduction"; BACKGROUND -> "Remove Background"; else -> "Remove Object"
    }
}

/** Reverse, Stabilize, Noise Reduction, Remove Background and Remove Object: options, then process the selected clip. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun ClipToolScreen(kind: String) {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val job by studio.clipJob.collectAsState()
    var strength by remember { mutableFloatStateOf(0.6f) }
    var bgMode by remember { mutableStateOf("blur") }
    var bgColor by remember { mutableStateOf("#22C55E") }
    var bgPicture by remember { mutableStateOf<File?>(null) }
    val pickPicture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) {
            val f = File(ctx.filesDir, "frames/bg_${System.currentTimeMillis()}.jpg")
            f.parentFile?.mkdirs()
            runCatching { ctx.contentResolver.openInputStream(u)?.use { i -> f.outputStream().use { i.copyTo(it) } } }
            bgPicture = f; bgMode = "picture"
        }
    }
    // object-removal mask on a coarse grid
    val gw = 96
    var gh by remember { mutableIntStateOf(54) }
    val mask = remember { mutableStateListOf<Int>() }
    var brush by remember { mutableFloatStateOf(4f) }
    var frame by remember { mutableStateOf<Bitmap?>(null) }

    DisposableEffect(Unit) { onDispose { studio.clearClipJob() } }
    LaunchedEffect(job?.done) {
        if (job?.done == true) {
            Toast.makeText(ctx, "${ClipToolKind.title(kind)} done. Undo any time.", Toast.LENGTH_SHORT).show()
            studio.clearClipJob(); nav.popBackStack()
        }
    }

    ToolScreen(ClipToolKind.title(kind), applyLabel = null, previewWeight = if (kind == ClipToolKind.OBJECT) 0.45f else 0.8f) { o, ctl ->
        val clip = targetClip(studio, o.plan)
        if (clip == null) { Hint("Tap a clip on the timeline first."); return@ToolScreen }
        val running = job?.let { !it.done && it.error == null } == true
        Hint("Clip ${o.plan.videoItems.indexOf(clip) + 1} of ${o.plan.videoItems.size} • ${fmtTime(clip.end - clip.start)}. Tap another clip on the timeline to choose it.")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (kind) {
                ClipToolKind.REVERSE -> Text("Plays the clip backwards, sound too.", color = Tm.Text)
                ClipToolKind.STABILIZE -> {
                    Text("Smooths out shaky hand-held video. The picture is zoomed in a little to hide the moving edges.", color = Tm.Text, fontSize = 14.sp)
                    LabeledSlider("Smoothness", strength, { strength = it })
                }
                ClipToolKind.DENOISE -> {
                    Text("Removes hiss, hum, wind and fan noise and keeps voices clear.", color = Tm.Text, fontSize = 14.sp)
                    LabeledSlider("Strength", strength, { strength = it })
                }
                ClipToolKind.BACKGROUND -> {
                    Text("AI finds the person and replaces everything behind them.", color = Tm.Text, fontSize = 14.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Blur", bgMode == "blur", { bgMode = "blur" }, Icons.Filled.BlurOn)
                        Chip("Green screen", bgMode == "green", { bgMode = "green" }, Icons.Filled.Square)
                        Chip("Colour", bgMode == "color", { bgMode = "color" }, Icons.Filled.Palette)
                        Chip("Picture", bgMode == "picture", { pickPicture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Icons.Filled.Image)
                    }
                    if (bgMode == "color") ColorRow(bgColor) { bgColor = it }
                    if (bgMode == "picture") Text(if (bgPicture != null) "Picture chosen ✓" else "Pick a picture", color = Tm.Muted, fontSize = 12.sp)
                    Text("Works best with one person clearly in front of the camera.", color = Tm.Muted, fontSize = 12.sp)
                }
                ClipToolKind.OBJECT -> {
                    val srcMs = clip.srcIn + ((ctl.positionMs - clip.start).coerceAtLeast(0) * PlanOps.speedOf(clip)).toLong()
                    LaunchedEffect(clip.id) {
                        val uri = PlanRenderer.uriFor(clip, o.entity.sourceUri, o.media).toString()
                        frame = withContext(Dispatchers.IO) { studio.frameAt(uri, srcMs, 720) }
                        frame?.let { gh = (gw * it.height / it.width).coerceAtLeast(8) }
                    }
                    Text("Paint over what you want to erase (a logo, text, a small object). It is removed in every frame of this clip.", color = Tm.Text, fontSize = 14.sp)
                    val f = frame
                    if (f == null) Hint("Loading frame…") else {
                        Box(Modifier.fillMaxWidth().aspectRatio(f.width.toFloat() / f.height).clip(RoundedCornerShape(10.dp)).border(1.dp, Tm.Line, RoundedCornerShape(10.dp))) {
                            Image(f.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                            Canvas(Modifier.fillMaxSize()
                                .pointerInput(gh, brush) {
                                    fun paint(p: Offset) {
                                        val cx = (p.x / size.width * gw).toInt(); val cy = (p.y / size.height * gh).toInt()
                                        val r = brush.toInt()
                                        for (y in cy - r..cy + r) for (x in cx - r..cx + r) {
                                            if (x in 0 until gw && y in 0 until gh && (x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r) {
                                                val idx = y * gw + x
                                                if (idx !in mask) mask += idx
                                            }
                                        }
                                    }
                                    detectDragGestures(onDragStart = { paint(it) }) { change, _ -> paint(change.position) }
                                }
                                .pointerInput(gh, brush) { detectTapGestures { p ->
                                    val cx = (p.x / size.width * gw).toInt(); val cy = (p.y / size.height * gh).toInt(); val r = brush.toInt()
                                    for (y in cy - r..cy + r) for (x in cx - r..cx + r) if (x in 0 until gw && y in 0 until gh && (x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r) { val i = y * gw + x; if (i !in mask) mask += i }
                                } },
                            ) {
                                val cw = size.width / gw; val ch = size.height / gh
                                for (i in mask) drawRect(Color(0x99FF2D55), Offset((i % gw) * cw, (i / gw) * ch), Size(cw + 0.5f, ch + 0.5f))
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f)) { LabeledSlider("Brush", brush, { brush = it }, 1f..10f, { "${it.toInt()}" }) }
                            OutlineButton("Clear", { mask.clear() }, icon = Icons.Filled.Refresh)
                        }
                    }
                }
            }
            val j = job
            if (j != null && j.error != null) Text(j.error, color = Tm.Warning, fontSize = 13.sp)
            if (running && j != null) {
                Card(Modifier.fillMaxWidth()) {
                    Text("${j.label}… ${(j.progress * 100).toInt()}%", color = Tm.Text, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { j.progress }, Modifier.fillMaxWidth(), color = Tm.Ai, trackColor = Tm.Raised)
                    Spacer(Modifier.height(6.dp))
                    Text("Runs on your phone. Keep the app open.", color = Tm.Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlineButton("Cancel", { studio.cancelClipTool() })
                }
            } else {
                GradientButton("Apply to this clip", onClick = {
                    val tool: ClipTool = when (kind) {
                        ClipToolKind.REVERSE -> ClipTool.Reverse
                        ClipToolKind.STABILIZE -> ClipTool.Stabilize(strength)
                        ClipToolKind.DENOISE -> ClipTool.Denoise(strength)
                        ClipToolKind.BACKGROUND -> ClipTool.RemoveBackground(when (bgMode) {
                            "green" -> BackgroundRemover.Fill.Solid(0xFF00B140.toInt())
                            "color" -> BackgroundRemover.Fill.Solid(OverlayPainter.parseColor(bgColor))
                            "picture" -> bgPicture?.let { BackgroundRemover.Fill.Picture(it) } ?: BackgroundRemover.Fill.Blur()
                            else -> BackgroundRemover.Fill.Blur()
                        })
                        else -> {
                            if (mask.isEmpty()) { Toast.makeText(ctx, "Paint over the object first", Toast.LENGTH_SHORT).show(); return@GradientButton }
                            val m = BooleanArray(gw * gh); mask.forEach { if (it < m.size) m[it] = true }
                            ClipTool.RemoveObject(m, gw, gh)
                        }
                    }
                    studio.runClipTool(clip.id, tool)
                }, icon = Icons.Filled.AutoFixHigh)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
