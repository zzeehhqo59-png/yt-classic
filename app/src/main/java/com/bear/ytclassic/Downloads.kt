package com.bear.ytclassic

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.util.Log
import android.widget.Toast
import java.nio.ByteBuffer
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.File

/** Downloaded / downloading videos (table "downloads"). Temp files stay in the app folder; finished files go to Music/Movies when Prefs.saveToDevice is on (path or content Uri in [Dl.file]). */
object Downloads {
    const val QUEUED = 0; const val RUNNING = 1; const val PAUSED = 2; const val DONE = 3; const val FAILED = 4; const val MERGING = 5

    data class Dl(
        val id: Long, val url: String, val title: String, val channel: String, val thumb: String?, val durationSec: Long,
        val audioOnly: Boolean, val height: Int, val status: Int, val done: Long, val total: Long, val file: String?, val error: String?,
        val created: Long = 0,
    ) {
        val percent get() = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
        val quality get() = if (audioOnly) "เสียง m4a" else if (height <= 0) "สูงสุด" else "${height}p"
        fun video() = VideoItem(url = url, title = title, channel = channel, channelUrl = null, thumb = thumb, avatar = null, durationSec = durationSec,
            views = -1, age = "", live = false, upcoming = false, members = false, scheduledEpochMs = 0)
    }

    val changes = MutableStateFlow(0L)
    private var badges: Map<String, String> = emptyMap()
    private fun bump() {
        badges = all().mapNotNull { d -> DlLogic.badge(d.status, d.total)?.let { d.url to it } }
            .reversed().toMap() // first (newest) wins, then older fills gaps; prefer "ดาวน์โหลดแล้ว"
        val done = all().filter { it.status == DONE && !DlLogic.isTiny(it.total) }.associate { it.url to "ดาวน์โหลดแล้ว" }
        badges = badges + done
        changes.value = changes.value + 1
    }
    fun badgeFor(url: String) = badges[url]

    fun dir(c: Context): File = File(c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(c.filesDir, "downloads"), "YT Classic").apply { mkdirs() }
    fun tmpDir(c: Context): File = File(dir(c), ".tmp").apply { mkdirs() }

    private const val COLS = "id,url,title,channel,thumb,duration,audio_only,height,status,done_bytes,total_bytes,file,error,created"
    private fun read(c: android.database.Cursor) = Dl(c.getLong(0), c.getString(1), c.getString(2).orEmpty(), c.getString(3).orEmpty(), c.getString(4), c.getLong(5),
        c.getInt(6) != 0, c.getInt(7), c.getInt(8), c.getLong(9), c.getLong(10), c.getString(11), c.getString(12), c.getLong(13))

    fun all(): List<Dl> = Db.r.rawQuery("SELECT $COLS FROM downloads ORDER BY id DESC", null).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }
    fun get(id: Long): Dl? = Db.r.rawQuery("SELECT $COLS FROM downloads WHERE id=?", arrayOf("$id")).use { c -> if (c.moveToFirst()) read(c) else null }
    /** 6.3.9: rows paused as "รอ Wi-Fi" go back to the queue; returns the first id (-1 = none). */
    fun requeueWaiting(waitText: String): Long {
        val ids = Db.r.rawQuery("SELECT id FROM downloads WHERE status=$PAUSED AND error=? ORDER BY id", arrayOf(waitText)).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }
        ids.forEach { id -> update(id) { put("status", QUEUED); put("error", null as String?) } }
        return ids.firstOrNull() ?: -1L
    }

    /** 6.3.9: everything still queued waits for Wi-Fi (service saw mobile data with "เฉพาะ Wi-Fi"). */
    fun parkQueued(waitText: String) {
        Db.w.update("downloads", ContentValues().apply { put("status", PAUSED); put("error", waitText) }, "status=$QUEUED", null); bump()
    }

    fun next(): Dl? = Db.r.rawQuery("SELECT $COLS FROM downloads WHERE status=$QUEUED ORDER BY id LIMIT 1", null).use { c -> if (c.moveToFirst()) read(c) else null }
    fun active(): Int = Db.r.rawQuery("SELECT COUNT(*) FROM downloads WHERE status IN ($QUEUED,$RUNNING,$MERGING)", null).use { it.moveToFirst(); it.getInt(0) }
    fun rows(): List<DlLogic.Row> = all().map { DlLogic.Row(it.id, it.url, it.audioOnly, it.height, it.status, it.total) }

    fun add(v: VideoItem, audioOnly: Boolean, height: Int): Long {
        val id = Db.w.insert("downloads", null, ContentValues().apply {
            put("url", v.url); put("title", v.title); put("channel", v.channel); put("thumb", v.thumb); put("duration", v.durationSec)
            put("audio_only", if (audioOnly) 1 else 0); put("height", height); put("status", QUEUED); put("created", System.currentTimeMillis())
        })
        bump(); return id
    }

    /** 6.3.9 playlist download: queue all in one transaction (or park them as "รอ Wi-Fi"); returns the first id. */
    fun addAll(list: List<VideoItem>, audioOnly: Boolean, height: Int, waitWifi: Boolean): Long {
        var first = -1L
        Db.w.beginTransaction()
        try {
            for (v in list) {
                val id = Db.w.insert("downloads", null, ContentValues().apply {
                    put("url", v.url); put("title", v.title); put("channel", v.channel); put("thumb", v.thumb); put("duration", v.durationSec)
                    put("audio_only", if (audioOnly) 1 else 0); put("height", height); put("created", System.currentTimeMillis())
                    put("status", if (waitWifi) PAUSED else QUEUED); if (waitWifi) put("error", DlNetwork.WAIT)
                })
                if (first < 0) first = id
            }
            Db.w.setTransactionSuccessful()
        } finally { Db.w.endTransaction() }
        bump(); return first
    }

    fun update(id: Long, notify: Boolean = true, block: ContentValues.() -> Unit) {
        Db.w.update("downloads", ContentValues().apply(block), "id=?", arrayOf("$id")); if (notify) bump()
    }
    fun setStatus(id: Long, s: Int, error: String? = null) = update(id) { put("status", s); put("error", error) }

    fun parts(c: Context, id: Long) = listOf(File(tmpDir(c), "$id.v.part"), File(tmpDir(c), "$id.a.part"))

    fun delete(c: Context, id: Long) {
        val d = get(id)
        d?.file?.let { DeviceSave.removeStored(c, it) }
        parts(c, id).forEach { it.delete() }
        Db.w.delete("downloads", "id=?", arrayOf("$id")); bump()
        // 6.3.9: saved captions go with the last download of that video
        if (d != null && Db.r.rawQuery("SELECT 1 FROM downloads WHERE url=? LIMIT 1", arrayOf(d.url)).use { !it.moveToFirst() })
            runCatching { SubtitleFiles.delete(c, d.url) }
    }

    fun fixInterrupted() {
        Db.w.execSQL("UPDATE downloads SET status=$PAUSED WHERE status=$RUNNING")
        Db.w.execSQL("UPDATE downloads SET status=$FAILED, error='การรวมไฟล์ถูกขัดจังหวะ' WHERE status=$MERGING")
        bump()
    }

    /** Mark already-DONE rows whose stored size is tiny or whose file is gone as needing a re-download. */
    fun fixIncomplete(c: Context) {
        var n = 0
        all().filter { it.status == DONE }.forEach { d ->
            val disk = DeviceSave.sizeOf(c, d.file)
            val bytes = if (disk >= 0) disk else d.total
            val missing = d.file.isNullOrBlank() || !DeviceSave.exists(c, d.file)
            if (missing || DlLogic.isTiny(bytes)) {
                update(d.id, notify = false) { put("status", FAILED); put("error", "ไฟล์ไม่สมบูรณ์"); if (disk >= 0) put("total_bytes", disk) }
                n++
            }
        }
        if (n > 0) { Log.d(DlLogic.LOG, "fixIncomplete marked $n"); bump() }
    }

    fun mb(b: Long) = if (b <= 0) "0 MB" else String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)

    private fun prog(s: org.schabi.newpipe.extractor.stream.Stream) = s.isUrl && s.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
    private fun h(v: VideoStream) = QualityLabel.pixels(v.width, v.height).takeIf { it > 0 } ?: v.resolution.filter { it.isDigit() }.take(4).toIntOrNull() ?: 0

    fun bestAudio(info: StreamInfo): AudioStream? {
        val all = info.audioStreams.filter { prog(it) && it.format == MediaFormat.M4A }
        val orig = all.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { all }
        return orig.maxByOrNull { if (it.averageBitrate > 0) it.averageBitrate else it.bitrate }
    }
    private fun muxed(info: StreamInfo) = info.videoStreams.filter { prog(it) && it.format == MediaFormat.MPEG_4 }
    private fun videoOnly(info: StreamInfo) = info.videoOnlyStreams.filter { prog(it) && it.format == MediaFormat.MPEG_4 && (it.codec ?: "").startsWith("avc") && h(it) > 0 }

    fun pick(info: StreamInfo, height: Int): Pair<VideoStream, AudioStream?>? {
        exact(info, height)?.let { return it }
        // 6.3.9 playlist downloads queue a height cap (0 = highest): closest height at or below it
        val a = bestAudio(info)
        val hs = muxed(info).map { h(it) } + (if (a != null) videoOnly(info).map { h(it) } else emptyList())
        DlLogic.capHeight(hs, height)?.let { cap -> exact(info, cap)?.let { return it } }
        return muxed(info).maxByOrNull { h(it) }?.let { it to null }
    }
    private fun exact(info: StreamInfo, height: Int): Pair<VideoStream, AudioStream?>? {
        muxed(info).filter { h(it) == height }.firstOrNull()?.let { return it to null }
        val a = bestAudio(info)
        if (a != null) videoOnly(info).filter { h(it) == height }.maxByOrNull { it.bitrate }?.let { return it to a }
        return null
    }
    fun heightOf(v: VideoStream) = h(v)

    data class Option(val label: String, val height: Int, val audio: Boolean)
    fun options(info: StreamInfo): List<Option> {
        val hs = (muxed(info).map { h(it) } + (if (bestAudio(info) != null) videoOnly(info).map { h(it) } else emptyList())).filter { it > 0 }.distinct().sortedDescending()
        val audio = bestAudio(info)
        fun size(height: Int): String {
            val p = pick(info, height) ?: return ""
            val b = (p.first.itagItem?.contentLength ?: -1) + (p.second?.itagItem?.contentLength ?: 0)
            return if (b > 0) " · ${mb(b)}" else ""
        }
        return hs.map { Option("วิดีโอ ${it}p" + size(it), it, false) } +
            listOfNotNull(audio?.let { Option("เสียงอย่างเดียว (m4a)" + (it.itagItem?.contentLength?.takeIf { s -> s > 0 }?.let { s -> " · ${mb(s)}" } ?: ""), 0, true) })
    }

    fun emptyOptionsMessage(info: StreamInfo): String {
        val streams = info.videoStreams + info.videoOnlyStreams + info.audioStreams
        val hasProg = streams.any { prog(it) }
        val hasOther = streams.any { it.isUrl && it.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP }
        return DlLogic.emptyOptionsMessage(hasProg, hasOther)
    }

    /** Remux fragmented YouTube mp4/m4a into a regular file. Throws if no samples were written. */
    fun mux(inputs: List<File>, out: File) {
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val exs = inputs.map { f -> MediaExtractor().apply { setDataSource(f.path) } }
        var samples = 0
        try {
            val tracks = exs.map { ex ->
                val t = (0 until ex.trackCount).first { val m = ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME).orEmpty(); m.startsWith("video/") || m.startsWith("audio/") }
                ex.selectTrack(t)
                muxer.addTrack(ex.getTrackFormat(t))
            }
            muxer.start()
            val buf = ByteBuffer.allocateDirect(4 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            val ended = BooleanArray(exs.size)
            while (true) {
                var pickI = -1; var best = Long.MAX_VALUE
                exs.forEachIndexed { i, ex -> if (!ended[i]) { val t = ex.sampleTime; if (t < 0) ended[i] = true else if (t < best) { best = t; pickI = i } } }
                if (pickI < 0) break
                val ex = exs[pickI]
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) { ended[pickI] = true; continue }
                val key = (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                info.set(0, n, ex.sampleTime, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(tracks[pickI], buf, info)
                samples++
                ex.advance()
            }
            Log.d(DlLogic.LOG, "mux samples=$samples in=${inputs.joinToString { it.length().toString() }}")
            runCatching { muxer.stop() }
            if (samples == 0) throw IllegalStateException("รวมวิดีโอกับเสียงไม่สำเร็จ")
        } finally {
            exs.forEach { runCatching { it.release() } }
            runCatching { muxer.release() }
        }
    }

    /**
     * Write the final file from [inputs]. Audio-only keeps the .a.part as-is (no MediaMuxer).
     * Throws [IllegalStateException] "ไฟล์ไม่สมบูรณ์" without deleting the parts.
     */
    fun writeOutput(audioOnly: Boolean, inputs: List<File>, out: File, expected: Long): Long {
        out.delete()
        if (DlLogic.skipMux(audioOnly) && inputs.isNotEmpty()) {
            Log.d(DlLogic.LOG, "audio-only copy part=${inputs[0].length()} expected=$expected")
            inputs[0].copyTo(out, overwrite = true)
        } else {
            val muxOk = runCatching { mux(inputs, out) }.onFailure { Log.e(DlLogic.LOG, "mux failed", it) }.isSuccess
            if (!muxOk) {
                out.delete()
                if (inputs.size == 1) inputs[0].copyTo(out, overwrite = true)
                else throw IllegalStateException("รวมวิดีโอกับเสียงไม่สำเร็จ")
            }
        }
        var size = out.length()
        val part = inputs.maxByOrNull { it.length() }
        if (part != null && DlLogic.shouldCopyPart(size, part.length(), expected)) {
            Log.d(DlLogic.LOG, "completeness fallback part=${part.length()} out=$size expected=$expected")
            part.copyTo(out, overwrite = true)
            size = out.length()
        }
        Log.d(DlLogic.LOG, "output size=$size expected=$expected audioOnly=$audioOnly")
        if (!DlLogic.isComplete(size, expected)) {
            Log.e(DlLogic.LOG, "incomplete output size=$size expected=$expected")
            throw IllegalStateException("ไฟล์ไม่สมบูรณ์")
        }
        return size
    }

    fun markIncomplete(url: String) {
        all().filter { it.url == url && it.status == DONE }.forEach { d ->
            update(d.id, notify = false) { put("status", FAILED); put("error", "ไฟล์ไม่สมบูรณ์") }
        }
        bump()
    }

    fun resetAndStart(c: Context, id: Long) {
        val d = get(id) ?: return
        d.file?.let { DeviceSave.removeStored(c, it) }
        parts(c, id).forEach { it.delete() }
        update(id) { put("status", QUEUED); put("file", null as String?); put("error", null as String?); put("done_bytes", 0L); put("total_bytes", 0L) }
        DownloadService.send(c, DownloadService.ACTION_START, id)
        Toast.makeText(c, "เริ่มดาวน์โหลดใหม่แล้ว ดูได้ที่ แท็บคุณ > การดาวน์โหลด", Toast.LENGTH_SHORT).show()
    }

    fun redownloadUrl(c: Context, url: String, fallback: VideoItem? = null) {
        val d = all().firstOrNull { it.url == url && (it.status == DONE || it.status == FAILED) }
        if (d != null) resetAndStart(c, d.id)
        else if (fallback != null) start(c, fallback)
    }

    fun openLibrary(c: Context) {
        val i = Intent(c, MainActivity::class.java).putExtra("tab", "library").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (c !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(i)
    }

    fun askNotificationPermission(c: Context) {
        if (Build.VERSION.SDK_INT < 33) return
        val a = c as? Activity ?: return
        if (ContextCompat.checkSelfPermission(a, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
    }

    fun start(c: Context, v: VideoItem, known: StreamInfo? = null) {
        DlLogic.gateReason(v.kind, v.live, v.upcoming, v.members, v.paid)?.let {
            Toast.makeText(c, it, Toast.LENGTH_LONG).show(); return
        }
        askNotificationPermission(c)
        if (Prefs.saveToDevice && DeviceSave.needsLegacyWrite() && !DeviceSave.hasLegacyWrite(c)) {
            (c as? Activity)?.let { DeviceSave.requestLegacyWrite(it) }
        }
        val wait = if (known == null) AlertDialog.Builder(c).setMessage("กำลังโหลดตัวเลือกการดาวน์โหลด…").setCancelable(true).show() else null
        val launcher: CoroutineScope = (c as? androidx.lifecycle.LifecycleOwner)?.lifecycleScope ?: MainScope()
        launcher.launch {
            val info = known ?: runCatching { Repo.stream(v.url) }.getOrNull()
            if (wait != null) { if (!wait.isShowing) return@launch; wait.dismiss() }
            if (info == null) { Toast.makeText(c, "โหลดข้อมูลวิดีโอไม่ได้ ลองอีกครั้ง", Toast.LENGTH_SHORT).show(); return@launch }
            val opts = options(info)
            if (opts.isEmpty()) { Toast.makeText(c, emptyOptionsMessage(info), Toast.LENGTH_LONG).show(); return@launch }
            val item = v.copy(title = info.name.ifBlank { v.title }, channel = info.uploaderName ?: v.channel,
                thumb = v.thumb ?: info.thumbnails.pick(360), durationSec = if (info.duration > 0) info.duration else v.durationSec)
            val videos = opts.filter { !it.audio }
            val def = if (Prefs.dlAudioOnly) opts.indexOfFirst { it.audio }.takeIf { it >= 0 } ?: 0
                else (if (Prefs.dlQuality == 0) 0 else videos.indexOfFirst { it.height <= Prefs.dlQuality }.takeIf { it >= 0 } ?: (videos.size - 1).coerceAtLeast(0))
            fun go(o: Option) = queueOption(c, item, o)
            if (!Prefs.dlAsk) { go(opts[def]); return@launch }
            var choice = def
            AlertDialog.Builder(c).setTitle("ดาวน์โหลด")
                .setSingleChoiceItems(opts.map { it.label }.toTypedArray(), def) { _, w -> choice = w }
                .setPositiveButton("ดาวน์โหลด") { _, _ -> go(opts[choice]) }
                .setNegativeButton("ยกเลิก", null).show()
        }
    }

    private fun queueOption(c: Context, item: VideoItem, o: Option) {
        val hit = DlLogic.dup(item.url, o.audio, o.height, rows())
        when (hit.kind) {
            DlLogic.Dup.Done -> {
                AlertDialog.Builder(c).setMessage("ดาวน์โหลดวิดีโอนี้ไว้แล้ว")
                    .setPositiveButton("เล่นไฟล์ที่ดาวน์โหลดแล้ว") { _, _ -> get(hit.id)?.let { c.openDownloaded(it) } }
                    .setNeutralButton("ดาวน์โหลดอีกครั้ง") { _, _ -> resetAndStart(c, hit.id) }
                    .setNegativeButton("ยกเลิก", null).show()
            }
            DlLogic.Dup.Busy -> {
                AlertDialog.Builder(c).setMessage("กำลังดาวน์โหลดอยู่")
                    .setPositiveButton("ไปที่การดาวน์โหลด") { _, _ -> openLibrary(c) }
                    .setNegativeButton("ยกเลิก", null).show()
            }
            DlLogic.Dup.FailedSame -> resetAndStart(c, hit.id)
            DlLogic.Dup.None -> DlNetwork.check(c) { waitWifi ->
                val id = add(item, o.audio, o.height)
                if (waitWifi) {
                    setStatus(id, PAUSED, DlNetwork.WAIT)
                    Toast.makeText(c, "จะดาวน์โหลดเมื่อเปิดแอปตอนมี Wi-Fi", Toast.LENGTH_LONG).show()
                } else {
                    DlNetwork.allowOnce(id)
                    DownloadService.send(c, DownloadService.ACTION_START, id)
                    Toast.makeText(c, "เริ่มดาวน์โหลดแล้ว ดูได้ที่ แท็บคุณ > การดาวน์โหลด", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
