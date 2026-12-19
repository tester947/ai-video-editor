package com.toonmaker.studio.ui.components

import android.net.Uri
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.toonmaker.studio.ui.theme.Tm

/** Standard screen: dark background, top bar with back, optional bottom action. */
@Composable
fun Screen(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Tm.Bg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Tm.Text) }
            else Spacer(Modifier.width(12.dp))
            Text(title, style = androidx.compose.material3.MaterialTheme.typography.titleLarge, color = Tm.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        Column(Modifier.weight(1f).fillMaxWidth(), content = content)
        if (bottom != null) Column(Modifier.fillMaxWidth().padding(16.dp), content = bottom)
    }
}

/** Main call-to-action: gradient pill with a little spring on press. */
@Composable
fun GradientButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, brush: Brush = Tm.Gradient) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.96f else 1f, spring(Spring.DampingRatioMediumBouncy), label = "press")
    Box(
        modifier.scale(s).fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(50))
            .background(if (enabled) brush else Brush.linearGradient(listOf(Tm.Raised, Tm.Raised)))
            .clickable(src, null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = if (enabled) Color.White else Tm.Muted, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (icon != null) { Spacer(Modifier.width(8.dp)); Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
        }
    }
}

@Composable
fun OutlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) {
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).border(1.dp, Tm.Line, RoundedCornerShape(50))
            .background(Tm.Surface).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, tint = if (enabled) Tm.Text else Tm.Muted, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
            Text(text, color = if (enabled) Tm.Text else Tm.Muted, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
    }
}

/** Pill tabs like the mockup (Video / Photo / Audio). */
@Composable
fun PillTabs(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(50)).background(Tm.Surface).padding(4.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tabs.forEachIndexed { i, t ->
            val sel = i == selected
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(if (sel) Tm.Gradient else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
                    .clickable(role = Role.Tab) { onSelect(i) }.padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text(t, color = if (sel) Color.White else Tm.Muted, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }
        }
    }
}

@Composable
fun Chip(text: String, selected: Boolean = false, onClick: () -> Unit, icon: ImageVector? = null, ai: Boolean = false) {
    Row(
        Modifier.clip(RoundedCornerShape(12.dp))
            .background(if (selected) Tm.Primary else Tm.Raised)
            .border(1.dp, if (ai && !selected) Tm.Ai.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = if (ai) Tm.Ai else Tm.Text, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, color = Tm.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** Square tool tile with icon + label (edit tools grid). */
@Composable
fun ToolTile(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, badge: String? = null, tint: Color = Tm.Text) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(if (selected) Tm.Primary.copy(alpha = 0.35f) else Tm.Surface)
            .border(1.dp, if (selected) Tm.Primary else Tm.Line, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(icon, label, tint = tint, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Tm.Text, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (badge != null) Text(badge, color = Tm.Warning, fontSize = 10.sp)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, brush: Brush? = null, onClick: (() -> Unit)? = null, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .then(if (brush != null) Modifier.background(brush) else Modifier.background(Tm.Surface))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = Tm.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) Text(action, color = Tm.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = onAction).padding(4.dp))
    }
}

@Composable
fun AiBadge(text: String = "AI") {
    Row(Modifier.clip(RoundedCornerShape(50)).background(Tm.Ai.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.AutoAwesome, null, tint = Tm.Ai, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, color = Tm.Ai, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun LabeledSlider(label: String, value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float> = 0f..1f, display: (Float) -> String = { "${(it * 100).toInt()}%" }, steps: Int = 0) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row { Text(label, color = Tm.Text, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(display(value), color = Tm.Muted, fontSize = 13.sp) }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Tm.Primary, inactiveTrackColor = Tm.Raised))
    }
}

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, sub: String? = null) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Tm.Text, fontSize = 15.sp)
            if (sub != null) Text(sub, color = Tm.Muted, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = Tm.Success, checkedThumbColor = Color.White))
    }
}

/** Video/photo thumbnail from any uri at a given time. */
@Composable
fun MediaThumb(uri: String?, modifier: Modifier = Modifier, atMs: Long = 1000, contentScale: ContentScale = ContentScale.Crop) {
    val ctx = LocalContext.current
    if (uri == null) { Box(modifier.background(Tm.GradientSoft)); return }
    val req = remember(uri, atMs) {
        ImageRequest.Builder(ctx).data(Uri.parse(uri)).videoFrameMillis(atMs).decoderFactory(VideoFrameDecoder.Factory()).crossfade(true).build()
    }
    AsyncImage(model = req, contentDescription = null, modifier = modifier.background(Tm.Raised), contentScale = contentScale)
}

@Composable
fun ImageThumb(uri: String, modifier: Modifier = Modifier) {
    AsyncImage(model = Uri.parse(uri), contentDescription = null, modifier = modifier.background(Tm.Raised), contentScale = ContentScale.Crop)
}

@Composable
fun IconCircle(icon: ImageVector, brush: Brush = Tm.Gradient, size: Dp = 44.dp, tint: Color = Color.White) {
    Box(Modifier.size(size).clip(CircleShape).background(brush), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(size * 0.5f)) }
}

@Composable
fun Hint(text: String, color: Color = Tm.Muted) {
    Text(text, color = color, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
}

@Composable
fun SoonBanner(text: String) {
    Row(Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(12.dp)).background(Tm.Warning.copy(alpha = 0.12f))
        .border(BorderStroke(1.dp, Tm.Warning.copy(alpha = 0.4f)), RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(text, color = Tm.Text, fontSize = 13.sp)
    }
}

val ContentPad = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}

fun fmtTimeFine(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000.0
    return "%d:%04.1f".format((s / 60).toInt(), s % 60)
}
