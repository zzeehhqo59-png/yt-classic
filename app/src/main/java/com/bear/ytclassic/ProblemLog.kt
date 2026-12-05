package com.bear.ytclassic

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.Executors

/**
 * บันทึกปัญหา: crashes and load / playback failures, stored only in this app's private files.
 * Nothing is sent anywhere; the user copies the text from Settings if they want to share it.
 */
object ProblemLog {
    private const val TAG = "ProblemLog"
    private const val KEY_LAST_COPIED = "problem_log_last_copied_ms"
    @Volatile var appVersion: String = ""
        private set
    @Volatile private var store: ProblemLogStore? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "problem-log").apply { isDaemon = true } }

    fun init(ctx: Context) {
        if (store != null) return
        store = ProblemLogStore(File(ctx.filesDir, "problem_log.txt"))
        appVersion = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" }.getOrDefault("")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            // written synchronously: the process is about to die
            runCatching { store?.add(entry(ProblemLogFormat.KIND_CRASH, "เธรด: ${t.name}\n" + ProblemLogFormat.stackText(e))) }
            previous?.uncaughtException(t, e)
        }
    }

    private fun entry(kind: String, msg: String) = ProblemLogFormat.Entry(System.currentTimeMillis(), kind, msg, appVersion)

    /** Record a failure off the main thread. [where] is a short Thai label of the screen / action. */
    fun failure(kind: String, where: String, e: Throwable? = null, detail: String? = null) {
        val s = store ?: return
        if (e is kotlinx.coroutines.CancellationException) return
        val msg = runCatching { ProblemLogFormat.describe(where, e, detail) }.getOrDefault(where)
        Log.d(TAG, "$kind: ${msg.lineSequence().take(2).joinToString(" | ")}")
        runCatching { io.execute { s.add(entry(kind, msg)) } }
    }

    /** Short diagnostic note (e.g. Shorts page sources); callers keep these rare. */
    fun info(message: String) {
        val s = store ?: return
        Log.d(TAG, "info: $message")
        runCatching { io.execute { s.add(entry(ProblemLogFormat.KIND_INFO, message)) } }
    }

    fun entries(): List<ProblemLogFormat.Entry> = store?.entries() ?: emptyList()

    fun clear() { store?.clear() }

    fun lastCopiedMs(): Long = runCatching { Prefs.p.getLong(KEY_LAST_COPIED, 0L) }.getOrDefault(0L)

    fun markCopied(at: Long = System.currentTimeMillis()) {
        runCatching { Prefs.p.edit().putLong(KEY_LAST_COPIED, at).apply() }
    }
}
