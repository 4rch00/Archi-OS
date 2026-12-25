package com.nuvio.tv.ui.screens.ambient

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.data.local.AmbientModeDataStore
import com.nuvio.tv.domain.model.AmbientModeSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

// Schedule relative to the last interaction, including when the host resumes mid-countdown.
internal fun ambientPreloadDelay(remainingMs: Long): Long = (remainingMs - 20_000L).coerceAtLeast(0L)
private const val REFRESH_INTERVAL_MS = 30L * 60_000L

@HiltViewModel
class AmbientModeViewModel @Inject constructor(
    dataStore: AmbientModeDataStore,
    private val loader: AmbientSlideLoader
) : ViewModel() {

    val settings: StateFlow<AmbientModeSettings> = dataStore.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AmbientModeSettings())

    private val _slides = MutableStateFlow<List<AmbientSlide>>(emptyList())
    val slides: StateFlow<List<AmbientSlide>> = _slides.asStateFlow()

    private var loadJob: Job? = null
    private var loadingKeys: List<String>? = null
    private var loadedKeys: List<String>? = null
    private var loadedAt = 0L

    fun preload() {
        val current = settings.value
        if (!current.enabled) return
        if (current.catalogKeys != loadedKeys || _slides.value.isEmpty() ||
            SystemClock.elapsedRealtime() - loadedAt > REFRESH_INTERVAL_MS) refresh(current.catalogKeys)
    }

    fun cancelLoad() {
        loadJob?.cancel()
        loadJob = null
        if (loadedKeys == null) _slides.value = emptyList()
        loadingKeys = null
    }

    fun onShown() {
        val keys = settings.value.catalogKeys
        val stale = SystemClock.elapsedRealtime() - loadedAt > REFRESH_INTERVAL_MS
        if (keys != loadedKeys || stale || _slides.value.isEmpty()) {
            refresh(keys)
        } else {
            _slides.value = _slides.value.shuffled()
        }
    }

    private fun refresh(keys: List<String>) {
        if (loadJob?.isActive == true && loadingKeys == keys) return
        loadJob?.cancel()
        if (loadingKeys != keys && loadedKeys != keys) {
            _slides.value = emptyList()
            loadedKeys = null
        }
        loadingKeys = keys
        loadJob = viewModelScope.launch {
            val slides = try {
                loader.load(keys) { preview ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        if (keys != loadedKeys || _slides.value.isEmpty()) _slides.value = preview
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (slides.isNotEmpty()) {
                _slides.value = slides
                loadedKeys = keys
                loadedAt = SystemClock.elapsedRealtime()
            }
        }
    }
}
