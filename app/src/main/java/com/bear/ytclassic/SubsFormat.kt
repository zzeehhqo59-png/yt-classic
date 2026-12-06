package com.bear.ytclassic

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Subscription file formats: NewPipe JSON export (read + write) and YouTube Takeout subscriptions.csv (read). */
object SubsFormat {
    private const val YOUTUBE_SERVICE_ID = 0

    fun exportFileName(date: LocalDate): String = "yt-classic-subscriptions-${date.format(DateTimeFormatter.BASIC_ISO_DATE)}.json"

    fun toNewPipeJson(channels: List<Channel>): String {
        val arr = JSONArray()
        channels.forEach { ch ->
            arr.put(JSONObject().put("service_id", YOUTUBE_SERVICE_ID).put("url", ch.url).put("name", ch.name))
        }
        return JSONObject().put("app", "YT Classic").put("subscriptions", arr).toString(2)
    }

    private val CHANNEL_ID = Regex("UC[A-Za-z0-9_-]{22}")
    const val MAX_ENTRY_BYTES = 5L * 1024 * 1024
    const val MAX_ZIP_BYTES = 30L * 1024 * 1024
    const val MAX_ENTRIES = 5000

    fun isZip(b: ByteArray) = b.size >= 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte()

    /** 6.3.9: a file as picked: a whole Takeout .zip (any language folder names), a .csv or a NewPipe .json. */
    fun parseBytes(bytes: ByteArray): List<Channel> =
        if (isZip(bytes)) parseZip(bytes) else parse(bytes.toString(Charsets.UTF_8))

    /** Reads every small .csv / .json inside (subscriptions file names are translated in Takeout); unrelated files give no channels. */
    fun parseZip(bytes: ByteArray): List<Channel> {
        val out = LinkedHashMap<String, Channel>()
        var total = 0L; var entries = 0
        java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (++entries > MAX_ENTRIES) break
                val name = e.name.lowercase()
                if (e.isDirectory || !(name.endsWith(".csv") || name.endsWith(".json"))) continue
                if (e.size > MAX_ENTRY_BYTES) continue
                val buf = java.io.ByteArrayOutputStream(); val b = ByteArray(16 * 1024); var n = 0L; var tooBig = false
                while (true) {
                    val r = z.read(b); if (r < 0) break
                    n += r; total += r
                    if (n > MAX_ENTRY_BYTES || total > MAX_ZIP_BYTES) { tooBig = true; break }
                    buf.write(b, 0, r)
                }
                if (total > MAX_ZIP_BYTES) break
                if (tooBig) continue
                val list = runCatching { parse(buf.toString("UTF-8"), strict = true) }.getOrDefault(emptyList())
                list.forEach { out.putIfAbsent(it.url, it) }
            }
        }
        return out.values.toList()
    }

    /** [strict]: inside a Takeout .zip only real channel ids (UC + 22) count, so other CSVs there add nothing. */
    fun parse(raw: String, strict: Boolean = false): List<Channel> {
        val text = raw.removePrefix("\uFEFF")
        return if (text.trimStart().startsWith("{")) parseNewPipe(text) else parseTakeoutCsv(text, strict)
    }

    private fun parseNewPipe(text: String): List<Channel> {
        val arr = JSONObject(text).getJSONArray("subscriptions")
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            if (o.optInt("service_id", YOUTUBE_SERVICE_ID) != YOUTUBE_SERVICE_ID) return@mapNotNull null
            val url = o.optString("url"); if (url.isBlank()) null else Channel(url, o.optString("name"), null)
        }
    }

    private fun parseTakeoutCsv(text: String, strict: Boolean): List<Channel> {
        val rows = text.lines().filter { it.isNotBlank() }.map { csvRow(it) }
        return rows.mapNotNull { r ->
            val id = r.getOrNull(0)?.trim().orEmpty()
            if (if (strict) !CHANNEL_ID.matches(id) else !id.startsWith("UC")) return@mapNotNull null   // skips the header row (any language)
            val url = r.getOrNull(1)?.trim()?.takeIf { it.startsWith("http") } ?: "https://www.youtube.com/channel/$id"
            Channel(url, r.getOrNull(2)?.trim().orEmpty(), null)
        }
    }

    private fun csvRow(line: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                q && ch == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == ',' && !q -> { out.add(sb.toString()); sb.clear() }
                else -> sb.append(ch)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }
}
