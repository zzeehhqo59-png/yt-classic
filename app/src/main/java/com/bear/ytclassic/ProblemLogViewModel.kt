package com.bear.ytclassic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ProblemLogUi(val entries: List<ProblemLogFormat.Entry> = emptyList(), val loading: Boolean = true)

/** Loads / clears the local problem log off the main thread. */
class ProblemLogViewModel : ViewModel() {
    private val _ui = MutableStateFlow(ProblemLogUi())
    val ui: StateFlow<ProblemLogUi> = _ui

    fun load() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { ProblemLog.entries() }
            _ui.value = ProblemLogUi(list, loading = false)
        }
    }

    fun clear() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ProblemLog.clear() }
            _ui.value = ProblemLogUi(emptyList(), loading = false)
        }
    }

    fun copyText(appVersion: String, androidRelease: String, sdk: Int, device: String): String =
        ProblemLogFormat.copyText(_ui.value.entries, appVersion, androidRelease, sdk, device)
}
