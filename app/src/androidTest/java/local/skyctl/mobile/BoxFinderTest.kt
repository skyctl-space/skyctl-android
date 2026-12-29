package local.skyctl.mobile

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Announces a box on this device and finds it again, both ways. */
@RunWith(AndroidJUnit4::class)
class BoxFinderTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    @Test fun findsABoxTheModernWay() { if (BoxFinder.canWatch()) finds(true) }
    @Test fun findsABoxTheAndroid13Way() = finds(false)

    private fun finds(modern: Boolean) {
        val app = inst.targetContext
        if (Build.VERSION.SDK_INT >= 37) inst.uiAutomation.grantRuntimePermission(app.packageName, LOCAL_NETWORK)
        val nsd = app.getSystemService(NsdManager::class.java)
        val quiet = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
        }
        nsd.registerService(NsdServiceInfo().apply { serviceName = "Test box $modern"; serviceType = "_skyctl._tcp"; port = 8080; setAttribute("id", "b_test_$modern"); setAttribute("name", "Tested box") }, NsdManager.PROTOCOL_DNS_SD, quiet)
        lateinit var finder: BoxFinder
        try {
            inst.runOnMainSync { finder = BoxFinder(app, modern) {}; finder.start() }
            fun mine(): NearbyBox? { var b: NearbyBox? = null; inst.runOnMainSync { b = finder.boxes.find { it.id == "b_test_$modern" } }; return b }
            val until = System.currentTimeMillis() + 20_000
            while (mine() == null && System.currentTimeMillis() < until) Thread.sleep(200)
            val box = mine()
            assertNotNull("not found", box)
            assertEquals("Tested box", box!!.name)
            assertTrue(box.addresses.toString(), box.addresses.all { it.endsWith(":8080/") })
            inst.runOnMainSync { finder.stop() }
            assertNull("gone after stop", mine())
        } finally { nsd.unregisterService(quiet) }
    }
}
