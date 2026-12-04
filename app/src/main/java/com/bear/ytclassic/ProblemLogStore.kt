package com.bear.ytclassic

import java.io.File

/** File-backed problem log, newest last on disk; capped at [ProblemLogFormat.CAP] entries. Thread-safe. */
class ProblemLogStore(private val file: File, private val cap: Int = ProblemLogFormat.CAP) {
    private var lines = -1

    @Synchronized
    fun add(e: ProblemLogFormat.Entry) {
        runCatching {
            file.parentFile?.mkdirs()
            if (lines < 0) lines = if (file.exists()) file.useLines { s -> s.count() } else 0
            file.appendText(ProblemLogFormat.encode(e) + "\n")
            lines++
            if (ProblemLogFormat.needsRotate(lines, cap)) {
                val kept = ProblemLogFormat.trim(file.readLines().filter { it.isNotBlank() }, cap)
                file.writeText(if (kept.isEmpty()) "" else kept.joinToString("\n", postfix = "\n"))
                lines = kept.size
            }
        }
    }

    /** Newest first. */
    @Synchronized
    fun entries(): List<ProblemLogFormat.Entry> {
        if (!file.exists()) return emptyList()
        val all = runCatching { file.readLines() }.getOrDefault(emptyList())
        return ProblemLogFormat.trim(all.filter { it.isNotBlank() }, cap).mapNotNull { ProblemLogFormat.decode(it) }.asReversed()
    }

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
        lines = 0
    }
}
