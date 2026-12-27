package io.github.mayak.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mayak.core.Fix
import io.github.mayak.tr
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A tap that gives way under the finger. */
fun Modifier.press(label: String? = null, enabled: Boolean = true, sink: Float = 0.96f, role: Role = Role.Button, onClick: () -> Unit): Modifier = composed {
    val touch = remember { MutableInteractionSource() }
    val down by touch.collectIsPressedAsState()
    val k by animateFloatAsState(if (down && enabled) sink else 1f, spring(0.55f, 900f), label = "press")
    graphicsLayer { scaleX = k; scaleY = k }.then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .clickable(touch, null, enabled, role = role, onClick = onClick)
}

/** Waves that spread from wherever the surface is touched, like a finger put into water. */
fun Modifier.water(color: Color, onTouch: () -> Unit = {}): Modifier = composed {
    val waves = remember { mutableStateListOf<Pair<Offset, Animatable<Float, *>>>() }
    val scope = rememberCoroutineScope()
    pointerInput(Unit) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false)
            val a = Animatable(0f); val w = d.position to a
            waves += w; onTouch()
            scope.launch { a.animateTo(1f, tween(1500, easing = LinearEasing)); waves -= w }
            waitForUpOrCancellation()
        }
    }.drawWithContent {
        drawContent()
        for ((at, a) in waves) for (i in 0..2) {
            val t = a.value * 1.25f - i * 0.12f
            if (t <= 0f || t >= 1f) continue
            val out = 1 - (1 - t) * (1 - t)
            drawCircle(color.copy(alpha = 0.34f * (1 - t) / (1 + i * 0.6f)), hypot(size.width, size.height) * 0.62f * out, at, style = Stroke((9 - 6 * t).dp.toPx() * (1 - i * 0.22f)))
        }
    }
}

@Composable
fun Group(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 18.dp, top = 20.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large), verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
    }
}

/** One line of a list: icon, two texts, and whatever stands at the end. */
@Composable
fun Item(
    icon: ImageVector?, title: String, note: String? = null, tint: Color = MaterialTheme.colorScheme.primary, onClick: (() -> Unit)? = null, end: @Composable (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(24.dp), tint); Spacer(Modifier.width(16.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (end != null) { Spacer(Modifier.width(12.dp)); end() }
    }
}

@Composable
fun Flip(icon: ImageVector?, title: String, note: String? = null, on: Boolean, change: (Boolean) -> Unit) {
    val feel = LocalFeel.current
    val set = { v: Boolean -> feel.tap(); change(v) }
    Item(icon, title, note, onClick = { set(!on) }) { Switch(on, set, Modifier.semantics { contentDescription = title }) }
}

/** A soft square with an icon and a word below. */
@Composable
fun Tile(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, hot: Boolean = false, onClick: () -> Unit) {
    val s = MaterialTheme.colorScheme
    Column(modifier.press(label, enabled, 0.92f, onClick = onClick).graphicsLayer { alpha = if (enabled) 1f else 0.4f }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().heightIn(min = 58.dp).clip(MaterialTheme.shapes.medium).background(if (hot) s.tertiaryContainer else s.secondaryContainer), Alignment.Center) {
            Icon(icon, null, Modifier.size(26.dp), if (hot) s.onTertiaryContainer else s.onSecondaryContainer)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, size: Dp = 48.dp, on: Boolean = false, shape: Shape = CircleShape, onClick: () -> Unit) {
    val s = MaterialTheme.colorScheme
    Box(modifier.press(label, sink = 0.88f, onClick = onClick).size(size).clip(shape).background(if (on) s.primary else s.surfaceContainerHigh.copy(alpha = 0.96f)), Alignment.Center) {
        Icon(icon, null, Modifier.size(size * 0.48f), if (on) s.onPrimary else s.onSurface)
    }
}

@Composable
fun Pill(icon: ImageVector, text: String, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Row(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

/** The round sign of a phone: its colour and first letter. */
@Composable
fun Face(name: String, color: Color, size: Dp, chosen: Boolean = false) {
    val r by animateFloatAsState(if (chosen) 0.32f else 0.5f, spring(0.6f, Spring.StiffnessMediumLow), label = "face")
    Box(Modifier.size(size).clip(RoundedCornerShape((r * 100).roundToInt())).background(color), Alignment.Center) {
        Text(letter(name), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = if (LocalDark.current) Color(0xFF10201C) else Color.White)
    }
}

fun letter(name: String) = name.trim().firstOrNull()?.uppercase() ?: "?"

object Say {
    private fun ru(n: Long, one: String, few: String, many: String) = when { n % 100 in 11..14 -> many; n % 10 == 1L -> one; n % 10 in 2..4 -> few; else -> many }

    fun ago(at: Long, now: Long = System.currentTimeMillis()): String {
        val s = (now - at).coerceAtLeast(0) / 1000; val m = s / 60; val h = m / 60; val d = h / 24
        return when {
            s < 45 -> tr("только что", "just now")
            m < 1 -> tr("минуту назад", "a minute ago")
            m < 60 -> tr("$m мин назад", "$m min ago")
            h < 24 -> tr("$h ч назад", "$h h ago")
            else -> tr("$d ${ru(d, "день", "дня", "дней")} назад", if (d == 1L) "yesterday" else "$d days ago")
        }
    }

    fun metres(m: Double): String = when {
        m < 10 -> tr("%.1f м", "%.1f m").format(m).let { if (tr("r", "e") == "r") it.replace('.', ',') else it }
        m < 1000 -> "${m.roundToInt()} " + tr("м", "m")
        m < 20_000 -> tr("%.1f км", "%.1f km").format(m / 1000).let { if (tr("r", "e") == "r") it.replace('.', ',') else it }
        else -> "${(m / 1000).roundToInt()} " + tr("км", "km")
    }

    fun net(n: String) = when (n) { "wifi" -> "Wi‑Fi"; "cell" -> tr("Мобильная сеть", "Mobile data"); "wire" -> tr("Кабель", "Cable"); "mesh" -> tr("Без интернета", "No internet"); "" -> tr("Нет сети", "No network"); else -> tr("Сеть", "Network") }

    fun error(e: String) = when (e) {
        "offline" -> tr("На этом телефоне нет интернета", "This phone is offline")
        "ask" -> tr("Там появилось уведомление. Нажми в нём «Разрешить».", "A notification appeared there. Tap “Allow” in it.")
        "denied" -> tr("На том телефоне это запрещено", "The other phone does not allow this")
        "no_perm" -> tr("На том телефоне нет разрешения на геолокацию", "The other phone has no location permission")
        "loc_off" -> tr("На том телефоне геолокация выключена", "Location is turned off on the other phone")
        "no_bg" -> tr("На том телефоне геолокация не разрешена «всегда»", "Location is not allowed “all the time” there")
        "no_fix" -> tr("Телефон ответил, но место определить не смог", "The phone answered but could not find its position")
        "no_ble" -> tr("Там выключен Bluetooth, ищем по звуку", "Bluetooth is off there, using sound")
        else -> tr("Не получилось", "It did not work")
    }

    private val SYSTEMS = mapOf("G" to "GPS", "R" to "GLONASS", "E" to "Galileo", "C" to "BeiDou", "J" to "QZSS", "I" to "NavIC", "S" to "SBAS")
    /** Which satellites gave the position, the strongest system first. */
    fun sky(f: Fix) = Regex("([GRECJIS])(\\d{1,2})").findAll(f.sky).joinToString(" · ") { (if (it.groupValues[1] == "R") tr("ГЛОНАСС", "GLONASS") else SYSTEMS.getValue(it.groupValues[1])) + " " + it.groupValues[2] }

    fun source(f: Fix) = when { f.source == "mesh" -> "Bluetooth"; f.sats >= 4 -> tr("${f.sats} ${ru(f.sats.toLong(), "спутник", "спутника", "спутников")}", "${f.sats} satellites"); f.source == "google" -> "Google"; f.source == "gps" -> "GPS"; f.source == "last" -> tr("последнее известное", "last known"); else -> tr("сеть", "network") }
}

@Composable
fun Tinted(color: Color, content: @Composable () -> Unit) = CompositionLocalProvider(LocalContentColor provides color, content = content)