package com.bear.ytclassic

/** Pure download rules (completeness, duplicates, FAB, error text) so they can be unit-tested. */
object DlLogic {
    const val MIN_DONE_BYTES = 64L * 1024
    const val LOG = "YtcDl"

    data class Row(
        val id: Long,
        val url: String,
        val audioOnly: Boolean,
        val height: Int,
        val status: Int,
        val total: Long,
    )

    enum class Dup { None, Done, Busy, FailedSame }

    data class DupHit(val kind: Dup, val id: Long = -1)

    fun isTiny(bytes: Long) = bytes < MIN_DONE_BYTES

    /** A finished output is usable only if it has real payload and is not far smaller than the expected length. */
    fun isComplete(outBytes: Long, expectedBytes: Long): Boolean {
        if (outBytes <= 0L || isTiny(outBytes)) return false
        if (expectedBytes > 0L && outBytes < expectedBytes / 10) return false
        return true
    }

    fun shouldCopyPart(outBytes: Long, partBytes: Long, expectedBytes: Long): Boolean =
        !isComplete(outBytes, expectedBytes) && partBytes > outBytes && partBytes > 0L

    fun skipMux(audioOnly: Boolean) = audioOnly

    fun shouldShowFab(upcomingCount: Int, sessionTitle: String?): Boolean =
        upcomingCount > 0 || !sessionTitle.isNullOrBlank()

    fun isTinyDone(status: Int, total: Long) = status == 3 /* DONE */ && isTiny(total)

    fun needsRedownload(status: Int, total: Long, error: String?): Boolean =
        isTinyDone(status, total) || (status == 4 && (error?.contains("ไฟล์ไม่สมบูรณ์") == true || isTiny(total)))

    /** 6.3.9 height cap: highest of [heights] at or below [cap] (0 = highest), else the lowest one; null if none. */
    fun capHeight(heights: List<Int>, cap: Int): Int? {
        val hs = heights.filter { it > 0 }.distinct()
        if (hs.isEmpty()) return null
        return if (cap <= 0) hs.max() else hs.filter { it <= cap }.maxOrNull() ?: hs.min()
    }

    fun gateReason(kind: Int, live: Boolean, upcoming: Boolean, members: Boolean, paid: Boolean): String? = when {
        kind != 0 -> "ดาวน์โหลดได้เฉพาะวิดีโอทั่วไป (ไม่รวมไลฟ์สด)"
        live -> "ดาวน์โหลดได้เฉพาะวิดีโอทั่วไป (ไม่รวมไลฟ์สด)"
        upcoming -> "ดาวน์โหลดไม่ได้ วิดีโอนี้ยังไม่เผยแพร่"
        members -> "ดาวน์โหลดไม่ได้ วิดีโอนี้เฉพาะสมาชิกช่อง"
        paid -> "ดาวน์โหลดไม่ได้ วิดีโอนี้ต้องซื้อ"
        else -> null
    }

    fun emptyOptionsMessage(hasProgressive: Boolean, hasDashOrHls: Boolean): String =
        if (!hasProgressive && hasDashOrHls) "วิดีโอนี้มีแต่สตรีมแบบ DASH/HLS ยังดาวน์โหลดไม่ได้"
        else "วิดีโอนี้ดาวน์โหลดไม่ได้"

    fun dup(url: String, audioOnly: Boolean, height: Int, rows: List<Row>): DupHit {
        val same = rows.filter { it.url == url && it.audioOnly == audioOnly && it.height == height }
        same.firstOrNull { it.status == 3 && !isTiny(it.total) }?.let { return DupHit(Dup.Done, it.id) }
        same.firstOrNull { it.status in setOf(0, 1, 2, 5) }?.let { return DupHit(Dup.Busy, it.id) }
        same.firstOrNull { it.status == 4 || isTinyDone(it.status, it.total) }?.let { return DupHit(Dup.FailedSame, it.id) }
        return DupHit(Dup.None)
    }

    fun badge(status: Int, total: Long): String? = when (status) {
        3 -> if (isTiny(total)) null else "ดาวน์โหลดแล้ว"
        0, 1, 5 -> "กำลังดาวน์โหลด"
        2 -> "หยุดดาวน์โหลด"
        else -> null
    }

    fun failMessage(e: Throwable): String {
        val m = e.message?.trim().orEmpty()
        if (m.any { it in '\u0E00'..'\u0E7F' }) return m
        return when (e) {
            is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException,
            is java.net.NoRouteToHostException, is java.net.SocketException -> "การเชื่อมต่อขัดข้อง"
            else -> when {
                m.contains("no length", ignoreCase = true) -> "ไม่พบขนาดไฟล์"
                m.isNotBlank() && ' ' !in m && m.length < 80 && !m.contains("Exception") && !m.contains("error", true) -> m
                else -> "ดาวน์โหลดไม่สำเร็จ"
            }
        }
    }
}
