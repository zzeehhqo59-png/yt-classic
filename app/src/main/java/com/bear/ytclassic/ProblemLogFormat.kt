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

    data class Entry(val timeMs: Long, val kind: String, val message: String, val version: String = "")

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

    /** One entry per line: time<TAB>kind<TAB>message (escaped)[<TAB>version]. Old 3-field lines are legacy (version = ""). */
    fun encode(e: Entry): String =
        "${e.timeMs}\t${esc(e.kind)}\t${esc(limit(e.kind, e.message))}\t${esc(e.version)}"

    fun decode(line: String): Entry? {
        val parts = line.split('\t', limit = 4)
        if (parts.size < 3) return null
        val t = parts[0].toLongOrNull() ?: return null
        val ver = if (parts.size >= 4) unesc(parts[3]) else ""
        return Entry(t, unesc(parts[1]), unesc(parts[2]), ver)
    }

    const val LEGACY_TAG = "รุ่นเก่า"

    /** List / copy tag: current versionName as stored; blank or any other version is รุ่นเก่า. */
    fun versionTag(e: Entry, currentVersion: String): String =
        if (e.version.isNotEmpty() && e.version == currentVersion) e.version else LEGACY_TAG

    /** Eligible for "คัดลอกอันใหม่": recorded by this app version and newer than the last copy. */
    fun isNew(e: Entry, lastCopiedMs: Long, currentVersion: String): Boolean =
        e.version.isNotEmpty() && e.version == currentVersion && e.timeMs > lastCopiedMs

    fun selectNew(entries: List<Entry>, lastCopiedMs: Long, currentVersion: String): List<Entry> =
        entries.filter { isNew(it, lastCopiedMs, currentVersion) }

    sealed class Row {
        data class Item(val entry: Entry, val dimmed: Boolean, val versionLabel: String) : Row()
        object Divider : Row()
    }

    /**
     * Newest-first list: fresh entries, then a "คัดลอกไปแล้ว" divider (only if both sides are
     * non-empty), then already-copied / older / legacy entries (also newest-first).
     * [dividerAt] is the index of the divider in the result, or -1 if none.
     */
    fun rows(entries: List<Entry>, lastCopiedMs: Long, currentVersion: String): List<Row> {
        val fresh = ArrayList<Row>()
        val rest = ArrayList<Row>()
        for (e in entries) {
            val label = versionTag(e, currentVersion)
            if (isNew(e, lastCopiedMs, currentVersion)) fresh += Row.Item(e, false, label)
            else rest += Row.Item(e, true, label)
        }
        if (fresh.isEmpty()) return rest
        if (rest.isEmpty()) return fresh
        return fresh + Row.Divider + rest
    }

    fun dividerAt(rows: List<Row>): Int = rows.indexOfFirst { it is Row.Divider }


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

    /** Text placed on the clipboard: device header, then the entries actually copied (newest first). */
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
            append("\n[").append(formatTime(e.timeMs, zone)).append("] ").append(kindLabel(e.kind))
            append(" · ").append(e.version.ifBlank { LEGACY_TAG }).append('\n')
            append(e.message).append('\n')
        }
    }
}
