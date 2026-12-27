package io.github.mayak.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mayak.core.Fix
import io.github.mayak.core.Geo
import io.github.mayak.core.MapKind
import io.github.mayak.core.Stage
import io.github.mayak.tr

/** Every device at once on one map: a glance at the whole family, and one button to refresh them all. */
@Composable
fun FamilyScreen(d: Deck) {
    val s by d.book.state.collectAsState()
    val searches by d.node.searches.collectAsState()
    val dark = LocalDark.current
    val scheme = MaterialTheme.colorScheme
    val look = io.github.mayak.core.MapLook.of(s.prefs, dark, "", tr("ru", "en") == "ru")
    val marks = s.peers.mapNotNull { p -> p.fix?.let { Mark(p.id, it, Hues.peer(p.color, dark), letter(p.name), p.id == d.chosen) } } +
        listOfNotNull(d.my?.let { Mark("me", it, scheme.primary, "", false, me = true) })
    val anySearching = s.peers.any { searches[it.id]?.active == true }

    LaunchedEffect(Unit) { d.look(*marks.map { it.fix }.toTypedArray()) }

    Box(Modifier.fillMaxSize()) {
        MapPane(look, marks, emptyList(), null, d.focus, anySearching, s.prefs.tilt, s.prefs.hz, 150.dp, Modifier.fillMaxSize()) { id ->
            d.feel.tap(); d.chosen = id.takeIf { it != "me" }; d.look(s.peer(id)?.fix ?: d.my)
        }
        Row(Modifier.statusBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icons.AutoMirrored.Rounded.ArrowBack, tr("Назад", "Back")) { d.feel.tap(); d.page = Page.HOME }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.clip(CircleShape).background(scheme.surfaceContainerHigh.copy(alpha = 0.96f)).padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(tr("Все устройства", "All devices"), style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in s.peers) {
                    val busy = searches[p.id]?.active == true
                    Row(Modifier.press(p.name) { d.feel.tap(); d.chosen = p.id; d.look(p.fix) }.clip(CircleShape).background(scheme.surfaceContainerHigh.copy(alpha = 0.96f)).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Face(p.name, Hues.peer(p.color, dark), 30.dp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.widthIn(max = 150.dp)) {
                            Text(p.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (busy) tr("ищу…", "finding…") else p.fix?.let { Say.ago(it.at) } ?: tr("нет места", "no spot"), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1)
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                }
            }
            Box(
                Modifier.press(tr("Найти все", "Find all"), sink = 0.97f) { d.feel.press(); s.peers.forEach { d.node.find(it.id) }; if (d.my == null) d.findMe() }
                    .padding(horizontal = 14.dp).fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(scheme.primary).water(scheme.onPrimary).padding(vertical = 18.dp),
                Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.NearMe, null, Modifier.size(24.dp), scheme.onPrimary); Spacer(Modifier.width(10.dp))
                    Text(if (anySearching) tr("Ищу все…", "Finding all…") else tr("Найти все", "Find all"), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = scheme.onPrimary)
                }
            }
        }
        // the whole-family chord when every search has answered
        LaunchedEffect(anySearching) { if (!anySearching && marks.size > 1 && s.peers.all { it.last?.stage == Stage.FINAL || it.fix != null }) d.feel.found() }
    }
}