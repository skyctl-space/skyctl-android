package local.skyctl.mobile

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** `GET /api/hello`: who a box is, answered without a sign-in. */
data class Hello(val id: String, val name: String)

class NotABox : Exception()
class OtherBox(val name: String) : Exception()

object Http {
    /** The body, or null for any other answer than 200. A redirect could lead anywhere, so none is followed. */
    fun get(url: String, cookie: String? = null): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 6000
            c.readTimeout = 6000
            c.useCaches = false
            if (cookie != null) c.setRequestProperty("Cookie", cookie)
            if (c.responseCode != 200) return null
            val bytes = c.inputStream.use { it.readNBytes(65_537) }
            return if (bytes.size > 65_536) null else bytes.toString(Charsets.UTF_8)
        } finally { c.disconnect() }
    }

    fun hello(base: String): Hello = parseHello(get(base + "api/hello"))

    val BOX_ID = Regex("[A-Za-z0-9_]{1,64}")

    fun parseHello(body: String?): Hello {
        val o = try { JSONObject(body ?: throw NotABox()) } catch (_: Exception) { throw NotABox() }
        val id = o.optString("box_id")
        if (!BOX_ID.matches(id)) throw NotABox()
        return Hello(id, cleanName(o.optString("name")).ifEmpty { id })
    }

    /** The name is somebody else's text: one short line, without characters that are not seen or that turn the text around. */
    fun cleanName(s: String) = s.filterNot { it.isISOControl() || it.category in UNSEEN }.trim().take(60)
    private val UNSEEN = setOf(CharCategory.FORMAT, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR)
}

data class Failure(val address: String, val error: Exception)
data class Outcome(val address: String?, val hello: Hello?, val failures: List<Failure>)

object Connector {
    /**
     * Asks every address at once and takes the best that answers. A better address that is still silent gets [graceMs] more once another has answered.
     * [expecting] is the box id: it catches a mix-up (a new DHCP lease), it does not prove who the box is. Blocks; never call it on the main thread.
     */
    fun connect(addresses: List<String>, expecting: String?, graceMs: Long = 1200, probe: (String) -> Hello = Http::hello): Outcome {
        val ranked = addresses.sortedBy { BoxAddress.kind(it) }
        val answers = LinkedBlockingQueue<Pair<Int, Any>>()
        ranked.forEachIndexed { i, a ->
            thread(isDaemon = true, name = "hello") {
                answers.put(i to try {
                    probe(a).also { if (expecting != null && it.id != expecting) throw OtherBox(it.name) }
                } catch (e: Exception) { e })
            }
        }
        val pending = ranked.indices.toMutableSet()
        val failures = mutableListOf<Failure>()
        var best: Pair<Int, Hello>? = null
        var until = 0L
        while (pending.any { best == null || it < best!!.first }) {
            val (i, answer) = (if (best == null) answers.take() else answers.poll(until - System.nanoTime(), TimeUnit.NANOSECONDS)) ?: break
            pending -= i
            if (answer is Hello) {
                if (best == null) until = System.nanoTime() + graceMs * 1_000_000
                if (best == null || i < best!!.first) best = i to answer
            } else failures += Failure(ranked[i], answer as Exception)
        }
        return Outcome(best?.let { ranked[it.first] }, best?.second, failures)
    }
}
