package com.bear.ytclassic

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.exoplayer2.upstream.DataSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

/** Foreground service that downloads the queue one item at a time, with a progress notification (pause / resume / cancel). */
class DownloadService : Service() {
    companion object {
        const val ACTION_START = "start"; const val ACTION_PAUSE = "pause"; const val ACTION_CANCEL = "cancel"
        private const val CH = "downloads"
        private const val CH_DONE = "downloads_done"
        private const val FG_ID = 2000
        fun send(c: Context, action: String, id: Long) {
            val i = Intent(c, DownloadService::class.java).setAction(action).putExtra("id", id)
            if (action == ACTION_START) ContextCompat.startForegroundService(c, i) else c.startService(i)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var currentId = -1L
    private var stopAs = -1   // status to leave the current item in when its job is cancelled; -2 = deleted
    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CH, "การดาวน์โหลด", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CH_DONE, "ดาวน์โหลดเสร็จแล้ว", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "แจ้งเตือนเมื่อดาวน์โหลดเสร็จหรือไม่สำเร็จ"
                enableVibration(true)
            })
        }
        Downloads.fixInterrupted()
        Downloads.fixIncomplete(this)
    }

    /** False when Android refuses the foreground start (e.g. the daily dataSync time limit on Android 15+ is used up). */
    private fun goForeground(text: String): Boolean = try {
        val n = NotificationCompat.Builder(this, CH).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(text).setSilent(true)
            .setProgress(0, 0, true).build()
        ServiceCompat.startForeground(this, FG_ID, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        true
    } catch (e: Exception) {
        ProblemLog.failure(ProblemLogFormat.KIND_DOWNLOAD, "เริ่มดาวน์โหลดไม่ได้: Android ไม่อนุญาตให้ทำงานเบื้องหลังตอนนี้", e)
        false
    }

    /** Set by [onTimeout]: Android 15+ ended the dataSync time budget; never go foreground again in this instance. */
    private var timedOut = false

    override fun onTimeout(startId: Int, fgsType: Int) {
        timedOut = true
        if (job?.isActive == true) { stopAs = Downloads.PAUSED; job?.cancel() }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        ProblemLog.failure(ProblemLogFormat.KIND_DOWNLOAD, "ดาวน์โหลดหยุดชั่วคราว: Android จำกัดเวลาดาวน์โหลดเบื้องหลัง (ประมาณ 6 ชั่วโมงต่อวัน) กดดาวน์โหลดต่อภายหลัง")
    }

    private fun pauseQueued(id: Long) {
        if (id <= 0) return
        Downloads.setStatus(id, Downloads.PAUSED)
        showPaused(id)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra("id", -1) ?: -1
        when (intent?.action) {
            ACTION_START -> {
                if (timedOut || !goForeground("กำลังเตรียมดาวน์โหลด…")) { pauseQueued(id); stopSelf(); return START_NOT_STICKY }
                if (id > 0) Downloads.setStatus(id, Downloads.QUEUED)
            }
            ACTION_PAUSE -> if (id == currentId) { stopAs = Downloads.PAUSED; job?.cancel() } else if (id > 0) Downloads.setStatus(id, Downloads.PAUSED).also { showPaused(id) }
            ACTION_CANCEL -> if (id == currentId) { stopAs = -2; job?.cancel() } else if (id > 0) { Downloads.delete(this, id); nm.cancel(FG_ID + id.toInt()) }
        }
        pump()
        return START_NOT_STICKY
    }

    private fun pump() {
        if (job?.isActive == true) return
        val next = if (timedOut) null else Downloads.next()
        if (next == null) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(); return
        }
        if (DlNetwork.mustWait(this, next.id)) {
            // 6.3.9 "เฉพาะ Wi-Fi": everything queued waits; it starts again when an app screen sees Wi-Fi
            Downloads.parkQueued(DlNetwork.WAIT)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(); return
        }
        if (!goForeground(next.title)) { pauseQueued(next.id); stopSelf(); return }
        currentId = next.id; stopAs = -1
        val j = scope.launch { run(next) }
        job = j
        j.invokeOnCompletion { main.post { if (job === j) { currentId = -1; pump() } } }
    }

    private fun pi(action: String, id: Long): PendingIntent = PendingIntent.getService(this, (id * 10 + action.length).toInt(),
        Intent(this, DownloadService::class.java).setAction(action).putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).putExtra("tab", "library")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun playOrLibrary(d: Downloads.Dl, ok: Boolean): PendingIntent {
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (ok) i.putExtra("playDownloadId", d.id) else i.putExtra("tab", "library")
        return PendingIntent.getActivity(this, FG_ID + d.id.toInt(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun progressNotif(d: Downloads.Dl, done: Long, total: Long, merging: Boolean) {
        val pct = if (total > 0) (done * 100 / total).toInt() else 0
        val b = NotificationCompat.Builder(this, CH).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(d.title).setSilent(true).setOngoing(true)
            .setContentIntent(openApp())
            .setContentText(if (merging) "กำลังรวมวิดีโอและเสียง…" else "$pct% · ${Downloads.mb(done)} / ${Downloads.mb(total)} · ${d.quality}")
            .setProgress(100, pct, merging || total <= 0)
        if (!merging) b.addAction(0, "หยุดชั่วคราว", pi(ACTION_PAUSE, d.id))
        b.addAction(0, "ยกเลิก", pi(ACTION_CANCEL, d.id))
        nm.notify(FG_ID, b.build())
    }

    private fun showPaused(id: Long) {
        val d = Downloads.get(id) ?: return
        nm.notify(FG_ID + id.toInt(), NotificationCompat.Builder(this, CH).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(d.title)
            .setContentText("หยุดชั่วคราว ${d.percent}%").setSilent(true).setContentIntent(openApp()).setAutoCancel(true)
            .addAction(0, "ดาวน์โหลดต่อ", pi(ACTION_START, id)).addAction(0, "ยกเลิก", pi(ACTION_CANCEL, id)).build())
    }

    private fun finished(d: Downloads.Dl, ok: Boolean, msg: String) {
        val b = NotificationCompat.Builder(this, if (Build.VERSION.SDK_INT >= 26) CH_DONE else CH)
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(d.title).setContentText(msg).setContentIntent(playOrLibrary(d, ok)).setAutoCancel(true)
            .setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        nm.notify(FG_ID + d.id.toInt(), b.build())
        main.post { Toast.makeText(this, if (ok) "ดาวน์โหลดเสร็จแล้ว" else msg, Toast.LENGTH_LONG).show() }
    }

    private suspend fun run(d0: Downloads.Dl) {
        val ctx = applicationContext
        nm.cancel(FG_ID + d0.id.toInt())
        Downloads.setStatus(d0.id, Downloads.RUNNING)
        val (vPart, aPart) = Downloads.parts(ctx, d0.id)
        try {
            var attempt = 0
            while (true) {
                try {
                    val info = Repo.stream(d0.url)
                    val audioOnly = d0.audioOnly
                    val pick = if (audioOnly) null else Downloads.pick(info, d0.height) ?: throw IllegalStateException("ไม่มีไฟล์คุณภาพนี้แล้ว")
                    val audio = if (audioOnly) Downloads.bestAudio(info) ?: throw IllegalStateException("ไม่มีไฟล์เสียง") else pick!!.second
                    val jobs = buildList {
                        if (pick != null) add(pick.first.content to vPart)
                        if (audio != null) add(audio.content to aPart)
                    }
                    pick?.let { p -> Downloads.heightOf(p.first).takeIf { it > 0 && it != d0.height }?.let { h -> Downloads.update(d0.id) { put("height", h) } } }
                    val sizes = jobs.map { (u, f) -> contentLength(u, if (f == vPart) pick?.first?.itagItem?.contentLength else audio?.itagItem?.contentLength) }
                    val total = sizes.sum()
                    Downloads.update(d0.id) { put("total_bytes", total) }
                    var base = 0L
                    jobs.forEachIndexed { i, (u, f) ->
                        fetch(u, f, sizes[i]) { got -> report(d0, base + got, total) }
                        base += sizes[i]
                    }
                    // merge / remux into the final file (audio-only is a copy, no mux)
                    if (!audioOnly) {
                        Downloads.update(d0.id) { put("status", Downloads.MERGING); put("done_bytes", total) }
                        progressNotif(d0, total, total, merging = true)
                    } else {
                        Downloads.update(d0.id) { put("done_bytes", total) }
                    }
                    val ext = if (audioOnly) "m4a" else "mp4"
                    // same name on retry: overwrite this download's own partial file instead of making "(2)"
                    val shownH = pick?.let { Downloads.heightOf(it.first) }?.takeIf { it > 0 } ?: d0.height
                    val nameBase = DeviceSave.safeName(d0.title) + (if (audioOnly) "" else " (${shownH}p)")
                    val target = File(Downloads.dir(ctx), "$nameBase.$ext")
                    val taken = Downloads.all().any { it.id != d0.id && it.file == target.path }
                    val out = if (taken) unique(Downloads.dir(ctx), nameBase, ext) else target
                    Downloads.get(d0.id)?.file?.let { old -> if (old != out.path) DeviceSave.removeStored(ctx, old) }
                    out.delete()
                    Downloads.update(d0.id) { put("file", out.path) }
                    val inputs = jobs.map { it.second }
                    val size = Downloads.writeOutput(audioOnly, inputs, out, total)
                    inputs.forEach { it.delete() }
                    var stored = out.path
                    var extra = ""
                    if (Prefs.saveToDevice) {
                        val publicTaken = DeviceSave.takenNames(ctx, audioOnly)
                        val fileName = DeviceSave.displayName(d0.title, audioOnly, shownH, publicTaken)
                        val uri = DeviceSave.publishNamed(ctx, out, DeviceSave.Meta(d0.title, d0.channel, audioOnly, d0.durationSec * 1000, publicTaken), fileName)
                        if (uri != null) { out.delete(); stored = uri.toString() }
                        else {
                            extra = " แต่บันทึกลง${DeviceSave.folderLabel(audioOnly)}ไม่ได้ ไฟล์อยู่ในแอป"
                            Log.e(DlLogic.LOG, "publish failed id=${d0.id} name=$fileName")
                        }
                    }
                    if (!audioOnly && Prefs.dlSubs) runCatching { SubtitleFiles.download(ctx, d0.id, info) }
                    Downloads.update(d0.id) { put("status", Downloads.DONE); put("file", stored); put("total_bytes", size); put("done_bytes", size); put("error", null as String?) }
                    Log.d(DlLogic.LOG, "done id=${d0.id} size=$size stored=$stored")
                    finished(d0, true, "ดาวน์โหลดเสร็จแล้ว · ${if (audioOnly) d0.quality else "${shownH}p"} · ${Downloads.mb(size)}$extra")
                    return
                } catch (e: CancellationException) { throw e
                } catch (e: Throwable) {
                    // links expire / get refused: fetch fresh ones and continue where we stopped
                    if (++attempt >= 3) throw e
                    kotlinx.coroutines.delay(1500L * attempt)
                }
            }
        } catch (e: CancellationException) {
            withContext(kotlinx.coroutines.NonCancellable) {
                if (e is WaitWifiException) Downloads.setStatus(d0.id, Downloads.PAUSED, DlNetwork.WAIT)
                else if (stopAs == -2) { Downloads.delete(ctx, d0.id); nm.cancel(FG_ID + d0.id.toInt()) }
                else { Downloads.setStatus(d0.id, Downloads.PAUSED); main.post { showPaused(d0.id) } }
            }
        } catch (e: Throwable) {
            android.util.Log.e(DlLogic.LOG, "download failed id=${d0.id}", e)
            val msg = DlLogic.failMessage(e)
            ProblemLog.failure(ProblemLogFormat.KIND_DOWNLOAD, "ดาวน์โหลด: ${d0.title}", e, msg)
            Downloads.setStatus(d0.id, Downloads.FAILED, msg)
            finished(d0, false, "ดาวน์โหลดไม่สำเร็จ: $msg")
        }
    }

    private var lastReport = 0L
    private fun report(d: Downloads.Dl, done: Long, total: Long) {
        val now = System.currentTimeMillis()
        if (now - lastReport < 500 && done < total) return
        lastReport = now
        Downloads.update(d.id) { put("done_bytes", done) }
        progressNotif(d, done, total, merging = false)
    }

    private val ds by lazy { YtDataSource(DownloaderImpl.instance.client) }

    /** Size of a stream: from the extractor if known, else from a 1-byte ranged request. */
    private fun contentLength(url: String, known: Long?): Long {
        if (known != null && known > 0) return known
        val src = YtDataSource(DownloaderImpl.instance.client)
        try {
            src.open(DataSpec.Builder().setUri(Uri.parse(url)).setPosition(0).setLength(1).build())
            val cr = src.responseHeaders.entries.firstOrNull { it.key.equals("Content-Range", true) }?.value?.firstOrNull()
            return cr?.substringAfter('/')?.trim()?.toLongOrNull() ?: throw java.io.IOException("no length")
        } finally { src.close() }
    }

    /** Appends to [f] from its current size in 2 MB ranged requests (resumable, avoids YouTube throttling of long requests). */
    private suspend fun fetch(url: String, f: File, total: Long, progress: (Long) -> Unit) {
        val chunk = 2L * 1024 * 1024
        RandomAccessFile(f, "rw").use { raf ->
            var pos = raf.length().coerceAtMost(total)
            raf.seek(pos)
            val buf = ByteArray(64 * 1024)
            while (pos < total) {
                kotlin.coroutines.coroutineContext.ensureActive()
                if (DlNetwork.mustWait(this, currentId)) throw WaitWifiException()
                val len = minOf(chunk, total - pos)
                ds.open(DataSpec.Builder().setUri(Uri.parse(url)).setPosition(pos).setLength(len).build())
                try {
                    while (true) {
                        kotlin.coroutines.coroutineContext.ensureActive()
                        val n = ds.read(buf, 0, buf.size)
                        if (n < 0) break
                        raf.write(buf, 0, n); pos += n
                        progress(pos)
                    }
                } finally { ds.close() }
            }
        }
    }

    private fun unique(dir: File, base: String, ext: String): File {
        var f = File(dir, "$base.$ext"); var i = 2
        while (f.exists()) { f = File(dir, "$base ($i).$ext"); i++ }
        return f
    }

    override fun onDestroy() { scope.coroutineContext[Job]?.cancel(); super.onDestroy() }
}
