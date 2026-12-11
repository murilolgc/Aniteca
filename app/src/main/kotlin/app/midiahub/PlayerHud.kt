package app.midiahub

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlinx.coroutines.delay

private fun fmtMs(ms: Long): String {
    val t = (ms / 1000).coerceAtLeast(0); val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/**
 * Controles do vídeo no estilo do Aniyomi: título em cima, play/pause no meio (toque duplo nas laterais = ±10 s),
 * embaixo cadeado, girar tela, velocidade, "+85 s" (pular abertura), enquadrar/tela cheia e a barra de tempo.
 */
@Composable fun VideoHud(player: Player, title: String, full: Boolean, onFull: (() -> Unit)?, onBack: (() -> Unit)?, zoom: Boolean, onZoom: () -> Unit) {
    val ctx = LocalContext.current
    var show by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    var pos by remember { mutableStateOf(0L) }; var dur by remember { mutableStateOf(0L) }
    var speed by remember { mutableStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }; var dragPos by remember { mutableStateOf(0f) }
    var tick by remember { mutableStateOf(0) }
    DisposableEffect(player) {
        val l = object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying } }
        player.addListener(l); onDispose { player.removeListener(l) }
    }
    LaunchedEffect(player) { while (true) { if (!dragging) { pos = player.currentPosition; dur = player.duration.coerceAtLeast(0L) }; delay(400) } }
    LaunchedEffect(show, tick, playing, locked) { if (show && playing && !locked) { delay(3500); show = false } }
    val white = Color.White; val dim = Color(0xB3FFFFFF)
    Box(Modifier.fillMaxSize().pointerInput(locked) {
        detectTapGestures(
            onTap = { show = !show; tick++ },
            onDoubleTap = { o -> if (!locked) { val back = o.x < size.width / 2; player.seekTo((player.currentPosition + (if (back) -10_000 else 10_000)).coerceAtLeast(0L)); tick++ } })
    }) {
        if (show && locked) IconButton({ locked = false; tick++ }, Modifier.align(Alignment.BottomStart).padding(12.dp)) { Text("🔒", fontSize = 24.sp) }
        if (show && !locked) {
            Box(Modifier.fillMaxSize().background(Color(0x66000000)))
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) IconButton(onBack) { Text("←", color = white, fontSize = 26.sp) }
                Column(Modifier.weight(1f)) {
                    Text(title, color = white, maxLines = 1, style = MaterialTheme.typography.titleMedium)
                    Text("Vídeo", color = dim, style = MaterialTheme.typography.labelMedium)
                }
            }
            Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0L)); tick++ }) { Text("−10", color = white, fontSize = 18.sp) }
                IconButton({ if (playing) player.pause() else player.play(); tick++ }, Modifier.size(76.dp)) { Text(if (playing) "⏸" else "▶", color = white, fontSize = 48.sp) }
                TextButton({ player.seekTo(player.currentPosition + 10_000); tick++ }) { Text("+10", color = white, fontSize = 18.sp) }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ locked = true; show = false }) { Text("🔓", fontSize = 22.sp) }
                    IconButton({ (ctx as? Activity)?.let { a ->
                        a.requestedOrientation = if (a.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }; tick++ }) { Text("⟳", color = white, fontSize = 24.sp) }
                    TextButton({ val order = listOf(1f, 1.25f, 1.5f, 2f, 0.75f); speed = order[(order.indexOf(speed) + 1) % order.size]; player.setPlaybackSpeed(speed); tick++ }) { Text("%.2fx".format(speed), color = white) }
                    Spacer(Modifier.weight(1f))
                    FilledTonalButton({ player.seekTo(player.currentPosition + 85_000); tick++ }, contentPadding = PaddingValues(horizontal = 16.dp)) { Text("+85 s") }
                    IconButton({ onZoom(); tick++ }) { Text(if (zoom) "⤡" else "⤢", color = white, fontSize = 24.sp) }
                    if (onFull != null) IconButton({ onFull(); tick++ }) { Text(if (full) "🗗" else "⛶", color = white, fontSize = 22.sp) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fmtMs(if (dragging) dragPos.toLong() else pos), color = white, style = MaterialTheme.typography.labelLarge)
                    Slider(if (dragging) dragPos else pos.toFloat(), { dragging = true; dragPos = it; tick++ },
                        Modifier.weight(1f).padding(horizontal = 8.dp),
                        valueRange = 0f..maxOf(dur, 1L).toFloat(),
                        onValueChangeFinished = { player.seekTo(dragPos.toLong()); pos = dragPos.toLong(); dragging = false; tick++ })
                    Text(fmtMs(dur), color = white, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
