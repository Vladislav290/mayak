package io.github.mayak.phone

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import io.github.mayak.MayakApp
import io.github.mayak.core.Server
import io.github.mayak.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps one sleeping connection open so that a question can reach the phone at any time. No GPS, no polling: between
 * questions there is only a heartbeat of a few bytes, its pause adapted to how long the network keeps a quiet line.
 */
class BeaconService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val app get() = MayakApp.of(this)
    private val kicks = List(2) { Channel<Unit>(Channel.CONFLATED) }
    private fun kick() = kicks.forEach { it.trySend(Unit) }
    private var network: Network? = null
    /** Minutes between heartbeats. Mobile operators drop a silent line within minutes; Tailscale and Wi-Fi keep it longer. */
    private var calm = 9
    private var brisk = 4
    private val short get() = !app.node.onWifi && app.node.line.value.none { Server.private(it.host) }
    private val pause get() = if (short) brisk else calm
    private var looked = 0L
    private var valid = true
    private var good = 0
    private var strayed = 0

    private val net = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) {
            if (network != null && network != n) app.node.hangUp() // the old line is tied to the old network
            network = n
            app.keeper.markNet()
            kick()
        }

        /** With Tailscale on the network stays the same one while Wi-Fi turns into mobile data below it. */
        override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
            if (app.keeper.markNet(caps)) { app.node.hangUp(); kick(); alarm() } else doubt(caps)
            scope.launch { app.keeper.discover() }
        }
        /** Walking away from home the phone clings to a Wi-Fi that carries nothing any more. The line is tried then, not minutes later. */
        private fun doubt(caps: NetworkCapabilities) {
            val now = SystemClock.elapsedRealtime(); val ok = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED); val turned = ok != valid; valid = ok
            val weak = app.node.onWifi && caps.signalStrength != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && caps.signalStrength < -80
            if (!(turned || weak) || now - looked < (if (turned) 15_000 else 90_000)) return
            looked = now
            val lock = lock(20_000)
            scope.launch { if (app.node.beat() != true) kick() }.invokeOnCompletion { if (lock.isHeld) lock.release() }
        }
        override fun onLost(n: Network) { if (network == n) { network = null; app.node.hangUp() } }
    }
    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { if (app.book.now.prefs.lastWords) app.scope.launch { app.keeper.lastWords() } }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        here = this
        if (!front(false)) { stopSelf(); return }
        app.keeper.markNet()
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(net)
        registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_LOW), RECEIVER_NOT_EXPORTED)
        alarm()
        // The second post stays empty unless there is an own server and public ones are allowed next to it
        kicks.indices.forEach { post -> scope.launch { stay(post) } }
        app.keeper.fences()
        // Without a server for a minute and a half this phone starts to call over Bluetooth, and is silent again at once when a line is back
        scope.launch { app.node.line.map { it.isEmpty() }.distinctUntilChanged().collectLatest { down -> if (down) { delay(90_000); lost = true } else lost = false; mesh() } }
        scope.launch { app.book.state.map { it.prefs.mesh }.distinctUntilChanged().drop(1).collect { mesh() } }
        // The notification always says who is being kept informed
        scope.launch { app.book.state.map { s -> s.peers.filter { it.watched }.map { it.name to it.theirs } }.distinctUntilChanged().drop(1).collect { front(false); app.keeper.fences() } }
        scope.launch { app.book.state.map { Triple(it.prefs.server, it.prefs.tail, it.prefs.onlyMine) }.distinctUntilChanged().drop(1).collect { app.node.hangUp(); kick() } }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int { kick(); return START_STICKY }

    private fun line(): String = app.book.now.peers.filter { it.watched }.let { all ->
        if (all.isEmpty()) tr("Спит и ждёт вопроса. Геолокация выключена", "Asleep, waiting for a question. Location is off")
        else tr("Место видят: ", "Position shared with: ") + all.joinToString(", ") { p -> p.name + (if (p.theirs.every > 0) tr(" (каждые ${p.theirs.every} мин)", " (every ${p.theirs.every} min)") else tr(" (граница)", " (zone)")) }
    }

    override fun onDestroy() {
        here = null
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(net) }
        runCatching { unregisterReceiver(battery) }
        getSystemService(AlarmManager::class.java).cancel(beat(this))
        app.keeper.mesh.hush()
        app.node.hangUp()
        scope.cancel()
        super.onDestroy()
    }

    @Volatile private var lost = false
    /** Also called with every heartbeat: the name changes each quarter of an hour, and Bluetooth may have been switched on meanwhile. */
    private fun mesh() { if (lost && app.node.line.value.isEmpty() && app.book.now.prefs.mesh && app.book.now.peers.any { it.mayFind }) app.keeper.mesh.call(app.node.meshTag()) else app.keeper.mesh.hush() }

    private suspend fun stay(post: Int) {
        val kick = kicks[post]
        var wait = 5
        while (scope.isActive) {
            if (network == null) { kick.receive(); continue }
            val since = SystemClock.elapsedRealtime()
            val lock = lock(30_000)
            // The lock only covers connecting; the open line sleeps with the phone
            val held = scope.launch { delay(29_000); if (lock.isHeld) lock.release() }
            app.node.listen(pause * 60 * 2, post)
            held.cancel(); if (lock.isHeld) lock.release()
            wait = if (SystemClock.elapsedRealtime() - since > 60_000) 2 else (wait * 2).coerceIn(5, 240)
            // A real sleep may last longer than the timer; the heartbeat alarm wakes this up as well
            withTimeoutOrNull(wait * 1000L) { kick.receive() }
        }
    }

    private fun lock(ms: Long) = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mayak:line").apply { setReferenceCounted(false); acquire(ms) }

    private fun alarm() {
        val m = getSystemService(AlarmManager::class.java); val at = SystemClock.elapsedRealtime() + pause * 60_000L
        // The system stretches ordinary alarms by minutes. Exact ones are open to apps that may ignore battery saving
        val exact = short && m.canScheduleExactAlarms() && runCatching { m.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, beat(this)) }.isSuccess
        if (!exact) m.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, beat(this))
    }

    /** One heartbeat. A dead line is noticed here and the pause gets shorter; a steady one earns longer pauses. */
    fun beatNow(done: () -> Unit) {
        alarm()
        val lock = lock(75_000)
        scope.launch {
            val rounds = scope.launch { app.keeper.rounds() }
            when (app.node.beat()) {
                // Each kind of network has its own pause, learned separately
                true -> if (++good >= 6) { good = 0; if (short) brisk = (brisk + 1).coerceAtMost(6) else calm = (calm + 2).coerceAtMost(15) }
                false -> { good = 0; if (short) brisk = (brisk - 1).coerceAtLeast(3) else calm = (calm - 3).coerceAtLeast(5); kick(); delay(6000) }
                null -> { kick(); delay(8000) }
            }
            if (app.node.line.value.isEmpty()) lost = true
            mesh()
            // Back from a public server to the own one as soon as that answers again; asked for only every third time
            if (app.node.astray() && ++strayed % 3 == 0 && app.node.ownIsBack()) { app.node.hangUp(); kick() }
            rounds.join()
        }.invokeOnCompletion { if (lock.isHeld) lock.release(); done() }
    }

    /** Shows the notification; with [place] the system also lets the service use the location. */
    private fun front(place: Boolean): Boolean = runCatching {
        var type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        if (place) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        startForeground(Notes.SERVICE, Notes.service(this, line().takeIf { !place } ?: tr("Определяет место", "Finding the position")), type)
    }.isSuccess

    companion object {
        @Volatile private var here: BeaconService? = null

        /** True while the app itself is on screen; then location works without the background permission. */
        @Volatile var visible = false

        fun start(c: Context) = runCatching { c.startForegroundService(Intent(c, BeaconService::class.java)) }.isSuccess
        fun stop(c: Context) { c.stopService(Intent(c, BeaconService::class.java)) }

        /** Runs [work] with the right to use location, and gives that right back at once. Null when the system refused it. */
        suspend fun <T> locating(work: suspend () -> T): T? {
            val s = here
            if (s == null) return if (visible) work() else null
            if (!s.front(true)) return if (visible) work() else null
            return try { work() } finally { if (here === s) s.front(false) }
        }

        private fun beat(c: Context) = PendingIntent.getBroadcast(c, 0, Intent(c, BeatReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        internal fun beatOrStart(c: Context, done: () -> Unit) { val s = here; if (s != null) s.beatNow(done) else { start(c); done() } }
    }
}

class BeatReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { val p = goAsync(); BeaconService.beatOrStart(c.applicationContext) { runCatching { p.finish() } } }
}

/** Google reports that a zone was left or entered; the position is checked before anybody is told. */
class ZoneReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val p = goAsync(); val app = MayakApp.of(c)
        app.scope.launch { runCatching { app.keeper.rounds(edge = true) } }.invokeOnCompletion { runCatching { p.finish() } }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED && i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val p = MayakApp.of(c).book.now.prefs
        if (p.listen && p.welcomed) BeaconService.start(c)
    }
}