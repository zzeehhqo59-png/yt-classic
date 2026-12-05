package com.bear.ytclassic

/** Settings > ข่าว switches (6.3.8), all on by default. */
object NewsPrefs {
    private fun get(k: String) = runCatching { Prefs.p.getBoolean(k, true) }.getOrDefault(true)
    private fun put(k: String, v: Boolean) { Prefs.p.edit().putBoolean(k, v).apply(); Recommender.invalidate() }

    var oldHome: Boolean get() = get("news_old_home"); set(v) = put("news_old_home", v)
    var demoteAmateur: Boolean get() = get("news_demote_amateur"); set(v) = put("news_demote_amateur", v)
    var search: Boolean get() = get("news_search"); set(v) = put("news_search", v)
    var badge: Boolean get() = get("news_badge"); set(v) = put("news_badge", v)
    var autoplay: Boolean get() = get("news_autoplay"); set(v) = put("news_autoplay", v)
    var shorts: Boolean get() = get("news_shorts"); set(v) = put("news_shorts", v)
    var signals: Boolean get() = get("news_signals"); set(v) = put("news_signals", v)
    var audioButton: Boolean get() = get("news_audio_button"); set(v) = put("news_audio_button", v)
    var noResume: Boolean get() = get("news_no_resume"); set(v) = put("news_no_resume", v)
}
