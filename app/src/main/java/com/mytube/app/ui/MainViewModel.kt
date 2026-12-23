package com.mytube.app.ui

import android.app.Application
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mytube.app.data.auth.AuthSession
import com.mytube.app.data.auth.AuthStore
import com.mytube.app.data.innertube.InnerTubeClient
import com.mytube.app.data.innertube.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class FeedTab(val label: String) {
    HOME("Home"),
    SUBSCRIPTIONS("Subscriptions"),
    HISTORY("History")
}

@Immutable
data class FeedUiState(
    val videos: List<VideoItem> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val activeQuery: String? = null,
    val activeTab: FeedTab = FeedTab.HOME,
    val authSession: AuthSession = AuthSession()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val authStore = AuthStore(application)
    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState.asStateFlow()

    private var fetchJob: Job? = null

    init {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { authStore.load() }
            InnerTubeClient.setAuthSession(saved)
            _uiState.update { it.copy(authSession = saved) }
            loadTab(FeedTab.HOME)

            if (saved.isLoggedIn && saved.accountName.isBlank()) {
                refreshAccountProfile(saved)
            }
        }
    }

    fun onLoginCompleted(rawSession: AuthSession) {
        viewModelScope.launch {
            InnerTubeClient.setAuthSession(rawSession)
            withContext(Dispatchers.IO) { authStore.save(rawSession) }
            _uiState.update { it.copy(authSession = rawSession) }

            loadTab(_uiState.value.activeTab)
            refreshAccountProfile(rawSession)
        }
    }

    private fun refreshAccountProfile(baseSession: AuthSession) {
        viewModelScope.launch {
            val profile = runCatching { InnerTubeClient.getAccountProfile() }.getOrNull() ?: return@launch
            val updated = baseSession.copy(
                accountName = profile.name,
                accountHandle = profile.handle,
                avatarUrl = profile.avatarUrl
            )
            InnerTubeClient.setAuthSession(updated)
            withContext(Dispatchers.IO) { authStore.save(updated) }
            _uiState.update { it.copy(authSession = updated) }
        }
    }

    fun logout() {
        CookieManager.getInstance().apply {
            removeAllCookies(null)
            flush()
        }
        WebStorage.getInstance().deleteAllData()

        viewModelScope.launch {
            withContext(Dispatchers.IO) { authStore.clear() }
            val empty = AuthSession()
            InnerTubeClient.setAuthSession(empty)
            _uiState.update {
                it.copy(
                    authSession = empty,
                    activeTab = FeedTab.HOME,
                    activeQuery = null
                )
            }
            loadTab(FeedTab.HOME)
        }
    }

    fun selectTab(tab: FeedTab) {
        if (_uiState.value.activeTab == tab && _uiState.value.activeQuery == null) return
        loadTab(tab)
    }

    fun loadHomeFeed() {
        loadTab(FeedTab.HOME)
    }

    fun loadTab(tab: FeedTab) {
        fetchJob?.cancel()
        val isLoggedIn = _uiState.value.authSession.isLoggedIn

        if ((tab == FeedTab.SUBSCRIPTIONS || tab == FeedTab.HISTORY) && !isLoggedIn) {
            _uiState.update {
                it.copy(
                    activeTab = tab,
                    activeQuery = null,
                    videos = emptyList(),
                    isLoading = false,
                    error = null
                )
            }
            return
        }

        fetchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeTab = tab,
                    activeQuery = null,
                    isLoading = true,
                    error = null
                )
            }
            runCatching {
                when (tab) {
                    FeedTab.HOME -> InnerTubeClient.getHomeFeed()
                    FeedTab.SUBSCRIPTIONS -> InnerTubeClient.getSubscriptionsFeed()
                    FeedTab.HISTORY -> InnerTubeClient.getHistoryFeed()
                }
            }.onSuccess { list ->
                _uiState.update { it.copy(videos = list, isLoading = false, error = null) }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = e.message ?: "Failed to load ${tab.label}"
                    )
                }
            }
        }
    }

    fun search(query: String) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            loadTab(_uiState.value.activeTab)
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
        if (currentQuery != null) {
            search(currentQuery)
        } else {
            loadTab(_uiState.value.activeTab)
        }
    }
}
