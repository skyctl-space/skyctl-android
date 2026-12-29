package local.skyctl.mobile

import java.net.URI

/** Where a box can be reached. The order is the order of preference when several answer. */
enum class AddressKind { SECURE, LOCAL_NAME, LOCAL_IP, TAILSCALE, OTHER }

/**
 * An address somebody typed, scanned or that a box told us about, checked before it is used.
 * [base] is `scheme://host[:port]/` and nothing else. [pairing] is the `pair=<id>.<secret>` of a scanned code: used for one page load, never stored or logged.
 */
data class BoxAddress(val base: String, val pairing: String?, val portWasGiven: Boolean) {
    /** Without a port plain http is tried on 80 and on 8080. */
    val candidates get() = if (base.startsWith("http:") && !portWasGiven) listOf(base, base.dropLast(1) + ":8080/") else listOf(base)

    companion object {
        private val NAME = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*")
        private val PAIR = Regex("pair=[A-Za-z0-9._~-]{8,200}")
        private val PRIVATE_ENDS = listOf(".local", ".lan", ".home.arpa", ".internal", ".ts.net")

        fun parse(text: String): BoxAddress? {
            var s = text.trim()
            if (s.isEmpty() || s.length >= 600) return null
            if ("://" !in s) {
                val host = s.takeWhile { it !in "/:#?" }.lowercase()
                s = (if (host.endsWith(".ts.net") || host.endsWith(".skyctl.link")) "https://" else "http://") + s
            }
            val u = try { URI(s) } catch (_: Exception) { return null }
            val scheme = u.scheme?.lowercase()
            if (scheme != "http" && scheme != "https" || u.rawUserInfo != null) return null
            val host = u.host?.lowercase()?.trim('.') ?: return null
            if (!isHostName(host) || isThisDevice(host)) return null
            // plain http only where the traffic stays on a private network; the relay's names are https only
            if (scheme == "http" && (!isPrivate(host) || host.endsWith(".skyctl.link"))) return null
            if (u.port != -1 && u.port !in 1..65535) return null
            val port = if (u.port == -1 || u.port == (if (scheme == "http") 80 else 443)) "" else ":${u.port}"
            return BoxAddress("$scheme://$host$port/", u.rawFragment?.takeIf { PAIR.matches(it) }, u.port != -1)
        }

        fun host(base: String): String = try { URI(base).host?.lowercase() } catch (_: Exception) { null } ?: ""

        fun kind(base: String): AddressKind {
            val host = host(base)
            val ip = ipv4(host)
            return when {
                host.endsWith(".skyctl.link") -> AddressKind.SECURE
                host.endsWith(".ts.net") || ip != null && isTailnet(ip) -> AddressKind.TAILSCALE
                !isPrivate(host) -> AddressKind.OTHER
                ip != null -> AddressKind.LOCAL_IP
                else -> AddressKind.LOCAL_NAME
            }
        }

        private fun isHostName(h: String) = h.length <= 253 && NAME.matches(h) && (ipv4(h) != null || h.any { it !in "0123456789." })

        /** A box is never the phone itself, and what listens there is another app. */
        private fun isThisDevice(host: String) = host == "localhost" || host.endsWith(".localhost") || ipv4(host)?.get(0) == 127

        private fun isPrivate(host: String): Boolean {
            val ip = ipv4(host) ?: return '.' !in host || PRIVATE_ENDS.any { host.endsWith(it) }
            return ip[0] == 10 || ip[0] == 172 && ip[1] in 16..31 || ip[0] == 192 && ip[1] == 168 || ip[0] == 169 && ip[1] == 254 || isTailnet(ip)
        }

        private fun isTailnet(ip: List<Int>) = ip[0] == 100 && ip[1] in 64..127

        private fun ipv4(h: String): List<Int>? = h.split('.').takeIf { it.size == 4 }
            ?.map { p -> p.takeIf { it.length in 1..3 && it.all { c -> c in '0'..'9' } && (it == "0" || it[0] != '0') }?.toInt()?.takeIf { it <= 255 } ?: return null }
    }
}
