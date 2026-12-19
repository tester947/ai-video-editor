package com.toonmaker.studio.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.toonmaker.studio.engine.render.ExportOptions
import com.toonmaker.studio.engine.render.ExportState
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.nav.R
import com.toonmaker.studio.ui.nav.goHome
import com.toonmaker.studio.ui.theme.Tm
import kotlin.math.cos
import kotlin.math.sin

/** 29. Export settings */
@Composable
fun ExportScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val s by studio.settings.state.collectAsState()
    val open by studio.open.collectAsState()
    val o = open ?: run { LaunchedEffect(Unit) { nav.popBackStack() }; return }
    val audioOnly = studio.exportAudioOnly
    var res by remember { mutableIntStateOf(s.exportResolution) }
    var fps by remember { mutableIntStateOf(s.exportFps) }
    var hevc by remember { mutableStateOf(s.exportHevc) }
    var wm by remember { mutableStateOf(s.watermark) }
    val dur = o.plan.durationMs / 1000.0
    val mbps = if (audioOnly) 0.128 else (when (res) { 720 -> 5.0; 1080 -> 10.0; else -> 35.0 } * (fps / 30.0) * (if (hevc) 0.6 else 1.0) + 0.128)
    val sizeMb = (mbps * dur / 8).coerceAtLeast(0.1)
    Screen(if (audioOnly) "Extract Audio" else "Export", onBack = { nav.popBackStack() }, bottom = {
        Text("Estimated size: ~${"%.1f".format(sizeMb)} MB • ${fmtTime(o.plan.durationMs)}", color = Tm.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
        GradientButton(if (audioOnly) "Extract Audio" else "Export Video", onClick = {
            studio.settings.update { it.copy(exportResolution = res, exportFps = fps, exportHevc = hevc, watermark = wm) }
            studio.exporter.start(o.plan, o.entity.sourceUri, o.media, ExportOptions(res, fps, hevc, wm, audioOnly), o.entity.name)
            nav.navigate(R.EXPORTING)
        }, icon = Icons.AutoMirrored.Filled.ArrowForward)
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            MediaThumb(o.entity.sourceUri, Modifier.fillMaxWidth().height(160.dp).padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp)))
            if (!audioOnly) {
                SectionTitle("Resolution")
                Seg(listOf(720 to "720p", 1080 to "1080p", 2160 to "4K"), res) { res = it }
                SectionTitle("Frame Rate")
                Seg(listOf(24 to "24", 30 to "30", 60 to "60"), fps) { fps = it }
                if (fps == 60) Hint("60 fps keeps the source frame rate when your video was filmed at 60.")
                SectionTitle("Format")
                Seg(listOf(0 to "MP4 (H.264)", 1 to "MP4 (H.265)"), if (hevc) 1 else 0) { hevc = it == 1 }
                ToggleRow("Watermark", wm, { wm = it }, "Small \"ToonMaker AI\" tag; free either way")
            } else Hint("Saves the mixed sound (video audio + music + effects + voice) as an M4A file in Music/ToonMaker.")
            Hint("Output: ${com.toonmaker.studio.engine.render.PlanRenderer.outputSize(o.plan, res).let { "${it.first}×${it.second}" }} • ${o.plan.output.aspect}")
        }
    }
}

@Composable
private fun Seg(options: List<Pair<Int, String>>, sel: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, l) ->
            Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp)).background(if (v == sel) Tm.Gradient else androidx.compose.ui.graphics.Brush.linearGradient(listOf(Tm.Surface, Tm.Surface))).clickable { onPick(v) }, contentAlignment = Alignment.Center) {
                Text(l, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
        }
    }
}

/** 33. Export progress */
@Composable
fun ExportingScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val state by studio.exporter.state.collectAsState()
    LaunchedEffect(state) {
        (state as? ExportState.Done)?.let { d ->
            studio.setLastExport((d.galleryUri ?: Uri.fromFile(d.file)).toString())
            nav.navigate(R.DONE) { popUpTo(R.EXPORT) { inclusive = true } }
        }
    }
    val p = (state as? ExportState.Running)?.progress ?: 0
    val anim by animateFloatAsState(p / 100f, tween(250), label = "p")
    Screen("Exporting", onBack = null) {
        Spacer(Modifier.height(40.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(200.dp)) {
                drawArc(Tm.Raised, 0f, 360f, false, style = Stroke(18.dp.toPx()))
                drawArc(androidx.compose.ui.graphics.Brush.sweepGradient(listOf(Tm.Primary, Tm.Magenta, Tm.Ai, Tm.Primary)), -90f, 360f * anim, false, style = Stroke(18.dp.toPx(), cap = StrokeCap.Round))
            }
            Text("$p%", color = Tm.Text, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.height(20.dp))
        when (val st = state) {
            is ExportState.Running -> Text(st.stage, color = Tm.Ai, modifier = Modifier.align(Alignment.CenterHorizontally))
            is ExportState.Failed -> {
                SoonBanner("Export failed: ${st.message}. Try 720p or H.264, then export again.")
                OutlineButton("Back to export settings", { studio.exporter.reset(); nav.popBackStack() }, Modifier.padding(16.dp).align(Alignment.CenterHorizontally))
            }
            else -> {}
        }
        Spacer(Modifier.weight(1f))
        Hint("Keep the app open until it finishes. Rendering happens on your phone.")
        if (state is ExportState.Running) OutlineButton("Cancel", { studio.exporter.cancel(); nav.popBackStack() }, Modifier.padding(16.dp).fillMaxWidth())
    }
}

/** 30. Export complete / share */
@Composable
fun ExportDoneScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val state by studio.exporter.state.collectAsState()
    val d = state as? ExportState.Done ?: run { LaunchedEffect(Unit) { nav.popBackStack() }; return }
    val audio = d.file.name.endsWith(".m4a")
    val shareUri = d.galleryUri ?: FileProvider.getUriForFile(ctx, ctx.packageName + ".files", d.file)
    fun share(pkg: String?) {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = if (audio) "audio/mp4" else "video/mp4"
            putExtra(Intent.EXTRA_STREAM, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (pkg != null) setPackage(pkg)
        }
        try { ctx.startActivity(if (pkg == null) Intent.createChooser(i, "Share video") else i) }
        catch (_: ActivityNotFoundException) { ctx.startActivity(Intent.createChooser(i.setPackage(null), "Share video")) }
    }
    val inf = rememberInfiniteTransition(label = "confetti")
    val t by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(2400)), label = "t")
    Box(Modifier.fillMaxSize().background(Tm.Bg)) {
        Canvas(Modifier.fillMaxSize()) {
            val colors = listOf(Tm.Primary, Tm.Accent, Tm.Ai, Tm.Premium, Tm.Success)
            repeat(40) { i ->
                val x = ((i * 97) % 100) / 100f * size.width + sin((t * 6.28f) + i) * 20f
                val y = ((t + i * 0.025f) % 1f) * size.height * 0.6f
                drawLine(colors[i % colors.size], Offset(x, y), Offset(x + 8f * cos(i.toFloat()), y + 14f), strokeWidth = 6f, cap = StrokeCap.Round)
            }
        }
        Screen("Export Complete", onBack = { nav.navigate(R.EDITOR) { popUpTo(R.HOME) } }) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(72.dp).clip(CircleShape).background(Tm.Success), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(44.dp)) }
                Spacer(Modifier.height(10.dp))
                Text(if (audio) "Audio Saved!" else "Export Complete!", color = Tm.Text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                Text("${"%.1f".format(d.sizeBytes / 1_048_576.0)} MB • ${fmtTime(d.durationMs)} • saved to ${if (audio) "Music" else "Movies"}/ToonMaker", color = Tm.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                if (!audio) MediaThumb(Uri.fromFile(d.file).toString(), Modifier.fillMaxWidth().height(220.dp).padding(horizontal = 24.dp).clip(RoundedCornerShape(16.dp)).clickable {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(shareUri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                })
                Spacer(Modifier.height(16.dp))
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlineButton(if (d.galleryUri != null) "Saved to Gallery ✓" else "Save to Gallery", {
                        if (d.galleryUri != null) runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(shareUri, if (audio) "audio/mp4" else "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                        else Toast.makeText(ctx, "Saved in the app folder: ${d.file.name}", Toast.LENGTH_LONG).show()
                    }, Modifier.weight(1f), Icons.Filled.Download)
                    OutlineButton("Share", { share(null) }, Modifier.weight(1f), Icons.Filled.Share)
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ShareTarget("YouTube", Color(0xFFFF0000), "▶") { share("com.google.android.youtube") }
                    ShareTarget("Instagram", Color(0xFFE1306C), "◎") { share("com.instagram.android") }
                    ShareTarget("WhatsApp", Color(0xFF25D366), "✆") { share("com.whatsapp") }
                    ShareTarget("More", Tm.Raised, "+") { share(null) }
                }
            }
            GradientButton("+ New Project", onClick = { studio.exporter.reset(); studio.close(); nav.goHome(); nav.navigate(R.TYPE) }, Modifier.padding(16.dp))
        }
    }
}

@Composable
private fun ShareTarget(label: String, color: Color, glyph: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick)) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) { Text(glyph, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
        Text(label, color = Tm.Muted, fontSize = 11.sp)
    }
}
