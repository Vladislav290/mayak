package io.github.mayak

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performSemanticsAction
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.mayak.core.*
import io.github.mayak.near.NearView
import io.github.mayak.phone.Feel
import io.github.mayak.ui.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private class Ram : Disk { var t: String? = null; override fun read() = t; override fun write(text: String) { t = text } }
private object Idle : Duties {
    override suspend fun locate(peer: Peer, live: Boolean, tell: suspend (Report) -> Unit) = Unit
    override suspend fun ring(peer: Peer, on: Boolean, seconds: Int) = Report(Stage.OK)
    override suspend fun message(peer: Peer, text: String, phone: String) = Report(Stage.OK)
    override suspend fun near(peer: Peer, on: Boolean, session: String, loud: Boolean) = Report(Stage.OK)
}

private class Play : Hands {
    override val near = MutableStateFlow(NearView())
    var copied = ""; var routed: Fix? = null; var sessions = 0
    override suspend fun whereAmI(better: (Fix) -> Unit): Fix? = null
    override fun nearStart(session: String, loud: Boolean) { sessions++ }
    override fun nearStop() { sessions-- }
    override fun listen(on: Boolean) = Unit
    override fun route(to: Fix, name: String) { routed = to }
    override fun scan(got: (String?) -> Unit) = Unit
    override fun copy(text: String) { copied = text }
    override fun paste() = ""
    override fun topHz() = 120
    override fun allowWatch(id: String, yes: Boolean) {}
    override fun vpnActive() = false
    override fun openVpn() {}
    override fun openTailscale() {}
    override fun shizuku() = "no_service"
    override fun vpnHeld() = false
    override fun setVpnHold(on: Boolean) = false
    override fun requestShizuku() {}
    override suspend fun findServer() = false
    override fun deviceAdmin() = true
    override fun setDeviceAdmin(on: Boolean) {}
    override fun checks() = listOf(
        Check("Точная геолокация", "Спутники, Wi‑Fi и вышки вместе", true) {}, Check("Геолокация «всегда»", "Иначе он не ответит с выключенным экраном", false) {},
        Check("Точность Google", "Сверяет место по Wi‑Fi и сотам, помогает в домах", true) {}, Check("Автозапуск HyperOS", "Включи Маяк в списке", null, vital = false) {},
    )
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h890dp-xhdpi", application = android.app.Application::class)
class ShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hands = Play()
    private lateinit var d: Deck

    @After fun over() = scope.cancel()

    private fun open(theme: ThemeMode = ThemeMode.LIGHT, hue: Int = 172, peers: Boolean = true, page: Page = Page.HOME) {
        val now = System.currentTimeMillis()
        val book = Book(Ram(), "POCO X7 Pro")
        book.prefs { it.copy(theme = theme, hue = hue, welcomed = true, haptics = false, sounds = false) }
        if (peers) book.change { s ->
            val f = Fix(47.80949, 13.05501, 4.6f, now - 190_000, 424.0, 0.2f, null, "google", 14)
            val trail = (0..5).map { f.copy(lat = f.lat - 0.0006 * (5 - it), lon = f.lon - 0.0009 * (5 - it), at = f.at - (5 - it) * 900_000L, acc = 5f + it) }
            s.copy(peers = listOf(
                Peer("0011223344556677", "POCO F7", Seal.newInbox(), Seal.bytes(32), 0, linked = true, last = Report(Stage.FINAL, f, 71, net = "wifi"), fix = f, address = "Getreidegasse 9, Salzburg", country = "at", trail = trail),
                Peer("8899aabbccddeeff", "Redmi 13", Seal.newInbox(), Seal.bytes(32), 1, linked = true, last = Report(Stage.FINAL, f, 14, net = "cell"), fix = f.copy(lat = 47.8125, lon = 13.0480), address = "Mirabellplatz, Salzburg", country = "at"),
            ))
        }
        val feel = Feel(null) { book.now.prefs }
        d = Deck(book, Node(book, scope, Idle, public = emptyList()), feel, hands, scope, null).also { it.page = page }
        if (peers) d.my = Fix(47.8080, 13.0520, 8f, now, source = "google")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val s = book.state.collectAsStateNow()
            CompositionLocalProvider(LocalFeel provides feel, LocalMapStandIn provides { look, marks, m ->
                Canvas(m) {
                    // A photo of the real map in this very style, taken in the browser by art/maps.html; else a plain grid
                    val photo = File(System.getProperty("shots")!!, "maps/${look.kind.name.lowercase()}${if (look.black && look.dark) "-black" else ""}.png").takeIf { it.exists() }?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
                    if (photo != null) {
                        drawContext.canvas.nativeCanvas.apply {
                            drawBitmap(photo, null, android.graphics.RectF(0f, 0f, size.width, size.height), null)
                            marks.sortedBy { it.chosen }.forEach { k -> val b = pin(k, 2f); val at = when { k.chosen -> 0.5f to 0.334f; k.me -> 0.30f to 0.43f; else -> 0.24f to 0.20f }; drawBitmap(b, size.width * at.first - b.width / 2, size.height * at.second - (if (k.me) b.height / 2 else b.height), null) }
                        }
                        return@Canvas
                    }
                    drawRect(if (look.dark) Color(if (look.black) 0xFF000000 else 0xFF0C0C0C) else Color(0xFFF2EDE4))
                    for (i in 0..14) { drawLine(if (look.dark) Color(0xFF2A2E30) else Color.White, Offset(0f, i * 130f), Offset(size.width, i * 130f + 240f), 14f); drawLine(if (look.dark) Color(0xFF2A2E30) else Color.White, Offset(i * 120f, 0f), Offset(i * 120f - 260f, size.height), 10f) }
                    marks.forEachIndexed { i, k -> drawCircle(k.color, if (k.chosen) 42f else 28f, Offset(size.width * (0.5f - i * 0.17f), size.height * (0.26f + i * 0.05f))) }
                }
            }) { MayakTheme(s.prefs) { MayakScreens(d) } }
        }
        pass(1500)
    }

    @androidx.compose.runtime.Composable
    private fun kotlinx.coroutines.flow.StateFlow<State>.collectAsStateNow(): State { val v = androidx.compose.runtime.produceState(value) { collect { value = it } }; return v.value }

    private fun pass(ms: Long) { var left = ms; while (left > 0) { rule.mainClock.advanceTimeBy(minOf(left, 100)); rule.waitForIdle(); left -= 100 } }
    /** Scrolls the page by hand until the thing is on screen; the clock stays ours. */
    private fun reach(find: () -> androidx.compose.ui.test.SemanticsNodeInteraction) = find().also { n ->
        repeat(14) {
            if (runCatching { n.assertIsDisplayed() }.isSuccess) return@also
            rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, 700f) }
            pass(500)
        }
    }
    private fun bitmap(): Bitmap = rule.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
    private fun shot(name: String): Bitmap = bitmap().also { b -> val dir = File(System.getProperty("shots")!!).apply { mkdirs() }; File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    @Test fun homeLight() { open(); shot("1-home-light"); rule.onNodeWithContentDescription("Включить 2D").performClick(); pass(600); assertFalse(d.book.now.prefs.tilt); rule.onNodeWithContentDescription("Маршрут").performClick(); assertEquals(47.80949, hands.routed!!.lat, 1e-6) }
    @Test fun homeAmoled() { open(ThemeMode.AMOLED); val b = shot("2-home-amoled"); assertEquals("true black", 0xFF000000.toInt(), b.getPixel(2, 3) or 0xFF000000.toInt() and 0xFF000000.toInt()) }
    @Test fun heardByAnotherPhone() {
        open(ThemeMode.LIGHT); val id = d.chosen!!; d.book.peer(id) { it.copy(last = Report(Stage.FINAL, it.fix, net = "mesh", by = "Redmi 13"), fix = it.fix!!.copy(acc = 27f, source = "mesh", sats = 0, sky = "")) }; pass(900); rule.onNodeWithText("рядом с «Redmi 13»").assertExists(); shot("21-home-mesh")
    }
    @Test fun withoutInternetSettings() { open(ThemeMode.DARK, page = Page.SETTINGS); reach { rule.onNodeWithText("Сеть Google") }; pass(300); shot("22-settings-mesh"); rule.onNodeWithContentDescription("Находить через мои телефоны").performClick(); pass(300); assertFalse(d.book.now.prefs.mesh) }
    @Test fun homeSatellite() { open(ThemeMode.DARK, 258); d.book.prefs { it.copy(map = MapKind.SATELLITE) }; pass(500); shot("15-home-satellite") }
    @Test fun family() { open(); rule.onNodeWithContentDescription("Все устройства").performClick(); pass(1500); assertEquals(Page.FAMILY, d.page); shot("18-family"); rule.onNodeWithContentDescription("Назад").performClick(); pass(700); assertEquals(Page.HOME, d.page) }
    @Test fun protection() { open(ThemeMode.AMOLED, page = Page.SETTINGS); reach { rule.onNodeWithContentDescription("Напоминать про Tailscale") }; pass(300); shot("19-tailscale"); reach { rule.onNodeWithText("Пароль на выключение") }.performClick(); Thread.sleep(300); pass(900); shot("20-passcode"); assertTrue(d.book.now.prefs.lock.isNotEmpty()) }
    @Test fun homeEmpty() { open(ThemeMode.DARK, 38, peers = false); rule.onNodeWithText("Добавь второй телефон").assertExists(); shot("3-home-empty") }
    @Test fun offlineIsSaid() { open(ThemeMode.DARK, 300); rule.onNodeWithContentDescription("Найти").performClick(); Thread.sleep(400); pass(900); rule.onNodeWithText("На этом телефоне нет интернета").assertExists(); shot("4-home-offline") }

    @Test fun pairingCodeCanBeRead() {
        open(page = Page.PAIR); val b = shot("5-pair")
        reach { rule.onNodeWithContentDescription("Скопировать код текстом") }.performClick()
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val read = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(b.width, b.height, px)))).text
        assertEquals(hands.copied, read); assertTrue(read.startsWith("mayak1:"))
    }

    @Test fun nearFar() { open(page = Page.NEAR); hands.near.value = NearView(radio = true, metres = 8.2f, trend = -0.6f); pass(900); rule.onNodeWithText("Теплее").assertExists(); shot("6-near-radio") }
    @Test fun nearArrow() { open(page = Page.NEAR); hands.near.value = NearView(true, true, metres = 3.4f, exact = true, arrow = 38f, steps = 9); pass(1500); rule.onNodeWithText("Правее").assertExists(); rule.onNodeWithText("3,4 м").assertExists(); shot("7-near-arrow") }
    @Test fun nearHere() { open(page = Page.NEAR); hands.near.value = NearView(true, true, metres = 0.4f, exact = true, steps = 14); pass(1500); rule.onNodeWithText("Он здесь").assertExists(); shot("8-near-here"); rule.onNodeWithContentDescription("Закончить").performClick(); pass(600); assertEquals(Page.HOME, d.page) }
    @Test fun settings() { open(page = Page.SETTINGS); shot("9-settings"); rule.onNodeWithContentDescription("AMOLED").performClick(); pass(700); assertEquals(ThemeMode.AMOLED, d.book.now.prefs.theme); rule.onNodeWithContentDescription("60 Гц").performClick(); pass(300); assertEquals(60, d.book.now.prefs.hz)
        reach { rule.onNodeWithContentDescription("Спутник") }.performClick(); pass(500); assertEquals(MapKind.SATELLITE, d.book.now.prefs.map); shot("10-settings-amoled"); reach { rule.onNodeWithText("Вписать сервер вручную") }.performClick(); pass(400); reach { rule.onNodeWithText("Свой сервер") }; pass(400); shot("11-settings-end") }
    @Test fun welcome() { open(peers = false, page = Page.WELCOME); val was = d.book.now.me.id; shot("12-welcome"); rule.onNodeWithContentDescription("Создать").performClick(); pass(900); assertNotEquals(was, d.book.now.me.id); shot("14-created"); reach { rule.onNodeWithContentDescription("Готово") }.performClick(); pass(700); assertEquals(Page.HOME, d.page) }
    @Test fun alert() { rule.mainClock.autoAdvance = false; rule.setContent { MayakTheme(Prefs(theme = ThemeMode.LIGHT, hue = 38)) { AlertScreen("POCO F7", "Привет! Это мой телефон, я его потерял. Позвони, пожалуйста.", "+43 660 1234567", false, {}, {}) } }; pass(900); shot("13-alert") }
}