package local.skyctl.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Saves files of a box to Downloads, one after the other, also while the app is not on the screen: a recording can be gigabytes.
 * Not Android's DownloadManager: since Android 17 that may not reach the local network, whatever this app is allowed.
 */
class DownloadService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val notes by lazy { getSystemService(NotificationManager::class.java) }
    private var open = 0
    private var cancelled = AtomicBoolean()

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        notes.createNotificationChannel(NotificationChannel("downloads", getString(R.string.downloads), NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val url = i?.getStringExtra("url")
        if (url == null) { cancelAll(); if (open == 0) stopSelf(); return START_NOT_STICKY }
        val name = i.getStringExtra("name")!!
        startForeground(1, progress(name, 0, -1), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        open++
        val stop = cancelled
        worker.execute {
            val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "skyctl:download")
            lock.acquire(6 * 3600_000L)
            val problem = try { save(url, name, i.getStringExtra("cookie"), stop); null } catch (e: Exception) { e } finally { lock.release() }
            main.post { ended(name, problem, stop.get()) }
        }
        return START_NOT_STICKY
    }

    /** Android ends a long transfer after some hours. */
    override fun onTimeout(startId: Int, type: Int) { cancelAll(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }

    override fun onDestroy() { cancelAll(); worker.shutdown(); super.onDestroy() }

    private fun cancelAll() { cancelled.set(true); cancelled = AtomicBoolean() }

    private fun save(url: String, name: String, cookie: String?, stop: AtomicBoolean) {
        if (stop.get()) throw IOException()
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 10_000
            c.readTimeout = 60_000
            c.setRequestProperty("Accept-Encoding", "identity")
            if (cookie != null) c.setRequestProperty("Cookie", cookie)
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val size = c.contentLengthLong
            // Android picks a free name: a.fits, a (1).fits, … It keeps the ending only with the type it knows for that ending, and .fits has none.
            val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
            val row = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, type)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }) ?: throw IOException()
            try {
                var said = 0L
                contentResolver.openOutputStream(row)!!.use { out ->
                    copy(c.inputStream, out, size, stop) { done ->
                        val now = System.currentTimeMillis()
                        if (now - said > 1000) { said = now; notes.notify(1, progress(name, done, size)) }
                    }
                }
                contentResolver.update(row, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) { contentResolver.delete(row, null, null); throw e }
        } finally { c.disconnect() }
    }

    private fun ended(name: String, problem: Exception?, wanted: Boolean) {
        if (problem == null || !wanted) {
            val s = if (problem == null) getString(R.string.downloaded, name) else getString(R.string.download_failed, name, problem.localizedMessage ?: getString(R.string.no_answer))
            toast(s)
            val list = PendingIntent.getActivity(this, 0, Intent(DownloadManager.ACTION_VIEW_DOWNLOADS), PendingIntent.FLAG_IMMUTABLE)
            notes.notify(name, 2, note().setContentTitle(s).setContentIntent(list).setAutoCancel(true).build())
        }
        if (--open == 0) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    }

    private fun note() = Notification.Builder(this, "downloads").setSmallIcon(android.R.drawable.stat_sys_download_done).setColor(getColor(R.color.accent))

    private fun progress(name: String, done: Long, size: Long): Notification {
        val cancel = PendingIntent.getService(this, 1, Intent(this, DownloadService::class.java), PendingIntent.FLAG_IMMUTABLE)
        return note().setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(name).setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(1000, if (size > 0) (done * 1000 / size).toInt() else 0, size <= 0)
            .addAction(Notification.Action.Builder(null as Icon?, getString(R.string.cancel), cancel).build()).build()
    }

    companion object {
        fun start(c: Context, url: String, name: String, cookie: String?) {
            c.startForegroundService(Intent(c, DownloadService::class.java).putExtra("url", url).putExtra("name", name).putExtra("cookie", cookie))
        }

        /** Every byte or an exception: a file that is cut short must never look whole. */
        fun copy(from: InputStream, to: OutputStream, size: Long, stop: AtomicBoolean, step: (Long) -> Unit) {
            val buffer = ByteArray(256 * 1024)
            var done = 0L
            while (true) {
                if (stop.get()) throw IOException("cancelled")
                val n = from.read(buffer)
                if (n < 0) break
                to.write(buffer, 0, n)
                done += n
                step(done)
            }
            if (size >= 0 && done != size) throw IOException("$done / $size")
        }
    }
}
