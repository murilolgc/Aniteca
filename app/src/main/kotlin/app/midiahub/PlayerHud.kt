package app.midiahub

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlinx.coroutines.delay

private fun fmtMs(ms: Long): String {
    val t = (ms / 1000).coerceAtLeast(0); val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/** Ícones do player desenhados à mão, todos brancos e sem fundo (emoji do sistema saem coloridos e com fundo próprio, por isso não são usados). */
private enum class HudIcon { PLAY, PAUSE, BACK, LOCK, UNLOCK, ROTATE, ZOOM_IN, ZOOM_OUT, FULL, FULL_EXIT }

private val HUD_WHITE = Color.White

@Composable private fun HudGlyph(icon: HudIcon, size: androidx.compose.ui.unit.Dp = 26.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val sw = w * 0.09f
        val line = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(w * x, h * y)
        fun seg(a: Offset, b: Offset) = drawLine(HUD_WHITE, a, b, strokeWidth = sw, cap = StrokeCap.Round)
        when (icon) {
            HudIcon.PLAY -> drawPath(Path().apply { moveTo(w * 0.24f, h * 0.14f); lineTo(w * 0.88f, h * 0.5f); lineTo(w * 0.24f, h * 0.86f); close() }, HUD_WHITE)
            HudIcon.PAUSE -> {
                drawRoundRect(HUD_WHITE, p(0.20f, 0.14f), Size(w * 0.22f, h * 0.72f), CornerRadius(w * 0.05f))
                drawRoundRect(HUD_WHITE, p(0.58f, 0.14f), Size(w * 0.22f, h * 0.72f), CornerRadius(w * 0.05f))
            }
            HudIcon.BACK -> { seg(p(0.82f, 0.5f), p(0.18f, 0.5f)); seg(p(0.18f, 0.5f), p(0.46f, 0.22f)); seg(p(0.18f, 0.5f), p(0.46f, 0.78f)) }
            HudIcon.LOCK, HudIcon.UNLOCK -> {
                drawRoundRect(HUD_WHITE, p(0.2f, 0.45f), Size(w * 0.6f, h * 0.42f), CornerRadius(w * 0.08f))
                if (icon == HudIcon.LOCK) {   // argola fechada
                    drawArc(HUD_WHITE, 180f, 180f, false, p(0.3f, 0.12f), Size(w * 0.4f, h * 0.7f), style = line)
                } else {                      // argola aberta (cadeado destravado)
                    drawArc(HUD_WHITE, 180f, 150f, false, p(0.3f, 0.06f), Size(w * 0.4f, h * 0.7f), style = line)
                    seg(p(0.3f, 0.41f), p(0.3f, 0.46f))
                }
            }
            HudIcon.ROTATE -> {
                drawArc(HUD_WHITE, -50f, 280f, false, p(0.16f, 0.16f), Size(w * 0.68f, h * 0.68f), style = line)
                drawPath(Path().apply { moveTo(w * 0.80f, h * 0.10f); lineTo(w * 0.82f, h * 0.36f); lineTo(w * 0.58f, h * 0.30f); close() }, HUD_WHITE)
            }
            HudIcon.ZOOM_IN -> { // ampliar: setas para fora, nos dois cantos
                seg(p(0.55f, 0.45f), p(0.85f, 0.15f)); seg(p(0.85f, 0.15f), p(0.62f, 0.15f)); seg(p(0.85f, 0.15f), p(0.85f, 0.38f))
                seg(p(0.45f, 0.55f), p(0.15f, 0.85f)); seg(p(0.15f, 0.85f), p(0.38f, 0.85f)); seg(p(0.15f, 0.85f), p(0.15f, 0.62f))
            }
            HudIcon.ZOOM_OUT -> { // enquadrar: setas para dentro
                seg(p(0.85f, 0.15f), p(0.58f, 0.42f)); seg(p(0.58f, 0.42f), p(0.58f, 0.2f)); seg(p(0.58f, 0.42f), p(0.8f, 0.42f))
                seg(p(0.15f, 0.85f), p(0.42f, 0.58f)); seg(p(0.42f, 0.58f), p(0.42f, 0.8f)); seg(p(0.42f, 0.58f), p(0.2f, 0.58f))
            }
            HudIcon.FULL -> corners(false, w, h, sw)
            HudIcon.FULL_EXIT -> corners(true, w, h, sw)
        }
    }
}

/** Quatro cantos (tela cheia); "dentro" = os cantos viram para dentro (sair da tela cheia). */
private fun DrawScope.corners(inward: Boolean, w: Float, h: Float, sw: Float) {
    val a = 0.14f; val b = 0.36f
    fun l(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(HUD_WHITE, Offset(w * x1, h * y1), Offset(w * x2, h * y2), strokeWidth = sw, cap = StrokeCap.Round)
    if (!inward) {
        l(a, b, a, a); l(a, a, b, a); l(1 - b, a, 1 - a, a); l(1 - a, a, 1 - a, b)
        l(a, 1 - b, a, 1 - a); l(a, 1 - a, b, 1 - a); l(1 - b, 1 - a, 1 - a, 1 - a); l(1 - a, 1 - a, 1 - a, 1 - b)
    } else {
        val c = 0.40f; val d = 0.20f
        l(c, d, c, c); l(c, c, d, c); l(1 - c, d, 1 - c, c); l(1 - c, c, 1 - d, c)
        l(c, 1 - d, c, 1 - c); l(c, 1 - c, d, 1 - c); l(1 - c, 1 - d, 1 - c, 1 - c); l(1 - c, 1 - c, 1 - d, 1 - c)
    }
}

/**
 * Controles do vídeo no estilo do Aniyomi: título em cima, play/pause no meio (toque duplo nas laterais = ±10 s),
 * embaixo cadeado, girar tela, velocidade, "+85 s" (pular abertura), enquadrar/tela cheia e a barra de tempo.
 * Tudo em branco, sem fundo colorido; ao aparecer, um escurecimento preto (em degradê) fica atrás e mostra o nome do vídeo.
 */
@Composable fun VideoHud(player: Player, title: String, full: Boolean, onFull: (() -> Unit)?, onBack: (() -> Unit)?, zoom: Boolean, onZoom: () -> Unit) {
    val ctx = LocalContext.current
    var show by remember { mutableStateOf(true) }
    var rotLocked by remember { mutableStateOf(false) }   // cadeado: só trava a rotação da tela (os controles continuam funcionando)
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
    LaunchedEffect(show, tick, playing) { if (show && playing) { delay(3500); show = false } }
    val white = HUD_WHITE
    val whiteText = ButtonDefaults.textButtonColors(contentColor = white)
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        detectTapGestures(
            onTap = { show = !show; tick++ },
            onDoubleTap = { o -> val back = o.x < size.width / 2; player.seekTo((player.currentPosition + (if (back) -10_000 else 10_000)).coerceAtLeast(0L)); tick++ })
    }) {
        if (show) {
            // "blur" preto atrás dos controles: escuro em cima (nome do vídeo) e embaixo (botões e barra), mais leve no meio
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xF0000000), Color(0x73000000), Color(0x73000000), Color(0xF0000000)))))
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) IconButton(onBack) { HudGlyph(HudIcon.BACK, 26.dp) }
                Text(title, Modifier.weight(1f).padding(end = 8.dp), color = white, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            }
            Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0L)); tick++ }, colors = whiteText) { Text("−10", color = white, fontSize = 18.sp) }
                IconButton({ if (playing) player.pause() else player.play(); tick++ }, Modifier.size(76.dp)) { HudGlyph(if (playing) HudIcon.PAUSE else HudIcon.PLAY, 48.dp) }
                TextButton({ player.seekTo(player.currentPosition + 10_000); tick++ }, colors = whiteText) { Text("+10", color = white, fontSize = 18.sp) }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({
                        rotLocked = !rotLocked
                        (ctx as? Activity)?.let { a ->
                            val land = a.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                            a.requestedOrientation = if (rotLocked) ActivityInfo.SCREEN_ORIENTATION_LOCKED
                                else if (land) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT }
                        tick++ }) { HudGlyph(if (rotLocked) HudIcon.LOCK else HudIcon.UNLOCK, 24.dp) }
                    IconButton({ (ctx as? Activity)?.let { a ->
                        val land = a.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                        a.requestedOrientation = if (land) (if (rotLocked) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT) else (if (rotLocked) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) }; tick++ }) { HudGlyph(HudIcon.ROTATE, 24.dp) }
                    TextButton({ val order = listOf(1f, 1.25f, 1.5f, 2f, 0.75f); speed = order[(order.indexOf(speed) + 1) % order.size]; player.setPlaybackSpeed(speed); tick++ }, colors = whiteText) { Text("%.2fx".format(speed), color = white) }
                    Spacer(Modifier.weight(1f))
                    TextButton({ player.seekTo(player.currentPosition + 85_000); tick++ }, colors = whiteText) { Text("+85 s", color = white) }
                    IconButton({ onZoom(); tick++ }) { HudGlyph(if (zoom) HudIcon.ZOOM_OUT else HudIcon.ZOOM_IN, 24.dp) }
                    if (onFull != null) IconButton({ onFull(); tick++ }) { HudGlyph(if (full) HudIcon.FULL_EXIT else HudIcon.FULL, 24.dp) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fmtMs(if (dragging) dragPos.toLong() else pos), color = white, style = MaterialTheme.typography.labelLarge)
                    Slider(if (dragging) dragPos else pos.toFloat(), { dragging = true; dragPos = it; tick++ },
                        Modifier.weight(1f).padding(horizontal = 8.dp),
                        valueRange = 0f..maxOf(dur, 1L).toFloat(),
                        colors = SliderDefaults.colors(thumbColor = white, activeTrackColor = white, inactiveTrackColor = Color(0x55FFFFFF)),
                        onValueChangeFinished = { player.seekTo(dragPos.toLong()); pos = dragPos.toLong(); dragging = false; tick++ })
                    Text(fmtMs(dur), color = white, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
