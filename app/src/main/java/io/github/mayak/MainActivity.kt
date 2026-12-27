package io.github.mayak

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.github.mayak.core.Fix
import io.github.mayak.near.NearFinder
import io.github.mayak.phone.BeaconService
import io.github.mayak.phone.Feel
import io.github.mayak.ui.Check
import io.github.mayak.ui.Deck
import io.github.mayak.ui.Hands
import io.github.mayak.ui.LocalFeel
import io.github.mayak.ui.MayakScreens
import io.github.mayak.ui.MayakTheme
import io.github.mayak.ui.Page
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity(), Hands {
    private val app get() = MayakApp.of(this)
    private val finder by lazy { NearFinder(applicationContext, app.scope) }
    override val near get() = finder.view
    private lateinit var deck: Deck
    @Volatile private var googleOk: Boolean? = null

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        // Android asks only once or twice; after that the switch is in the settings of the app
        if (got.values.none { it } && got.keys.none(::shouldShowRequestPermissionRationale)) settings()
        if (app.book.now.prefs.let { it.listen && it.welcomed }) BeaconService.start(this)
        checkGoogle(false)
    }
    private val resolve = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { checkGoogle(false) }
    private val adminAsk = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    private val btOn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { finder.start(nearWanted.first, nearWanted.second) }
    private var nearWanted = "" to false
    private var weEnabledBt = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (saved == null) Updates.start(this)
        enableEdgeToEdge()
        val feel = Feel(applicationContext) { app.book.now.prefs }
        deck = Deck(app.book, app.node, feel, this, app.scope, applicationContext)
        goTo(intent)
        setContent {
            val s by app.book.state.collectAsState()
            MayakTheme(s.prefs) {
                CompositionLocalProvider(LocalFeel provides feel) {
                    val bar = remember { SnackbarHostState() }
                    LaunchedEffect(s.prefs.hz) { pace(s.prefs.hz) }
                    LaunchedEffect(Unit) { app.keeper.news.collect { bar.showSnackbar(it) } }
                    LaunchedEffect(s.peers.size) { if (s.peer(deck.chosen) == null) deck.chosen = s.peers.firstOrNull()?.id }
                    BackHandler(deck.page != Page.HOME && deck.page != Page.WELCOME) { if (deck.page == Page.NEAR) deck.nearClose(s.peer(deck.chosen)) else deck.page = Page.HOME }
                    Box(Modifier.fillMaxSize()) {
                        MayakScreens(deck)
                        SnackbarHost(bar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)) { Snackbar(it) }
                    }
                }
            }
        }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); Updates.start(this, i); goTo(i) }

    /** From a notification straight to the phone it is about. */
    private fun goTo(i: Intent?) { val p = app.book.now.peer(i?.getStringExtra("peer")) ?: return; deck.page = Page.HOME; deck.chosen = p.id; deck.look(p.fix) }

    override fun allowWatch(id: String, yes: Boolean) = app.keeper.allow(id, yes)

    override fun vpnActive(): Boolean { val cm = getSystemService(android.net.ConnectivityManager::class.java); return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true }
    override suspend fun findServer() = app.keeper.discover(asked = true)
    override fun shizuku() = when (io.github.mayak.phone.Tailscale.shiz()) {
        io.github.mayak.phone.Tailscale.Shiz.READY -> "ready"
        io.github.mayak.phone.Tailscale.Shiz.NEED_GRANT -> "need_grant"
        else -> "no_service"
    }
    override fun vpnHeld() = io.github.mayak.phone.Tailscale.held(this)
    override fun setVpnHold(on: Boolean): Boolean { app.book.prefs { it.copy(holdVpn = on) }; return io.github.mayak.phone.Tailscale.hold(on) }
    override fun requestShizuku() = io.github.mayak.phone.Tailscale.request(7788)

    override fun openTailscale() {
        val own = packageManager.getLaunchIntentForPackage("com.tailscale.ipn")
        runCatching { startActivity(own ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.tailscale.ipn"))) }.onFailure { openVpn() }
    }
    override fun googleFind() {
        val own = packageManager.getLaunchIntentForPackage("com.google.android.apps.adm")
        runCatching { startActivity(own ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/android/find/"))) }
    }
    /** The page of Google Play services with "Find your offline devices"; where it does not open by itself, Google's own explanation. */
    override fun googleOffline() {
        runCatching { startActivity(Intent("com.google.android.gms.settings.FIND_MY_DEVICE_SETTINGS")) }.onFailure { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://support.google.com/android/answer/3265955"))) } }
    }
    override fun openVpn() { runCatching { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }.onFailure { settings() } }

    override fun deviceAdmin() = io.github.mayak.phone.Admin.on(this)
    override fun setDeviceAdmin(on: Boolean) {
        if (on) adminAsk.launch(Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, io.github.mayak.phone.Admin.who(this)).putExtra(android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION, tr("Защищает Маяк от удаления, пока включено.", "Keeps Mayak from being uninstalled while on.")))
        else io.github.mayak.phone.Admin.remove(this)
    }

    override fun onStart() {
        super.onStart()
        BeaconService.visible = true
        app.keeper.markNet()
        if (app.book.now.prefs.welcomed) app.scope.launch { app.keeper.discover() }
        if (app.book.now.prefs.holdVpn && shizuku() == "ready" && !vpnHeld()) runCatching { io.github.mayak.phone.Tailscale.hold(true) }
        val p = app.book.now.prefs
        if (p.welcomed) { if (p.listen) BeaconService.start(this) else if (app.book.now.peers.isNotEmpty()) app.scope.launch { app.node.catchUp() } }
        checkGoogle(false)
    }

    override fun onStop() {
        super.onStop()
        BeaconService.visible = false
        // The microphone never listens with the screen off or another app in front
        if (deck.page == Page.NEAR && !isChangingConfigurations) deck.nearClose(app.book.now.peer(deck.chosen))
    }

    private fun checkGoogle(show: Boolean) {
        if (!app.keeper.locator.google) { googleOk = app.keeper.locator.on; return }
        val want = LocationSettingsRequest.Builder().addLocationRequest(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000).build()).setAlwaysShow(true).build()
        LocationServices.getSettingsClient(this).checkLocationSettings(want).addOnCompleteListener { t ->
            googleOk = t.isSuccessful
            val e = t.exception
            if (show && e is ResolvableApiException) resolve.launch(IntentSenderRequest.Builder(e.resolution).build())
            else if (show && !t.isSuccessful) runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
        }
    }

    override fun topHz(): Int = Math.round(display?.supportedModes?.maxOf { it.refreshRate } ?: 60f)

    /** Asks the screen for the chosen rate; 0 leaves it to the system. A slower screen gives the fastest it has. */
    private fun pace(hz: Int) {
        val now = display?.mode ?: return
        val same = display?.supportedModes.orEmpty().filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }.sortedBy { it.refreshRate }
        val pick = if (hz == 0) null else same.firstOrNull { it.refreshRate > hz - 1 } ?: same.lastOrNull()
        window.attributes = window.attributes.apply { preferredDisplayModeId = pick?.modeId ?: 0; preferredRefreshRate = pick?.refreshRate ?: 0f }
    }

    private fun settings() = runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }

    override fun checks(): List<Check> {
        val l = app.keeper.locator
        val hyper = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")
        return listOfNotNull(
            if (app.book.now.prefs.guardVpn) Check(tr("Tailscale", "Tailscale"), tr("Своя сеть должна быть включена", "Your own network must be on"), vpnActive()) { openVpn() } else null,
            Check(tr("Точная геолокация", "Precise location"), tr("Спутники, Wi‑Fi и вышки вместе", "Satellites, Wi‑Fi and cell towers together"), l.fine) { ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
            Check(tr("Геолокация «всегда»", "Location “all the time”"), tr("Иначе он не ответит с выключенным экраном", "Otherwise it cannot answer with the screen off"), l.background) { if (l.fine) ask.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
            Check(tr("Точность Google", "Google location accuracy"), tr("Сверяет место по Wi‑Fi и сотам, помогает в домах", "Uses Wi‑Fi and cells, helps indoors"), googleOk) { checkGoogle(true) },
            Check(tr("Работа без ограничений батареи", "No battery restrictions"), tr("Чтобы система не усыпила Маяк", "So the system does not put Mayak to sleep"), getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
                @Suppress("BatteryLife") runCatching { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null))) }
            },
            if (Build.VERSION.SDK_INT >= 33) Check(tr("Уведомления", "Notifications"), tr("Видно, кто искал этот телефон", "Shows who looked for this phone"), l.has(Manifest.permission.POST_NOTIFICATIONS)) { ask.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) } else null,
            Check(tr("Bluetooth и микрофон", "Bluetooth and microphone"), tr("Для поиска рядом и без интернета", "For the close search and without internet"), l.has(Manifest.permission.BLUETOOTH_SCAN) && l.has(Manifest.permission.BLUETOOTH_ADVERTISE) && l.has(Manifest.permission.RECORD_AUDIO) && getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true, vital = false) {
                val need = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.RECORD_AUDIO)
                if (need.all(l::has)) runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } else ask.launch(need)
            },
            if (hyper) Check(tr("Автозапуск HyperOS", "HyperOS autostart"), tr("Включи Маяк в списке. Система не говорит, включён ли он.", "Turn Mayak on in the list. The system does not tell whether it is on."), null, vital = false) {
                runCatching { startActivity(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))) }.onFailure { settings() }
            } else null,
        )
    }

    override suspend fun whereAmI(better: (Fix) -> Unit): Fix? {
        val l = app.keeper.locator
        if (!l.allowed) { ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)); return null }
        l.last()?.let(better)
        return l.burst(25_000) { better(it) }
    }

    override fun nearStart(session: String, loud: Boolean) {
        nearWanted = session to loud
        val need = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.RECORD_AUDIO)
        if (!need.all(app.keeper.locator::has)) { ask.launch(need); return }
        // Close search wants Bluetooth; turn it on with one tap if it is off, and remember we did so
        val bt = getSystemService(BluetoothManager::class.java)?.adapter
        if (bt != null && !bt.isEnabled) { weEnabledBt = true; runCatching { btOn.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)) }.onFailure { finder.start(session, loud) }; return }
        finder.start(session, loud)
    }

    @SuppressLint("MissingPermission")
    override fun nearStop() {
        finder.stop()
        // Put Bluetooth back the way we found it, as far as the system still lets an app do that
        if (weEnabledBt) { weEnabledBt = false; runCatching { @Suppress("DEPRECATION") getSystemService(BluetoothManager::class.java)?.adapter?.disable() } }
    }
    override fun listen(on: Boolean) { if (on) BeaconService.start(this) else BeaconService.stop(this) }

    override fun route(to: Fix, name: String) {
        val label = Uri.encode(name)
        // Always the full list: every maps app on the phone, not only the default one
        val view = Intent(Intent.ACTION_VIEW, Uri.parse("geo:${to.lat},${to.lon}?q=${to.lat},${to.lon}($label)"))
        runCatching { check(packageManager.queryIntentActivities(view, 0).isNotEmpty()); startActivity(Intent.createChooser(view, tr("Маршрут в", "Route in"))) }
            .onFailure { app.keeper.news.tryEmit(tr("Нет приложения с картами", "No maps app installed")) }
    }

    override fun scan(got: (String?) -> Unit) {
        GmsBarcodeScanning.getClient(this, GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()).startScan()
            .addOnSuccessListener { got(it.rawValue) }
            .addOnFailureListener { app.keeper.news.tryEmit(tr("Сканер Google ещё загружается. Попробуй через минуту или вставь код текстом.", "The Google scanner is still downloading. Try again in a minute or paste the code.")) }
    }

    override fun copy(text: String) {
        val clip = ClipData.newPlainText("Mayak", text)
        // Keeps the secret out of the clipboard preview
        clip.description.extras = PersistableBundle().apply { putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    override fun paste() = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
}