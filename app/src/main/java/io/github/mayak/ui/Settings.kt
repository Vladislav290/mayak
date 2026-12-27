package io.github.mayak.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.mayak.BuildConfig
import io.github.mayak.core.MapKind
import io.github.mayak.core.Prefs
import io.github.mayak.core.Seal
import io.github.mayak.core.Server
import io.github.mayak.core.ThemeMode
import io.github.mayak.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun Sub(title: String, back: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).statusBarsPadding().imePadding()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icons.AutoMirrored.Rounded.ArrowBack, tr("Назад", "Back"), onClick = back)
            Spacer(Modifier.width(14.dp))
            Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold))
        }
        content()
    }
}

@Composable
fun SettingsScreen(d: Deck) {
    val s by d.book.state.collectAsState()
    val p = s.prefs
    val line by d.node.line.collectAsState()
    val scheme = MaterialTheme.colorScheme
    fun set(f: (Prefs) -> Prefs) { d.book.prefs(f) }
    var pending by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var made by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); tick++ } }
    val adminOn = remember(tick) { d.hands.deviceAdmin() }
    // Protective switches need the owner passcode once one is set; without a passcode they act at once
    fun guard(why: String, act: () -> Unit) { if (p.lock.isEmpty()) act() else { d.feel.tap(); pending = why to act } }
    Sub(tr("Настройки", "Settings"), { d.feel.tap(); d.page = Page.HOME }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 28.dp)) {
            Group(tr("Тема", "Theme")) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((mode, name, icon) in listOf(
                        Triple(ThemeMode.SYSTEM, tr("Система", "System"), Icons.Rounded.BrightnessAuto), Triple(ThemeMode.LIGHT, tr("Светлая", "Light"), Icons.Rounded.LightMode),
                        Triple(ThemeMode.DARK, tr("Тёмная", "Dark"), Icons.Rounded.DarkMode), Triple(ThemeMode.AMOLED, "AMOLED", Icons.Rounded.Contrast),
                    )) {
                        val on = p.theme == mode
                        Column(
                            Modifier.weight(1f).press(name, sink = 0.93f) { d.feel.tap(); set { it.copy(theme = mode) } }.clip(MaterialTheme.shapes.medium).background(if (on) scheme.primary else scheme.surfaceContainer).padding(vertical = 14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(icon, null, Modifier.size(24.dp), if (on) scheme.onPrimary else scheme.onSurfaceVariant)
                            Text(name, style = MaterialTheme.typography.labelMedium, color = if (on) scheme.onPrimary else scheme.onSurface, modifier = Modifier.padding(top = 6.dp), maxLines = 1)
                        }
                    }
                }
            }
            Group(tr("Цвет", "Colour")) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (h in listOf(-1) + Hues.all) {
                        val on = p.hue == h
                        Box(
                            Modifier.press(if (h < 0) tr("Цвета обоев", "Wallpaper colours") else "$h°", sink = 0.88f) { d.feel.tap(); set { it.copy(hue = h) } }.size(54.dp).clip(RoundedCornerShape(if (on) 18.dp else 27.dp))
                                .background(if (h < 0) scheme.surfaceContainerHighest else Hues.tone(0.68f, 0.13f, h.toFloat())),
                            Alignment.Center,
                        ) {
                            if (on) Icon(Icons.Rounded.Check, null, tint = if (h < 0) scheme.onSurface else Color.White)
                            else if (h < 0) Icon(Icons.Rounded.Wallpaper, null, tint = scheme.onSurface)
                        }
                    }
                }
            }
            Group(tr("Плавность", "Smoothness")) {
                val top = remember { d.hands.topHz() }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(scheme.surfaceContainer).padding(5.dp)) {
                    for ((hz, name) in listOf(120 to tr("120 Гц", "120 Hz"), 60 to tr("60 Гц", "60 Hz"), 0 to tr("Авто", "Auto"))) {
                        val on = p.hz == hz
                        Box(Modifier.weight(1f).press(name) { d.feel.tap(); set { it.copy(hz = hz) } }.height(48.dp).clip(RoundedCornerShape(24.dp)).background(if (on) scheme.primary else Color.Transparent), Alignment.Center) {
                            Text(name, style = MaterialTheme.typography.titleSmall, color = if (on) scheme.onPrimary else scheme.onSurface)
                        }
                    }
                }
                if (top < 118) Text(tr("Экран этого телефона умеет до $top Гц, столько он и покажет.", "This screen goes up to $top Hz, so that is what you get."), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 18.dp, top = 6.dp))
            }
            Group(tr("Карта", "Map")) { MapChoice(d, p, LocalDark.current) }
            Group(tr("Своя сеть", "Your own network")) {
                val up = remember(tick) { d.hands.vpnActive() }
                Item(
                    Icons.Rounded.Lan, if (up) tr("Tailscale включён", "Tailscale is on") else tr("Tailscale выключен", "Tailscale is off"),
                    if (up) null else tr("Нужен только вне дома. Нажми, чтобы открыть.", "Needed only away from home. Tap to open it."), tint = if (up) scheme.primary else scheme.outline,
                    onClick = { d.feel.tap(); d.hands.openTailscale() },
                ) { Icon(Icons.Rounded.ChevronRight, null, tint = scheme.onSurfaceVariant) }
                var busy by remember { mutableStateOf(false) }
                val full = p.server.isNotBlank() && p.tail.isNotBlank()
                Item(
                    if (p.server.isBlank()) Icons.Rounded.Search else Icons.Rounded.Dns,
                    if (busy) tr("Ищу твой сервер", "Looking for your server") else if (p.server.isBlank()) tr("Найти мой сервер", "Find my server") else if (full) tr("Твой сервер работает везде", "Your server works everywhere") else tr("Твой сервер работает дома", "Your server works at home"),
                    if (p.server.isBlank()) tr("Сам найдётся в домашнем Wi‑Fi, вводить ничего не надо", "Found in the home Wi‑Fi by itself, nothing to type") else if (full) tr("Остальные телефоны узнают его сами", "The other phones learn it by themselves") else tr("Включи Tailscale на телефоне с сервером, и он станет доступен отовсюду", "Turn Tailscale on on the phone with the server to reach it from anywhere"),
                    tint = if (p.server.isBlank()) scheme.outline else scheme.primary,
                    onClick = { if (!busy) { busy = true; d.feel.press(); d.scope.launch { if (d.hands.findServer()) d.feel.link() else d.feel.fail(); busy = false } } },
                ) { Icon(Icons.Rounded.Refresh, null, tint = scheme.onSurfaceVariant) }
                Flip(Icons.Rounded.VpnLock, tr("Напоминать про Tailscale", "Remind about Tailscale"), tr("Предупредит, если он выключен", "Warns when it is off"), p.guardVpn) { v -> set { it.copy(guardVpn = v) } }
                val held = remember(tick) { d.hands.vpnHeld() }
                val sz = remember(tick) { d.hands.shizuku() }
                Flip(
                    Icons.Rounded.Lock, tr("Держать Tailscale включённым", "Keep Tailscale on"),
                    when { held -> tr("Включён и защищён от выключения. Через Shizuku.", "On and protected. Via Shizuku."); sz == "ready" -> tr("Shizuku готов — можно включить", "Shizuku is ready"); sz == "need_grant" -> tr("Разреши Маяку в Shizuku", "Grant Mayak in Shizuku"); else -> tr("Нужен Shizuku или совместимый форк (Sui, Shevery)", "Needs Shizuku or a compatible fork") },
                    held,
                ) { v ->
                    if (v) when (sz) {
                        "ready" -> { if (!d.hands.setVpnHold(true)) d.feel.fail() else d.feel.lock() }
                        "need_grant" -> d.hands.requestShizuku()
                        else -> { d.feel.fail(); d.hands.openTailscale() }
                    } else guard(tr("Выключить защиту Tailscale", "Turn off the Tailscale hold")) { d.hands.setVpnHold(false) }
                }
            }
            Group(tr("Без интернета", "Without internet")) {
                Flip(Icons.Rounded.BluetoothSearching, tr("Находить через мои телефоны", "Find through my other phones"), tr("Телефон без сети тихо зовёт по Bluetooth, а другие твои телефоны рядом передают место", "A phone without a network calls quietly over Bluetooth, and your other phones nearby pass the place on"), p.mesh) { v -> set { it.copy(mesh = v) } }
                Item(Icons.Rounded.TravelExplore, tr("Сеть Google", "Google's network"), tr("Включи «Поиск офлайн-устройств», режим «Везде»: тогда помогут и чужие телефоны", "Turn on “Find your offline devices”, everywhere: then strangers' phones help too"), onClick = { d.feel.tap(); d.hands.googleOffline() }) { Icon(Icons.Rounded.ChevronRight, null, tint = scheme.onSurfaceVariant) }
            }
            Group(tr("Отклик", "Feedback")) {
                Flip(Icons.Rounded.Vibration, tr("Вибрация", "Vibration"), tr("Волны, захват, сближение", "Waves, lock-on, getting closer"), p.haptics) { v -> set { it.copy(haptics = v) }; if (v) d.feel.wave(1f, sound = false) }
                Flip(Icons.Rounded.GraphicEq, tr("Звуки", "Sounds"), null, p.sounds) { v -> set { it.copy(sounds = v) }; if (v) d.feel.found() }
            }
            Group(tr("Этот телефон", "This phone")) {
                var name by remember { mutableStateOf(s.me.name) }
                Box(Modifier.background(scheme.surfaceContainer, RoundedCornerShape(6.dp)).padding(14.dp)) {
                    OutlinedTextField(name, { v -> name = v.take(40); if (name.isNotBlank()) d.book.change { it.copy(me = it.me.copy(name = name.trim())) } }, Modifier.fillMaxWidth(), label = { Text(tr("Имя, которое видят другие", "The name others see")) }, singleLine = true)
                }
                Flip(Icons.Rounded.Sensors, tr("Быть на связи", "Stay reachable"), tr("Одно спящее соединение, без GPS и опроса", "One sleeping connection, no GPS, no polling"), p.listen) { v -> if (v) { set { it.copy(listen = true) }; d.hands.listen(true) } else guard(tr("Выключить «Быть на связи»", "Turn off staying reachable")) { set { it.copy(listen = false) }; d.hands.listen(false) } }
                Flip(Icons.Rounded.BatteryAlert, tr("Последнее место перед разрядкой", "Last position before the battery dies"), tr("Отправит место само, один раз, когда заряд почти кончился", "Sends the position once by itself when the battery is almost empty"), p.lastWords) { v -> set { it.copy(lastWords = v) } }
            }
Group(tr("Защита", "Protection")) {
                Flip(Icons.Rounded.Lock, tr("Защита от удаления", "Hard to uninstall"), tr("Пока включено, приложение нельзя удалить обычным способом", "While on, the app cannot be uninstalled the usual way"), adminOn) { v ->
                    if (v) d.hands.setDeviceAdmin(true) else guard(tr("Выключить защиту от удаления", "Turn off uninstall protection")) { d.hands.setDeviceAdmin(false) }
                }
                if (p.lock.isEmpty()) Item(Icons.Rounded.Password, tr("Пароль на выключение", "Passcode to turn things off"), tr("Пароль владельца. Без него нельзя выключить трекинг или защиту ни на одном телефоне.", "The owner passcode. Without it, tracking and protection cannot be turned off on any phone."), onClick = { d.feel.press(); val code = Seal.newCode(); d.node.lock(Seal.makeLock(code)); made = code }) { Icon(Icons.Rounded.ChevronRight, null, tint = scheme.onSurfaceVariant) }
                else {
                    Item(Icons.Rounded.VpnKey, tr("Сменить пароль", "Change the passcode"), if (p.owner) tr("Ты владелец", "You are the owner") else tr("Пароль пришёл от владельца", "Set by the owner"), onClick = { guard(tr("Сменить пароль владельца", "Change the owner passcode")) { val code = Seal.newCode(); d.node.lock(Seal.makeLock(code)); made = code } }) {}
                    Item(Icons.Rounded.LockOpen, tr("Убрать пароль", "Remove the passcode"), null, tint = scheme.error, onClick = { guard(tr("Убрать пароль владельца", "Remove the owner passcode")) { d.node.lock("") } }) {}
                }
            }
            Checks(d, tr("Готовность", "Readiness"))
            Group(tr("Связь", "Connection")) {
                Item(Icons.Rounded.Cloud, line.joinToString(", ") { it.label }.ifEmpty { tr("Нет соединения", "Not connected") }, tr("Серверы видят только шифр и адрес в сети. Ключ есть лишь у твоих телефонов.", "The servers see only sealed blocks and a network address. The key exists only on your phones."))
                var typing by remember { mutableStateOf(false) }
                if (typing) OwnServer(d, p) else Item(Icons.Rounded.Edit, tr("Вписать сервер вручную", "Type a server by hand"), null, onClick = { d.feel.tap(); typing = true }) {}
            }
            Text(
                tr("Маяк ${BuildConfig.VERSION_NAME}\nКарты: OpenFreeMap, OpenMapTiles, OpenStreetMap, OpenTopoMap, EOX, картографические службы стран. Движок: MapLibre.", "Mayak ${BuildConfig.VERSION_NAME}\nMaps: OpenFreeMap, OpenMapTiles, OpenStreetMap, OpenTopoMap, EOX, national map offices. Engine: MapLibre."),
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(18.dp),
            )
        }
    }
    pending?.let { (why, act) -> AskCode(p.lock, why, d.feel, { pending = null }) { pending = null; act() } }
    made?.let { NewCode(it) { made = null } }
}

/** The address of an own relay. It is tried before it is saved, and the paired phones learn it by themselves. */
@Composable
private fun OwnServer(d: Deck, p: Prefs) {
    val scheme = MaterialTheme.colorScheme
    var own by remember(p.server) { mutableStateOf(p.server) }
    var say by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val at = Server.parse(own)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(scheme.surfaceContainer).padding(14.dp)) {
        OutlinedTextField(
            own, { own = it.trim().take(200); say = null }, Modifier.fillMaxWidth(), isError = own.isNotBlank() && at == null, singleLine = true, label = { Text(tr("Свой сервер", "Your own server")) },
            placeholder = { Text("mqtt://mayak:…@192.168.1.10:8810") },
            supportingText = { Text(say ?: if (own.isNotBlank() && at == null) tr("Из интернета нужен адрес wss:// или mqtts://", "From the internet use wss:// or mqtts://") else tr("Адрес из журнала сервера. Второй телефон узнает его сам.", "The address from the server log. The other phone learns it by itself.")) },
        )
        if (own != p.server) Wide(Icons.Rounded.Dns, if (busy) tr("Проверяю", "Checking") else if (own.isBlank()) tr("Убрать сервер", "Remove the server") else tr("Подключить", "Connect"), main = true) {
            if (busy || (own.isNotBlank() && at == null)) { d.feel.fail(); return@Wide }
            d.feel.press()
            if (at == null) d.book.prefs { it.copy(server = "", tail = "", onlyMine = false) }
            else { busy = true; d.scope.launch { if (d.node.probe(at)) { d.book.prefs { it.copy(server = own, tail = "") }; d.node.shareServer(); d.feel.link() } else { say = tr("Сервер не отвечает или ключ неверный", "No answer, or the key is wrong"); d.feel.fail() }; busy = false } }
        }
    }
    if (p.server.isNotBlank()) Flip(Icons.Rounded.Lock, tr("Никогда не брать чужие", "Never use public ones"), tr("Сейчас публичные включаются, только если твой сервер молчит. С этим переключателем телефон тогда не найдётся совсем.", "Public servers step in only when yours is silent. With this on, the phone cannot be found then at all."), p.onlyMine) { v -> d.book.prefs { it.copy(onlyMine = v) } }
}

/** What stands between this phone and being found. */
@Composable
fun Checks(d: Deck, title: String) {
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1500); round++ } }
    val list = remember(round) { d.hands.checks() }
    val s = MaterialTheme.colorScheme
    Group(title) {
        for (c in list) Item(
            when { c.ok == true -> Icons.Rounded.CheckCircle; c.vital && c.ok == false -> Icons.Rounded.Error; else -> Icons.Rounded.RadioButtonUnchecked }, c.title, c.note,
            tint = when { c.ok == true -> s.primary; c.vital && c.ok == false -> s.error; else -> s.outline }, onClick = if (c.ok == true) null else ({ d.feel.tap(); c.fix() }),
        ) { if (c.ok != true) Icon(Icons.Rounded.ChevronRight, null, tint = s.onSurfaceVariant) }
    }
}

@Composable
fun MapChoice(d: Deck, p: Prefs, dark: Boolean) {
    val s = MaterialTheme.colorScheme
    val names = listOf(
        MapKind.AUTO to tr("По теме", "By theme"), MapKind.DETAIL to tr("Подробная", "Detailed"), MapKind.LIGHT to tr("Светлая", "Light"), MapKind.BRIGHT to tr("Яркая", "Bright"), MapKind.DARK to tr("Тёмная", "Dark"),
        MapKind.NIGHT to tr("Ночная", "Night"), MapKind.SATELLITE to tr("Спутник", "Satellite"), MapKind.TOPO to tr("Рельефная", "Topographic"), MapKind.CLASSIC to "OSM",
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in names.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((kind, name) in row) {
                val on = p.map == kind
                Column(Modifier.weight(1f).press(name, sink = 0.94f) { d.feel.drop(); d.book.prefs { it.copy(map = kind) } }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1.45f).clip(RoundedCornerShape(20.dp)).border(if (on) 3.dp else 0.dp, if (on) s.primary else Color.Transparent, RoundedCornerShape(20.dp)).padding(if (on) 5.dp else 0.dp).clip(RoundedCornerShape(15.dp))) {
                        Swatch(if (kind == MapKind.AUTO) (if (dark) MapKind.DARK else MapKind.DETAIL) else kind)
                        if (kind == MapKind.AUTO) Icon(Icons.Rounded.BrightnessAuto, null, Modifier.align(Alignment.Center).size(26.dp), if (dark) Color.White else Color(0xFF2A3A36))
                    }
                    Text(name, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, color = if (on) s.primary else s.onSurface, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Column(Modifier.clip(MaterialTheme.shapes.large), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Flip(Icons.Rounded.Apartment, tr("Объёмные дома", "3D buildings"), null, p.buildings) { v -> d.book.prefs { it.copy(buildings = v) } }
        Flip(Icons.Rounded.Terrain, tr("Тени рельефа", "Hill shading"), null, p.relief) { v -> d.book.prefs { it.copy(relief = v) } }
    }
}

/** A tiny drawn town in the colours of the map style. */
@Composable
private fun Swatch(kind: MapKind) {
    val c = when (kind) {
        MapKind.LIGHT -> listOf(0xFFF2F3F0, 0xFFC9D2D3, 0xFFE6E9E5, 0xFFFFFFFF, 0xFFDDE0DF); MapKind.BRIGHT -> listOf(0xFFF8F4F0, 0xFFA0C8F0, 0xFFD8E8C8, 0xFFFFCC88, 0xFFDFDBD7)
        MapKind.DARK -> listOf(0xFF0C0C0C, 0xFF1B1B1D, 0xFF151A15, 0xFF3A3A3C, 0xFF262B2E); MapKind.NIGHT -> listOf(0xFF45516E, 0xFF38435C, 0xFF3F4F63, 0xFF7484A8, 0xFF56648A)
        MapKind.SATELLITE -> listOf(0xFF4F5F3E, 0xFF24424E, 0xFF36502F, 0xFFB7AE98, 0xFF9C8F7E); MapKind.TOPO -> listOf(0xFFF1EBD9, 0xFF97D2E3, 0xFFB8DE9A, 0xFFE8A15B, 0xFFC98F66)
        MapKind.CLASSIC -> listOf(0xFFF2EFE9, 0xFFAAD3DF, 0xFFC8FACC, 0xFFFCD6A4, 0xFFD9D0C9); else -> listOf(0xFFF8F4F0, 0xFF9EBDFF, 0xFFD5E8C5, 0xFFFFE9A5, 0xFFE0D5C6)
    }.map { Color(it) }
    Canvas(Modifier.fillMaxSize().background(c[0])) {
        val w = size.width; val h = size.height
        drawPath(Path().apply { moveTo(0f, h * 0.62f); cubicTo(w * 0.3f, h * 0.45f, w * 0.35f, h * 1.05f, w * 0.72f, h * 0.86f); lineTo(w, h * 0.8f); lineTo(w, h); lineTo(0f, h); close() }, c[1])
        drawCircle(c[2], h * 0.34f, Offset(w * 0.86f, h * 0.2f))
        if (kind == MapKind.TOPO) for (i in 1..3) drawCircle(c[4], h * 0.13f * i, Offset(w * 0.3f, h * 0.28f), style = Stroke(1.2.dp.toPx()))
        else for ((x, y) in listOf(0.08f to 0.1f, 0.24f to 0.1f, 0.08f to 0.34f, 0.52f to 0.12f, 0.56f to 0.5f, 0.74f to 0.52f)) drawRect(c[4], Offset(w * x, h * y), Size(w * 0.11f, h * 0.15f))
        drawLine(c[3], Offset(-4f, h * 0.44f), Offset(w * 1.02f, h * 0.36f), 4.dp.toPx(), StrokeCap.Round)
        drawLine(c[3], Offset(w * 0.43f, -4f), Offset(w * 0.5f, h * 1.02f), 3.dp.toPx(), StrokeCap.Round)
    }
}