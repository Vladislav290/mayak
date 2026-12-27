package io.github.mayak.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** What this phone does when a paired phone asks. */
interface Duties {
    suspend fun locate(peer: Peer, live: Boolean, tell: suspend (Report) -> Unit)
    suspend fun ring(peer: Peer, on: Boolean, seconds: Int): Report
    suspend fun message(peer: Peer, text: String, phone: String): Report
    suspend fun near(peer: Peer, on: Boolean, session: String, loud: Boolean): Report
    /** That phone wants to be kept informed. OK means it is allowed here; an error "ask" that the person holding this phone was asked. */
    suspend fun watch(peer: Peer): Report = Report(Stage.OK)
    /** Listens over Bluetooth for a phone that has no internet, known here only by its [tags]. With a fix when it was heard. */
    suspend fun hear(tags: List<String>, seconds: Int): Report = Report(Stage.FAIL, error = "quiet")
    /** News from a phone this one watches. */
    fun news(peer: Peer, r: Report) {}
    fun paired(peer: Peer) {}
    fun gone(peer: Peer) {}
}

/** The course of one request, for the screen. */
data class Search(
    val kind: String, val began: Long, val servers: Int = 0, val stage: Stage? = null, val error: String = "", val active: Boolean = true,
    val waiting: Boolean = false, val live: Boolean = false,
    /** Nobody answered and Tailscale is off here, so the own relay could not even be asked. */
    val needVpn: Boolean = false,
)

class Node(
    val book: Book, private val scope: CoroutineScope, private val duties: Duties,
    private val public: List<Server> = Server.PUBLIC, private val clock: () -> Long = System::currentTimeMillis,
) {
    private val searchFlow = MutableStateFlow<Map<String, Search>>(emptyMap())
    val searches: StateFlow<Map<String, Search>> get() = searchFlow
    private val lineFlow = MutableStateFlow<List<Server>>(emptyList())

    /** The servers this phone is reachable through right now; empty while offline. */
    val line: StateFlow<List<Server>> get() = lineFlow
    private val inviteFlow = MutableStateFlow<Invite?>(null)
    val invite: StateFlow<Invite?> get() = inviteFlow
    private val ears = ConcurrentHashMap<Int, Mqtt>()
    private val asks = ConcurrentHashMap<String, Job>()
    private val works = ConcurrentHashMap<String, Job>()
    /** Running requests to listen: their number and the phone they are about. */
    private val seeks = ConcurrentHashMap<String, String>()

    private val me get() = book.now.me
    private fun mine() = "$ROOT/${me.inbox}/#"
    private fun own() = Server.parse(book.now.prefs.server)

    /** True while this phone is on Wi-Fi or a cable; false on mobile data. The app keeps it current. */
    @Volatile var onWifi = true

    /** True while Tailscale (or another VPN) is up on this phone. */
    @Volatile var onVpn = false

    /** A relay worth trying right now: the home address only on Wi-Fi, the Tailscale address only while Tailscale is on. */
    private fun reachable(s: Server?): Server? = s?.takeUnless { (Server.offLan(it.host) && !onWifi) || (Server.tailnet(it.host) && !onVpn) }

    /** The own relay under every address that can work now; at home the direct way comes first and saves the detour. */
    private fun owns(): List<Server> = listOfNotNull(reachable(own()), reachable(Server.parse(book.now.prefs.tail)))

    /** The own relay can be reached from anywhere, so strangers are needed only when it is down. */
    private fun everywhere() = book.now.prefs.tail.isNotBlank() || own()?.let { !Server.offLan(it.host) } == true
    private fun backup() = if (book.now.prefs.onlyMine) emptyList() else public

    private fun servers(peer: Peer? = null): List<Server> =
        (owns() + listOfNotNull(reachable(peer?.let { Server.parse(it.server) })) + backup()).distinctBy { it.host to it.port }

    /**
     * Where this phone waits. With an own relay that is reachable everywhere there is one line, and public servers step in
     * only while that relay does not answer. A relay that works at home only needs a public line next to it.
     */
    private fun posts(): List<List<Server>> {
        val o = owns()
        return if (o.isEmpty()) listOf(backup()) else if (everywhere()) listOf(o + backup()) else listOf(o, backup())
    }

    /** True while this phone waits at a public server although the own one should be reachable. */
    fun astray() = owns().isNotEmpty() && lineFlow.value.isNotEmpty() && lineFlow.value.none { l -> owns().any { it.host == l.host } }
    suspend fun ownIsBack() = owns().any { probe(it) }

    /** Keeps a relay that was found without help and tells the paired phones, which then need no search of their own. */
    fun settle(f: Scout.Found): Boolean {
        val was = book.now.prefs
        // An address typed by hand stays; only what is missing or has changed is filled in
        val server = if (own() == null) f.server else was.server
        val tail = f.tail.ifBlank { was.tail }
        if (server == was.server && tail == was.tail) return false
        book.prefs { it.copy(server = server, tail = tail) }
        shareServer()
        return true
    }
    // ---- being reachable -------------------------------------------------------------------------------------------

    /** Connects to the first server that answers and stays there until the line drops. False when none answered. */
    suspend fun listen(keepAliveSec: Int = 1200, post: Int = 0): Boolean {
        val at = posts().getOrNull(post)?.ifEmpty { null } ?: return false
        val dropped = CompletableDeferred<Mqtt>()
        val m = race(at, keepAliveSec, dropped) ?: return false
        ears[post] = m
        lineFlow.update { it + m.server }
        try {
            while (dropped.await() !== m) delay(50)
        } finally {
            ears.remove(post, m)
            lineFlow.update { it - m.server }
            withContext(NonCancellable + Dispatchers.IO) { m.close() }
        }
        return true
    }

    /**
     * The servers are not tried one after the other: on a bad mobile network that takes longer than the phone stays awake.
     * Each gets a short head start before the next one, the own relay a longer one, and the first that lets us in is kept.
     */
    private suspend fun race(at: List<Server>, keepAliveSec: Int, dropped: CompletableDeferred<Mqtt>): Mqtt? {
        val own = owns(); val won = CompletableDeferred<Mqtt?>()
        val runs = at.mapIndexed { i, s ->
            scope.launch(Dispatchers.IO) {
                delay(headStart(i, at.count { it in own }))
                if (won.isCompleted) return@launch
                runCatching {
                    lateinit var line: Mqtt
                    line = Mqtt(s, "mk" + Seal.newId(), keepAliveSec, ::arrived) { x, _ -> if (won.isCompleted && runCatching { won.getCompleted() }.getOrNull() === x) dropped.complete(x) }
                    line.connect()
                    if (!line.subscribe(mine()) || !won.complete(line)) line.close()
                }
            }
        }
        val end = scope.launch { runs.forEach { it.join() }; won.complete(null) }
        return try { won.await()?.also { if (!it.alive) dropped.complete(it) } } catch (e: CancellationException) { if (!won.complete(null)) runCatching { won.getCompleted()?.close() }; throw e } finally { end.cancel(); runs.forEach { it.cancel() } }
    }

    /** The heartbeat, called from an alarm. False means the line was dead and has been closed. */
    fun beat(): Boolean? = ears.values.toList().map { it.ping() }.takeIf { it.isNotEmpty() }?.all { it }
    fun hangUp() = ears.values.toList().forEach { it.close() }

    /** Whether a server lets us in, before it is saved. */
    suspend fun probe(s: Server): Boolean = withContext(Dispatchers.IO) { runCatching { Mqtt(s, "mk" + Seal.newId(), 60, ::arrived).run { connect(7000); subscribe(mine()).also { close() } } }.getOrDefault(false) }

    /** Tells the paired phones about a new own server; those without one take it over. */
    fun shareServer() = book.now.peers.forEach { p ->
        val to = topic(p.inbox, p.key, me.id, "hi")
        val raw = Seal.seal(p.key, me.id, to, pack("hi"))
        scope.launch { gather(servers(p), 0, { it.publish(to, raw, retain = true) }) {} }
    }

    private fun adopt(server: String, tail: String = "") {
        val t = tail.takeIf { Server.parse(it)?.let { s -> Server.tailnet(s.host) } == true }.orEmpty()
        val s = server.takeIf { own() == null && Server.parse(it) != null }
        if (s != null || (t.isNotBlank() && book.now.prefs.tail.isBlank())) book.prefs { it.copy(server = s ?: it.server, tail = it.tail.ifBlank { t }) }
    }

    /** Opens lines to every server at once for a short while: that reaches the other phone wherever it listens. */
    private suspend fun gather(servers: List<Server>, windowMs: Long, act: suspend (Mqtt) -> Boolean, patient: Boolean = false, done: suspend () -> Unit): Int {
        val lines = CopyOnWriteArrayList<Mqtt>()
        suspend fun open(s: Server): Boolean = runCatching {
            val m = Mqtt(s, "mk" + Seal.newId(), 60, ::arrived).also { it.connect() }
            lines += m
            m.subscribe(mine())
            act(m)
        }.getOrElse { if (it is CancellationException) throw it; false }
        try {
            return coroutineScope {
                val first = CompletableDeferred<Unit>()
                val opened = servers.map { s ->
                    async(Dispatchers.IO) { open(s).also { if (it) first.complete(Unit) } }
                }
                // Whoever searches may be walking too: a line that broke, or never came up, is opened again while the search lasts
                val late = CompletableDeferred<Unit>()
                val guard = if (!patient) null else launch(Dispatchers.IO) {
                    opened.forEachIndexed { i, d -> launch { var ok = d.await(); var rest = 2000L; while (true) { delay(rest); val l = lines.lastOrNull { it.server == servers[i] }; if (ok && l?.alive == true && (rest < 30_000 || l.ping(6000))) { rest = 5000; continue }; ok = open(servers[i]); if (ok) late.complete(Unit); rest = if (ok) 5000 else (rest * 2).coerceAtMost(15_000) } } }
                }
                val all = async { opened.awaitAll().count { it }.also { first.complete(Unit) } }
                first.await()
                val alive = opened.any { it.isCompleted && it.await() } || all.await() > 0 || (patient && servers.isNotEmpty() && withTimeoutOrNull(8_000) { late.await() } != null)
                if (alive) withTimeoutOrNull(windowMs) { done() }
                maxOf(opened.count { it.isCompleted && it.await() }, if (late.isCompleted) 1 else 0).also { guard?.cancel(); opened.forEach { d -> d.cancel() }; all.cancel() }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { lines.forEach { runCatching { it.close() } } }
        }
    }

    // ---- messages --------------------------------------------------------------------------------------------------

    private fun topic(inbox: String, key: ByteArray, from: String, slot: String) = "$ROOT/$inbox/${Seal.tag(key, from)}/${Seal.tag(key, "slot/$slot")}"

    private fun pack(kind: String, extra: JSONObject = JSONObject()): JSONObject =
        extra.put("k", kind).put("i", Seal.newId()).put("t", clock()).put("nm", me.name).put("sv", book.now.prefs.server).put("tl", book.now.prefs.tail)

    private fun arrived(via: Mqtt, topic: String, raw: ByteArray) {
        if (raw.isEmpty()) return
        // In the order they came: "found" must never be overtaken by the "still looking" sent before it. Nothing in here waits for the network
        synchronized(order) { runCatching { take(via, topic, raw) } }
    }
    private val order = Any()

    private fun take(via: Mqtt, topic: String, raw: ByteArray) {
        val sender = topic.split('/').getOrNull(2) ?: return
        val inv = inviteFlow.value
        if (inv != null && Seal.same(sender, Seal.tag(inv.key, HELLO))) {
            val j = Seal.open(inv.key, HELLO, topic, raw) ?: return
            if (clock() < inv.until && fresh(j, 15 * MIN) && book.firstTime(j.optString("i"))) scope.launch(Dispatchers.IO) { runCatching { welcome(via, topic, inv, j) }.onFailure { if (it is CancellationException) throw it } }
            return
        }
        val peer = book.now.peers.firstOrNull { Seal.same(sender, Seal.tag(it.key, it.id)) } ?: return
        val j = Seal.open(peer.key, peer.id, topic, raw) ?: return
        if (!book.firstTime(j.optString("i"))) return
        val name = j.optString("nm").take(40).ifBlank { peer.name }
        book.peer(peer.id) { it.copy(name = name, server = j.optString("sv"), linked = true) }
        when (val kind = j.optString("k")) {
            "rep" -> if (j.optString("ek") == "heard") { val r = Report.of(j); val id = seeks[r.about]; if (id != null && fresh(j, 10 * MIN)) heard(id, r, name) } else { val r = Report.of(j); report(peer.id, r); if (r.event == "out" || r.event == "in") book.now.peer(peer.id)?.let { duties.news(it, r) } }
            "hi" -> { adopt(j.optString("sv"), j.optString("tl")); takeLock(j); if (!peer.linked) duties.paired(peer.copy(name = name)) }
            "lock" -> takeLock(j)
            "bye" -> { forget(peer.id); duties.gone(peer) }
            else -> work(via, topic, peer.copy(name = name), kind, j)
        }
    }

    // ---- without internet ------------------------------------------------------------------------------------------

    /** How this phone calls itself over Bluetooth right now. */
    fun meshTag(): String = tags(me.inbox, clock())[1]

    /** Another phone heard the lost one: its own place is the answer, as long as the lost one has not answered itself. */
    private fun heard(id: String, r: Report, by: String) {
        val fix = r.fix ?: return
        if (searchFlow.value[id]?.let { it.active && it.stage != null } == true) return
        report(id, Report(Stage.FINAL, fix.copy(source = "mesh"), net = "mesh", at = clock(), by = by))
    }

    /** Asks this phone and all other paired ones to listen for the lost one. They learn only numbers, not whom they are looking for. */
    private suspend fun askAround(id: String) {
        val lost = book.now.peer(id) ?: return; val number = Seal.newId(); seeks[number] = id; val list = tags(lost.inbox, clock())
        scope.launch { val r = duties.hear(list, 30); if (r.fix != null) heard(id, r, me.name) }
        for (p in book.now.peers) if (p.id != id && p.linked) scope.launch { once(p.id, "hear", JSONObject().put("tg", list.joinToString(",")).put("ab", number)) }
    }

    /** A passcode set by the owner reaches the other phones as a verifier; a phone that is itself the owner keeps its own. */
    private fun takeLock(j: JSONObject) { if (j.has("lk") && !book.now.prefs.owner) book.prefs { it.copy(lock = j.optString("lk")) } }

    /** Sets or clears the owner passcode on this phone and pushes it to all paired phones. */
    fun lock(verifier: String) {
        book.prefs { it.copy(lock = verifier, owner = verifier.isNotEmpty()) }
        book.now.peers.forEach { p ->
            val to = topic(p.inbox, p.key, me.id, "lock")
            val raw = Seal.seal(p.key, me.id, to, pack("lock", JSONObject().put("lk", verifier)))
            scope.launch { gather(servers(p), 0, { it.publish(to, raw, retain = true) }) {} }
        }
    }

    private fun fresh(j: JSONObject, maxAge: Long) = clock() - j.optLong("t") < maxAge

    private fun work(via: Mqtt, topic: String, peer: Peer, kind: String, j: JSONObject) {
        scope.launch(Dispatchers.IO) { via.publish(topic, ByteArray(0), retain = true) } // taken: the server need not keep it
        val limit = when (kind) { "find" -> 12 * 60 * MIN; "msg", "watch" -> 24 * 60 * MIN; else -> 5 * MIN }
        if (!fresh(j, limit)) return
        works.remove(peer.id + kind)?.cancel()
        works[peer.id + kind] = scope.launch {
            val tell: suspend (Report) -> Unit = { tell(via, peer, it) }
            when (kind) {
                "find" -> if (!peer.mayFind) tell(Report(Stage.FAIL, error = "denied")) else if (!j.optBoolean("off")) duties.locate(peer, j.optBoolean("lv"), tell)
                "ring" -> tell(if (!peer.mayRing) Report(Stage.FAIL, error = "denied") else duties.ring(peer, j.optBoolean("on"), j.optInt("s", 60).coerceIn(5, 180)))
                "msg" -> tell(if (!peer.mayRing) Report(Stage.FAIL, error = "denied") else duties.message(peer, j.optString("x").take(300), j.optString("ph").take(24)))
                "watch" -> {
                    val w = Watch.of(j)
                    book.peer(peer.id) { it.copy(theirs = w, inside = if (w.zone == it.theirs.zone) it.inside else null, toldAt = 0) }
                    book.now.peer(peer.id)?.let { tell(duties.watch(it)) }
                }
                "hear" -> if (peer.mayFind && book.now.prefs.mesh) {
                    val list = j.optString("tg").split(",").filter { it.matches(HEX16) }.take(3)
                    val r = if (list.isEmpty()) null else duties.hear(list, 40)
                    if (r?.fix != null) tell(r.copy(event = "heard", about = j.optString("ab").take(16)))
                }
                "near" -> tell(if (!peer.mayFind) Report(Stage.FAIL, error = "denied") else duties.near(peer, j.optBoolean("on"), j.optString("s"), j.optBoolean("ld")))
            }
        }
    }

    /** Sends a report back the way the question came, or through every server when that line is gone. */
    private suspend fun tell(via: Mqtt?, peer: Peer, r: Report) = withContext(Dispatchers.IO) {
        // Crossing an edge has its own place on the server: a later update must not push it out before it was read
        val to = topic(peer.inbox, peer.key, me.id, if (r.event == "out" || r.event == "in") "edge" else if (r.event == "heard") "heard" else "rep")
        val raw = Seal.seal(peer.key, me.id, to, pack("rep", r.toJson()))
        val way = via?.takeIf { it.alive } ?: ears.values.firstOrNull { it.alive }
        if (way?.publish(to, raw, retain = true, waitMs = 4000) != true) gather(servers(peer), 0, { it.publish(to, raw, retain = true) }) {}
    }

    /** Tells every paired phone that may look for this one where it is, without being asked. Used for the last charge of the battery. */
    suspend fun announce(r: Report) = book.now.peers.filter { it.mayFind && it.linked }.forEach { tell(null, it, r) }

    /** Sends news to one phone that watches this one. */
    suspend fun news(peer: Peer, r: Report) = tell(null, peer, r)

    /** Asks that phone to keep this one informed. It is asked on its own screen first. */
    fun watch(id: String, w: Watch) {
        book.peer(id) { it.copy(mine = w, agreed = it.agreed && !w.idle) }
        ask(id, "watch", w.toJson(), 25_000)
    }

    private fun report(id: String, r: Report) {
        // An answer belongs to the search that was running when it came, never to one started a moment later
        val asked = searchFlow.value[id]?.began
        if (r.event == "watch" || r.event == "unwatch") book.peer(id) { it.copy(agreed = r.event == "watch") }
        book.peer(id) { p ->
            val keep = r.fix ?: return@peer p.copy(last = r)
            val old = p.fix
            // A last-known position must not push out a newer real one; the rough word of another phone gives way to the phone itself
            if (old != null && keep.at < old.at && !(old.source == "mesh" && keep.source != "mesh" && old.at - keep.at < 15 * MIN)) return@peer p.copy(last = r)
            val moved = p.trail.lastOrNull()?.let { Geo.metres(it, keep) > 12 || keep.at - it.at > 10 * MIN } ?: true
            val trail = if (r.stage == Stage.LAST || r.stage == Stage.SEEN) p.trail else if (moved) (p.trail + keep).takeLast(200) else p.trail.dropLast(1) + keep
            p.copy(last = r, fix = keep, trail = trail)
        }
        if (r.event == "auto" || r.event == "out" || r.event == "in") return
        searchFlow.update { all ->
            val s = all[id]?.takeIf { it.began == asked } ?: return@update all
            val over = r.stage == Stage.FAIL || r.stage == Stage.OK || (r.stage == Stage.FINAL && !r.live)
            all + (id to s.copy(stage = r.stage, error = r.error, waiting = false, active = s.active && !over))
        }
    }

    // ---- asking ----------------------------------------------------------------------------------------------------

    fun find(id: String, live: Boolean = false) = ask(id, "find", JSONObject().put("lv", live), if (live) 330_000 else 90_000, live)
    fun ring(id: String, on: Boolean, seconds: Int = 60) = ask(id, "ring", JSONObject().put("on", on).put("s", seconds), 25_000)
    fun message(id: String, text: String, phone: String) = ask(id, "msg", JSONObject().put("x", text).put("ph", phone), 25_000)
    fun near(id: String, on: Boolean, session: String, loud: Boolean) = ask(id, "near", JSONObject().put("on", on).put("s", session).put("ld", loud), 25_000)

    fun stop(id: String) {
        val was = searchFlow.value[id]
        asks.remove(id)?.cancel()
        searchFlow.update { it - id }
        if (was?.live == true) scope.launch { once(id, "find", JSONObject().put("off", true)) }
    }

    private suspend fun once(id: String, kind: String, extra: JSONObject): Int {
        val peer = book.now.peer(id) ?: return 0
        val to = topic(peer.inbox, peer.key, me.id, kind)
        val raw = Seal.seal(peer.key, me.id, to, pack(kind, extra))
        return gather(servers(peer), 0, { it.publish(to, raw, retain = true) }) {}
    }

    private fun ask(id: String, kind: String, extra: JSONObject, windowMs: Long, live: Boolean = false): Job {
        asks.remove(id)?.cancel()
        val peer = book.now.peer(id) ?: return Job().also { it.complete() }
        val born = searchFlow.updateAndGet { it + (id to Search(kind, maxOf(clock(), (it[id]?.began ?: 0) + 1), live = live)) }.getValue(id).began
        // Pressed twice in a row, two searches overlap for a moment: each one touches only its own state
        fun state() = searchFlow.value[id]?.takeIf { it.began == born }
        fun touch(f: (Search) -> Search) = searchFlow.update { all -> all[id]?.takeIf { it.began == born }?.let { all + (id to f(it)) } ?: all }
        return scope.launch {
            val to = topic(peer.inbox, peer.key, me.id, kind)
            val raw = Seal.seal(peer.key, me.id, to, pack(kind, extra))
            val back = topic(me.inbox, peer.key, peer.id, "rep")
            val used = CopyOnWriteArrayList<Mqtt>()
            // The line that is open anyway carries the question at once; the others follow as soon as they are up
            launch(Dispatchers.IO) { ears.values.toList().forEach { m -> if (m.publish(to, raw, retain = true)) { used += m; touch { it.copy(servers = it.servers + 1) } } } }
            val patience = launch {
                delay(20_000)
                touch { if (it.stage != null) it else it.copy(waiting = true, needVpn = book.now.prefs.tail.isNotBlank() && !onVpn) }
            }
            val around = if (kind != "find" || !book.now.prefs.mesh) null else launch { delay(AROUND); if (state()?.let { it.active && it.stage == null } == true) askAround(id) }
            val say: suspend (Mqtt) -> Boolean = { m ->
                // On a line opened again after the answer there is only listening left to do
                if (used.isNotEmpty() && state()?.stage != null) true.also { used += m } else m.publish(to, raw, retain = true).also { ok -> if (ok) { used += m; touch { it.copy(servers = it.servers + 1) } } }
            }
            val finish: suspend () -> Unit = {
                searches.first { s -> s[id].let { it?.began != born || !it.active } }
                // Answered: nothing of this talk has to stay on the servers
                // Found through others the lost phone still knows nothing: the question stays for the moment it is back
                if (state() != null && book.now.peer(id)?.last?.net != "mesh") withContext(Dispatchers.IO) { used.forEach { m -> m.publish(to, ByteArray(0), true, 2500); m.publish(back, ByteArray(0), true, 2500) } }
            }
            // The own relay first and alone; public servers hear of it only when no answer came that way
            var reached = 0
            if (owns().isNotEmpty() && everywhere()) reached = gather(owns(), windowMs, say) {
                val heard = withTimeoutOrNull(5000) { searches.first { s -> s[id].let { it?.began != born || !it.active || it.stage != null } }; true }
                if (heard == true) finish()
            }
            if (state()?.let { it.active && it.stage == null } == true) reached += gather(servers(peer), windowMs, say, patient = true, done = finish)
            patience.cancel(); around?.cancel()
            touch { s -> if (reached == 0 && used.isEmpty()) s.copy(active = false, error = "offline") else s.copy(active = false, waiting = s.stage == null) }
        }.also { asks[id] = it }
    }

    /** Looks once whether answers came while this phone was not listening. */
    suspend fun catchUp() { gather(servers(), 3500, { true }) { delay(3500) } }

    // ---- pairing ---------------------------------------------------------------------------------------------------

    /** Makes the text of a new QR code and waits for the phone that scans it. */
    fun invite(): String {
        val key = Seal.bytes(32)
        inviteFlow.value = Invite(key, clock() + 10 * MIN)
        return PREFIX + Seal.b64(JSONObject().put("n", me.name).put("i", me.id).put("b", me.inbox).put("k", Seal.b64(key)).put("s", book.now.prefs.server).put("t", book.now.prefs.tail).toString().toByteArray())
    }

    /** Keeps lines to all servers open while the code is on screen, so pairing also works with background listening off. */
    suspend fun awaitGuest(): Boolean {
        val key = inviteFlow.value?.key ?: return false
        gather(servers(), 10 * MIN, { true }) { inviteFlow.first { it?.key !== key } }
        return book.now.peers.any { it.key.contentEquals(key) }
    }

    fun cancelInvite() { inviteFlow.value = null }

    private suspend fun welcome(via: Mqtt, topic: String, inv: Invite, j: JSONObject) {
        val id = j.optString("id"); val inbox = j.optString("ib")
        if (!id.matches(HEX16) || !inbox.matches(HEX32) || id == me.id) return
        val old = book.now.peer(id)
        takeLock(j)
        val peer = (old ?: Peer(id, "", inbox, inv.key, nextColor())).copy(
            name = j.optString("nm").take(40).ifBlank { "Phone" }, inbox = inbox, key = inv.key, server = j.optString("sv"), linked = true,
        )
        book.change { s -> s.copy(peers = s.peers.filter { it.id != id } + peer) }
        adopt(j.optString("sv"), j.optString("tl"))
        via.publish(topic, ByteArray(0), retain = true)
        val to = topic(peer.inbox, peer.key, me.id, "hi")
        val raw = Seal.seal(peer.key, me.id, to, pack("hi", JSONObject().put("lk", book.now.prefs.lock)))
        if (!via.publish(to, raw, retain = true)) gather(servers(peer), 0, { it.publish(to, raw, retain = true) }) {}
        inviteFlow.value = null
        duties.paired(peer)
    }

    enum class Pairing { OK, WAITING, BAD_CODE, SELF, OFFLINE }

    /** Joins the phone whose code was scanned. WAITING means it is saved and the other side has not answered yet. */
    suspend fun join(code: String): Pairing {
        val j = runCatching { JSONObject(String(Seal.unb64(code.trim().removePrefix(PREFIX)))) }.getOrNull() ?: return Pairing.BAD_CODE
        val id = j.optString("i"); val inbox = j.optString("b")
        val key = runCatching { Seal.unb64(j.optString("k")) }.getOrNull()
        if (key?.size != 32 || !id.matches(HEX16) || !inbox.matches(HEX32)) return Pairing.BAD_CODE
        if (id == me.id) return Pairing.SELF
        val old = book.now.peer(id)
        val peer = (old ?: Peer(id, "", inbox, key, nextColor())).copy(name = j.optString("n").take(40).ifBlank { "Phone" }, inbox = inbox, key = key, server = j.optString("s"), linked = false)
        book.change { s -> s.copy(peers = s.peers.filter { it.id != id } + peer) }
        adopt(peer.server, j.optString("t"))
        val to = topic(inbox, key, HELLO, HELLO)
val raw = Seal.seal(key, HELLO, to, pack("hello", JSONObject().put("id", me.id).put("ib", me.inbox).put("lk", book.now.prefs.lock)))
        val reached = gather(servers(peer), 25_000, { it.publish(to, raw, retain = true) }) { book.state.first { it.peer(id)?.linked != false } }
        return if (book.now.peer(id)?.linked == true) Pairing.OK else if (reached == 0) Pairing.OFFLINE else Pairing.WAITING
    }

    fun remove(id: String) {
        val peer = book.now.peer(id) ?: return
        stop(id)
        val to = topic(peer.inbox, peer.key, me.id, "bye")
        val raw = Seal.seal(peer.key, me.id, to, pack("bye"))
        forget(id)
        scope.launch { gather(servers(peer), 0, { it.publish(to, raw, retain = true) }) {} }
    }

    private fun forget(id: String) { book.change { s -> s.copy(peers = s.peers.filter { it.id != id }) } }

    private fun nextColor(): Int = (0..7).firstOrNull { c -> book.now.peers.none { it.color == c } } ?: (book.now.peers.size % 8)

    private suspend fun <T> StateFlow<T>.first(test: (T) -> Boolean) {
        val met = CompletableDeferred<Unit>()
        coroutineScope {
            val job = launch { collect { if (test(it)) met.complete(Unit) } }
            met.await()
            job.cancel()
        }
    }

    companion object {
        /** How long server number [i] waits for those before it, when the first [own] belong to the owner. */
        fun headStart(i: Int, own: Int): Long = if (i < own) i * 1000L else (if (own > 0) 4000L else 0L) + (i - own) * 1500L

        const val ROOT = "mk1"
        const val PREFIX = "mayak1:"
        /** Silence after which the other phones are asked to listen. */
        const val AROUND = 12_000L
        private const val QUARTER = 900_000L
        /** The Bluetooth names of a phone in the last, this and the next quarter of an hour. The inbox is known to its paired phones only. */
        fun tags(inbox: String, now: Long): List<String> = (-1..1).map { Seal.tag(inbox.toByteArray(), "mesh/${now / QUARTER + it}") }
        private const val HELLO = "hello"
        private const val MIN = 60_000L
        private val HEX16 = Regex("[0-9a-f]{16}")
        private val HEX32 = Regex("[0-9a-f]{32}")
    }
}