package io.github.mayak.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mayak.near.NearView
import io.github.mayak.phone.Feel
import io.github.mayak.tr
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The last metres. The whole screen warms from night to green while the phone comes closer, the rings close in, and every
 * beat is felt. The arrow appears once enough steps were taken to know the direction.
 */
@Composable
fun NearScreen(d: Deck) {
    val s by d.book.state.collectAsState()
    val p = s.peer(d.chosen)
    val v by d.hands.near.collectAsState()
    val calls by d.node.searches.collectAsState()
    val call = calls[d.chosen]?.takeIf { it.kind == "near" }
    val warm by animateFloatAsState(v.warmth, tween(700), label = "warm")
    val now by rememberUpdatedState(v)

    LaunchedEffect(Unit) {
        while (true) { // the beat itself: pause, fullness and pitch all follow the distance
            val w = now.warmth
            if (now.metres != null) d.feel.beat(w, sound = true)
            delay(if (now.metres != null) Feel.beatGap(w) else 400)
        }
    }
    LaunchedEffect(v.arrow != null) { if (v.arrow != null) d.feel.lock() }
    val here = (v.metres ?: 99f) < 0.6f
    LaunchedEffect(here) { if (here) d.feel.found() }

    val deep = lerp(Color(0xFF061210), Color(0xFF0A5A49), warm); val lit = lerp(Color(0xFF124A40), Color(0xFF1FAE7E), warm)
    val ink = Color(0xFFF1FFFA)
    val accent by animateColorAsState(if (warm > 0.75f) Color.White else Color(0xFFFFD27A), label = "accent")
    Box(Modifier.fillMaxSize().reveal(Offset(0.15f, 0.92f)).deepWater({ warm }, deep, lit, Color(0xFF2FD694)) { d.feel.wave(0.7f, sound = false) }) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(tr("Ищу рядом", "Looking nearby"), style = MaterialTheme.typography.labelLarge, color = ink.copy(alpha = 0.72f))
        Text(p?.name.orEmpty(), style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold), color = ink, maxLines = 1)
        Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) { Dial(v, warm, ink, accent, Modifier.fillMaxWidth().aspectRatio(1f)) }
        Rolling(
            v.metres?.let { (if (v.exact) "" else "≈ ") + (if (v.exact) Say.metres(it.toDouble()) else roughly(it)) } ?: "· · ·",
            MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.ExtraBold, fontSize = 72.sp, lineHeight = 76.sp, letterSpacing = (-1.5).sp, fontFeatureSettings = "tnum"), ink, growing = v.trend > 0,
        )
        Text(
            when {
                here -> tr("Он здесь", "It is right here")
                v.arrow != null && abs(v.arrow!!) < 25 -> tr("Прямо", "Straight ahead")
                v.arrow != null && abs(v.arrow!!) > 140 -> tr("Сзади", "Behind you")
                v.arrow != null -> if (v.arrow!! > 0) tr("Правее", "To the right") else tr("Левее", "To the left")
                v.hold -> tr("Постой 3 секунды, настраиваю слух", "Stand still for 3 seconds, tuning in")
                v.sound && v.steps < 4 -> tr("Пройди несколько шагов", "Take a few steps")
                v.sound -> tr("Поверни в сторону и пройди ещё, появится стрелка", "Turn aside and walk on, the arrow will appear")
                v.metres != null && v.trend < -0.4f -> tr("Теплее", "Warmer")
                v.metres != null && v.trend > 0.4f -> tr("Холоднее", "Colder")
                v.metres != null -> tr("Ходи по кругу, смотри на метры", "Walk around and watch the metres")
                call?.error == "offline" || call?.error == "denied" -> Say.error(call.error)
                call?.waiting == true -> tr("Телефон не отвечает. Для поиска рядом ему нужен интернет.", "The phone does not answer. It needs internet to start.")
                else -> tr("Бужу телефон. Подойди туда, где он может быть", "Waking the phone. Go where it might be")
            },
            style = MaterialTheme.typography.titleLarge, color = ink, textAlign = TextAlign.Center, minLines = 2, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp),
        )
        Text(
            listOfNotNull(if (v.radio) "Bluetooth" else null, if (v.sound) tr("звук", "sound") else null, if (v.exact) tr("${v.steps} шагов", "${v.steps} steps") else null).joinToString(" · ").ifEmpty { " " },
            style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 16.dp),
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
            Knob(Icons.Rounded.VolumeUp, tr("Громкий импульс", "Loud pulse"), s.prefs.loudPulse, ink) { d.feel.tap(); p?.let { d.nearLoud(it, !s.prefs.loudPulse) } }
            Knob(Icons.Rounded.Close, tr("Закончить", "Finish"), true, ink) { d.feel.drop(); d.nearClose(p) }
            Knob(Icons.Rounded.NotificationsActive, tr("Сигнал", "Siren"), false, ink) { d.feel.press(); p?.let { d.node.ring(it.id, true, 10) } }
        }
    }
    Sparks(here.takeIf { it }, listOf(Color.White, Color(0xFFFFD27A), Color(0xFF9CFFD8)), Modifier.fillMaxSize(), Offset(0.5f, 0.40f), 70)
    }
}

/** Bluetooth alone does not know centimetres, so it is not shown with any. */
private fun roughly(m: Float): String = if (m < 0.75f) Say.metres(0.5) else "${if (m < 10) Math.round(m).coerceAtLeast(1) else Math.round(m / 5) * 5} " + tr("м", "m")

@Composable
private fun Knob(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, ink: Color, click: () -> Unit) {
    Column(Modifier.width(108.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.press(label, sink = 0.88f, onClick = click).background(if (on) ink else ink.copy(alpha = 0.16f), androidx.compose.foundation.shape.CircleShape).padding(20.dp)) {
            androidx.compose.material3.Icon(icon, null, tint = if (on) Color(0xFF0E3B32) else ink)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.85f), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Dial(v: NearView, warm: Float, ink: Color, accent: Color, modifier: Modifier) {
    var t by remember { mutableLongStateOf(0L) }
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { var last = 0L; while (true) withFrameMillis { if (last != 0L) phase += (it - last) / Feel.beatGap(v.warmth).toFloat().coerceAtLeast(260f); last = it; t = it } }
    // The arrow turns the short way round
    var turn by remember { mutableFloatStateOf(0f) }
    v.arrow?.let { a -> val d = ((a - turn) % 360 + 540) % 360 - 180; if (abs(d) > 1f) turn += d }
    val angle by animateFloatAsState(turn, spring(0.7f, 120f), label = "arrow")
    val shown by animateFloatAsState(if (v.arrow != null) 1f else 0f, spring(0.55f, 200f), label = "shown")
    Canvas(modifier) {
        val c = center; val r = size.minDimension / 2
        // Waves run inwards: they gather at the phone we are looking for
        for (i in 0..4) {
            val k = ((phase * 0.35f + i / 5f) % 1f)
            val out = 1f - k; val a = sin(PI * k).toFloat()
            drawCircle(ink.copy(alpha = 0.34f * a), r * (0.30f + 0.70f * out), c, style = Stroke((1.5f + 5f * k * (0.4f + warm)).dp.toPx()))
        }
        // A ring of dots, thicker towards the direction once it is known
        val n = 60
        for (i in 0 until n) {
            val deg = i * 360f / n; val off = abs(((deg - angle) % 360 + 540) % 360 - 180) // degrees away from where the arrow points
            val wave = 0.5f + 0.5f * sin(phase * 2 * PI + i * 0.42).toFloat()
            val toward = 1f - off / 52f
            val big = 1.6f + 1.5f * wave * (1 - shown) + 7f * toward.coerceAtLeast(0f) * shown
            val at = deg * PI / 180
            drawCircle(if (shown > 0.5f && toward > 0.3f) accent else ink.copy(alpha = 0.55f), big.dp.toPx() / 1.5f, Offset(c.x + r * 0.86f * sin(at).toFloat(), c.y - r * 0.86f * cos(at).toFloat()))
        }
        if (shown > 0.02f) rotate(angle, c) {
            val h = r * 0.46f * shown
            drawPath(Path().apply {
                moveTo(c.x, c.y - h); cubicTo(c.x + h * 0.16f, c.y - h * 0.55f, c.x + h * 0.52f, c.y + h * 0.35f, c.x + h * 0.66f, c.y + h * 0.72f)
                cubicTo(c.x + h * 0.70f, c.y + h * 0.90f, c.x + h * 0.5f, c.y + h * 0.95f, c.x, c.y + h * 0.55f)
                cubicTo(c.x - h * 0.5f, c.y + h * 0.95f, c.x - h * 0.70f, c.y + h * 0.90f, c.x - h * 0.66f, c.y + h * 0.72f)
                cubicTo(c.x - h * 0.52f, c.y + h * 0.35f, c.x - h * 0.16f, c.y - h * 0.55f, c.x, c.y - h); close()
            }, accent)
        }
        if (shown < 0.98f) {
            val k = 1 - shown; val beat = 1f + 0.10f * sin(phase * 2 * PI).toFloat()
            drawCircle(ink.copy(alpha = 0.16f * k), r * 0.30f * beat, c)
            drawCircle(ink.copy(alpha = 0.9f * k), r * (0.09f + 0.14f * warm) * beat, c)
            if (v.hold) drawCircle(accent.copy(alpha = k), r * 0.42f, c, style = Stroke(4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 18f), phase * 40)))
        }
    }
}