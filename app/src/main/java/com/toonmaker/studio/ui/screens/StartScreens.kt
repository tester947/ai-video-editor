package com.toonmaker.studio.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toonmaker.studio.ui.components.GradientButton
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.nav.R
import com.toonmaker.studio.ui.nav.goHome
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun BrandMark(size: Int = 96) {
    val inf = rememberInfiniteTransition(label = "glow")
    val g by inf.animateFloat(0.92f, 1.06f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "s")
    Box(Modifier.size(size.dp).scale(g).clip(RoundedCornerShape((size / 4).dp)).background(Tm.Gradient), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Movie, null, tint = Color.White, modifier = Modifier.size((size * 0.55f).dp))
        Icon(Icons.Filled.AutoAwesome, null, tint = Tm.Ai, modifier = Modifier.align(Alignment.TopEnd).padding((size / 10).dp).size((size / 4).dp))
    }
}

/** 1. Splash */
@Composable
fun SplashScreen() {
    val nav = LocalNav.current
    val studio = LocalStudio.current
    LaunchedEffect(Unit) {
        delay(700)
        val next = when {
            !studio.settings.state.value.onboarded -> R.ONBOARD
            studio.pendingImport.value.isNotEmpty() -> R.TYPE
            else -> R.HOME
        }
        nav.navigate(next) { popUpTo(R.SPLASH) { inclusive = true } }
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Tm.Bg, Color(0xFF2A0F55), Tm.Bg))), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BrandMark(120)
            Spacer(Modifier.height(24.dp))
            Text("ToonMaker\nAI Studio", color = Tm.Text, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, lineHeight = 38.sp)
            Text("AI Video Editor", color = Tm.Muted, fontSize = 16.sp)
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(48.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Tm.Ai, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp)); Text("Loading...", color = Tm.Muted)
        }
    }
}

private data class Page(val title: String, val body: String, val icon: ImageVector, val chips: List<String>, val brush: Brush)

/** 2-4. Onboarding */
@Composable
fun OnboardingScreen() {
    val nav = LocalNav.current
    val pages = listOf(
        Page("Edit Videos with AI", "Just describe what you want and get a professional video instantly.", Icons.Filled.Chat, listOf("Make it a 30s short", "Add captions"), Tm.tile(0)),
        Page("Rich Creative Assets", "Emojis, sounds, music, effects, text styles and transitions, all built in and free.", Icons.Filled.EmojiEmotions, listOf("Auto Captions", "Emoji & Stickers", "Effects & Transitions"), Tm.tile(5)),
        Page("Save Time with AI", "From long video to short, attractive video in minutes. Works offline, no account needed.", Icons.Filled.RocketLaunch, listOf("Offline", "Free", "No sign-in"), Tm.tile(1)),
    )
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().background(Tm.Bg).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp)) {
            Spacer(Modifier.weight(1f))
            Text("Skip", color = Tm.Muted, modifier = Modifier.clickable { nav.navigate(R.LOGIN) { popUpTo(R.ONBOARD) { inclusive = true } } }.padding(8.dp))
        }
        HorizontalPager(pager, Modifier.weight(1f)) { i ->
            val p = pages[i]
            Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(200.dp).clip(CircleShape).background(p.brush))
                    Icon(p.icon, null, tint = Color.White, modifier = Modifier.size(96.dp))
                    p.chips.forEachIndexed { k, c ->
                        val align = listOf(Alignment.TopStart, Alignment.TopEnd, Alignment.BottomStart)[k % 3]
                        Text(c, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(align).rotate(if (k % 2 == 0) -6f else 6f).clip(RoundedCornerShape(10.dp)).background(Tm.tile(k + 2)).padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
                Spacer(Modifier.height(32.dp))
                Text(p.title, color = Tm.Text, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(p.body, color = Tm.Muted, fontSize = 16.sp, textAlign = TextAlign.Center)
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.Center) {
            repeat(pages.size) { i -> Box(Modifier.padding(4.dp).height(8.dp).width(if (pager.currentPage == i) 24.dp else 8.dp).clip(CircleShape).background(if (pager.currentPage == i) Tm.Primary else Tm.Raised)) }
        }
        val last = pager.currentPage == pages.size - 1
        GradientButton(if (last) "Get Started" else "Next", onClick = {
            if (last) nav.navigate(R.LOGIN) { popUpTo(R.ONBOARD) { inclusive = true } } else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
        }, modifier = Modifier.padding(24.dp), icon = if (last) Icons.Filled.Check else Icons.AutoMirrored.Filled.ArrowForward)
    }
}

/** 5. Login / sign up — the app works fully offline; accounts come with cloud sync later. */
@Composable
fun LoginScreen() {
    val nav = LocalNav.current
    val studio = LocalStudio.current
    var info by remember { mutableStateOf<String?>(null) }
    fun go() { studio.settings.update { it.copy(onboarded = true) }; nav.goHome() }
    Column(Modifier.fillMaxSize().background(Tm.Bg).systemBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(40.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BrandMark(56); Spacer(Modifier.width(12.dp))
            Text("ToonMaker\nAI Studio", color = Tm.Text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 26.sp)
        }
        Spacer(Modifier.height(48.dp))
        LoginButton("Continue with Google", Icons.Filled.AccountCircle) { info = "Google" }
        LoginButton("Continue with Email", Icons.Filled.Email) { info = "Email" }
        Row(Modifier.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(1.dp).background(Tm.Line)); Text("  OR  ", color = Tm.Muted); Box(Modifier.weight(1f).height(1.dp).background(Tm.Line))
        }
        LoginButton("Offline Mode", Icons.Filled.CloudOff, sub = "Use without internet", highlight = true) { go() }
        Spacer(Modifier.weight(1f))
        Text("Your videos never leave your phone. By continuing, you agree to the Terms & Privacy Policy.", color = Tm.Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
    info?.let { which ->
        AlertDialog(
            onDismissRequest = { info = null },
            confirmButton = { TextButton(onClick = { info = null; go() }) { Text("Continue offline") } },
            title = { Text("$which sign-in") },
            text = { Text("ToonMaker works fully on your phone with no account. Sign-in will arrive with optional cloud sync of projects. Everything else, including AI editing, works now.") },
        )
    }
}

@Composable
private fun LoginButton(text: String, icon: ImageVector, sub: String? = null, highlight: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Tm.Surface)
            .border(1.dp, if (highlight) Tm.Primary else Tm.Line, RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (highlight) Tm.Ai else Tm.Text)
        Spacer(Modifier.width(14.dp))
        Column { Text(text, color = Tm.Text, fontWeight = FontWeight.SemiBold); if (sub != null) Text(sub, color = Tm.Muted, fontSize = 12.sp) }
    }
}
