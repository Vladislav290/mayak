package io.github.mayak

import io.github.mayak.core.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal class Memory : Disk { var text: String? = null; override fun read() = text; override fun write(text: String) { this.text = text } }

internal class Actor(val spot: Fix) : Duties {
    val log = java.util.concurrent.CopyOnWriteArrayList<String>()
    override suspend fun locate(peer: Peer, live: Boolean, tell: suspend (Report) -> Unit) {
        log += "find by ${peer.name}"
        tell(Report(Stage.SEEN, battery = 71, net = "Wi-Fi")); tell(Report(Stage.FIX, spot.copy(acc = 40f), 71)); tell(Report(Stage.FINAL, spot, 71))
    }
    override suspend fun ring(peer: Peer, on: Boolean, seconds: Int) = Report(Stage.OK, ringing = on).also { log += "ring $on $seconds" }
    override suspend fun message(peer: Peer, text: String, phone: String) = Report(Stage.OK).also { log += "msg $text $phone" }
    override suspend fun near(peer: Peer, on: Boolean, session: String, loud: Boolean) = Report(Stage.OK).also { log += "near $on" }
    /** Bluetooth in the test: the names in the air around this phone. */
    var air: List<String> = emptyList()
    override suspend fun hear(tags: List<String>, seconds: Int): Report { log += "hear ${tags.size}"; delay(200); return if (tags.any { it in air }) Report(Stage.OK, spot.copy(acc = 25f, source = "mesh")) else Report(Stage.FAIL, error = "quiet") }
}

/** Two whole phones without the phones: a real relay, real sealing, real MQTT. */
class WireTest {
    private val spot = Fix(47.80949, 13.05501, 4.5f, System.currentTimeMillis())

    @Test fun sealedMessagesOpenOnlyForTheRightPhoneAndTopic() {
        val key = Seal.bytes(32)
        val raw = Seal.seal(key, "aa", "t/1", JSONObject().put("x", "привет"))
        assertEquals("привет", Seal.open(key, "aa", "t/1", raw)!!.getString("x"))
        assertNull("other topic", Seal.open(key, "aa", "t/2", raw))
        assertNull("other sender", Seal.open(key, "bb", "t/1", raw))
        assertNull("other key", Seal.open(Seal.bytes(32), "aa", "t/1", raw))
        assertNull("changed byte", Seal.open(key, "aa", "t/1", raw.clone().also { it[30] = (it[30] + 1).toByte() }))
        assertFalse("no plain text", String(raw, Charsets.UTF_8).contains("привет"))
    }

    @Test fun serverAddresses() {
        assertEquals(Server("a.example.org", 8883), Server.parse(" a.example.org "))
        assertEquals(Server("a.example.org", 1884, "me", "p:w"), Server.parse("mqtts://me:p:w@a.example.org:1884"))
        assertEquals(Server("a.ts.net", 443, "mayak", "k", web = true), Server.parse("wss://mayak:k@a.ts.net"))
        assertEquals(Server("192.168.1.10", 8810, "mayak", "k", tls = false), Server.parse("mqtt://mayak:k@192.168.1.10:8810"))
        assertNull("an open line over the internet", Server.parse("mqtt://broker.example.org")); assertNull("nor by number", Server.parse("ws://8.8.8.8:80"))
        assertNull(Server.parse("http://x y")); assertNull(Server.parse("host.org:99999")); assertNull(Server.parse(""))
    }

    @Test fun filteredNamesAreFoundElsewhere() {
        fun ip(vararg b: Int) = java.net.InetAddress.getByAddress(ByteArray(b.size) { b[it].toByte() })
        val good = ip(18, 1, 2, 3); val six = java.net.InetAddress.getByName("2001:db8::1")
        assertEquals("a filter says nothing is there", listOf(good), Names.find("a.example", { listOf(ip(0, 0, 0, 0)) }, { listOf(good) }))
        assertEquals("no answer at all", listOf(good), Names.find("b.example", { throw java.net.UnknownHostException(it) }, { listOf(good) }))
        assertEquals("the last good one", listOf(good), Names.find("b.example", { emptyList() }, { throw java.io.IOException() }))
        assertEquals("both kinds are tried", listOf(good, six), Names.find("c.example", { listOf(six, good) }, { fail("not needed"); emptyList() }))
        assertThrows(java.net.UnknownHostException::class.java) { Names.find("d.example", { emptyList() }, { emptyList() }) }
        val q = Names.question("ab.cd"); val r = q.clone().also { it[2] = 0x81.toByte(); it[3] = 0x80.toByte(); it[7] = 1 } + byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 18, 1, 2, 3)
        assertEquals(listOf(good), Names.answers(r))
        assertEquals("the own relay gets a real head start", listOf(0L, 4000L, 5500L), (0..2).map { Node.headStart(it, 1) }); assertEquals(listOf(0L, 1500L), (0..1).map { Node.headStart(it, 0) })
    }

    /** The public servers as they are today, through the filter of this network. At least two different ones have to work. */
    @Test fun publicServersToday() = runBlocking {
        val now = Server.PUBLIC.map { s -> async(Dispatchers.IO) {
            val t = System.currentTimeMillis(); val box = Seal.newInbox(); val at = "mk1/$box/${Seal.newId()}/${Seal.newId()}"; val got = CompletableDeferred<Int>()
            s to runCatching {
                val a = Mqtt(s, "mk" + Seal.newId(), 60, { _, _, _ -> }); a.connect(); check(a.publish(at, ByteArray(900) { 5 }, true)) { "not taken" }
                val b = Mqtt(s, "mk" + Seal.newId(), 60, { _, _, x -> got.complete(x.size) }); b.connect(); b.subscribe("mk1/$box/#"); check(withTimeout(8000) { got.await() } == 900); a.publish(at, ByteArray(0), true); a.close(); b.close(); System.currentTimeMillis() - t
            }
        } }.awaitAll()
        for ((s, r) in now) println("PUBLIC ${s.label} ${r.getOrNull()?.let { "ok $it ms" } ?: "FAIL ${r.exceptionOrNull()}"}")
        org.junit.Assume.assumeTrue("internet", runCatching { java.net.Socket("9.9.9.9", 853).close() }.isSuccess)
        assertTrue(now.filter { it.second.isSuccess }.map { it.first.host }.distinct().size >= 2)
    }

    /** The seeker loses its line in the middle of a search, as when leaving the house, and still gets the answer. */
    @Test fun seekerOnTheMoveStillHears() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val data = java.nio.file.Files.createTempDirectory("move").toFile(); val port = java.net.ServerSocket(0).use { it.localPort }
        fun relay() = ProcessBuilder("py", "-I", java.io.File("../server/main.py").canonicalPath).redirectErrorStream(true).apply { environment().putAll(mapOf("PORT" to "$port", "MAYAK_DATA" to data.path, "MAYAK_KEY" to "wire")) }.start().also { it.inputStream.bufferedReader().readLine() }
        var server = relay(); val here = listOf(Server("127.0.0.1", port, "mayak", "wire", tls = false))
        val a = Node(Book(Memory(), "Seeker"), scope, Actor(spot), here); val b = Node(Book(Memory(), "Lost"), scope, Actor(spot), here)
        suspend fun until(what: String, test: () -> Boolean) { val end = System.currentTimeMillis() + 25_000; while (!test()) { if (System.currentTimeMillis() > end) fail(what); delay(50) } }
        try {
            val ear = scope.launch { b.listen() }; until("online") { b.line.value.isNotEmpty() }; assertEquals(Node.Pairing.OK, a.join(b.invite())); ear.cancelAndJoin()
            val id = a.book.now.peers.single().id; a.find(id); until("sent") { (a.searches.value[id]?.servers ?: 0) >= 1 }
            delay(6000); server.destroy(); server.waitFor(); delay(1000); server = relay()
            scope.launch { b.listen() }; until("answer after the line came back") { a.book.now.peers.single().last?.stage == Stage.FINAL }
        } finally { scope.cancel(); a.hangUp(); b.hangUp(); server.destroy() }
    }

    @Test fun bluetoothNamesChangeAndMatch() {
        val box = Seal.newInbox(); val t = 1_800_000_000_000L; val a = Node.tags(box, t); assertEquals(3, a.distinct().size); assertEquals("one quarter later the names have moved on", a.drop(1), Node.tags(box, t + 900_000).dropLast(1))
        assertTrue("another phone is another name", Node.tags(Seal.newInbox(), t).none { it in a }); assertTrue(a.all { it.matches(Regex("[0-9a-f]{16}")) })
        assertEquals(2f, io.github.mayak.phone.Keeper.reach(-40), 0f); assertTrue(io.github.mayak.phone.Keeper.reach(-80) in 4f..8f); assertEquals(60f, io.github.mayak.phone.Keeper.reach(-120), 0f)
        val r = Report(Stage.OK, spot, event = "heard", about = "x1", by = "Redmi"); assertEquals(r, Report.of(r.toJson()))
    }

    /** "Find" pressed again and again: each time the question really goes out and is answered. */
    @Test fun everySearchIsSentHoweverFastOnePresses() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val data = java.nio.file.Files.createTempDirectory("fast").toFile(); val port = java.net.ServerSocket(0).use { it.localPort }
        val relay = ProcessBuilder("py", "-I", java.io.File("../server/main.py").canonicalPath).redirectErrorStream(true).apply { environment().putAll(mapOf("PORT" to "$port", "MAYAK_DATA" to data.path, "MAYAK_KEY" to "wire")) }.start().also { it.inputStream.bufferedReader().readLine() }
        val here = listOf(Server("127.0.0.1", port, "mayak", "wire", tls = false)); val act = Actor(spot); val a = Node(Book(Memory(), "A"), scope, Actor(spot), here); val b = Node(Book(Memory(), "B"), scope, act, here)
        suspend fun until(what: String, test: () -> Boolean) { val end = System.currentTimeMillis() + 15_000; while (!test()) { if (System.currentTimeMillis() > end) fail("$what ${act.log.size} ${a.searches.value}"); delay(1) } }
        try {
            scope.launch { b.listen() }; until("online") { b.line.value.isNotEmpty() }; assertEquals(Node.Pairing.OK, a.join(b.invite())); val id = a.book.now.peers.single().id
            for (i in 1..12) { a.book.peer(id) { it.copy(last = null) }; a.find(id); until("answer $i") { a.book.now.peers.single().last?.stage == Stage.FINAL && act.log.size == i } }
        } finally { scope.cancel(); a.hangUp(); b.hangUp(); relay.destroy() }
    }

    /** Three phones: one has no internet, the seeker is far away, and the old phone at home hears the lost one. */
    @Test fun lostPhoneWithoutInternetIsHeardByAnother() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val home = Fix(47.70, 13.10, 12f, System.currentTimeMillis())
        val data = java.nio.file.Files.createTempDirectory("mesh").toFile(); val port = java.net.ServerSocket(0).use { it.localPort }
        val relay = ProcessBuilder("py", "-I", java.io.File("../server/main.py").canonicalPath).redirectErrorStream(true).apply { environment().putAll(mapOf("PORT" to "$port", "MAYAK_DATA" to data.path, "MAYAK_KEY" to "wire")) }.start().also { it.inputStream.bufferedReader().readLine() }
        val here = listOf(Server("127.0.0.1", port, "mayak", "wire", tls = false)); val ears = Actor(home); val mine = Actor(spot); val gone = Actor(spot)
        val seeker = Node(Book(Memory(), "Seeker"), scope, mine, here); val lost = Node(Book(Memory(), "Lost"), scope, gone, here); val old = Node(Book(Memory(), "Redmi"), scope, ears, here)
        suspend fun until(what: String, ms: Long = 30_000, test: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!test()) { if (System.currentTimeMillis() > end) fail("$what ears=${ears.log} mine=${mine.log} s=${seeker.searches.value}"); delay(50) } }
        try {
            val l = scope.launch { lost.listen() }; scope.launch { old.listen() }; until("online") { lost.line.value.isNotEmpty() && old.line.value.isNotEmpty() }
            assertEquals(Node.Pairing.OK, seeker.join(lost.invite())); assertEquals(Node.Pairing.OK, seeker.join(old.invite())); val id = seeker.book.now.peers.first { it.name == "Lost" }.id; val rid = seeker.book.now.peers.first { it.name == "Redmi" }.id
            l.cancelAndJoin(); ears.air = listOf(lost.meshTag())
            seeker.find(id); until("heard") { seeker.book.now.peer(id)?.last?.net == "mesh" }
            val p = seeker.book.now.peer(id)!!; assertEquals("Redmi", p.last!!.by); assertEquals(47.70, p.fix!!.lat, 1e-9); assertEquals("mesh", p.fix!!.source); assertNull("the helper itself was not searched", seeker.book.now.peer(rid)!!.fix); assertTrue("the seeker listened too", mine.log.any { it.startsWith("hear") })
            until("over") { seeker.searches.value[id]?.active == false }
            // Back online it still finds the question and answers for itself
            scope.launch { lost.listen() }; scope.launch { seeker.listen() }; until("own answer") { seeker.book.now.peer(id)?.last?.let { it.net != "mesh" && it.stage == Stage.FINAL } == true }; assertEquals(spot.lat, seeker.book.now.peer(id)!!.fix!!.lat, 1e-9)
        } finally { scope.cancel(); listOf(seeker, lost, old).forEach { it.hangUp() }; relay.destroy() }
    }

    @Test fun bookSurvivesARestart() {
        val disk = Memory()
        val a = Book(disk, "A")
        a.change { it.copy(peers = listOf(Peer("0011223344556677", "B", "x", Seal.bytes(32), 3, fix = spot, trail = listOf(spot), last = Report(Stage.FINAL, spot, 50)))) }
        a.prefs { it.copy(theme = ThemeMode.AMOLED, map = MapKind.TOPO, hue = 200, tilt = false, tail = "mqtt://100.101.102.103:8810") }
        assertEquals(a.now, Book(disk, "other").now)
    }

    @Test fun pairFindRingAndLateAnswer() = runBlocking {
        val scopeA = CoroutineScope(SupervisorJob() + Dispatchers.Default); val scopeB = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val actA = Actor(spot); val actB = Actor(spot)
        // Our own relay: public servers may be blocked by the network, and the test must not depend on strangers
        val data = java.nio.file.Files.createTempDirectory("wire").toFile(); val port = java.net.ServerSocket(0).use { it.localPort }
        val relay = ProcessBuilder("py", "-I", java.io.File("../server/main.py").canonicalPath).redirectErrorStream(true).apply { environment().putAll(mapOf("PORT" to "$port", "MAYAK_DATA" to data.path, "MAYAK_KEY" to "wire")) }.start()
        relay.inputStream.bufferedReader().readLine()
        val here = listOf(Server("127.0.0.1", port, "mayak", "wire", tls = false))
        val a = Node(Book(Memory(), "Seeker"), scopeA, actA, here); val b = Node(Book(Memory(), "Lost"), scopeB, actB, here)
        fun left(ms: Long, what: String, test: () -> Boolean) = runBlocking { val end = System.currentTimeMillis() + ms; while (!test()) { if (System.currentTimeMillis() > end) fail("$what; A=${a.searches.value} B=${actB.log}"); delay(50) } }
        try {
            var ear = scopeB.launch { b.listen() }
            left(20_000, "B online") { b.line.value.isNotEmpty() }
            println("B listens at ${b.line.value.map { it.host }}, beat ${withContext(Dispatchers.IO) { b.beat() }}")
            var t = System.currentTimeMillis()
            assertEquals(Node.Pairing.OK, a.join(b.invite()))
            println("paired in ${System.currentTimeMillis() - t} ms")
            assertEquals("Lost", a.book.now.peers.single().name); assertEquals("Seeker", b.book.now.peers.single().name)
            val id = a.book.now.peers.single().id
            t = System.currentTimeMillis()
            a.find(id)
            left(20_000, "position") { a.book.now.peers.single().last?.stage == Stage.FINAL }
            println("found in ${System.currentTimeMillis() - t} ms")
            val p = a.book.now.peers.single()
            assertEquals(spot.lat, p.fix!!.lat, 1e-9); assertEquals(71, p.last!!.battery); assertEquals(1, p.trail.size)
            a.ring(id, true, 30)
            left(20_000, "ring") { a.book.now.peers.single().last?.ringing == true }
            assertEquals(listOf("find by Seeker", "ring true 30"), actB.log.toList())
            // The phone is offline while the search goes out, and answers when it is back
            ear.cancelAndJoin()
            val before = actB.log.size
            a.find(id)
            left(20_000, "sent") { (a.searches.value[id]?.servers ?: 0) >= 1 }
            delay(1500)
            assertEquals(before, actB.log.size)
            ear = scopeB.launch { b.listen() }
            left(20_000, "late answer") { actB.log.size == before + 1 && a.searches.value[id]?.active == false }
            // What the other phone may not do, it does not get
            b.book.peer(b.book.now.peers.single().id) { it.copy(mayFind = false) }
            a.find(id)
            left(20_000, "denied") { a.searches.value[id]?.error == "denied" }
            assertEquals(before + 1, actB.log.size)
            a.remove(id)
            left(20_000, "unpaired") { b.book.now.peers.isEmpty() }
        } finally { scopeA.cancel(); scopeB.cancel(); a.hangUp(); b.hangUp(); relay.destroy() }
    }
}