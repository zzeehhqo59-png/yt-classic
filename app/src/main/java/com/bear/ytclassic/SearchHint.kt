package com.bear.ytclassic

import org.schabi.newpipe.extractor.search.SearchExtractor

/** 6.3.9 "คุณหมายถึง…": YouTube's spelling suggestion for a search (extractor SearchExtractor). */
object SearchHint {
    /** [corrected] = YouTube already shows results for [suggestion]; otherwise it only suggests it. */
    data class Hint(val suggestion: String, val corrected: Boolean)

    /** Reads the hint of a search page that was already fetched (null when none / not a search). */
    suspend fun read(p: Pager): Hint? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val ex = (p as? ListPager)?.extractor as? SearchExtractor ?: return@withContext null
        val s = runCatching { ex.searchSuggestion }.getOrNull()
        of(s, runCatching { ex.isCorrectedSearch }.getOrDefault(false))
    }

    fun of(suggestion: String?, corrected: Boolean): Hint? =
        suggestion?.trim()?.takeIf { it.isNotEmpty() }?.let { Hint(it, corrected) }

    /** (text before the bold suggestion, text after), or null when nothing should be shown. */
    fun line(query: String, h: Hint?): Pair<String, String>? {
        if (h == null || h.suggestion.equals(query.trim(), ignoreCase = true)) return null
        return if (h.corrected) "แสดงผลของ " to "" else "คุณหมายถึง " to " หรือไม่"
    }
}
