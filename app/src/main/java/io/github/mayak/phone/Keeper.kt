package io.github.mayak.phone

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import io.github.mayak.MayakApp
import io.github.mayak.core.Duties
import io.github.mayak.core.Fix
import io.github.mayak.core.Geo
import io.github.mayak.core.Peer
import io.github.mayak.core.Report
import io.github.mayak.core.Scout
import io.github.mayak.core.Server
import io.github.mayak.core.Stage
import io.github.mayak.core.Watch
import io.github.mayak.near.NearBeacon
import io.github.mayak.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What this phone does when one of its paired phones asks. */
class Keeper(private val c: Context) : Duties {
    private val app get() = MayakApp.of(c)
    val locator = Locator(c)
    val siren by lazy { Siren(c, app.scope) }
    private val beacon by lazy { NearBeacon(c, app.scope) }

    /** Things worth a short word on screen while the app is open. */
    val news = MutableSharedFlow<String>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    fun status(stage: Stage, fix: Fix? = null, error: String = "", live: Boolean = false, event: String = ""): Report {
        val b = c.getSystemService(BatteryManager::class.java)
        return Report(stage, fix, b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 } ?: -1, b.isCharging, net(), error, live = live, ringing = siren.on.value, event = event)
    }

    private fun net(): String {
        val m = c.getSystemService(ConnectivityManager::class.java)
        val n = m.getNetworkCapabilities(m.activeNetwork) ?: return ""
        return when {
            n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            n.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
            n.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "wire"
            else -> "net"
        }
    }

    private suspend fun <T> awake(ms: Long, block: suspend () -> T): T {
        val lock = c.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mayak:duty")
        lock.acquire(ms)
        try { return block() } finally { if (lock.isHeld) lock.release() }
    }

    override suspend fun locate(peer: Peer, live: Boolean, tell: suspend (Report) -> Unit) = awake(if (live) 390_000 else 100_000) {
        // The first answer already carries the newest known place; everything after it only makes it better
        tell(status(Stage.SEEN, locator.known()?.takeIf { locator.on && System.currentTimeMillis() - it.at < 6 * 3_600_000L }))
        Notes.asked(c, peer.id, if (live) tr("«${peer.name}» следит, где этот телефон: 5 минут", "“${peer.name}” follows this phone for 5 minutes") else tr("«${peer.name}» узнаёт, где этот телефон", "“${peer.name}” is asking where this phone is"))
        when {
            !locator.allowed -> tell(status(Stage.FAIL, error = "no_perm"))
            !locator.on -> tell(status(Stage.FAIL, error = "loc_off"))
            else -> BeaconService.locating {
                locator.last()?.let { tell(status(Stage.LAST, it)) }
                val first = locator.burst { tell(status(Stage.FIX, it)) }
                if (first == null) tell(status(Stage.FAIL, error = if (locator.background || BeaconService.visible) "no_fix" else "no_bg"))
                else if (!live) tell(status(Stage.FINAL, first))
                else {
                    var told = first; tell(status(Stage.FINAL, told, live = true))
                    withTimeoutOrNull(FOLLOW) {
                        locator.stream(2000).takeWhile { f ->
                            val gone = Geo.metres(told!!, f); val quiet = f.at - told!!.at
                            // The free servers are not flooded: news only when there is news, and at most every six seconds
                            if ((gone > maxOf(8f, f.acc * 0.6f) && quiet > 6_000) || quiet > 45_000) { told = f; tell(status(Stage.FINAL, f, live = true)) }
                            true
                        }.collect {}
                    }
                    tell(status(Stage.FINAL, told))
                }
            } ?: tell(status(Stage.FAIL, error = "no_bg"))
        }
    }

    override suspend fun ring(peer: Peer, on: Boolean, seconds: Int): Report {
        if (on) {
            siren.start(seconds)
            Notes.alert(c, tr("Этот телефон ищут", "Someone is looking for this phone"), tr("«${peer.name}» включил сигнал", "“${peer.name}” turned the siren on"), AlertActivity.siren(c, peer.name))
        } else siren.stop()
        return status(Stage.OK)
    }

    override suspend fun message(peer: Peer, text: String, phone: String): Report {
        Notes.alert(c, tr("Сообщение от «${peer.name}»", "Message from “${peer.name}”"), text, AlertActivity.message(c, peer.name, text, phone))
        return status(Stage.OK)
    }

    override suspend fun near(peer: Peer, on: Boolean, session: String, loud: Boolean): Report {
        if (!on) { beacon.stop(); return status(Stage.OK) }
        if (!session.matches(Regex("[0-9a-f]{16}"))) return status(Stage.FAIL, error = "bad")
        Notes.asked(c, peer.id, tr("«${peer.name}» ищет этот телефон рядом", "“${peer.name}” is looking for this phone nearby"))
        val radio = beacon.start(session, loud)
        if (!radio) Notes.asked(c, peer.id, tr("«${peer.name}» ищет рядом. Включи Bluetooth для точного поиска.", "“${peer.name}” is searching nearby. Turn on Bluetooth for exact distance."))
        return status(Stage.OK, error = if (radio) "" else "no_ble")
    }

    val mesh by lazy { io.github.mayak.near.Mesh(c) }

    /** Listens for a phone without internet. Being heard, it is as far away as the signal says, so this phone's own place is given with that much more doubt. */
    override suspend fun hear(tags: List<String>, seconds: Int): Report = awake(seconds * 1000L + 35_000) {
        val rssi = mesh.hear(tags, seconds * 1000L) ?: return@awake status(Stage.FAIL, error = "quiet")
        val here = if (!locator.allowed || !locator.on) null else locator.known()?.takeIf { System.currentTimeMillis() - it.at < 180_000 && it.acc < 100 } ?: BeaconService.locating { locator.quick() } ?: locator.known()
        if (here == null) status(Stage.FAIL, error = "no_fix") else status(Stage.OK, here.copy(acc = here.acc + reach(rssi), at = System.currentTimeMillis(), speed = null, course = null, source = "mesh"))
    }

    // ---- the own network --------------------------------------------------------------------------------------------

    private val cm get() = c.getSystemService(ConnectivityManager::class.java)

    /** Tells the node what kind of network this is. True when that changed: a line opened before is then worthless. */
    fun markNet(caps: NetworkCapabilities? = cm.getNetworkCapabilities(cm.activeNetwork)): Boolean {
        val wifi = caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val changed = app.node.onWifi != wifi || app.node.onVpn != vpn
        app.node.onWifi = wifi; app.node.onVpn = vpn
        return changed
    }

    /** This phone's own address in the home network, seen past the VPN. */
    @Suppress("DEPRECATION")
    private fun homeIp(): String? = cm.allNetworks.firstNotNullOfOrNull { n ->
        val caps = cm.getNetworkCapabilities(n)
        if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) null
        else cm.getLinkProperties(n)?.linkAddresses?.firstNotNullOfOrNull { (it.address as? java.net.Inet4Address)?.hostAddress }
    }

    private val scouting = Mutex()
    private var scoutedAt = 0L

    /**
     * Finds the own relay without any typing. By itself this happens only while Tailscale is on and something is still
     * unknown, and seldom: strange Wi-Fi networks are not to be searched. [asked] is the button in the settings.
     */
    suspend fun discover(asked: Boolean = false): Boolean = scouting.withLock {
        val p = app.book.now.prefs
        val now = System.currentTimeMillis()
        if (!asked && (now - scoutedAt < 600_000 || (p.server.isNotBlank() && p.tail.isNotBlank()))) return@withLock false
        val known = Server.parse(p.server)?.takeIf { Server.offLan(it.host) && !it.web }
        val found = withContext(Dispatchers.IO) { known?.let { Scout.ask(it.host, it.port) } }
            ?: homeIp()?.takeIf { asked || (app.node.onVpn && p.server.isBlank()) }?.let { Scout.sweep(it) }
        scoutedAt = now
        if (found == null || !app.node.probe(Server.parse(found.server)!!)) return@withLock false
        if (app.node.settle(found)) news.tryEmit(if (found.tail.isBlank()) tr("Нашёл твой сервер", "Found your server") else tr("Нашёл твой сервер, он доступен и вне дома", "Found your server, it works away from home too"))
        true
    }

    // ---- keeping another phone informed ----------------------------------------------------------------------------

    private val turn = Mutex()

    override suspend fun watch(peer: Peer): Report {
        fences()
        if (peer.theirs.idle) { Notes.unask(c, peer.id); return status(Stage.OK, event = "unwatch") }
        if (!peer.mayWatch) { Notes.consent(c, peer); return status(Stage.FAIL, error = "ask") }
        Notes.asked(c, peer.id, tr("«${peer.name}» изменил наблюдение: ", "“${peer.name}” changed what it follows: ") + words(peer.theirs))
        return status(Stage.OK, event = "watch")
    }

    /** The person holding this phone agrees or stops it. */
    fun allow(id: String, yes: Boolean) {
        val p = app.book.peer(id) { it.copy(mayWatch = yes, toldAt = 0) }.peer(id) ?: return
        Notes.unask(c, id)
        fences()
        app.scope.launch { app.node.news(p, status(Stage.OK, event = if (yes) "watch" else "unwatch")); if (yes) rounds() }
    }

    override fun news(peer: Peer, r: Report) {
        val zone = peer.mine.zone?.name?.ifBlank { null } ?: tr("граница", "zone")
        Notes.crossed(c, peer, if (r.event == "out") tr("«${peer.name}» уехал: $zone", "“${peer.name}” left $zone") else tr("«${peer.name}» вернулся: $zone", "“${peer.name}” is back in $zone"))
    }

    /**
     * Planned updates and zone checks. Called with the heartbeat, so the phone does not wake up for them separately, and by
     * the geofence of Google the moment an edge is crossed. A zone alone costs nothing here: only known positions are used.
     */
    suspend fun rounds(edge: Boolean = false) = turn.withLock {
        val now = System.currentTimeMillis()
        val all = app.book.now.peers.filter { it.watched }
        val due = all.filter { it.theirs.every > 0 && now - it.toldAt >= it.theirs.every * 60_000L - 120_000 }
        val zoned = all.filter { it.theirs.zone != null }
        if ((due.isEmpty() && zoned.isEmpty()) || !locator.allowed || !locator.on) return@withLock
        awake(70_000) {
            var fix = locator.known()?.takeIf { !edge && now - it.at < 240_000 && it.acc < 200 }
            if (fix == null && (edge || due.isNotEmpty())) fix = BeaconService.locating {
                // Away from every Wi-Fi the cheap position is a cell tower a kilometre off; then the satellites are asked after all
                val q = locator.quick(); if (q != null && q.acc <= 200) q else locator.burst(40_000) {} ?: q
            }
            for (p in zoned) {
                var f = fix ?: break
                val zone = p.theirs.zone ?: continue
                var side = zone.holds(f, p.inside)
                if (side == p.inside || side == null) continue
                // Before anyone is alarmed the crossing is measured once more, properly
                if (p.inside != null && f.acc > 60) { f = BeaconService.locating { locator.burst(20_000) {} } ?: f; side = zone.holds(f, p.inside); fix = f }
                if (side == p.inside || side == null) continue
                app.book.peer(p.id) { it.copy(inside = side) }
                if (p.inside != null) app.node.news(p, status(Stage.FINAL, f, event = if (side) "in" else "out"))
            }
            fix?.let { f -> for (p in due) { app.node.news(p, status(Stage.FINAL, f, event = "auto")); app.book.peer(p.id) { it.copy(toldAt = now) } } }
        }
    }

    /** Hands the zones to Google Play services, which watch the edges with next to no battery. Without them the heartbeat checks alone remain. */
    @SuppressLint("MissingPermission")
    fun fences() {
        if (!locator.google || !locator.fine || !locator.background) return
        val go = PendingIntent.getBroadcast(c, 3, Intent(c, ZoneReceiver::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val client = LocationServices.getGeofencingClient(c)
        val list = app.book.now.peers.filter { it.watched }.mapNotNull { p ->
            p.theirs.zone?.let {
                Geofence.Builder().setRequestId(p.id).setCircularRegion(it.lat, it.lon, it.radius.toFloat()).setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_EXIT or Geofence.GEOFENCE_TRANSITION_ENTER).setNotificationResponsiveness(60_000).build()
            }
        }
        client.removeGeofences(go).addOnCompleteListener {
            if (list.isNotEmpty()) runCatching { client.addGeofences(GeofencingRequest.Builder().setInitialTrigger(0).addGeofences(list).build(), go) }
        }
    }

    override fun paired(peer: Peer) { news.tryEmit(tr("«${peer.name}» подключён", "“${peer.name}” is connected")) }
    override fun gone(peer: Peer) { news.tryEmit(tr("«${peer.name}» отключился от этого телефона", "“${peer.name}” disconnected")) }

    /** The battery is about to die: one quick position while there is still power to send it. */
    suspend fun lastWords() = awake(40_000) {
        if (!locator.allowed || !locator.on) return@awake
        BeaconService.locating { (locator.burst(15_000) {} ?: locator.last())?.let { app.node.announce(status(Stage.FINAL, it)) } }
    }

    companion object {
        const val FOLLOW = 300_000L
        /** Metres a Bluetooth signal of this strength may have come: rough, walls count as distance. */
        fun reach(rssi: Int): Float = Math.pow(10.0, (-62 - rssi) / 24.0).toFloat().coerceIn(2f, 60f)

        fun words(w: Watch) = listOfNotNull(if (w.every > 0) tr("место каждые ${w.every} мин", "the position every ${w.every} min") else null, w.zone?.let { tr("граница ", "the zone ") + it.name.ifBlank { "" } }).joinToString(", ").trim()
        fun launch(c: Context, i: Intent) = runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
}
/** The "Allow" button in the notification of the phone that is asked. */
class AllowReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { i.getStringExtra("id")?.let { MayakApp.of(c).keeper.allow(it, true) } }
}