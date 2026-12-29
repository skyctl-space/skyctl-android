package local.skyctl.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.text.format.Formatter
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.window.OnBackInvokedDispatcher
import org.json.JSONObject
import kotlin.concurrent.thread

/** A page that takes too much memory is stopped by Android and opened again, but not for ever. */
class CrashCount {
    private var times = emptyList<Long>()
    /** Counts one more: the third within a minute is one too many, and the count begins again. */
    fun tooMany(now: Long): Boolean {
        times = times.filter { now - it < 60_000 } + now
        return (times.size >= 3).also { if (it) times = emptyList() }
    }
}

/** One open box: finds the address that answers and shows its page under one slim bar. */
class BoxActivity : Activity() {
    private val store by lazy { App.store(this) }
    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
    private val finder by lazy { BoxFinder(this) { if (failures != null) showFailure() } }
    private lateinit var boxId: String
    private lateinit var where: android.widget.TextView
    private lateinit var strip: LinearLayout
    private lateinit var body: FrameLayout
    private var web: WebView? = null
    private var base = ""
    private var failures: List<Failure>? = null
    /** Counts the attempts to connect: an answer to an older one is thrown away. */
    private var attempt = 0
    private var looked = false
    private val crashes = CrashCount()
    private var leaving: AlertDialog? = null
    private var files: ValueCallback<Array<Uri>>? = null
    private var location: Pair<String, GeolocationPermissions.Callback>? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        boxId = intent.getStringExtra("box") ?: ""
        val box = store.box(boxId) ?: return finish()
        val root = column().apply { keepClear() }
        where = text("", 13f, true).apply { setPadding(dp(8), 0, 0, 0) }
        root.addView(row().apply {
            addView(button("‹") { finish() }.apply { textSize = 26f; contentDescription = getString(R.string.boxes) }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(text(box.name, 15f).apply { paint.isFakeBoldText = true; maxLines = 1 })
            addView(where, rest())
            addView(button("⋮") {}.apply { textSize = 20f; contentDescription = getString(R.string.more); setOnClickListener { menu(this) } }, LinearLayout.LayoutParams(dp(48), dp(48)))
        })
        strip = column()
        root.addView(strip)
        body = FrameLayout(this)
        root.addView(body, wide(0, 1f))
        setContentView(root)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { web?.takeIf { it.canGoBack() }?.goBack() ?: finish() }
        awake()
        connect()
    }

    override fun onStart() { super.onStart(); web?.onResume(); if (mayUseLocalNetwork()) finder.start() }
    override fun onStop() { web?.onPause(); finder.stop(); CookieManager.getInstance().flush(); super.onStop() }
    override fun onDestroy() { attempt++; closePage(); super.onDestroy() }

    private fun keepsAwake() = prefs.getBoolean("awake", true)
    private fun awake() = if (keepsAwake()) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

    private fun menu(at: View) = PopupMenu(this, at).apply {
        menu.add(0, 1, 0, R.string.reload).isEnabled = web != null
        menu.add(0, 2, 0, R.string.reconnect)
        menu.add(0, 3, 0, R.string.keep_awake).setCheckable(true).isChecked = keepsAwake()
        setOnMenuItemClickListener {
            when (it.itemId) { 1 -> web?.reload(); 2 -> connect(); 3 -> { prefs.edit().putBoolean("awake", !keepsAwake()).apply(); awake() } }
            true
        }
    }.show()

    private fun connect() {
        val box = store.box(boxId) ?: return finish()
        val mine = ++attempt
        closePage()
        failures = null
        where.text = ""
        body.addView(ProgressBar(this).apply { contentDescription = getString(R.string.connecting) }, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        thread(isDaemon = true) {
            val r = Connector.connect(box.addresses, boxId)
            runOnUiThread {
                if (mine != attempt) return@runOnUiThread
                if (r.address == null || r.hello == null) { failures = r.failures; showFailure() } else { store.remember(boxId, r.hello.name, r.address); show(r.address) }
            }
        }
    }

    private fun closePage() {
        files?.onReceiveValue(null)
        files = null
        location = null
        leaving?.dismiss()
        leaving = null
        body.removeAllViews()
        strip.removeAllViews()
        web?.destroy()
        web = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun show(address: String) {
        base = address
        looked = false
        where.text = kindName(address)
        body.removeAllViews()
        val w = WebView(this)
        w.setBackgroundColor(getColor(R.color.background))
        w.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; mediaPlaybackRequiresUserGesture = false; allowFileAccess = false; allowContentAccess = false }
        // how SkyCtl's page knows that it is shown in this app
        w.settings.userAgentString += " SkyCtlApp/" + packageManager.getPackageInfo(packageName, 0).versionName
        w.webViewClient = Pages()
        w.webChromeClient = Chrome()
        w.setDownloadListener { url, _, disposition, mime, size -> download(url, disposition, mime, size) }
        web = w
        body.addView(w)
        val pairing = App.pairing // a pairing code works once
        App.pairing = null
        w.loadUrl(address + (pairing?.let { "#$it" } ?: ""))
    }

    private fun isOurs(u: Uri) = u.toString().let { it.startsWith(base) || it == base.dropLast(1) }

    private fun showStopped() {
        closePage()
        val c = column().apply { setPadding(dp(24), dp(40), dp(24), dp(24)) }
        c.addView(text(getString(R.string.stopped_title), 22f).apply { isAccessibilityHeading = true })
        c.addView(text(getString(R.string.stopped_help), quiet = true).apply { setPadding(0, dp(8), 0, dp(16)) })
        c.addView(button(getString(R.string.retry), true) { connect() }, LinearLayout.LayoutParams(-2, -2))
        body.addView(ScrollView(this).apply { addView(c) })
    }

    /** A script can lead away too, without a tap: then the person is asked. */
    private fun leave(u: Uri, tapped: Boolean) {
        if (tapped) return openOutside(u)
        if (u.scheme != "https" && u.scheme != "http" || leaving?.isShowing == true) return
        leaving = ask(getString(R.string.leave_ask, u.host ?: ""), null, getString(R.string.leave_open)) { openOutside(u) }
    }

    private fun showFailure() {
        val all = failures ?: return
        body.removeAllViews()
        val c = column().apply { setPadding(dp(24), dp(40), dp(24), dp(24)) }
        c.addView(text(getString(R.string.failed_title), 22f).apply { isAccessibilityHeading = true })
        c.addView(text(getString(R.string.failed_help), quiet = true).apply { setPadding(0, dp(8), 0, dp(16)) })
        c.addView(button(getString(R.string.retry), true) { connect() }, LinearLayout.LayoutParams(-2, -2))
        if (!mayUseLocalNetwork()) {
            c.addView(text(getString(R.string.denied)).apply { setPadding(0, dp(16), 0, 0) })
            c.addView(button(getString(R.string.open_settings)) { openAppSettings() }, LinearLayout.LayoutParams(-2, -2))
        }
        // asked, not done silently: anybody on the network can announce a box
        val box = store.box(boxId)
        val near = finder.boxes.find { it.id == boxId }?.addresses?.filter { it !in (box?.addresses ?: emptyList()) } ?: emptyList()
        if (box != null) near.forEach { a -> c.addView(button(getString(R.string.use_nearby, BoxAddress.host(a))) { store.remember(boxId, box.name, a); connect() }, LinearLayout.LayoutParams(-2, -2)) }
        all.forEach { f ->
            c.addView(text(f.address, 13f).apply { setPadding(0, dp(16), 0, 0) })
            c.addView(text(reason(f.error), 13f, true))
        }
        body.addView(ScrollView(this).apply { addView(c) })
    }

    /** Asks the box, with the page's own sign-in, for its addresses that work away from here. Only an admin gets an answer; everybody else sees nothing. */
    private fun lookForOtherAddresses() {
        if (looked) return
        looked = true
        val mine = attempt
        val from = base
        val cookie = CookieManager.getInstance().getCookie(from)
        thread(isDaemon = true) {
            fun ask(path: String) = try { Http.get(from + path, cookie)?.let(::JSONObject) } catch (_: Exception) { null }
            val new = OtherAddresses.of(ask("api/secure-address"), ask("api/remote"))
            runOnUiThread { if (mine == attempt && web != null) new.firstOrNull { it !in store.box(boxId)?.addresses.orEmpty() && it !in declined() }?.let(::offer) }
        }
    }

    private fun declined() = prefs.getStringSet("declined", emptySet())!!

    /** In a strip of its own, never over the page: that has a STOP button. */
    private fun offer(a: String) {
        strip.removeAllViews()
        val secure = BoxAddress.kind(a) == AddressKind.SECURE
        strip.addView(row().apply {
            setBackgroundColor(getColor(R.color.card))
            setPadding(dp(16), dp(4), dp(8), dp(4))
            addView(text(getString(if (secure) R.string.offer_secure else R.string.offer_tailscale, BoxAddress.host(a)), 14f), rest())
            addView(button(getString(R.string.no)) { prefs.edit().putStringSet("declined", declined() + a).apply(); strip.removeAllViews() })
            addView(button(getString(R.string.remember)) { store.box(boxId)?.let { store.remember(boxId, it.name, a) }; strip.removeAllViews() })
        })
    }

    private fun download(url: String, disposition: String?, mime: String?, size: Long) {
        val u = Uri.parse(url)
        if (!isOurs(u)) return toast(getString(R.string.download_unsupported))
        val name = URLUtil.guessFileName(url, disposition, mime)
        if (size > Environment.getExternalStorageDirectory().usableSpace - 200_000_000) return toast(getString(R.string.download_space, name, Formatter.formatFileSize(this, size)))
        // the progress is shown there; without the permission the start and the end are still said on the screen
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4)
        DownloadService.start(this, url, name, CookieManager.getInstance().getCookie(url))
        toast(getString(R.string.downloading, name))
    }

    private inner class Pages : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            if (isOurs(r.url)) return false
            if (r.isForMainFrame) leave(r.url, r.hasGesture())
            return true
        }

        override fun onPageFinished(v: WebView, url: String) {
            if (!isOurs(Uri.parse(url))) return
            v.postDelayed({ if (web === v) lookForOtherAddresses() }, 4000)
            if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) v.postDelayed({ if (web === v) measure(v) }, 3000)
        }

        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
            if (!r.isForMainFrame || v !== web) return
            closePage()
            failures = listOf(Failure(base, Exception(e.description.toString())))
            showFailure()
        }

        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
            if (v === web) { if (crashes.tooMany(SystemClock.elapsedRealtime())) showStopped() else connect() }
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
            files?.onReceiveValue(null)
            files = cb
            return try {
                @Suppress("DEPRECATION") startActivityForResult(p.createIntent(), 2)
                true
            } catch (_: ActivityNotFoundException) { files = null; toast(getString(R.string.no_app)); false }
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, cb: GeolocationPermissions.Callback) {
            if (!isOurs(Uri.parse(origin))) return cb.invoke(origin, false, false)
            if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) return cb.invoke(origin, true, false)
            location = origin to cb
            requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION), 3)
        }
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, results: IntArray) {
        if (code == 3) location?.let { (origin, cb) -> cb.invoke(origin, results.any { it == PackageManager.PERMISSION_GRANTED }, false); location = null }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (code == 2) { files?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data)); files = null }
    }

    /** Debug builds only: runs probe.js in the page and logs how fast it was. */
    private fun measure(v: WebView) {
        val js = try { assets.open("probe.js").bufferedReader().readText() } catch (_: java.io.IOException) { return }
        v.evaluateJavascript("(async()=>{$js\n})().then(r=>{window.__probe=r},e=>{window.__probe='failed: '+e})", null)
        v.postDelayed({ if (web === v) v.evaluateJavascript("window.__probe") { Log.i("SkyCtlProbe", it) } }, 8000)
    }
}

/** What a box says about its own addresses for away from home, the better one first. Checked like anything else that comes from outside. */
object OtherAddresses {
    fun of(secure: JSONObject?, remote: JSONObject?): List<String> {
        val https = secure?.optJSONObject("https")
        val tail = remote?.optJSONObject("tailscale")
        return listOfNotNull(
            if (https?.optBoolean("listening") == true) check("https://${secure.optString("name")}:${https.optInt("port")}", AddressKind.SECURE) else null,
            if (tail?.optBoolean("serving") == true) check("https://${tail.optString("dns_name")}", AddressKind.TAILSCALE) else null,
        )
    }

    private fun check(text: String, kind: AddressKind) = BoxAddress.parse(text)?.base?.takeIf { BoxAddress.kind(it) == kind }
}
