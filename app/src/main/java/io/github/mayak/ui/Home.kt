package io.github.mayak.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mayak.core.Geo
import io.github.mayak.core.MapLook
import io.github.mayak.core.Peer
import io.github.mayak.core.Prefs
import io.github.mayak.core.Search
import io.github.mayak.core.Stage
import io.github.mayak.core.State
import io.github.mayak.core.StyleForge
import io.github.mayak.tr
import kotlinx.coroutines.delay

private val PEEK = 372.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Home(d: Deck) {
    val s by d.book.state.collectAsState()
    val searches by d.node.searches.collectAsState()
    val line by d.node.line.collectAsState()
    val dark = LocalDark.current
    val peer = s.peer(d.chosen)
    val search = searches[d.chosen]
    val calling = search?.active == true && search.kind == "find"
    var layers by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val look = MapLook.of(s.prefs, dark, peer?.country.orEmpty(), tr("ru", "en") == "ru")
    val marks = remember(s.peers, d.chosen, d.my, dark, scheme.primary) {
        listOfNotNull(d.my?.let { Mark("me", it, scheme.primary, "", d.chosen == null, me = true) }) +
            s.peers.mapNotNull { p -> p.fix?.let { Mark(p.id, it, Hues.peer(p.color, dark), letter(p.name), p.id == d.chosen) } }
    }

    // The clock and the battery sign have to be readable on whatever map lies under them
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(look.dark, dark) {
        val bars = (view.context as? android.app.Activity)?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = !look.dark
        onDispose { bars?.isAppearanceLightStatusBars = !dark }
    }
    LaunchedEffect(Unit) { if (d.focus == null) d.look(peer?.fix) }
    LaunchedEffect(peer?.id, peer?.fix?.at) { if (peer?.fix != null && peer.address.isEmpty()) d.name(peer) }
    Company(d, search, peer)

    BottomSheetScaffold(
        sheetPeekHeight = PEEK, sheetContainerColor = scheme.surfaceContainerLow, sheetShape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
        sheetDragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(36.dp, 4.dp).clip(CircleShape).background(scheme.outlineVariant)) },
        sheetContent = { Sheet(d, s, peer, search) },
    ) {
        Box(Modifier.fillMaxSize()) {
            MapPane(look, marks, peer?.trail.orEmpty(), d.draft ?: peer?.mine?.zone, d.focus, calling, s.prefs.tilt, s.prefs.hz, PEEK - 20.dp, Modifier.fillMaxSize()) { id -> d.feel.tap(); d.chosen = id.takeIf { it != "me" }; d.look(s.peer(id)?.fix ?: d.my) }
            Row(Modifier.statusBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Link(line.isNotEmpty(), s.prefs.listen)
                Spacer(Modifier.weight(1f))
                if (s.peers.size > 1) { RoundButton(Icons.Rounded.GridView, tr("Все устройства", "All devices")) { d.feel.tap(); d.page = Page.FAMILY }; Spacer(Modifier.width(10.dp)) }
                RoundButton(Icons.Rounded.Tune, tr("Настройки", "Settings")) { d.feel.tap(); d.page = Page.SETTINGS }
            }
            // One quiet strip instead of a row of separate buttons
            Column(
                Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = PEEK + 14.dp).width(52.dp).clip(RoundedCornerShape(26.dp)).background(scheme.surfaceContainerHigh.copy(alpha = 0.96f)).padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Depth(s.prefs.tilt) { v -> d.feel.wave(0.45f, sound = false); d.book.prefs { it.copy(tilt = v, buildings = v) } }
                Dot(Icons.Rounded.Layers, tr("Карты", "Maps"), false) { d.feel.tap(); layers = true }
                Dot(Icons.Rounded.MyLocation, tr("Где я", "Where am I"), d.seeking) { d.feel.press(); d.findMe(); d.look(d.my) }
            }
            Text(
                StyleForge.credit(look), style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp), color = if (look.dark) Color(0xCCFFFFFF) else Color(0xCC1B2422), maxLines = 2,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = PEEK + 6.dp).widthIn(max = 300.dp).clip(RoundedCornerShape(6.dp)).background(if (look.dark) Color(0x66000000) else Color(0x99FFFFFF)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
    // Light bursts from the phone on the map when it has been found
    val won = search?.takeIf { it.kind == "find" && it.stage == Stage.FINAL && !it.live }?.began
    Sparks(won, listOf(peer?.let { Hues.peer(it.color, dark) } ?: scheme.primary, Color(0xFFFFC457), scheme.primary), Modifier.fillMaxSize(), Offset(0.5f, 0.33f))
    if (layers) ModalBottomSheet({ layers = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = scheme.surfaceContainerLow) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(tr("Карта", "Map"), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 6.dp, bottom = 14.dp))
            MapChoice(d, s.prefs, dark)
            if (look.kind == io.github.mayak.core.MapKind.SATELLITE && !StyleForge.sharpPhotos(look.country)) Text(
                tr("Для этой страны открытых подробных снимков нет: вблизи спутник будет мягким.", "There are no open detailed photos for this country, so the satellite view is soft up close."),
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(10.dp),
            )
        }
    }
}

/** 2D or 3D, with a thumb that slides between the two. */
@Composable
private fun Depth(deep: Boolean, set: (Boolean) -> Unit) {
    val s = MaterialTheme.colorScheme
    val at by animateFloatAsState(if (deep) 1f else 0f, spring(0.62f, 420f), label = "depth")
    Box(Modifier.press(if (deep) tr("Включить 2D", "Switch to 2D") else tr("Включить 3D", "Switch to 3D"), sink = 0.92f) { set(!deep) }.size(44.dp, 80.dp).clip(RoundedCornerShape(22.dp)).background(s.surfaceContainerLowest)) {
        Box(Modifier.offset(y = (2 + 36 * (1 - at)).dp).padding(horizontal = 2.dp).size(40.dp).clip(CircleShape).background(s.primary))
        Column {
            for ((name, on) in listOf("3D" to at, "2D" to 1 - at)) Box(Modifier.size(44.dp, 40.dp), Alignment.Center) {
                Text(name, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), color = androidx.compose.ui.graphics.lerp(s.onSurfaceVariant, s.onPrimary, on.coerceIn(0f, 1f)))
            }
        }
    }
}

@Composable
private fun Dot(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, click: () -> Unit) {
    val s = MaterialTheme.colorScheme
    Box(Modifier.press(label, sink = 0.86f, onClick = click).size(44.dp).clip(CircleShape).background(if (on) s.primaryContainer else Color.Transparent), Alignment.Center) { Icon(icon, null, Modifier.size(22.dp), if (on) s.onPrimaryContainer else s.onSurface) }
}

/** Sound and touch that go along with a search: waves while calling, a drop when a position comes, a chord at the end. */
@Composable
private fun Company(d: Deck, search: Search?, peer: Peer?) {
    val calling = search?.active == true && search.kind == "find" && !(search.live && search.stage == Stage.FINAL)
    LaunchedEffect(calling, search?.began) {
        if (!calling) return@LaunchedEffect
        var n = 0
        while (true) { d.feel.wave(if (n == 0) 1f else 0.55f, sound = n % 2 == 0); n++; delay(2400) }
    }
    LaunchedEffect(search?.began, search?.stage) {
        val began = search?.began ?: return@LaunchedEffect
        if (System.currentTimeMillis() - began > 400_000) return@LaunchedEffect
        when (search.stage) {
            Stage.FINAL -> { d.feel.found(); d.look(peer?.fix, d.my?.takeIf { m -> peer?.fix?.let { Geo.metres(it, m) < 3000 } == true }) }
            Stage.FIX, Stage.LAST -> { d.feel.drop(); d.look(peer?.fix) }
            Stage.SEEN -> if (peer?.fix != null) d.look(peer.fix)
            Stage.OK -> d.feel.lock()
            Stage.FAIL -> d.feel.fail()
            else -> Unit
        }
    }
    LaunchedEffect(search?.error, search?.active) { if (search?.error == "offline") d.feel.fail() }
}

@Composable
private fun Link(up: Boolean, wanted: Boolean) {
    val s = MaterialTheme.colorScheme
    Row(Modifier.clip(CircleShape).background(s.surfaceContainerHigh.copy(alpha = 0.96f)).height(48.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        val c = if (up) Color(0xFF35C48D) else if (wanted) Color(0xFFF0A43A) else s.outline
        Box(Modifier.size(9.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(10.dp))
        Text(if (up) tr("На связи", "Reachable") else if (wanted) tr("Подключаюсь", "Connecting") else tr("Не слушаю", "Not listening"), style = MaterialTheme.typography.titleSmall, color = s.onSurface)
    }
}

@Composable
private fun Sheet(d: Deck, s: State, peer: Peer?, search: Search?) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 20.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in s.peers) Chip(p.name, d.chosen == p.id, { Face(p.name, Hues.peer(p.color, LocalDark.current), 34.dp, d.chosen == p.id) }) { d.feel.tap(); d.chosen = p.id; d.look(p.fix) }
            Chip(tr("Этот телефон", "This phone"), d.chosen == null, { Box(Modifier.size(34.dp).clip(CircleShape).background(scheme.primary), Alignment.Center) { Icon(Icons.Rounded.PhoneAndroid, null, Modifier.size(19.dp), scheme.onPrimary) } }) { d.feel.tap(); d.chosen = null; d.look(d.my) }
            Chip(tr("Добавить", "Add"), false, { Box(Modifier.size(34.dp).clip(CircleShape).background(scheme.surfaceContainerHighest), Alignment.Center) { Icon(Icons.Rounded.Add, null, Modifier.size(20.dp), scheme.onSurface) } }) { d.feel.tap(); d.page = Page.PAIR }
        }
        if (peer != null) PeerPart(d, peer, search) else MinePart(d, s)
    }
}

@Composable
private fun Chip(label: String, on: Boolean, face: @Composable () -> Unit, click: () -> Unit) {
    val s = MaterialTheme.colorScheme
    Row(
        Modifier.press(label, onClick = click).clip(CircleShape).background(if (on) s.secondaryContainer else Color.Transparent).border(1.dp, if (on) Color.Transparent else s.outlineVariant, CircleShape).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        face(); Spacer(Modifier.width(9.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) s.onSecondaryContainer else s.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
        Spacer(Modifier.width(10.dp))
    }
}

@Composable
private fun PeerPart(d: Deck, p: Peer, search: Search?) {
    val scheme = MaterialTheme.colorScheme
    var writing by remember { mutableStateOf(false) }
    var parting by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); now = System.currentTimeMillis() } }
    val f = p.fix
    Column(Modifier.padding(horizontal = 20.dp).padding(top = 12.dp).arrive(0, p.id)) {
        Text(if (f == null) p.name else p.address.ifEmpty { "%.5f, %.5f".format(java.util.Locale.US, f.lat, f.lon) }, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val away = d.my?.let { m -> f?.let { Geo.metres(m, it) } }
        Text(
            when {
                f != null -> listOfNotNull(Say.ago(f.at, now), "±${f.acc.toInt().coerceAtLeast(1)} " + tr("м", "m"), away?.let { Say.metres(it) + tr(" от тебя", " away") }).joinToString(" · ")
                !p.linked -> tr("Ждём, когда тот телефон откроет Маяк", "Waiting for the other phone to open Mayak")
                else -> tr("Ещё не искали", "Not searched yet")
            },
            style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
        )
        val r = p.last
        Row(Modifier.padding(top = 10.dp).arrive(1, p.id).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (r != null && r.battery >= 0) Pill(if (r.charging) Icons.Rounded.BatteryChargingFull else if (r.battery < 20) Icons.Rounded.BatteryAlert else Icons.Rounded.BatteryFull, "${r.battery} %", if (r.battery < 20) scheme.error else scheme.onSurfaceVariant)
            if (r?.net == "mesh") Pill(Icons.Rounded.BluetoothSearching, tr("рядом с «${r.by}»", "near “${r.by}”"), scheme.primary)
            else if (r != null) Pill(if (r.net == "wifi") Icons.Rounded.Wifi else Icons.Rounded.SignalCellularAlt, Say.net(r.net))
            if (f != null) Pill(Icons.Rounded.SatelliteAlt, Say.source(f))
            if (f?.speed != null && f.speed > 1f) Pill(Icons.Rounded.Speed, "${(f.speed * 3.6f).toInt()} " + tr("км/ч", "km/h"))
        }
        f?.let(Say::sky)?.takeIf { it.isNotEmpty() }?.let { Text(it, Modifier.padding(top = 10.dp, start = 4.dp), style = MaterialTheme.typography.labelMedium, color = scheme.primary) }
        Spacer(Modifier.height(14.dp))
        FindButton(d, p, search)
        Row(Modifier.fillMaxWidth().padding(top = 14.dp).arrive(2, p.id), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile(Icons.Rounded.Radar, tr("Рядом", "Nearby"), Modifier.weight(1f)) { d.feel.wave(0.8f); d.nearOpen(p) }
            val ringing = p.last?.ringing == true
            Tile(if (ringing) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive, if (ringing) tr("Тише", "Stop") else tr("Сигнал", "Siren"), Modifier.weight(1f), hot = ringing) { d.feel.press(); d.node.ring(p.id, !ringing) }
            Tile(Icons.Rounded.Message, tr("Написать", "Message"), Modifier.weight(1f)) { d.feel.tap(); writing = true }
            Tile(Icons.Rounded.Directions, tr("Маршрут", "Route"), Modifier.weight(1f), enabled = f != null) { d.feel.tap(); f?.let { d.hands.route(it, p.name) } }
        }
        Group(tr("Присмотр", "Looking after")) {
            val live = search?.active == true && search.live
            Flip(Icons.Rounded.ShareLocation, tr("Следить 5 минут", "Follow for 5 minutes"), tr("Точка движется вместе с телефоном", "The dot moves with the phone"), live) { if (it) d.node.find(p.id, live = true) else d.node.stop(p.id) }
            Care(d, p)
        }
        Group(tr("Что можно телефону «${p.name}»", "What “${p.name}” may do")) {
            Flip(Icons.Rounded.LocationOn, tr("Искать этот телефон", "Look for this phone"), null, p.mayFind) { v -> d.book.peer(p.id) { it.copy(mayFind = v) } }
            Flip(Icons.Rounded.Visibility, tr("Следить постоянно", "Follow all the time"), if (p.theirs.idle) tr("Сейчас не просит", "Does not ask now") else tr("Просит: ", "Asks for: ") + io.github.mayak.phone.Keeper.words(p.theirs), p.mayWatch) { v -> d.hands.allowWatch(p.id, v) }
            Flip(Icons.Rounded.NotificationsActive, tr("Включать сигнал и писать", "Turn on the siren and write"), null, p.mayRing) { v -> d.book.peer(p.id) { it.copy(mayRing = v) } }
        }
        if (p.trail.isNotEmpty()) Group(tr("Где был", "Where it was")) {
            for (t in p.trail.asReversed().take(12)) Item(Icons.Rounded.History, Say.ago(t.at, now), "±${t.acc.toInt()} " + tr("м", "m") + " · " + Say.source(t), onClick = { d.feel.tap(); d.look(t) })
            Item(Icons.Rounded.DeleteSweep, tr("Стереть историю", "Clear history"), tint = scheme.error, onClick = { d.feel.drop(); d.book.peer(p.id) { it.copy(trail = emptyList()) } })
        }
        Group {
            Spacer(Modifier.height(15.dp))
            Item(Icons.Rounded.LinkOff, tr("Отключить этот телефон", "Disconnect this phone"), tint = scheme.error, onClick = { d.feel.tap(); parting = true })
        }
    }
    if (writing) Letter(d, p) { writing = false }
    if (parting) AlertDialog(
        { parting = false }, title = { Text(tr("Отключить «${p.name}»?", "Disconnect “${p.name}”?")) },
        text = { Text(tr("Телефоны перестанут видеть друг друга. Чтобы вернуть, нужно снова показать код.", "The phones will no longer see each other. To undo this, scan the code again.")) },
        confirmButton = { TextButton({ parting = false; d.feel.drop(); d.node.remove(p.id); d.chosen = d.book.now.peers.firstOrNull()?.id }) { Text(tr("Отключить", "Disconnect")) } },
        dismissButton = { TextButton({ parting = false }) { Text(tr("Оставить", "Keep")) } },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FindButton(d: Deck, p: Peer, search: Search?) {
    val scheme = MaterialTheme.colorScheme
    val busy = search?.active == true && !(search.live && search.stage == Stage.FINAL)
    val round by animateFloatAsState(if (busy) 26f else 36f, spring(0.6f, 400f), label = "find")
    Box(
        Modifier.press(if (busy) tr("Отменить поиск", "Cancel search") else tr("Найти", "Find"), sink = 0.97f) { d.feel.press(); if (busy) d.node.stop(p.id) else { d.node.find(p.id); if (d.my == null) d.findMe() } }
            .fillMaxWidth().height(72.dp).clip(RoundedCornerShape(round.dp)).background(if (busy) scheme.primaryContainer else scheme.primary)
            .liquid(if (busy) part(search) else 0f, scheme.onPrimaryContainer)
            .water(if (busy) scheme.onPrimaryContainer else scheme.onPrimary),
        Alignment.Center,
    ) {
        AnimatedContent(busy, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "find") { b ->
            if (!b) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.NearMe, null, Modifier.size(26.dp), scheme.onPrimary); Spacer(Modifier.width(12.dp))
                Text(tr("Найти", "Find"), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = scheme.onPrimary)
            } else Column(Modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LoadingIndicator(Modifier.size(30.dp), scheme.onPrimaryContainer); Spacer(Modifier.width(10.dp))
                    Text(progress(search), style = MaterialTheme.typography.titleMedium, color = scheme.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    val say = when {
        search == null || busy -> null
        p.last?.net == "mesh" && search.stage == Stage.FINAL -> tr("У него нет интернета, но его слышит «${p.last.by}». Место примерное.", "It has no internet, but “${p.last.by}” hears it. The place is approximate.")
        search.error.isNotEmpty() -> Say.error(search.error)
        search.needVpn -> tr("Нет ответа, а Tailscale на этом телефоне выключен. Включи его и нажми ещё раз.", "No answer, and Tailscale is off on this phone. Turn it on and try again.")
        search.waiting -> tr("Телефон не в сети. Команда подождёт его 12 часов, и он ответит сам.", "The phone is offline. The request waits for 12 hours and it will answer by itself.")
        else -> null
    }
    AnimatedVisibility(say != null) {
        Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(MaterialTheme.shapes.medium).background(scheme.tertiaryContainer).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (search?.waiting == true) Icons.Rounded.HourglassTop else Icons.Rounded.Info, null, Modifier.size(22.dp), scheme.onTertiaryContainer); Spacer(Modifier.width(12.dp))
            Column {
                Text(say.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = scheme.onTertiaryContainer)
                if (search?.waiting == true) Text(tr("Искать через Google", "Search with Google"), Modifier.padding(top = 10.dp).press(tr("Искать через Google", "Search with Google")) { d.feel.tap(); d.hands.googleFind() }.clip(RoundedCornerShape(18.dp)).background(scheme.tertiary).padding(16.dp, 9.dp), scheme.onTertiary, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

private fun progress(s: Search?): String = when {
    s == null -> ""
    s.waiting && s.stage == null && System.currentTimeMillis() - s.began < 60_000 -> tr("Слушаю вокруг твоих телефонов", "Listening around your phones")
    s.waiting -> tr("Пока молчит, жду", "Silent so far, waiting")
    s.servers == 0 -> tr("Выхожу на связь", "Connecting")
    s.stage == null && System.currentTimeMillis() - s.began > io.github.mayak.core.Node.AROUND -> tr("Слушаю вокруг твоих телефонов", "Listening around your phones")
    s.stage == null -> tr("Зову телефон", "Calling the phone")
    s.stage == Stage.SEEN -> tr("Ответил, ищет себя", "It answered, locating")
    s.stage == Stage.LAST -> tr("Уточняю место", "Making it exact")
    s.stage == Stage.FIX -> tr("Есть место, уточняю", "Got it, refining")
    else -> tr("Готово", "Done")
}

private fun part(s: Search?): Float = when { s == null -> 0f; s.servers == 0 -> 0.08f; s.stage == null -> 0.25f; s.stage == Stage.SEEN -> 0.45f; s.stage == Stage.LAST -> 0.6f; s.stage == Stage.FIX -> 0.82f; else -> 1f }

@Composable
private fun Letter(d: Deck, p: Peer, close: () -> Unit) {
    var text by remember { mutableStateOf(tr("Привет! Это мой телефон, я его потерял. Позвони, пожалуйста.", "Hi! This is my lost phone. Please call me.")) }
    var phone by remember { mutableStateOf("") }
    AlertDialog(
        close, title = { Text(tr("Сообщение на экран", "Message on the screen")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("Появится на «${p.name}» поверх блокировки.", "It appears on “${p.name}” over the lock screen."), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(text, { text = it.take(300) }, Modifier.fillMaxWidth(), label = { Text(tr("Текст", "Text")) }, minLines = 2)
                OutlinedTextField(phone, { v -> phone = v.filter { it.isDigit() || it in "+ -()" }.take(24) }, Modifier.fillMaxWidth(), label = { Text(tr("Куда звонить, если хочешь", "Number to call, optional")) }, singleLine = true)
            }
        },
        confirmButton = { TextButton({ d.feel.link(); d.node.message(p.id, text.trim(), phone.trim()); close() }, enabled = text.isNotBlank()) { Text(tr("Показать", "Show")) } },
        dismissButton = { TextButton(close) { Text(tr("Отмена", "Cancel")) } },
    )
}

@Composable
private fun MinePart(d: Deck, s: State) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 20.dp).padding(top = 12.dp).animateContentSize()) {
        if (s.peers.isEmpty()) {
            Text(tr("Добавь второй телефон", "Add another phone"), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold))
            Text(tr("Поставь Маяк на оба, на одном покажи код, на другом наведи камеру. Дальше они найдут друг друга где угодно.", "Install Mayak on both, show the code on one and scan it with the other. After that they can find each other anywhere."), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
            Box(Modifier.press(tr("Подключить телефон", "Connect a phone"), sink = 0.97f) { d.feel.press(); d.page = Page.PAIR }.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(36.dp)).background(scheme.primary).water(scheme.onPrimary), Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.QrCode2, null, Modifier.size(26.dp), scheme.onPrimary); Spacer(Modifier.width(12.dp))
                    Text(tr("Подключить телефон", "Connect a phone"), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = scheme.onPrimary)
                }
            }
        } else {
            Text(s.me.name, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold))
            Text(d.my?.let { Say.ago(it.at) + " · ±${it.acc.toInt()} " + tr("м", "m") + " · " + Say.source(it) } ?: tr("Место узнаётся только по кнопке", "The position is taken only when you ask"), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, bottom = 14.dp))
            Box(Modifier.press(tr("Показать, где я", "Show where I am"), sink = 0.97f) { d.feel.press(); d.findMe() }.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(36.dp)).background(scheme.primary).water(scheme.onPrimary), Alignment.Center) {
                Text(if (d.seeking) tr("Определяю", "Locating") else tr("Показать, где я", "Show where I am"), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = scheme.onPrimary)
            }
        }
        Checks(d, tr("Чтобы этот телефон нашёлся", "So that this phone can be found"))
    }
}