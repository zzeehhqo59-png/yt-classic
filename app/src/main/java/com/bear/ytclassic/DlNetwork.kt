package com.bear.ytclassic

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.appcompat.app.AlertDialog
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 6.3.9 pure rule: may a download use the current network? */
object DlNetworkPolicy {
    const val ALLOW = 0; const val ASK = 1; const val WIFI_ONLY = 2
    enum class Decision { GO, ASK, WAIT }

    val names = arrayOf("ดาวน์โหลดได้ตามปกติ", "ถามก่อนทุกครั้ง", "เฉพาะ Wi-Fi")
    fun name(mode: Int) = names.getOrElse(mode) { names[ASK] }

    /** Starting a download (the user is looking at the screen). */
    fun decide(mode: Int, metered: Boolean): Decision = when {
        !metered || mode == ALLOW -> Decision.GO
        mode == WIFI_ONLY -> Decision.WAIT
        else -> Decision.ASK
    }

    /** While the service runs (nobody to ask): only "เฉพาะ Wi-Fi" stops, unless the user allowed this one. */
    fun mustWait(mode: Int, metered: Boolean, allowedOnce: Boolean): Boolean = mode == WIFI_ONLY && metered && !allowedOnce
}

/** Thrown inside a running download when it has to wait for Wi-Fi (the row becomes paused "รอ Wi-Fi"). */
class WaitWifiException : CancellationException("รอ Wi-Fi")

object DlNetwork {
    /** Error text of a paused row that waits for Wi-Fi (no new status / column needed). */
    const val WAIT = "รอ Wi-Fi"
    /** Downloads the user started on mobile data on purpose ("ดาวน์โหลดเลย"). */
    private val allowed = ConcurrentHashMap.newKeySet<Long>()

    fun allowOnce(id: Long) { allowed.add(id) }
    fun allowedOnce(id: Long) = id in allowed

    fun metered(c: Context): Boolean = runCatching {
        (c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
    }.getOrDefault(false)

    fun mustWait(c: Context, id: Long) = DlNetworkPolicy.mustWait(Prefs.dlMobile, metered(c), allowedOnce(id))

    /** Before starting downloads: go now, ask on mobile data, or queue them as "รอ Wi-Fi". [go] gets waitWifi. */
    fun check(c: Context, count: Int = 1, go: (waitWifi: Boolean) -> Unit) {
        when (DlNetworkPolicy.decide(Prefs.dlMobile, metered(c))) {
            DlNetworkPolicy.Decision.GO -> go(false)
            DlNetworkPolicy.Decision.WAIT -> go(true)
            DlNetworkPolicy.Decision.ASK -> AlertDialog.Builder(c).setTitle("ตอนนี้ใช้เน็ตมือถือ")
                .setMessage(if (count > 1) "ดาวน์โหลด $count วิดีโอด้วยเน็ตมือถือเลยไหม" else "ดาวน์โหลดด้วยเน็ตมือถือเลยไหม")
                .setPositiveButton("ดาวน์โหลดเลย") { _, _ -> go(false) }
                .setNeutralButton("รอ Wi-Fi") { _, _ -> go(true) }
                .setNegativeButton("ยกเลิก", null).show()
        }
    }

    /** "ดาวน์โหลดต่อ" on a paused row: on mobile data (and not allowed) ask first, then allow this one. */
    fun resume(c: Context, id: Long) {
        if (DlNetworkPolicy.decide(Prefs.dlMobile, metered(c)) == DlNetworkPolicy.Decision.GO) {
            DownloadService.send(c, DownloadService.ACTION_START, id); return
        }
        AlertDialog.Builder(c).setTitle("ตอนนี้ใช้เน็ตมือถือ").setMessage("ดาวน์โหลดต่อด้วยเน็ตมือถือเลยไหม")
            .setPositiveButton("ดาวน์โหลดเลย") { _, _ -> allowOnce(id); DownloadService.send(c, DownloadService.ACTION_START, id) }
            .setNegativeButton("ยกเลิก", null).show()
    }

    /** Rows waiting for Wi-Fi start again (only while a screen of the app is open; never in the background). */
    fun resumeWaiting(c: Context) {
        if (metered(c)) return
        MainScope().launch {
            val first = withContext(Dispatchers.IO) { runCatching { Downloads.requeueWaiting(WAIT) }.getOrDefault(-1L) }
            if (first > 0) runCatching { DownloadService.send(c.applicationContext, DownloadService.ACTION_START, first) }
        }
    }

    private var watchers = 0
    private var callback: ConnectivityManager.NetworkCallback? = null

    /** YtActivity onStart / onStop: listen for Wi-Fi while any app screen is visible. */
    fun onScreenStart(c: Context) {
        val app = c.applicationContext
        resumeWaiting(app)
        if (watchers++ > 0) return
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) resumeWaiting(app)
            }
        }
        val req = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        if (runCatching { cm.registerNetworkCallback(req, cb) }.isSuccess) callback = cb
    }

    fun onScreenStop(c: Context) {
        if (watchers > 0) watchers--
        if (watchers > 0) return
        val cb = callback ?: return
        callback = null
        runCatching { (c.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(cb) }
    }
}
