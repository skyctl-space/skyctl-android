package local.skyctl.spike

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.util.Log
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.net.Inet4Address

private const val TAG = "SPIKE"
private const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

/** Phase 0 only: finds boxes, opens a page, measures it. */
class MainActivity : Activity() {
    private val nsd by lazy { getSystemService(NsdManager::class.java) }
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private var web: WebView? = null
    private var browsing = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val watching = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
    private val rows = mutableMapOf<String, Button>()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        showHome()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { val w = web; if (w == null) finish() else if (w.canGoBack()) w.goBack() else showHome() }
        // Android 17 asks the person; older versions have no such permission
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(LOCAL_NETWORK) != 0) requestPermissions(arrayOf(LOCAL_NETWORK), 1) else ready()
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, results: IntArray) {
        Log.i(TAG, "local network permission ${results.firstOrNull()}")
        if (results.isEmpty()) return // the question was interrupted, not answered
        if (results.firstOrNull() == 0) ready() else status.text = "Local network permission refused"
    }

    private fun ready() {
        browse()
        intent.getStringExtra("url")?.let { open(it) }
    }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setOnApplyWindowInsetsListener { v, i -> val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()); v.setPadding(b.left, b.top, b.right, b.bottom); WindowInsets.CONSUMED }
    }

    private fun showHome() {
        web?.destroy(); web = null
        val root = column()
        status = TextView(this).apply { text = "Looking for SkyCtl boxes…" }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val typed = EditText(this).apply { setText("http://"); isSingleLine = true }
        root.addView(status); root.addView(list); root.addView(typed)
        root.addView(Button(this).apply { text = "Open"; setOnClickListener { open(typed.text.toString()) } })
        rows.values.forEach { (it.parent as? LinearLayout)?.removeView(it); list.addView(it) }
        setContentView(root)
    }

    private fun browse() {
        if (browsing) return
        browsing = true
        nsd.discoverServices("_skyctl._tcp", NsdManager.PROTOCOL_DNS_SD, object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) { Log.i(TAG, "discovery started") }
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) { Log.e(TAG, "discovery failed $e") }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onServiceFound(s: NsdServiceInfo) = runOnUiThread { watch(s) }
            override fun onServiceLost(s: NsdServiceInfo) = runOnUiThread { drop(s.serviceName) }
        })
    }

    private fun watch(s: NsdServiceInfo) {
        if (s.serviceName in watching) return
        val cb = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(e: Int) { Log.e(TAG, "resolve failed $e") }
            override fun onServiceInfoCallbackUnregistered() {}
            override fun onServiceLost() {}
            override fun onServiceUpdated(i: NsdServiceInfo) {
                val ip = i.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress ?: return
                val txt = i.attributes.mapValues { it.value?.toString(Charsets.UTF_8) ?: "" }
                Log.i(TAG, "found ${txt["id"]} http://$ip:${i.port}")
                val b = rows.getOrPut(i.serviceName) { Button(this@MainActivity).also { list.addView(it) } }
                b.text = "${txt["name"] ?: i.serviceName}\n${txt["id"]} · ${txt["ver"]} · $ip:${i.port}"
                b.setOnClickListener { open("http://$ip:${i.port}/") }
            }
        }
        watching[s.serviceName] = cb
        nsd.registerServiceInfoCallback(s, mainExecutor, cb)
    }

    private fun drop(name: String) {
        watching.remove(name)?.let { nsd.unregisterServiceInfoCallback(it) }
        rows.remove(name)?.let { (it.parent as? LinearLayout)?.removeView(it) }
    }

    private fun open(address: String) {
        val home = Uri.parse(address)
        if (home.scheme !in listOf("http", "https") || home.host == null) return
        val w = WebView(this)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        WebView.setWebContentsDebuggingEnabled(true)
        w.addJavascriptInterface(object { @JavascriptInterface fun done(text: String) = runOnUiThread { report(text) } }, "SpikeProbe")
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.url.authority == home.authority) return false
                if (r.url.scheme in listOf("http", "https")) startActivity(Intent(Intent.ACTION_VIEW, r.url))
                return true
            }
            override fun onPageFinished(v: WebView, url: String) {
                Log.i(TAG, "loaded $url")
                if (intent.getBooleanExtra("measure", false)) v.postDelayed({ measure() }, 4000)
            }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { Log.e(TAG, "error ${r.url.path} ${e.description}") }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null); fileCallback = cb
                @Suppress("DEPRECATION") startActivityForResult(p.createIntent(), 2)
                return true
            }
        }
        w.setDownloadListener { url, agent, disposition, mime, _ ->
            val name = URLUtil.guessFileName(url, disposition, mime)
            val rq = DownloadManager.Request(Uri.parse(url)).addRequestHeader("User-Agent", agent)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            CookieManager.getInstance().getCookie(url)?.let { rq.addRequestHeader("Cookie", it) }
            Log.i(TAG, "download $name ${getSystemService(DownloadManager::class.java).enqueue(rq)}")
        }
        val root = column()
        root.addView(Button(this).apply { text = "Measure"; setOnClickListener { measure() } })
        root.addView(w, LinearLayout.LayoutParams(-1, 0, 1f))
        web = w
        setContentView(root)
        w.loadUrl(address)
    }

    private fun measure() {
        val js = assets.open("probe.js").bufferedReader().readText()
        web?.evaluateJavascript("(async()=>{$js\n})().then(r=>SpikeProbe.done(r),e=>SpikeProbe.done('failed: '+e))", null)
    }

    private fun report(text: String) {
        File(filesDir, "result.json").writeText(text)
        Log.i(TAG, "result $text")
        if (!isFinishing) AlertDialog.Builder(this).setTitle("Result").setMessage(text).setPositiveButton("OK", null).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (code == 2) { fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data)); fileCallback = null }
    }
}
