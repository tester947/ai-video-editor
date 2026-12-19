package com.toonmaker.studio.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Tm {
    val Bg = Color(0xFF0E0B1A)
    val Surface = Color(0xFF1A1530)
    val Raised = Color(0xFF251E42)
    val Line = Color(0xFF332A57)
    val Primary = Color(0xFF7C3AED)
    val Magenta = Color(0xFFC026D3)
    val Accent = Color(0xFFF472B6)
    val Ai = Color(0xFF22D3EE)
    val Success = Color(0xFF22C55E)
    val Warning = Color(0xFFF59E0B)
    val Error = Color(0xFFEF4444)
    val Premium = Color(0xFFFACC15)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFFA8A3C1)

    val TrackVideo = Color(0xFF7C3AED)
    val TrackText = Color(0xFF3B82F6)
    val TrackSticker = Color(0xFFEC4899)
    val TrackSfx = Color(0xFFF97316)
    val TrackMusic = Color(0xFF22C55E)
    val TrackVoice = Color(0xFF22D3EE)
    val TrackFx = Color(0xFFA855F7)

    val Gradient = Brush.linearGradient(listOf(Primary, Magenta))
    val GradientSoft = Brush.linearGradient(listOf(Primary.copy(alpha = 0.35f), Magenta.copy(alpha = 0.25f)))
    val AiGradient = Brush.linearGradient(listOf(Color(0xFF06B6D4), Primary))

    val Tiles = listOf(
        listOf(Color(0xFF7C3AED), Color(0xFFC026D3)), listOf(Color(0xFF06B6D4), Color(0xFF3B82F6)),
        listOf(Color(0xFFF97316), Color(0xFFEC4899)), listOf(Color(0xFF22C55E), Color(0xFF06B6D4)),
        listOf(Color(0xFFFACC15), Color(0xFFF97316)), listOf(Color(0xFFEC4899), Color(0xFF8B5CF6)),
    )
    fun tile(i: Int) = Brush.linearGradient(Tiles[Math.floorMod(i, Tiles.size)])
}

private val scheme = darkColorScheme(
    primary = Tm.Primary, onPrimary = Color.White, secondary = Tm.Magenta, tertiary = Tm.Ai,
    background = Tm.Bg, onBackground = Tm.Text, surface = Tm.Surface, onSurface = Tm.Text,
    surfaceVariant = Tm.Raised, onSurfaceVariant = Tm.Muted, outline = Tm.Line, error = Tm.Error,
    surfaceContainer = Tm.Surface, surfaceContainerHigh = Tm.Raised, surfaceContainerHighest = Tm.Raised,
    surfaceContainerLow = Tm.Surface,
)

private val type = Typography(
    headlineMedium = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 34.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun ToonTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = type, content = content)
}
