package local.skyctl.mobile

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.zxing.integration.android.IntentIntegrator
import kotlin.concurrent.thread

/** The list: the remembered boxes, and those announced on this network. */
class MainActivity : Activity() {
    private val store by lazy { App.store(this) }
    private val finder by lazy { BoxFinder(this) { draw() } }
    private val online = mutableMapOf<String, Boolean>()
    private lateinit var list: LinearLayout
    private var asked = false
    /** The question is on the screen: nothing was refused yet. */
    private var asking = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        asked = saved?.getBoolean("asked") ?: false
        val root = column().apply { keepClear() }
        root.addView(row().apply {
            setPadding(dp(20), dp(12), dp(8), dp(4))
            addView(text(getString(R.string.app_name), 30f).apply { paint.isFakeBoldText = true; isAccessibilityHeading = true }, rest())
            addView(button("+") { add() }.apply { textSize = 28f; contentDescription = getString(R.string.add_title) })
        })
        list = column().apply { setPadding(dp(16), 0, dp(16), dp(24)) }
        root.addView(ScrollView(this).apply { addView(list) }, wide(0, 1f))
        setContentView(root)
        if (store.damaged) { store.damaged = false; AlertDialog.Builder(this).setMessage(if (store.boxes.isEmpty()) R.string.store_damaged else R.string.store_damaged_some).setPositiveButton(R.string.ok, null).show() }
        // for tests from the command line, in a debug build only: another app could send this too
        if (saved == null && applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) intent.getStringExtra("open")?.let { connect(it) }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putBoolean("asked", asked) }

    override fun onStart() {
        super.onStart()
        if (mayUseLocalNetwork()) finder.start() else if (!asked) { asked = true; asking = true; requestPermissions(arrayOf(LOCAL_NETWORK), 1) }
        draw()
        check()
    }

    override fun onStop() { finder.stop(); super.onStop() }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, results: IntArray) {
        if (code != 1) return
        asking = false
        if (results.isEmpty()) return draw() // empty: the question was interrupted, not answered
        if (results[0] == PackageManager.PERMISSION_GRANTED) { finder.start(); check() }
        draw()
    }

    private fun check() = store.boxes.forEach { box ->
        thread(isDaemon = true) {
            val up = Connector.connect(box.addresses, box.id, 0).address != null
            runOnUiThread { online[box.id] = up; draw() }
        }
    }

    private fun draw() {
        store.failure?.let { store.failure = null; toast(getString(R.string.store_failed, it)) }
        list.removeAllViews()
        if (store.boxes.isNotEmpty()) heading(R.string.my_boxes)
        store.boxes.forEach { box ->
            val state = getString(when (online[box.id]) { true -> R.string.online; false -> R.string.offline; null -> R.string.checking })
            card { open(box.id) }.apply {
                addView(text("●", 12f).apply { setTextColor(if (online[box.id] == true) 0xFF4ADE80.toInt() else 0xFF777777.toInt()); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; setPadding(0, 0, dp(12), 0) })
                addView(column().apply { addView(text(box.name, 18f)); addView(text(state, 13f, true)) }, rest())
                addView(button("⋮") { details(box.id) }.apply { textSize = 20f; contentDescription = getString(R.string.details_of, box.name) })
            }
        }
        heading(R.string.nearby)
        val others = finder.boxes.filter { store.box(it.id) == null }
        others.forEach { box ->
            card { connect(box.addresses) }.apply { addView(text(box.name, 18f), rest()); addView(text(getString(R.string.add)).apply { setTextColor(getColor(R.color.accent)); setPadding(0, 0, dp(12), 0) }) }
        }
        if (!mayUseLocalNetwork() && !asking) {
            list.addView(text(getString(R.string.denied)).apply { setPadding(dp(8), dp(8), dp(8), 0) })
            list.addView(button(getString(R.string.open_settings)) { openAppSettings() }, LinearLayout.LayoutParams(-2, -2))
        } else if (others.isEmpty()) list.addView(text(getString(if (store.boxes.isEmpty()) R.string.looking else R.string.no_others), quiet = true).apply { setPadding(dp(8), dp(8), dp(8), dp(8)) })
        list.addView(text(getString(R.string.nearby_help), 13f, true).apply { setPadding(dp(8), dp(12), dp(8), 0) })
    }

    private fun heading(s: Int) = list.addView(text(getString(s), 14f, true).apply { isAccessibilityHeading = true; setPadding(dp(8), dp(20), 0, dp(8)) })

    private fun card(tap: () -> Unit) = row().apply {
        background = rippled(getColor(R.color.card))
        minimumHeight = dp(64)
        setPadding(dp(16), dp(8), dp(4), dp(8))
        setOnClickListener { tap() }
        list.addView(this, wide().apply { bottomMargin = dp(8) })
    }

    private fun open(id: String) = startActivity(Intent(this, BoxActivity::class.java).putExtra("box", id))

    private fun add(typed: String = "", problem: String? = null) {
        val field = EditText(this).apply {
            setText(typed)
            hint = "skyctl.local"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
        }
        val body = column().apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(field, wide())
            if (problem != null) addView(text(problem, 14f).apply { setTextColor(0xFFFF7A70.toInt()) })
            addView(text(getString(R.string.add_help), 13f, true).apply { setPadding(0, dp(8), 0, 0) })
        }
        val dialog = AlertDialog.Builder(this).setTitle(R.string.add_title).setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton(R.string.connect) { _, _ -> connect(field.text.toString()) }
            .setNegativeButton(R.string.cancel, null).setNeutralButton(R.string.add_scan) { _, _ -> scan() }.show()
        field.setOnEditorActionListener { _, _, _ -> dialog.dismiss(); connect(field.text.toString()); true }
    }

    private fun scan() = IntentIntegrator(this).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE).setPrompt(getString(R.string.scan_prompt)).setBeepEnabled(false).setOrientationLocked(false).initiateScan()

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        IntentIntegrator.parseActivityResult(code, result, data)?.contents?.let { connect(it) }
    }

    private fun connect(typed: String) {
        // a scanned code may hold a secret: what is shown again is the checked address only
        val a = BoxAddress.parse(typed) ?: return add(typed.takeIf { '#' !in it } ?: "", getString(R.string.bad_address))
        connect(a.candidates, a.base, a.pairing)
    }

    private fun connect(addresses: List<String>, shown: String = addresses[0], pairing: String? = null) {
        var wanted = true
        val wait = AlertDialog.Builder(this).setMessage(R.string.connecting).setNegativeButton(R.string.cancel, null).setOnDismissListener { wanted = false }.show()
        thread(isDaemon = true) {
            val r = Connector.connect(addresses, null)
            runOnUiThread {
                if (!wanted || isDestroyed) return@runOnUiThread
                wait.dismiss()
                if (r.address == null || r.hello == null) return@runOnUiThread add(shown, r.failures.lastOrNull()?.let { reason(it.error) })
                store.remember(r.hello.id, r.hello.name, r.address)
                App.pairing = pairing
                open(r.hello.id)
            }
        }
    }

    private fun details(id: String) {
        val box = store.box(id) ?: return
        val lines = box.addresses.map { getString(R.string.address_line, it, kindName(it)) }.toTypedArray<CharSequence>()
        AlertDialog.Builder(this).setCustomTitle(column().apply {
            setPadding(dp(24), dp(20), dp(24), dp(8))
            addView(text(box.name, 20f))
            addView(text(getString(R.string.details_help), 14f, true))
        }).setItems(lines) { _, i ->
            val a = box.addresses[i]
            if (box.addresses.size < 2) AlertDialog.Builder(this).setMessage(R.string.address_last).setPositiveButton(R.string.ok, null).show()
            else ask(getString(R.string.address_remove), a, getString(R.string.remove)) { if (store.forget(id, a)) erase(listOf(a)); draw() }
        }.setPositiveButton(R.string.ok, null).setNegativeButton(R.string.forget) { _, _ ->
            ask(getString(R.string.forget_ask, box.name), getString(R.string.forget_help), getString(R.string.remove)) { store.forget(id); erase(box.addresses); draw() }
        }.show()
    }

    /** deleteOrigin leaves localStorage alone, so an empty page that counts as the box's own clears it. Nothing is asked of the box. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun clearLocalStorage(address: String) {
        val w = WebView(this)
        w.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; blockNetworkLoads = true }
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String) = v.evaluateJavascript("localStorage.clear()") { v.destroy() }
        }
        w.loadDataWithBaseURL(address, "<!doctype html>", "text/html", "utf-8", null)
    }

    /** The sign-in and the page's settings of addresses that are forgotten. */
    private fun erase(addresses: List<String>) {
        val cookies = CookieManager.getInstance()
        val kept = store.boxes.flatMap { it.addresses }.map(BoxAddress::host)
        addresses.forEach { a ->
            WebStorage.getInstance().deleteOrigin(a.dropLast(1))
            clearLocalStorage(a)
            // cookies belong to a host, whatever the port: not while another saved address needs them
            if (BoxAddress.host(a) !in kept) cookies.getCookie(a)?.split(';')?.forEach { cookies.setCookie(a, it.substringBefore('=').trim() + "=; Max-Age=0; Path=/") }
        }
        cookies.flush()
    }
}
