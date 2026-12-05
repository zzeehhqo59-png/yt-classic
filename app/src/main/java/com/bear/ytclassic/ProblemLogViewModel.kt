package com.bear.ytclassic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ProblemLogUi(
    val entries: List<ProblemLogFormat.Entry> = emptyList(),
    val rows: List<ProblemLogFormat.Row> = emptyList(),
    val loading: Boolean = true,
)

/** Loads / clears the local problem log off the main thread. */
class ProblemLogViewModel : ViewModel() {
    private val _ui = MutableStateFlow(ProblemLogUi())
    val ui: StateFlow<ProblemLogUi> = _ui

    fun load() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { ProblemLog.entries() }
            val last = runCatching { ProblemLog.lastCopiedMs() }.getOrDefault(0L)
            _ui.value = ProblemLogUi(list, ProblemLogFormat.rows(list, last, ProblemLog.appVersion), loading = false)
        }
    }

    fun clear() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ProblemLog.clear() }
            _ui.value = ProblemLogUi(emptyList(), emptyList(), loading = false)
        }
    }

    fun copyText(entries: List<ProblemLogFormat.Entry>, appVersion: String, androidRelease: String, sdk: Int, device: String): String =
        ProblemLogFormat.copyText(entries, appVersion, androidRelease, sdk, device)
}
