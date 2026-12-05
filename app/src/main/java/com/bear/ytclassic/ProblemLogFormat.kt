package com.bear.ytclassic

import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Pure rules for the local problem log (บันทึกปัญหา): line format, cap, copy text. No Android types. */
object ProblemLogFormat {
    const val CAP = 200
    const val MAX_MESSAGE = 4_000
    const val MAX_CRASH = 12_000
    const val KIND_CRASH = "crash"
    const val KIND_LOAD = "load"
    const val KIND_PLAY = "play"
    const val KIND_DOWNLOAD = "download"
    const val KIND_INFO = "info"

    data class Entry(val timeMs: Long, val kind: String, val message: String)

    fun kindLabel(kind: String): String = when (kind) {
        KIND_CRASH -> "แอปหยุดทำงาน (แครช)"
        KIND_LOAD -> "โหลดไม่สำเร็จ"
        KIND_PLAY -> "เล่นไม่สำเร็จ"
        KIND_DOWNLOAD -> "ดาวน์โหลดไม่สำเร็จ"
        KIND_INFO -> "ข้อมูล"
        else -> kind
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

    private fun unesc(s: String): String {
        val b = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t'); else -> b.append(s[i + 1])
                }
                i += 2
            } else { b.append(c); i++ }
        }
        return b.toString()
    }

    fun limit(kind: String, message: String): String {
        val max = if (kind == KIND_CRASH) MAX_CRASH else MAX_MESSAGE
        return if (message.length <= max) message else message.take(max) + "\n…"
    }

    /** One entry per line: time<TAB>kind<TAB>message (escaped). */
    fun encode(e: Entry): String = "${e.timeMs}\t${esc(e.kind)}\t${esc(limit(e.kind, e.message))}"

    fun decode(line: String): Entry? {
        val parts = line.split('\t', limit = 3)
        if (parts.size < 3) return null
        val t = parts[0].toLongOrNull() ?: return null
        return Entry(t, unesc(parts[1]), unesc(parts[2]))
    }

    /** Keep only the newest [cap] lines (the file is rewritten when it grows past this). */
    fun trim(lines: List<String>, cap: Int = CAP): List<String> = if (lines.size <= cap) lines else lines.takeLast(cap)

    /** Rewrite the file once it holds this many lines, so appends stay cheap. */
    fun needsRotate(lineCount: Int, cap: Int = CAP): Boolean = lineCount > cap + cap / 4

    /** Short description of a failure: where, exception chain, top frames. */
    fun describe(where: String, e: Throwable?, detail: String? = null, frames: Int = 8): String = buildString {
        append(where)
        if (!detail.isNullOrBlank()) append("\n").append(detail)
        var cur = e
        var depth = 0
        while (cur != null && depth < 4) {
            append(if (depth == 0) "\n" else "\nสาเหตุ: ")
            append(cur.javaClass.name)
            cur.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it.take(500)) }
            if (depth == 0) cur.stackTrace.take(frames).forEach { append("\n  at ").append(it) }
            cur = cur.cause.takeIf { it !== cur }
            depth++
        }
    }

    fun stackText(e: Throwable): String = StringWriter().also { e.printStackTrace(PrintWriter(it)) }.toString()

    private val timeFmt = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss", Locale.US)

    fun formatTime(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        timeFmt.format(Instant.ofEpochMilli(ms).atZone(zone))

    /** Text placed on the clipboard by คัดลอก: device header, then every entry (newest first). */
    fun copyText(
        entries: List<Entry>, appVersion: String, androidRelease: String, sdk: Int, device: String,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        append("YT Classic บันทึกปัญหา\n")
        append("แอป: ").append(appVersion).append('\n')
        append("Android: ").append(androidRelease).append(" (API ").append(sdk).append(")\n")
        append("เครื่อง: ").append(device).append('\n')
        append("จำนวน: ").append(entries.size).append(" รายการ\n")
        entries.forEach { e ->
            append("\n[").append(formatTime(e.timeMs, zone)).append("] ").append(kindLabel(e.kind)).append('\n')
            append(e.message).append('\n')
        }
    }
}
