package local.skyctl.mobile

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

class BoxAddressTest {
    @Test fun whatPeopleType() = mapOf(
        "mybox.local" to "http://mybox.local/", " http://MyBox.local:8080/x?y#z " to "http://mybox.local:8080/", "192.168.1.20:8080" to "http://192.168.1.20:8080/",
        "box.tail1234.ts.net" to "https://box.tail1234.ts.net/", "https://ab12.skyctl.link:8443" to "https://ab12.skyctl.link:8443/", "http://10.42.0.1:80" to "http://10.42.0.1/", "skyctl" to "http://skyctl/",
    ).forEach { (text, want) -> assertEquals(text, want, BoxAddress.parse(text)?.base) }

    @Test fun whatIsRefused() = listOf("", "http://", "http://example.com", "http://8.8.8.8", "http://100.128.0.1", "http://ab.skyctl.link", "ftp://a.local", "javascript:alert(1)", "http://user:pw@a.local",
        "http://a.local:99999", "http://[::1]/", "http://1.2.3", "http://010.0.0.1", "http://a b.local", "http://a.local@evil.example", "http://a.local\\@evil.example", "127.0.0.1", "http://127.1.2.3:8080", "localhost:8080", "http://a.localhost").forEach { assertNull(it, BoxAddress.parse(it)) }

    @Test fun pairingCodeIsTakenAndNothingElse() {
        assertEquals("pair=p1.AbC_123-x", BoxAddress.parse("http://a.local:8080/#pair=p1.AbC_123-x")?.pairing)
        assertNull(BoxAddress.parse("http://a.local/#site=1,2")!!.pairing)
        assertNull(BoxAddress.parse("http://a.local/#pair=a.b%22><script>12345")?.pairing)
    }

    @Test fun candidatesAndKinds() {
        assertEquals(listOf("http://a.local/", "http://a.local:8080/"), BoxAddress.parse("a.local")!!.candidates)
        assertEquals(1, BoxAddress.parse("a.local:8081")!!.candidates.size)
        mapOf("https://a.skyctl.link/" to AddressKind.SECURE, "http://a.local/" to AddressKind.LOCAL_NAME, "http://10.0.0.2/" to AddressKind.LOCAL_IP, "http://100.100.1.1/" to AddressKind.TAILSCALE,
            "https://a.b.ts.net/" to AddressKind.TAILSCALE, "https://example.com/" to AddressKind.OTHER, "https://8.8.8.8/" to AddressKind.OTHER).forEach { (u, k) -> assertEquals(u, k, BoxAddress.kind(u)) }
    }

    @Test fun onlyRealAddressesAreOffered() {
        fun of(name: String, dns: String) = OtherAddresses.of(JSONObject("""{"name":"$name","https":{"listening":true,"port":8443}}"""), JSONObject("""{"tailscale":{"serving":true,"dns_name":"$dns"}}"""))
        assertEquals(listOf("https://ab.skyctl.link:8443/", "https://a.b.ts.net/"), of("ab.skyctl.link", "a.b.ts.net."))
        assertEquals(emptyList<String>(), of("evil.example", "evil.example/.ts.net"))
        assertEquals(emptyList<String>(), OtherAddresses.of(null, JSONObject("""{"tailscale":{"serving":false,"dns_name":"a.b.ts.net"}}""")))
    }
}

class ConnectorTest {
    private val ip = "http://10.0.0.2/"; private val near = "http://a.local/"; private val tail = "https://a.b.ts.net/"
    private val h = Hello("b_1", "A")

    @Test fun bestAddressWinsEvenWhenALittleSlower() =
        assertEquals(near, Connector.connect(listOf(tail, near), "b_1", 5000) { if (it == near) Thread.sleep(80); h }.address)

    @Test fun aSilentBetterAddressDoesNotHoldEverythingUp() {
        val start = System.nanoTime()
        assertEquals(tail, Connector.connect(listOf(tail, near), "b_1", 100) { if (it == near) Thread.sleep(20_000); h }.address)
        assertTrue(System.nanoTime() - start < 5_000_000_000)
    }

    @Test fun anotherBoxAtTheAddressIsNotTaken() {
        val r = Connector.connect(listOf(ip, tail), "b_1") { if (it == ip) Hello("b_2", "B") else h }
        assertEquals(tail, r.address)
        assertEquals("B", (r.failures.single { it.address == ip }.error as OtherBox).name)
    }

    @Test fun nobodyAnswers() {
        val r = Connector.connect(listOf(ip, tail), "b_1") { throw SocketTimeoutException() }
        assertNull(r.address)
        assertEquals(2, r.failures.size)
    }

    @Test fun helloIsCheckedAndTheNameCleaned() {
        assertEquals(Hello("b_1", "ab"), Http.parseHello("""{"box_id":"b_1","name":"a\nb"}"""))
        assertEquals("b_1", Http.parseHello("""{"box_id":"b_1"}""").name)
        assertEquals("ABCD", Http.cleanName(" A\u202EB\u0007\nC\u2028D "))
        assertEquals(60, Http.parseHello("""{"box_id":"b_1","name":"${"x".repeat(500)}"}""").name.length)
        listOf(null, "", "<html>", "[]", "{}", """{"box_id":"../x"}""").forEach { b -> assertThrows(NotABox::class.java) { Http.parseHello(b) } }
    }

    @Test fun aRedirectIsNotFollowed() {
        val asked = mutableListOf<String>()
        ServerSocket(0).use { s ->
            thread(isDaemon = true) { while (true) try { s.accept().use { c ->
                asked += c.getInputStream().bufferedReader().readLine()
                c.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:${s.localPort}/elsewhere\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            } } catch (_: Exception) { break } }
            assertThrows(NotABox::class.java) { Http.hello("http://127.0.0.1:${s.localPort}/") }
        }
        assertEquals(listOf("GET /api/hello HTTP/1.1"), asked)
    }
}

class DownloadTest {
    private fun copy(size: Long, stop: Boolean = false) = java.io.ByteArrayOutputStream().also { DownloadService.copy(ByteArray(600_000) { i -> i.toByte() }.inputStream(), it, size, java.util.concurrent.atomic.AtomicBoolean(stop)) {} }.toByteArray()

    @Test fun everyByteOrAnError() {
        assertArrayEquals(ByteArray(600_000) { it.toByte() }, copy(600_000))
        assertEquals(600_000, copy(-1).size)
        assertThrows(java.io.IOException::class.java) { copy(600_001) }
        assertThrows(java.io.IOException::class.java) { copy(600_000, stop = true) }
    }
}

class BoxStoreTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun remembersAcrossStarts() {
        val file = File(dir.root, "boxes.json")
        val s = BoxStore(file)
        s.remember("b_1", "A", "http://a.local/"); s.remember("b_1", "A2", "https://a.b.ts.net/"); s.remember("b_1", "A2", "http://a.local/"); s.remember("b_2", "B", "http://b.local/")
        assertNull(s.failure)
        val again = BoxStore(file)
        assertEquals(s.boxes, again.boxes)
        assertEquals(SavedBox("b_1", "A2", listOf("http://a.local/", "https://a.b.ts.net/")), again.box("b_1"))
        assertTrue(again.forget("b_1", "http://a.local/"))
        assertFalse("the last address stays", again.forget("b_1", "https://a.b.ts.net/"))
        again.forget("b_1")
        assertEquals(listOf("b_2"), BoxStore(file).boxes.map { it.id })
    }

    @Test fun aDamagedFileIsKeptAside() {
        val file = File(dir.root, "boxes.json").apply { writeText("{") }
        assertTrue(BoxStore(file).damaged)
        assertEquals(1, dir.root.list()!!.count { "damaged" in it })
    }

    @Test fun theBareListOfTheFirstBuildsIsRead() {
        val s = BoxStore(File(dir.root, "boxes.json").apply { writeText("""[{"id":"b_1","name":"A","addresses":["http://a.local/"]}]""") })
        assertFalse(s.damaged)
        assertEquals(listOf(SavedBox("b_1", "A", listOf("http://a.local/"))), s.boxes)
    }

    @Test fun oneUnreadableBoxDoesNotTakeTheOthers() {
        val file = File(dir.root, "boxes.json").apply { writeText("""{"version":2,"boxes":[{"id":"b_1"},7,{"id":"b_2","name":"B","addresses":["http://b.local/"]}]}""") }
        val s = BoxStore(file)
        assertTrue(s.damaged)
        assertEquals(listOf("b_2"), s.boxes.map { it.id })
        assertEquals(1, dir.root.list()!!.count { "damaged" in it })
        assertEquals(s.boxes, BoxStore(file).also { assertFalse(it.damaged) }.boxes)
    }

    @Test fun theThirdCrashInAMinuteIsOneTooMany() {
        val c = CrashCount()
        assertEquals(listOf(false, false, false, false, true, false), listOf(0L, 10_000, 80_000, 90_000, 100_000, 101_000).map(c::tooMany))
    }

    @Test fun aFailureToStoreIsSaid() {
        val s = BoxStore(File(dir.root, "missing/boxes.json"))
        s.remember("b_1", "A", "http://a.local/")
        assertNotNull(s.failure)
    }
}
