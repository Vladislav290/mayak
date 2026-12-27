package io.github.mayak.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.mayak.core.Node
import io.github.mayak.tr
import kotlin.math.hypot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PairScreen(d: Deck) {
    val s = MaterialTheme.colorScheme
    var show by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var say by remember { mutableStateOf<String?>(null) }
    // Pairing needs a server both phones can reach; the own one is looked for right here, and the code is made anew with it
    val state by d.book.state.collectAsState()
    val code = remember(state.prefs.server, state.prefs.tail) { d.node.invite() }
    LaunchedEffect(Unit) { if (state.prefs.server.isBlank()) d.hands.findServer() }
    val leave = { d.page = Page.HOME }
    DisposableEffect(Unit) { onDispose { d.node.cancelInvite() } }
    LaunchedEffect(code) {
        if (d.node.awaitGuest()) { d.chosen = d.book.now.peers.last().id; d.feel.link(); delay(300); leave() }
    }
    fun join(text: String?) {
        if (text.isNullOrBlank() || busy) return
        busy = true; say = null
        d.scope.launch(Dispatchers.Main) {
            val r = d.node.join(text)
            busy = false
            when (r) {
                Node.Pairing.OK, Node.Pairing.WAITING -> { d.chosen = d.book.now.peers.last().id; if (r == Node.Pairing.OK) d.feel.link() else d.feel.drop(); leave() }
                else -> {
                    d.feel.fail()
                    say = when (r) {
                        Node.Pairing.SELF -> tr("Это код этого же телефона", "This is this phone's own code")
                        Node.Pairing.OFFLINE -> tr("Нет интернета или серверы закрыты фильтром сети", "No internet, or the servers are blocked by the network")
                        else -> tr("Это не код Маяка", "This is not a Mayak code")
                    }
                }
            }
        }
    }
    Sub(tr("Подключить телефон", "Connect a phone"), { d.feel.tap(); leave() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).clip(RoundedCornerShape(28.dp)).background(s.surfaceContainer).padding(5.dp)) {
                Half(Icons.Rounded.QrCode2, tr("Показать код", "Show code"), show, Modifier.weight(1f)) { d.feel.tap(); show = true }
                Half(Icons.Rounded.QrCodeScanner, tr("Сканировать", "Scan"), !show, Modifier.weight(1f)) { d.feel.tap(); show = false; d.hands.scan(::join) }
            }
            AnimatedContent(show, label = "pair") { first ->
                if (first) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(40.dp)).background(Color.White).padding(26.dp)) { Code(code, Modifier.fillMaxWidth().aspectRatio(1f)) }
                    Text(tr("Открой Маяк на другом телефоне, нажми «Добавить» → «Сканировать» и наведи камеру.", "Open Mayak on the other phone, tap “Add” → “Scan” and point the camera here."), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 12.dp, vertical = 18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LoadingIndicator(Modifier.size(28.dp)); Spacer(Modifier.width(10.dp))
                        Text(tr("Жду другой телефон. Код живёт 10 минут.", "Waiting for the other phone. The code lasts 10 minutes."), style = MaterialTheme.typography.bodyMedium, color = s.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(18.dp))
                    Wide(Icons.Rounded.ContentCopy, tr("Скопировать код текстом", "Copy the code as text")) { d.feel.drop(); d.hands.copy(code) }
                } else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1.1f).clip(RoundedCornerShape(40.dp)).background(s.primaryContainer).water(s.onPrimaryContainer), Alignment.Center) {
                        if (busy) LoadingIndicator(Modifier.size(96.dp), s.onPrimaryContainer) else Icon(Icons.Rounded.QrCodeScanner, null, Modifier.size(110.dp), s.onPrimaryContainer)
                    }
                    Text(if (busy) tr("Соединяю телефоны", "Connecting the phones") else tr("Наведи камеру на код другого телефона", "Point the camera at the other phone's code"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 18.dp))
                    Wide(Icons.Rounded.PhotoCamera, tr("Открыть камеру", "Open the camera"), main = true) { d.feel.press(); d.hands.scan(::join) }
                    Spacer(Modifier.height(10.dp))
                    Wide(Icons.Rounded.ContentPaste, tr("Вставить код из буфера", "Paste a code")) { d.feel.tap(); join(d.hands.paste()) }
                }
            }
            say?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = s.error, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp)) }
            Text(tr("Код это ключ к месту обоих телефонов. Показывай его только своим.", "The code is the key to both phones' positions. Show it only to people you trust."), style = MaterialTheme.typography.bodySmall, color = s.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 18.dp))
        }
    }
}

@Composable
private fun Half(icon: ImageVector, text: String, on: Boolean, modifier: Modifier, click: () -> Unit) {
    val s = MaterialTheme.colorScheme
    Row(modifier.press(text, onClick = click).clip(RoundedCornerShape(24.dp)).background(if (on) s.primary else Color.Transparent).height(50.dp), Arrangement.Center, Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), if (on) s.onPrimary else s.onSurfaceVariant); Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, color = if (on) s.onPrimary else s.onSurface)
    }
}

@Composable
fun Wide(icon: ImageVector, text: String, main: Boolean = false, click: () -> Unit) {
    val s = MaterialTheme.colorScheme
    Row(Modifier.press(text, sink = 0.97f, onClick = click).fillMaxWidth().height(60.dp).clip(RoundedCornerShape(30.dp)).background(if (main) s.primary else s.secondaryContainer).water(if (main) s.onPrimary else s.onSecondaryContainer), Arrangement.Center, Alignment.CenterVertically) {
        val c = if (main) s.onPrimary else s.onSecondaryContainer
        Icon(icon, null, Modifier.size(22.dp), c); Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = c)
    }
}

fun qr(text: String): BitMatrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H, EncodeHintType.MARGIN to 0))

/**
 * Our own QR: round modules that flow together, soft finder eyes, and a small beacon in the middle. Drawn dark on white
 * at high error correction, so it stays easy for any camera to read. [PairShots] decodes it back to prove it still works.
 */
@Composable
private fun Code(text: String, modifier: Modifier) {
    val m = remember(text) { qr(text) }
    val ink = Color(0xFF0E3B32); val lamp = Color(0xFFFFC457)
    Canvas(modifier.semantics { contentDescription = tr("Код для подключения", "Pairing code") }) {
        val n = m.width; val u = size.width / n; val c = n / 2f
        // A clear disc in the middle for the beacon; high ECC fills in for the modules it covers
        val hole = n * 0.105f
        fun eye(x: Int, y: Int) = (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7)
        fun free(x: Int, y: Int) = m[x, y] && !eye(x, y) && hypot(x + 0.5f - c, y + 0.5f - c) > hole
        for (y in 0 until n) for (x in 0 until n) if (free(x, y)) {
            drawCircle(ink, u * 0.47f, Offset((x + 0.5f) * u, (y + 0.5f) * u))
            // Neighbours join up, which keeps enough ink for older cameras
            if (x + 1 < n && free(x + 1, y)) drawRect(ink, Offset((x + 0.5f) * u, (y + 0.03f) * u), Size(u, u * 0.94f))
            if (y + 1 < n && free(x, y + 1)) drawRect(ink, Offset((x + 0.03f) * u, (y + 0.5f) * u), Size(u * 0.94f, u))
        }
        for ((x, y) in listOf(0 to 0, n - 7 to 0, 0 to n - 7)) finder(x * u, y * u, u, ink)
        beacon(Offset(size.width / 2f, size.height / 2f), hole * u * 1.18f, ink, lamp)
    }
}

/** A finder eye: a rounded square, a white gap, a rounded pupil. Scanners read these as the plain three-square corners. */
private fun DrawScope.finder(x: Float, y: Float, u: Float, ink: Color) {
    drawRoundRect(ink, Offset(x, y), Size(7 * u, 7 * u), CornerRadius(2.4f * u))
    drawRoundRect(Color.White, Offset(x + u, y + u), Size(5 * u, 5 * u), CornerRadius(1.5f * u))
    drawRoundRect(ink, Offset(x + 2 * u, y + 2 * u), Size(3 * u, 3 * u), CornerRadius(1f * u))
}

/** The little lighthouse in the middle: a white plate, a tower, a warm light. */
private fun DrawScope.beacon(c: Offset, r: Float, ink: Color, lamp: Color) {
    drawCircle(Color.White, r, c)
    drawCircle(ink.copy(alpha = 0.18f), r, c, style = Stroke(r * 0.05f))
    val h = r * 0.62f; val w = r * 0.30f
    drawPath(Path().apply {
        moveTo(c.x - w * 0.62f, c.y - h * 0.1f); lineTo(c.x + w * 0.62f, c.y - h * 0.1f)
        lineTo(c.x + w, c.y + h); lineTo(c.x - w, c.y + h); close()
    }, ink)
    drawPath(Path().apply { moveTo(c.x - w * 0.8f, c.y - h * 0.1f); lineTo(c.x + w * 0.8f, c.y - h * 0.1f); lineTo(c.x, c.y - h * 0.62f); close() }, ink)
    drawCircle(lamp, r * 0.2f, Offset(c.x, c.y - h * 0.2f))
}