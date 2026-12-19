package com.toonmaker.studio.ui.components

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.toonmaker.studio.core.plan.EditPlan
import com.toonmaker.studio.engine.render.PlanRenderer
import com.toonmaker.studio.engine.render.RenderSpec
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Playback state shared by a preview and the controls/timeline around it. */
@Stable
class PreviewController {
    var player: Player? = null
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)

    fun toggle() { val p = player ?: return; if (p.isPlaying) p.pause() else { if (p.playbackState == Player.STATE_ENDED) p.seekTo(0); p.play() } }
    fun pause() { player?.pause() }
    fun seek(ms: Long) { player?.seekTo(ms.coerceIn(0, durationMs.coerceAtLeast(0))); positionMs = ms }
}

@Composable
fun rememberPreview() = remember { PreviewController() }

/**
 * Plays an Edit Plan through Media3 CompositionPlayer: the same composition the exporter renders,
 * so filters, zoom, captions, stickers, music and SFX in the preview match the exported file.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlanPlayer(
    controller: PreviewController,
    plan: EditPlan,
    sourceUri: String,
    media: Map<String, String>,
    modifier: Modifier = Modifier,
    autoPlay: Boolean = false,
) {
    val ctx = LocalContext.current
    val player = remember { CompositionPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) {
        controller.player = player
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { controller.playing = isPlaying }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { controller.error = error.message }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release(); if (controller.player === player) controller.player = null }
    }
    LaunchedEffect(plan, sourceUri, media) {
        delay(200)
        controller.loading = true
        val composition = withContext(Dispatchers.Default) {
            runCatching { PlanRenderer.build(ctx, plan, sourceUri, media, RenderSpec(shortSide = 720, watermark = false, preview = true)) }.getOrNull()
        }
        if (composition == null) { controller.error = "Preview unavailable"; controller.loading = false; return@LaunchedEffect }
        val pos = player.currentPosition
        val wasPlaying = player.isPlaying || autoPlay
        val ok = runCatching { player.setComposition(composition); player.prepare() }
        if (ok.isFailure) {
            android.util.Log.w("ToonMaker", "preview failed", ok.exceptionOrNull())
            controller.error = "Preview unavailable"; controller.loading = false; return@LaunchedEffect
        }
        val total = plan.durationMs
        controller.durationMs = total
        player.seekTo(pos.coerceIn(0, (total - 100).coerceAtLeast(0)))
        if (wasPlaying) player.play()
        controller.loading = false
        controller.error = null
    }
    LaunchedEffect(player) {
        while (isActive) {
            if (player.isPlaying || controller.loading) controller.positionMs = player.currentPosition
            delay(40)
        }
    }
    val (aw, ah) = PlanRenderer.aspectOf(plan)
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(aw.toFloat() / ah, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(12.dp)).background(Color.Black).clickable { controller.toggle() }) {
            AndroidView(factory = {
                PlayerView(it).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    this.player = player
                }
            }, modifier = Modifier.fillMaxSize())
            if (!controller.playing && !controller.loading) {
                Box(Modifier.align(Alignment.Center).size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(34.dp))
                }
            }
            if (controller.loading) CircularProgressIndicator(Modifier.align(Alignment.Center).size(32.dp), color = Tm.Ai, strokeWidth = 3.dp)
        }
    }
}

/** Plain source playback (trim screen, before/after "Before"). */
@OptIn(UnstableApi::class)
@Composable
fun SourcePlayer(controller: PreviewController, uri: String, modifier: Modifier = Modifier, aspect: Float = 16f / 9f) {
    val ctx = LocalContext.current
    val player = remember(uri) { ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(Uri.parse(uri))); prepare() } }
    DisposableEffect(player) {
        controller.player = player
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { controller.playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) { controller.durationMs = player.duration.coerceAtLeast(0); controller.loading = false } }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release(); if (controller.player === player) controller.player = null }
    }
    LaunchedEffect(player) { while (isActive) { controller.positionMs = player.currentPosition; delay(40) } }
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(12.dp)).background(Color.Black).clickable { controller.toggle() }) {
            AndroidView(factory = { PlayerView(it).apply { useController = false; this.player = player; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT } }, modifier = Modifier.fillMaxSize())
            if (!controller.playing) Box(Modifier.align(Alignment.Center).size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(34.dp))
            }
        }
    }
}
