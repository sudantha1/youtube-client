package com.mytube.app.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mytube.app.data.innertube.InnerTubeClient
import com.mytube.app.data.innertube.VideoItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class FeedUiState(
    val videos: List<VideoItem> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val activeQuery: String? = null
)

class MainViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState.asStateFlow()

    private var fetchJob: Job? = null

    init {
        loadHomeFeed()
    }

    fun loadHomeFeed() {
        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, activeQuery = null) }
            runCatching { InnerTubeClient.getHomeFeed() }
                .onSuccess { list ->
                    _uiState.update { it.copy(videos = list, isLoading = false, error = null) }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "Failed to load Home feed"
                        )
                    }
                }
        }
    }

    fun search(query: String) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            loadHomeFeed()
            return
        }
        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, activeQuery = cleanQuery) }
            runCatching { InnerTubeClient.search(cleanQuery) }
                .onSuccess { list ->
                    _uiState.update { it.copy(videos = list, isLoading = false, error = null) }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "Search failed"
                        )
                    }
                }
        }
    }

    fun refresh() {
        val currentQuery = _uiState.value.activeQuery
        if (currentQuery != null) search(currentQuery) else loadHomeFeed()
    }
}
