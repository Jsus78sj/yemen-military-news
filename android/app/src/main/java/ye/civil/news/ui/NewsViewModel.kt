package ye.civil.news.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import ye.civil.news.*
import ye.civil.news.data.*
import ye.civil.news.domain.*

class NewsViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as NewsApplication).repo
    val preferences = repo.prefs
    private val queryState = MutableStateFlow("")
    val query = queryState.asStateFlow()
    fun setQuery(value: String) { queryState.value = value }
    val latest = repo.stories().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val saved = repo.stories(saved = true).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val results = query.debounce(150).flatMapLatest { repo.stories(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val edition = repo.editions.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val regions = MutableStateFlow<List<Region>>(emptyList())
    data class Status(val syncing: Boolean = false, val error: String? = null, val version: AppVersion? = null, val digestBusy: Boolean = false)
    private val _status = MutableStateFlow(Status())
    val status = _status.asStateFlow()
    fun settings(change: (Preferences) -> Preferences) = repo.updateSettings(change)
    fun counts(edition: Edition?) = repo.counts(edition)
    fun bookmark(id: String) { viewModelScope.launch { repo.toggle(id) } }
    fun start() {
        refresh()
        if (regions.value.isEmpty()) viewModelScope.launch {
            regions.value = withContext(Dispatchers.IO) {
                getApplication<Application>().resources.openRawResource(R.raw.yemen_map).bufferedReader().use { repo.json.decodeFromString(it.readText()) }
            }
        }
        viewModelScope.launch {
            try { val version = repo.newerVersion(); _status.update { it.copy(version = version) } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }
    fun refresh() {
        if (_status.value.syncing) return
        _status.update { it.copy(syncing = true, error = null) }
        viewModelScope.launch {
            try {
                try { repo.initializeOffline() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { android.util.Log.w("NewsSync", "Bundled edition unavailable: ${e.javaClass.simpleName}") }
                repo.refresh()
                runCatching { updateNewsWidgets(getApplication<Application>()) }.onFailure { if (it is CancellationException) throw it }
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val detail = if (e is java.io.IOException && e.message?.matches(Regex("HTTP [0-9]{3}")) == true) e.message else e.javaClass.simpleName
                android.util.Log.w("NewsSync", "Network edition unavailable: $detail")
                _status.update { it.copy(error = "تعذر الاتصال بالمصدر. تظهر النسخة المحفوظة إن توفرت.") }
            }
            finally { _status.update { it.copy(syncing = false) } }
        }
    }
    fun error(message: String) { _status.update { it.copy(error = message) } }
    fun toggleDigest(enabled: Boolean) {
        if (_status.value.digestBusy) return
        _status.update { it.copy(digestBusy = true) }
        viewModelScope.launch {
            if (!enabled) settings { it.copy(digest = false) }
            try { setDigest(enabled); if (enabled) settings { it.copy(digest = true) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error("تعذر تحديث اشتراك الملخص. حاول مرة أخرى.") }
            finally { _status.update { it.copy(digestBusy = false) } }
        }
    }
}
