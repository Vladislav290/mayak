package io.github.mayak

import io.github.mayak.core.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files

/** The relay for the old phone, run for real: two phones that know no other server. */
class RelayTest {
    private val data = Files.createTempDirectory("relay").toFile()
    private val port = ServerSocket(0).use { it.localPort }

    private fun relay(): Process {
        val p = runCatching { ProcessBuilder("py", "-I", File("../server/main.py").canonicalPath).redirectErrorStream(true).apply { environment().putAll(mapOf("PORT" to "$port", "MAYAK_DATA" to data.path)) }.start() }.getOrNull()
        assumeTrue("Python is here", p != null)
        val out = p!!.inputStream.bufferedReader(); assertTrue(out.readLine().contains("port $port")); out.readLine(); out.readLine()
        return p
    }

    private fun wait(what: String, ms: Long = 15_000, test: () -> Boolean) = runBlocking { val end = System.currentTimeMillis() + ms; while (!test()) { if (System.currentTimeMillis() > end) fail(what); delay(40) } }

    @Test fun phonesMeetOnTheOldPhone() = runBlocking {
        var server = relay()
        val key = File(data, "key").readText()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            for (way in listOf("mqtt", "ws")) {
                val at = "$way://mayak:$key@127.0.0.1:$port"
                val spot = Fix(47.8, 13.05, 4f, System.currentTimeMillis()); val act = Actor(spot)
                val a = Node(Book(Memory(), "Seeker"), scope, Actor(spot), emptyList()); val b = Node(Book(Memory(), "Lost"), scope, act, emptyList())
                assertTrue("let in", a.probe(Server.parse(at)!!)); assertFalse("wrong key", a.probe(Server.parse(at.replace(key, "guess"))!!))
                b.book.prefs { it.copy(server = at) }
                val ear = scope.launch { b.listen() }
                wait("listening") { b.line.value.isNotEmpty() }
                assertEquals(Node.Pairing.OK, a.join(b.invite()))
                assertEquals("the second phone took the server over", at, a.book.now.prefs.server)
                val id = a.book.now.peers.single().id; val t = System.currentTimeMillis()
                a.find(id); wait("found") { a.book.now.peers.single().last?.stage == Stage.FINAL }
                println("$way: found over the own relay in ${System.currentTimeMillis() - t} ms")
                // Asked while the lost phone is away; the relay restarts in between and still has the question
                ear.cancelAndJoin(); val n = act.log.size
                a.find(id); wait("sent") { (a.searches.value[id]?.servers ?: 0) == 1 }; a.stop(id)
                delay(6500); server.destroy(); server.waitFor(); server = relay()
                val again = scope.launch { b.listen() }
                wait("late answer") { act.log.size == n + 1 }
                again.cancelAndJoin(); b.hangUp()
            }
        } finally { scope.cancel(); server.destroy() }
    }

    /** The Windows program and a phone, over the real relay: the PC must open what the phone sealed and the other way round. */
    @Test fun windowsNodePairsAndAnswers() = runBlocking {
        val server = relay()
        val key = File(data, "key").readText()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val spot = Fix(47.80949, 13.05501, 6f, System.currentTimeMillis())
            val phone = Node(Book(Memory(), "POCO F7"), scope, Actor(spot), emptyList())
            phone.book.prefs { it.copy(server = "mqtt://mayak:$key@127.0.0.1:$port") }
            val ear = scope.launch { phone.listen() }
            wait("phone online") { phone.line.value.isNotEmpty() }
            val code = phone.invite()
            val guest = scope.launch { phone.awaitGuest() }
            val py = ProcessBuilder("py", "-I", File("../desktop/mayak_node.py").canonicalPath, "answer", "mqtt://mayak:$key@127.0.0.1:$port", code, "47.80949", "13.05501")
                .directory(File("../desktop")).redirectErrorStream(true).start()
            assumeTrue("Python is here", py.isAlive || py.exitValue() == 0)
            val out = py.inputStream.bufferedReader()
            try {
                wait("the PC joined", 30_000) { phone.book.now.peers.singleOrNull()?.linked == true }
                val line = out.readLine(); println("python says: $line")
                assertTrue("python joined over the sealed channel", line != null && line.contains("JOIN ok"))
                val id = phone.book.now.peers.single().id
                phone.find(id)
                wait("the PC answered with a place", 30_000) { phone.book.now.peers.single().fix != null }
                val fix = phone.book.now.peers.single().fix!!
                assertEquals("the phone read the PC's sealed position", 47.80949, fix.lat, 1e-6)
                assertEquals(11, fix.sats)
            } finally { py.destroy(); out.close() }
            guest.cancel(); ear.cancelAndJoin(); phone.hangUp()
        } finally { scope.cancel(); server.destroy() }
    }
    /** Nothing is typed: the relay is asked who it is, found by a sweep, kept, and passed on to a paired phone. */
    @Test fun theRelayIsFoundByItself() = runBlocking {
        val server = relay()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            assertEquals("mqtt://127.0.0.1:$port", Scout.ask("127.0.0.1", port)!!.server)
            assertNull("nobody there", Scout.ask("127.0.0.1", ServerSocket(0).use { it.localPort }))
            val t = System.currentTimeMillis()
            assertNotNull(Scout.sweep("127.0.0.7", port)); println("sweep took ${System.currentTimeMillis() - t} ms")
            assertNull("only home networks are searched", Scout.sweep("8.8.8.8", port))
            val key = File(data, "key").readText(); val spot = Fix(47.8, 13.05, 4f, 1)
            val a = Node(Book(Memory(), "A"), scope, Actor(spot), emptyList()); val b = Node(Book(Memory(), "B"), scope, Actor(spot), emptyList())
            for (x in listOf(a, b)) x.book.prefs { it.copy(server = "mqtt://mayak:$key@127.0.0.1:$port") }
            val ear = scope.launch { b.listen() }; wait("b listens") { b.line.value.isNotEmpty() }
            assertEquals(Node.Pairing.OK, a.join(b.invite()))
            assertTrue(a.settle(Scout.Found("mqtt://127.0.0.1:$port", "mqtt://100.101.102.103:8810")))
            assertTrue("typed address stays", a.book.now.prefs.server.contains(key))
            wait("the other phone learned the Tailscale address") { b.book.now.prefs.tail == "mqtt://100.101.102.103:8810" }
            assertFalse("nothing new the second time", a.settle(Scout.Found("mqtt://127.0.0.1:$port", "mqtt://100.101.102.103:8810")))
            ear.cancelAndJoin()
        } finally { scope.cancel(); server.destroy() }
    }

    @Test fun strangersGetNothing() {
        val server = relay()
        try {
            val key = File(data, "key").readText(); val got = java.util.concurrent.CopyOnWriteArrayList<String>()
            fun line(filter: String) = Mqtt(Server("127.0.0.1", port, "mayak", key, tls = false), "x" + Seal.newId(), 60, { _, t, _ -> got += t }).also { it.connect(); it.subscribe(filter) }
            val nosy = line("#"); val half = line("mk1/+/#"); val inbox = Seal.newInbox(); val right = line("mk1/$inbox/#")
            assertTrue(right.publish("mk1/$inbox/${Seal.newId()}/${Seal.newId()}", ByteArray(300) { 7 }, true))
            Thread.sleep(400)
            assertEquals("only the owner of the inbox hears it", 1, got.size)
            assertFalse("other topics are refused", nosy.publish("home/door", byteArrayOf(1), false, 1500))
            half.close(); right.close()
            val page = java.net.URI("http://127.0.0.1:$port/").toURL().readText()
            assertTrue(page.contains("relay")); assertFalse("the page does not show the key", page.contains(key))
        } finally { server.destroy() }
    }
}