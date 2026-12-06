package com.bear.ytclassic

/** Pure rule for a shared link's start time (6.3.9). */
object SharedStart {
    /** [wanted] ms when it is usable (not live, inside the video); null = use the normal resume point. */
    fun pick(wanted: Long?, live: Boolean, durationMs: Long): Long? = when {
        wanted == null || wanted <= 0 || live -> null
        durationMs > 0 && wanted >= durationMs -> null
        else -> wanted
    }
}
