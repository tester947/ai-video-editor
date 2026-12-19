package com.toonmaker.studio.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toonmaker.studio.ChatMessage
import com.toonmaker.studio.core.plan.Intent
import com.toonmaker.studio.ai.director.bool
import com.toonmaker.studio.ai.director.long
import com.toonmaker.studio.ai.director.num
import com.toonmaker.studio.ai.director.objList
import com.toonmaker.studio.ai.director.str
import com.toonmaker.studio.ai.director.strList
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.nav.R
import com.toonmaker.studio.ui.theme.Tm

val SUGGESTIONS = listOf(
    "Make it a short" to Icons.Filled.ContentCut, "Add captions" to Icons.Filled.ClosedCaption, "Add emojis" to Icons.Filled.EmojiEmotions,
    "Add music" to Icons.Filled.MusicNote, "Remove silent parts" to Icons.Filled.VolumeOff, "Make it funny" to Icons.Filled.SentimentVerySatisfied,
    "Cinematic look" to Icons.Filled.Movie, "15 seconds" to Icons.Filled.Timer, "Slow motion" to Icons.Filled.SlowMotionVideo,
    "Remove the music" to Icons.Filled.MusicOff, "Black and white" to Icons.Filled.Contrast,
)

/** Replaces internal clip ids (c03) with words people understand. */
fun friendly(text: String): String = Regex("\\bc(\\d{2})\\b").replace(text) { "moment ${it.groupValues[1].toInt() + 1}" }

/** Human description of one AI intent (plan screen, review screen). */
fun describe(i: Intent): Pair<String, String> {
    val p = i.params
    return when (i.type) {
        "select_highlights" -> "Keep the best moments" to "Starts on the strongest moment, then keeps the story in order"
        "trim_silence" -> "Remove silent parts" to "Cuts pauses longer than ${p.long("min_silence_ms") ?: 450} ms"
        "smart_zoom" -> "Add zoom in / zoom out" to "${p.strList("clips").size} punch-in zooms at ${"%.2f".format(p.num("scale") ?: 1.15)}x on the ${p.str("anchor") ?: "center"}"
        "auto_captions" -> "Generate captions (auto)" to "${(p.str("style") ?: "bold_pop").replace('_', ' ')} style, ${p.str("position")?.replace('_', ' ') ?: "bottom"}, ${p.str("language") ?: "en"}${if (p.bool("highlight_keywords") == true) ", keywords highlighted" else ""}"
        "add_emoji" -> "Add emojis & stickers" to p.objList("items").joinToString(" ") { it.str("emoji") ?: "" }
        "add_sound_effect" -> "Add sound effects" to p.objList("items").joinToString(", ") { (it.str("sfx") ?: "").replace('_', ' ') }
        "background_music" -> "Add background music" to "${p.str("mood") ?: "upbeat"} mood at ${p.long("volume_db") ?: -18} dB${if (p.bool("duck_under_speech") == true) ", lowered under speech" else ""}"
        "transitions" -> "Apply transitions" to "${(p.str("style") ?: "crossfade").replace('_', ' ')}, ${p.long("duration_ms") ?: 300} ms"
        "filter" -> "Color & clear video" to "${(p.str("look") ?: "natural").replace('_', ' ')} look at ${((p.num("intensity") ?: 0.5) * 100).toInt()}%"
        "reframe" -> "Reframe for the new size" to "Keeps the ${if (p.str("mode") == "face_track") "faces" else "centre"} in frame"
        "speed" -> (if ((p.num("factor") ?: 1.0) < 1) "Slow motion" else "Speed up") to "${p.num("factor") ?: 1.0}x on ${p.strList("clips").size} clips"
        "voice_enhance" -> "Enhance voice" to "Louder, clearer speech"
        else -> i.type.replace('_', ' ') to ""
    }
}

/** 11. AI prompt (chat) */
@Composable
fun AiPromptScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val open by studio.open.collectAsState()
    val chat by studio.chat.collectAsState()
    var text by remember { mutableStateOf(studio.pendingPrompt ?: "") }
    LaunchedEffect(Unit) { studio.pendingPrompt = null }
    val revising = (open?.plan?.intents?.isNotEmpty() == true)
    val list = rememberLazyListState()
    LaunchedEffect(chat.size) { if (chat.isNotEmpty()) list.animateScrollToItem(chat.size) }
    fun send(msg: String) {
        val m = msg.trim(); if (m.isEmpty()) return
        studio.chat.value = studio.chat.value + ChatMessage(true, m)
        studio.pendingPrompt = m
        text = ""
        nav.navigate(R.ANALYZE)
    }
    Screen("AI Edit with Prompt", onBack = { nav.popBackStack() }, actions = {
        if (open != null) IconButton(onClick = { nav.navigate(R.EDITOR) { popUpTo(R.HOME) } }) { Icon(Icons.Filled.Edit, "Open editor", tint = Tm.Text) }
    }) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Bubble(false, if (revising) "Your edit is ready. Tell me what to change, like \"make it 15 seconds\", \"remove the music\" or \"add more emojis\"."
                else "Hi! I'm your AI director. Tell me how you want to edit your video. I'll pick the best moments, style and sound.")
            }
            item {
                val ms by studio.directorModel.state.collectAsState()
                if (com.toonmaker.llm.LlamaNative.loaded && ms !is com.toonmaker.studio.ai.director.DirectorModelStore.State.Ready) {
                    com.toonmaker.studio.ui.components.DirectorModelCard()
                }
            }
            items(chat) { Bubble(it.fromUser, it.text) }
        }
        Text("Suggestions:", color = Tm.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SUGGESTIONS.forEach { (s, icon) -> Chip(s, onClick = { text = if (text.isBlank()) s else "$text, ${s.lowercase()}" }, icon = icon, ai = true) }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text("Type your request...") }, shape = RoundedCornerShape(24.dp), maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send(text) }))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(48.dp).clip(CircleShape).background(if (text.isNotBlank()) Tm.Gradient else androidx.compose.ui.graphics.Brush.linearGradient(listOf(Tm.Raised, Tm.Raised))).clickable(enabled = text.isNotBlank()) { send(text) }, contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = Color.White)
            }
        }
    }
}

@Composable
fun Bubble(fromUser: Boolean, text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start) {
        if (!fromUser) { IconCircle(Icons.Filled.AutoAwesome, Tm.AiGradient, 32.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, color = Color.White, fontSize = 14.sp, modifier = Modifier.widthIn(max = 290.dp)
            .clip(RoundedCornerShape(16.dp)).background(if (fromUser) Tm.Gradient else androidx.compose.ui.graphics.Brush.linearGradient(listOf(Tm.Raised, Tm.Raised))).padding(12.dp))
    }
}

/** 12. AI analysing */
@Composable
fun AnalyzingScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val progress by studio.aiProgress.collectAsState()
    val steps by studio.aiSteps.collectAsState()
    val err by studio.aiError.collectAsState()
    val anim by animateFloatAsState(progress.first, tween(300), label = "p")
    LaunchedEffect(Unit) {
        val prompt = studio.pendingPrompt ?: "Make a 30-second short with the best moments"
        studio.pendingPrompt = null
        val revise = studio.open.value?.plan?.intents?.isNotEmpty() == true
        val d = studio.runDirector(prompt, revise)
        if (d != null) {
            studio.chat.value = studio.chat.value + ChatMessage(false, friendly("${d.decision.understanding}. ${d.decision.notes}"))
            val mode = studio.settings.state.value.editMode
            if (mode == "automatic") { studio.applyDraft(); nav.navigate(R.AI_PREVIEW) { popUpTo(R.ANALYZE) { inclusive = true } } }
            else nav.navigate(R.PLAN) { popUpTo(R.ANALYZE) { inclusive = true } }
        }
    }
    Screen("Analyzing Video", onBack = { nav.popBackStack() }) {
        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(180.dp)) {
                drawArc(Tm.Raised, 0f, 360f, false, style = Stroke(16.dp.toPx()))
                drawArc(androidx.compose.ui.graphics.Brush.sweepGradient(listOf(Tm.Ai, Tm.Primary, Tm.Magenta, Tm.Ai)), -90f, 360f * anim, false, style = Stroke(16.dp.toPx(), cap = StrokeCap.Round),
                    topLeft = Offset.Zero, size = Size(size.width, size.height))
            }
            Text("${(anim * 100).toInt()}%", color = Tm.Text, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
        }
        Text(progress.second, color = Tm.Ai, modifier = Modifier.align(Alignment.CenterHorizontally))
        Spacer(Modifier.height(16.dp))
        steps.forEach { (name, done) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, color = if (done) Tm.Text else Tm.Muted, modifier = Modifier.weight(1f))
                if (done) Icon(Icons.Filled.CheckCircle, null, tint = Tm.Success) else CircularProgressIndicator(Modifier.size(18.dp), color = Tm.Muted, strokeWidth = 2.dp)
            }
        }
        if (err != null) {
            SoonBanner("Something went wrong: $err")
            OutlineButton("Back to chat", { nav.popBackStack() }, Modifier.padding(16.dp))
        }
        Spacer(Modifier.weight(1f))
        Hint("Everything runs on your phone. Your video is never uploaded.")
    }
}

/** 13. AI editing plan */
@Composable
fun PlanScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val draft by studio.draft.collectAsState()
    val d = draft
    if (d == null) { LaunchedEffect(Unit) { nav.popBackStack() }; return }
    Screen("Editing Plan", onBack = { studio.setDraft(null); nav.popBackStack() }, bottom = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton("Preview Plan", { nav.navigate(R.AI_PREVIEW) }, Modifier.weight(1f), Icons.Filled.PlayArrow)
            GradientButton("Apply Edit", onClick = { studio.applyDraft(); nav.navigate(R.EDITOR) { popUpTo(R.HOME) } }, Modifier.weight(1f), icon = Icons.Filled.Check)
        }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Card(Modifier.padding(16.dp).fillMaxWidth(), brush = Tm.GradientSoft) {
                Row(verticalAlignment = Alignment.CenterVertically) { AiBadge("Director"); Spacer(Modifier.width(8.dp)); Text(d.decision.style.replaceFirstChar { it.uppercase() }, color = Tm.Accent, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.height(8.dp))
                Text(d.decision.understanding, color = Tm.Text, fontWeight = FontWeight.Bold)
                Text(friendly(d.decision.notes), color = Tm.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text("${fmtTime(d.report.durationMs)} • ${d.decision.output.aspect} • ${d.report.clipsUsed.size} clips • ${d.director}", color = Tm.Ai, fontSize = 12.sp)
            }
            d.original.intents.forEach { i ->
                val on = d.decision.intents.any { it.type == i.type }
                val (title, sub) = describe(i)
                Row(Modifier.fillMaxWidth().clickable { studio.toggleDraftIntent(i.type, !on) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = on, onCheckedChange = { studio.toggleDraftIntent(i.type, it) }, colors = CheckboxDefaults.colors(checkedColor = Tm.Primary))
                    Column(Modifier.weight(1f)) { Text(title, color = Tm.Text, fontWeight = FontWeight.SemiBold); Text(sub, color = Tm.Muted, fontSize = 12.sp) }
                }
            }
            if (d.report.warnings.isNotEmpty()) Hint(friendly("Notes: " + d.report.warnings.take(4).joinToString("; ")))
        }
    }
}

/** 14. AI preview (before / after) */
@Composable
fun AiPreviewScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val open by studio.open.collectAsState()
    val draft by studio.draft.collectAsState()
    val o = open ?: run { LaunchedEffect(Unit) { nav.popBackStack() }; return }
    var after by remember { mutableStateOf(true) }
    val afterPlan = draft?.plan ?: o.plan
    val beforePlan = draft?.before ?: com.toonmaker.studio.core.plan.PlanOps.initial(o.entity.id, o.plan.source.mediaId, o.entity.durationMs, o.entity.width, o.entity.height, o.plan.output.aspect)
    val ctl = rememberPreview()
    Screen("AI Edited Preview", onBack = { nav.popBackStack() }, bottom = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton("Edit more", { nav.navigate(R.PROMPT) }, Modifier.weight(1f), Icons.Filled.Chat)
            GradientButton(if (draft != null) "Apply" else "Open editor", onClick = {
                if (draft != null) studio.applyDraft()
                nav.navigate(R.EDITOR) { popUpTo(R.HOME) }
            }, Modifier.weight(1f), icon = Icons.Filled.Check)
        }
    }) {
        PlanPlayer(ctl, if (after) afterPlan else beforePlan, o.entity.sourceUri, o.media, Modifier.fillMaxWidth().weight(1f).padding(16.dp), autoPlay = true)
        Text("${fmtTime(ctl.positionMs)} / ${fmtTime(ctl.durationMs)}", color = Tm.Muted, modifier = Modifier.align(Alignment.CenterHorizontally))
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BeforeAfter("Before", !after, Modifier.weight(1f)) { after = false }
            BeforeAfter("After (AI)", after, Modifier.weight(1f)) { after = true }
        }
    }
}

@Composable
private fun BeforeAfter(label: String, sel: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(48.dp).clip(RoundedCornerShape(12.dp)).background(if (sel) Tm.Gradient else androidx.compose.ui.graphics.Brush.linearGradient(listOf(Tm.Surface, Tm.Surface)))
        .border(1.dp, if (sel) Color.Transparent else Tm.Line, RoundedCornerShape(12.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontWeight = FontWeight.Bold)
    }
}

/** 32. AI change review: keep or undo each AI change on its own. */
@Composable
fun AiReviewScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val open by studio.open.collectAsState()
    val o = open ?: run { LaunchedEffect(Unit) { nav.popBackStack() }; return }
    Screen("AI Changes", onBack = { nav.popBackStack() }, bottom = {
        GradientButton("Ask the AI for changes", onClick = { nav.navigate(R.PROMPT) }, icon = Icons.Filled.AutoAwesome, brush = Tm.AiGradient)
    }) {
        if (o.plan.intents.isEmpty()) Hint("No AI changes yet. Ask the AI director to edit your video.")
        LazyColumn {
            items(o.plan.intents, key = { it.id }) { i ->
                val (t, s) = describe(i)
                val count = o.plan.tracks.sumOf { tr -> tr.items.count { it.fromOp == i.id } + tr.items.sumOf { it.effects.orEmpty().count { e -> e.fromOp == i.id } } }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Tm.Surface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = Tm.Ai)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) { Text(t, color = Tm.Text, fontWeight = FontWeight.SemiBold); Text("$s • $count items", color = Tm.Muted, fontSize = 12.sp) }
                    if (i.type != "select_highlights") TextButton(onClick = { studio.edit("Undo AI: $t") { com.toonmaker.studio.core.plan.PlanOps.removeIntent(it, i.id) } }) {
                        Icon(Icons.AutoMirrored.Filled.Undo, null, tint = Tm.Accent); Spacer(Modifier.width(4.dp)); Text("Undo", color = Tm.Accent)
                    }
                }
            }
        }
    }
}
