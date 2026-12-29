package local.skyctl.mobile

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.SocketTimeoutException

/** What both screens share for as long as the app runs. */
object App {
    private var made: BoxStore? = null
    fun store(c: Context) = made ?: BoxStore(File(c.filesDir, "boxes.json")).also { made = it }

    /** The code of a scanned pairing QR, for the next page load only. In memory, so that it is never in the saved state of the app. */
    var pairing: String? = null
}

const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

/** Android 17 asks the person; older versions have no such permission. */
fun Context.mayUseLocalNetwork() = Build.VERSION.SDK_INT < 37 || checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

fun Context.dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
fun Context.toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

fun Context.kindName(address: String) = getString(when (BoxAddress.kind(address)) {
    AddressKind.SECURE -> R.string.kind_secure
    AddressKind.LOCAL_NAME, AddressKind.LOCAL_IP -> R.string.kind_local
    AddressKind.TAILSCALE -> R.string.kind_tailscale
    AddressKind.OTHER -> R.string.kind_other
})

fun Context.reason(e: Exception) = when (e) {
    is NotABox -> getString(R.string.not_a_box)
    is OtherBox -> getString(R.string.other_box, e.name)
    is SocketTimeoutException -> getString(R.string.no_answer)
    else -> e.localizedMessage ?: getString(R.string.no_answer)
}

fun Context.openAppSettings() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

fun Context.openOutside(u: Uri) {
    if (u.scheme != "https" && u.scheme != "http") return
    try { startActivity(Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.no_app)) }
}

fun Activity.ask(title: String, text: String?, yes: String, then: () -> Unit): AlertDialog =
    AlertDialog.Builder(this).setTitle(title).setMessage(text).setNegativeButton(R.string.cancel, null).setPositiveButton(yes) { _, _ -> then() }.show()

fun Context.text(s: CharSequence, size: Float = 16f, quiet: Boolean = false) = TextView(this).apply {
    text = s
    textSize = size
    setTextColor(if (quiet) getColor(R.color.quiet) else 0xFFFFFFFF.toInt())
}

fun Context.button(s: String, main: Boolean = false, tap: () -> Unit) = Button(this).apply {
    text = s
    isAllCaps = false
    if (main) { backgroundTintList = ColorStateList.valueOf(getColor(R.color.accent)); setTextColor(0xFF000000.toInt()) }
    else { background = rippled(0); setTextColor(getColor(R.color.accent)); setPadding(dp(12), 0, dp(12), 0) }
    minHeight = dp(48)
    minWidth = dp(48)
    setOnClickListener { tap() }
}

fun Context.rippled(color: Int) = RippleDrawable(
    ColorStateList.valueOf(0x40FFFFFF),
    GradientDrawable().apply { setColor(color); cornerRadius = dp(16).toFloat() },
    GradientDrawable().apply { setColor(-1); cornerRadius = dp(16).toFloat() },
)

fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.row() = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
fun wide(height: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, weight)
fun rest() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

/** Android draws the app under the system bars, the camera hole and the keyboard: this keeps the content out of them. */
fun View.keepClear() = setOnApplyWindowInsetsListener { v, i ->
    val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
    v.setPadding(b.left, b.top, b.right, b.bottom)
    WindowInsets.CONSUMED
}
