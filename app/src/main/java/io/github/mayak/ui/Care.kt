package io.github.mayak.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mayak.core.Peer
import io.github.mayak.core.Zone
import io.github.mayak.tr
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Updates by the clock and the zone whose edge gives an alarm. */
@Composable
fun Care(d: Deck, p: Peer) {
    val s = MaterialTheme.colorScheme
    var open by remember(p.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(s.surfaceContainer).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Update, null, Modifier.size(24.dp), s.primary); Spacer(Modifier.width(16.dp))
            Text(tr("Обновлять место само", "Update by itself"), style = MaterialTheme.typography.bodyLarge)
        }
        Row(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(s.surfaceContainerHighest).padding(4.dp)) {
            for ((m, name) in listOf(0 to tr("Нет", "Off"), 15 to tr("15 мин", "15 min"), 30 to tr("30 мин", "30 min"), 60 to tr("1 час", "1 hour"))) {
                val on = p.mine.every == m
                Box(Modifier.weight(1f).press(tr("Обновлять: ", "Update: ") + name) { d.feel.tap(); if (!on) d.node.watch(p.id, p.mine.copy(every = m)) }.height(42.dp).clip(RoundedCornerShape(21.dp)).background(if (on) s.primary else Color.Transparent), Alignment.Center) {
                    Text(name, style = MaterialTheme.typography.labelLarge, color = if (on) s.onPrimary else s.onSurface)
                }
            }
        }
    }
    val zone = p.mine.zone
    Item(
        Icons.Rounded.Fence, tr("Граница", "Zone"),
        if (zone == null) tr("Сообщить, если телефон уедет, например из города", "Tell me when the phone leaves, for example the town") else "${zone.name.ifBlank { tr("Круг", "Circle") }} · ${reach(zone.radius)}",
        onClick = { if (p.fix != null || zone != null) { d.feel.tap(); open = !open } else d.feel.fail() },
    ) { Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = s.onSurfaceVariant) }
    AnimatedVisibility(open) { ZoneEdit(d, p) { open = false } }
    AnimatedVisibility(!p.mine.idle && !p.agreed) {
        Item(Icons.Rounded.HourglassTop, tr("Ждёт согласия", "Waiting for consent"), tr("Нажми «Разрешить» в уведомлении на «${p.name}».", "Tap “Allow” in the notification on “${p.name}”."), tint = s.tertiary)
    }
}

/** 300 m to 50 km on a scale where every step feels the same. */
private fun metresAt(k: Float) = 300.0 * (50_000.0 / 300.0).pow(k.toDouble())
private fun placeOf(m: Double) = (ln(m / 300.0) / ln(50_000.0 / 300.0)).toFloat().coerceIn(0f, 1f)
fun reach(m: Double) = if (m < 1000) "${(m / 50).roundToInt() * 50} " + tr("м", "m") else Say.metres(if (m < 10_000) (m / 100).roundToInt() * 100.0 else (m / 1000).roundToInt() * 1000.0).replace(",0", "").replace(".0", "")

@Composable
private fun ZoneEdit(d: Deck, p: Peer, done: () -> Unit) {
    val s = MaterialTheme.colorScheme
    val old = p.mine.zone
    val town = p.address.substringAfterLast(", ", "").ifBlank { tr("Город", "Town") }
    var k by remember { mutableFloatStateOf(placeOf(old?.radius ?: 8000.0)) }
    // A new zone is laid around the place where the phone is now; an old one keeps its place
    fun zone() = Zone(old?.lat ?: p.fix!!.lat, old?.lon ?: p.fix!!.lon, metresAt(k), if (metresAt(k) > 3000) town else if (metresAt(k) > 900) tr("Район", "District") else tr("Дом", "Home"))
    DisposableEffect(Unit) { val z = zone(); d.draft = z; d.fit(z); onDispose { d.draft = null } }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(s.surfaceContainer).padding(16.dp)) {
        Text("${zone().name} · ${reach(metresAt(k))}", style = MaterialTheme.typography.titleMedium)
        Slider(k, { v -> if ((v * 24).toInt() != (k * 24).toInt()) d.feel.tick(0.3f + 0.4f * v); k = v; d.draft = zone() }, Modifier.semantics { contentDescription = tr("Размер границы", "Size of the zone") }, onValueChangeFinished = { d.fit(zone()) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((m, name) in listOf(300.0 to tr("Дом", "Home"), 2000.0 to tr("Район", "District"), 8000.0 to tr("Город", "Town"), 50_000.0 to tr("Край", "Region")))
                Box(Modifier.weight(1f).press(tr("Граница: ", "Zone: ") + name) { d.feel.drop(); k = placeOf(m); d.draft = zone(); d.fit(zone()) }.height(40.dp).clip(RoundedCornerShape(20.dp)).background(s.secondaryContainer), Alignment.Center) { Text(name, style = MaterialTheme.typography.labelLarge, color = s.onSecondaryContainer) }
        }
        Text(tr("Уведомление придёт, когда телефон выйдет за круг, и ещё раз, когда вернётся.", "You are told when the phone leaves the circle and once more when it is back."), style = MaterialTheme.typography.bodySmall, color = s.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
        Wide(Icons.Rounded.NotificationsActive, if (old == null) tr("Включить границу", "Turn the zone on") else tr("Сохранить", "Save"), main = true) { d.feel.lock(); d.node.watch(p.id, p.mine.copy(zone = zone())); done() }
        if (old != null) { Spacer(Modifier.height(8.dp)); Wide(Icons.Rounded.Close, tr("Убрать границу", "Remove the zone")) { d.feel.drop(); d.node.watch(p.id, p.mine.copy(zone = null)); done() } }
    }
}