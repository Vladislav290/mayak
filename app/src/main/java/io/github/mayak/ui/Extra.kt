package io.github.mayak.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.mayak.core.Seal
import io.github.mayak.tr
import kotlin.math.sin

/** The lighthouse of the icon: a warm light that breathes, two slow beams, and a calm sea. */
@Composable
fun Lighthouse(modifier: Modifier, tower: Color, sea: Color) {
    var t by remember { mutableFloatStateOf(0.6f) }
    LaunchedEffect(Unit) { var first = 0L; while (true) withFrameMillis { if (first == 0L) first = it; t = 0.6f + (it - first) / 1000f } }
    val light = Color(0xFFFFC457)
    Canvas(modifier.clipToBounds()) {
        val u = size.minDimension / 100f; val c = Offset(center.x, size.height * 0.36f); val shore = size.height * 0.80f
        for (side in 0..1) rotate(-14f + 9f * sin(t * 0.55f) + side * 180f, c) {
            val far = size.maxDimension
            drawPath(Path().apply { moveTo(c.x, c.y - 2.2f * u); lineTo(c.x + far, c.y - far * 0.20f); lineTo(c.x + far, c.y + far * 0.20f); lineTo(c.x, c.y + 2.2f * u); close() }, Brush.horizontalGradient(listOf(light.copy(alpha = 0.42f), light.copy(alpha = 0f)), c.x, c.x + 78 * u))
        }
        for (i in 0..2) { val k = (t / 3.4f + i / 3f) % 1f; drawCircle(light.copy(alpha = 0.55f * (1 - k) * (1 - k)), (11 + 40 * k) * u, c, style = Stroke((2.2f - 1.4f * k) * u)) }
        drawCircle(Brush.radialGradient(listOf(light.copy(alpha = 0.55f), light.copy(alpha = 0f)), c, 24 * u), 24 * u, c)
        // Tower, gallery, lamp room, roof
        drawPath(Path().apply { moveTo(c.x - 5.4f * u, c.y + 9.5f * u); lineTo(c.x + 5.4f * u, c.y + 9.5f * u); lineTo(c.x + 9.5f * u, shore + 6 * u); lineTo(c.x - 9.5f * u, shore + 6 * u); close() }, tower)
        drawRoundRect(tower, Offset(c.x - 8.4f * u, c.y + 6.6f * u), Size(16.8f * u, 3.4f * u), CornerRadius(1.7f * u))
        drawCircle(light, (6.2f + 0.35f * sin(t * 2.2f)) * u, c)
        drawPath(Path().apply { moveTo(c.x - 7.2f * u, c.y - 5.6f * u); quadraticTo(c.x, c.y - 14.5f * u, c.x + 7.2f * u, c.y - 5.6f * u); close() }, tower)
        for (row in 0..2) drawPath(Path().apply {
            val y = shore + row * 5.2f * u; moveTo(0f, size.height); lineTo(0f, y)
            var x = 0f; while (x <= size.width + 8) { lineTo(x, y + (1.5f + row * 0.4f) * u * sin(x / (11 * u) + t * (0.9f + row * 0.35f) + row * 1.9f)); x += 6f }
            lineTo(size.width, size.height); close()
        }, sea.copy(alpha = 0.34f + row * 0.22f))
    }
}

/** Two quiet pages: one button makes the anonymous profile, then the few permissions that matter. */
@Composable
fun WelcomeScreen(d: Deck, start: () -> Unit) {
    val s = MaterialTheme.colorScheme
    var made by remember { mutableStateOf(false) }
    val state by d.book.state.collectAsState()
    AnimatedContent(made, label = "welcome") { second ->
        if (!second) Column(Modifier.fillMaxSize().background(s.surface).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(bottomStart = 44.dp, bottomEnd = 44.dp)).background(s.primaryContainer).water(s.onPrimaryContainer) { d.feel.wave(0.8f) }) { Lighthouse(Modifier.fillMaxSize(), s.onPrimaryContainer, s.primary) }
            Text(tr("Маяк", "Mayak"), style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.ExtraBold), modifier = Modifier.padding(top = 30.dp))
            Text(tr("Найдёт твои телефоны", "Finds your phones"), style = MaterialTheme.typography.titleMedium, color = s.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 30.dp))
            Column(Modifier.padding(horizontal = 24.dp)) {
                Wide(Icons.Rounded.Add, tr("Создать", "Create"), main = true) { d.feel.wave(1f); d.book.change { it.copy(me = it.me.copy(id = Seal.newId(), inbox = Seal.newInbox())) }; made = true }
            }
            Text(tr("Анонимно. Без почты, номера и пароля.", "Anonymous. No email, number or password."), style = MaterialTheme.typography.bodyMedium, color = s.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp, bottom = 26.dp))
        } else Column(Modifier.fillMaxSize().background(s.surface).verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(tr("Профиль создан", "Profile created"), style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(top = 28.dp))
            Text(tr("${tag(state.me.id)} · ключи есть только на этом телефоне", "${tag(state.me.id)} · the keys exist only on this phone"), style = MaterialTheme.typography.bodyLarge, color = s.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            Checks(d, tr("Чтобы этот телефон нашёлся", "So that this phone can be found"))
            Text(tr("Место узнаётся только по кнопке. Кого ищут, тот всегда видит уведомление.", "The position is taken only when asked for. The phone being looked for always shows a notification."), style = MaterialTheme.typography.bodyMedium, color = s.onSurfaceVariant, modifier = Modifier.padding(vertical = 18.dp, horizontal = 6.dp))
            Wide(Icons.Rounded.NearMe, tr("Готово", "Done"), main = true) { d.feel.found(); start() }
        }
    }
}

/** The anonymous name of a profile, short enough to compare by eye. */
fun tag(id: String) = id.take(8).uppercase().chunked(4).joinToString("·")
/** Shown over the lock screen of the phone that is being looked for. */
@Composable
fun AlertScreen(from: String, text: String, phone: String, siren: Boolean, onStop: () -> Unit, onCall: () -> Unit) {
    val s = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(s.surface).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(bottomStart = 44.dp, bottomEnd = 44.dp)).background(s.primaryContainer)) { Lighthouse(Modifier.fillMaxSize(), s.onPrimaryContainer, s.primary) }
        Column(Modifier.padding(horizontal = 24.dp).padding(top = 26.dp, bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (siren) tr("Этот телефон ищут", "Someone is looking for this phone") else text, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold), color = s.onSurface, textAlign = TextAlign.Center)
        Text(if (siren) tr("Сигнал включил «$from»", "“$from” turned on the siren") else tr("Пишет «$from»", "From “$from”"), style = MaterialTheme.typography.titleMedium, color = s.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp, bottom = 26.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (phone.isNotBlank() && !siren) Wide(Icons.Rounded.Call, tr("Позвонить $phone", "Call $phone"), main = true, click = onCall)
            Wide(Icons.Rounded.Check, if (siren) tr("Нашёлся", "Found it") else tr("Понятно", "OK"), main = siren || phone.isBlank(), click = onStop)
        }
        }
    }
}

@Composable
fun MayakScreens(d: Deck) {
    androidx.compose.animation.AnimatedContent(
        d.page, label = "page",
        transitionSpec = {
            val deeper = targetState != Page.HOME
            if (targetState == Page.NEAR) androidx.compose.animation.ContentTransform(androidx.compose.animation.EnterTransition.None, androidx.compose.animation.ExitTransition.KeepUntilTransitionsFinished, 1f)
            else (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260)) + androidx.compose.animation.scaleIn(initialScale = if (deeper) 0.92f else 1.06f)) togetherWithFade (if (deeper) 1.05f else 0.93f)
        },
    ) { page ->
        when (page) {
            Page.HOME -> Home(d)
            Page.FAMILY -> FamilyScreen(d)
            Page.PAIR -> PairScreen(d)
            Page.NEAR -> NearScreen(d)
            Page.SETTINGS -> SettingsScreen(d)
            Page.WELCOME -> WelcomeScreen(d) { d.book.prefs { it.copy(welcomed = true) }; d.hands.listen(true); d.page = Page.HOME }
        }
    }
}

private infix fun androidx.compose.animation.EnterTransition.togetherWithFade(scale: Float): androidx.compose.animation.ContentTransform =
    androidx.compose.animation.ContentTransform(this, androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(180)) + androidx.compose.animation.scaleOut(targetScale = scale))