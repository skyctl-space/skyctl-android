package local.skyctl.mobile

import android.annotation.SuppressLint
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ext.SdkExtensions
import java.net.Inet4Address

data class NearbyBox(val id: String, val name: String, val addresses: List<String>)

/** Finds the boxes that announce `_skyctl._tcp`. What a neighbour announces is a hint: the box is asked who it is before anything is saved. */
class BoxFinder(private val context: Context, private val modern: Boolean = canWatch(), private val changed: () -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    /** Service name to its ServiceInfoCallback, or to Unit where the phone has none. */
    private val watching = mutableMapOf<String, Any>()
    private val waiting = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private val found = mutableMapOf<String, NearbyBox>()
    private var listener: NsdManager.DiscoveryListener? = null

    val boxes get() = found.values.distinctBy { it.id }.sortedBy { it.name.lowercase() }

    fun start() {
        if (listener != null) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) { main.post { if (listener === this) listener = null } }
            override fun onServiceFound(s: NsdServiceInfo) { main.post { if (listener === this) add(s) } }
            override fun onServiceLost(s: NsdServiceInfo) { main.post { if (listener === this) drop(s.serviceName) } }
        }
        listener = l
        nsd.discoverServices("_skyctl._tcp", NsdManager.PROTOCOL_DNS_SD, l)
    }

    fun stop() {
        listener?.let { try { nsd.stopServiceDiscovery(it) } catch (_: IllegalArgumentException) { /* it never started */ } }
        listener = null
        watching.keys.toList().forEach(::drop)
    }

    private fun add(s: NsdServiceInfo) {
        if (s.serviceName in watching || watching.size >= 32) return
        if (modern) watch(s) else { watching[s.serviceName] = Unit; waiting += s; resolveNext() }
    }

    /** The way of an Android 13 without later system updates: one at a time, and only once. */
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val s = waiting.removeFirstOrNull() ?: return
        resolving = true
        nsd.resolveService(s, object : NsdManager.ResolveListener {
            override fun onServiceResolved(i: NsdServiceInfo) = done { if (s.serviceName in watching) take(s.serviceName, i, listOfNotNull((i.host as? Inet4Address)?.hostAddress)) }
            override fun onResolveFailed(i: NsdServiceInfo, e: Int) = done { watching -= s.serviceName }
            private fun done(what: () -> Unit) { main.post { resolving = false; what(); resolveNext() } }
        })
    }

    private fun take(key: String, i: NsdServiceInfo, hosts: List<String>) {
        val txt = i.attributes.mapValues { it.value?.toString(Charsets.UTF_8) ?: "" }
        val id = txt["id"]?.takeIf { Http.BOX_ID.matches(it) } ?: return
        val addresses = hosts.mapNotNull { BoxAddress.parse("http://$it:${i.port}")?.base }
        if (addresses.isEmpty()) return
        found[key] = NearbyBox(id, Http.cleanName(txt["name"] ?: key).ifEmpty { id }, addresses)
        changed()
    }

    @SuppressLint("NewApi") // asked in canWatch
    private fun watch(s: NsdServiceInfo) {
        val key = s.serviceName
        val cb = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(e: Int) { if (watching[key] === this) watching -= key }
            override fun onServiceInfoCallbackUnregistered() {}
            override fun onServiceLost() {}
            override fun onServiceUpdated(i: NsdServiceInfo) {
                if (watching[key] !== this) return
                // the name first: it survives a new DHCP lease. Not every phone can look a .local name up, so the IP is tried too.
                take(key, i, listOfNotNull(
                    if (Build.VERSION.SDK_INT >= 36) i.hostname?.trim('.')?.let { if ('.' in it) it else "$it.local" } else null,
                    i.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress,
                ))
            }
        }
        watching[key] = cb
        nsd.registerServiceInfoCallback(s, context.mainExecutor, cb)
    }

    private fun drop(key: String) {
        waiting.removeAll { it.serviceName == key }
        val cb = watching.remove(key)
        if (modern && cb != null) unwatch(cb)
        if (found.remove(key) != null) changed()
    }

    @SuppressLint("NewApi") // asked in canWatch
    private fun unwatch(cb: Any) = try { nsd.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback) } catch (_: IllegalArgumentException) { /* already gone */ }

    companion object {
        /** Android 14, or an Android 13 that got it with a system update. */
        fun canWatch() = Build.VERSION.SDK_INT >= 34 || SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= 7
    }
}
