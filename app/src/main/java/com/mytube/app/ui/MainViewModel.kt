වpackage com.mytube.app.ui

import android.app.Application
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mytube.app.data.auth.AuthSession
import com.mytube.app.data.auth.AuthStore
import com.mytube.app.data.innertube.FeedChip
import com.mytube.app.data.innertube.FeedPage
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
    val chips: List<FeedChip> = emptyList(),
    val selectedChipTitle: String? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    val activeQuery: String? = null,
    val activeTab: FeedTab = FeedTab.HOME,
    val authSession: AuthSession = AuthSession(),
    val scrollToTopTrigger: Int = 0
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val authStore = AuthStore(application)
    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState.asStateFlow()

    private var fetchJob: Job? = null
    private var loadMoreJob: Job? = null

    private var continuationToken: String? = null
    private var isSearchContinuation: Boolean = false
    private var activeChip: FeedChip? = null

    // Refresh කළාම කලින් දැක්ක වීඩියෝ ආයේ උඩින්ම නොපෙන්වන්න මතක තියාගන්නා list එක
    private val seenHomeVideoIds = LinkedHashSet<String>()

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
            seenHomeVideoIds.clear()
            activeChip = null
            InnerTubeClient.setAuthSession(rawSession)
            withContext(Dispatchers.IO) { authStore.save(rawSession) }
            _uiState.update { it.copy(authSession = rawSession, chips = emptyList()) }

            loadTab(_uiState.value.activeTab)
            refreshAccountProfile(rawSession)
        }
    }

    private fun refreshAccountProfile(baseSession: AuthSession) {
        viewModelScope.launch {
            val profile = runCatching { InnerTubeClient.getAccountProfile() }.getOrNull()
                ?: return@launch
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
            seenHomeVideoIds.clear()
            activeChip = null
            continuationToken = null
            InnerTubeClient.setAuthSession(empty)
            _uiState.update {
                it.copy(
                    authSession = empty,
                    activeTab = FeedTab.HOME,
                    activeQuery = null,
                    chips = emptyList(),
                    selectedChipTitle = null
                )
            }
            loadTab(FeedTab.HOME)
        }
    }

    fun selectTab(tab: FeedTab) {
        if (_uiState.value.activeTab == tab && _uiState.value.activeQuery == null) return
        loadTab(tab)
    }

    fun selectChip(chip: FeedChip) {
        if (_uiState.value.selectedChipTitle == chip.title && _uiState.value.activeQuery == null) {
            refresh()
            return
        }
        val isAllChip = chip.token == null && chip.params == null
        activeChip = if (isAllChip) null else chip
        _uiState.update { it.copy(selectedChipTitle = chip.title, activeQuery = null) }
        loadHome(forceFresh = isAllChip, isPullRefresh = false)
    }

    fun loadTab(tab: FeedTab) {
        fetchJob?.cancel()
        loadMoreJob?.cancel()
        continuationToken = null
        isSearchContinuation = false

        val isLoggedIn = _uiState.value.authSession.isLoggedIn
        if ((tab == FeedTab.SUBSCRIPTIONS || tab == FeedTab.HISTORY) && !isLoggedIn) {
            _uiState.update {
                it.copy(
                    activeTab = tab,
                    activeQuery = null,
                    videos = emptyList(),
                    isLoading = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    hasMore = false,
                    error = null
                )
            }
            return
        }

        if (tab == FeedTab.HOME) {
            loadHome(forceFresh = false, isPullRefresh = false)
            return
        }

        fetchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeTab = tab,
                    activeQuery = null,
                    isLoading = true,
                    isRefreshing = false,
                    isLoadingMore = false,
                    hasMore = false,
                    error = null
                )
            }
            runCatching {
                when (tab) {
                    FeedTab.SUBSCRIPTIONS -> InnerTubeClient.getSubscriptionsPage()
                    FeedTab.HISTORY -> InnerTubeClient.getHistoryPage()
                    FeedTab.HOME -> InnerTubeClient.getHomeFeedPage(activeChip)
                }
            }.onSuccess { page ->
                continuationToken = page.continuationToken
                isSearchContinuation = false
                _uiState.update {
                    it.copy(
                        videos = page.videos,
                        isLoading = false,
                        isRefreshing = false,
                        hasMore = !page.continuationToken.isNullOrBlank(),
                        error = null,
                        scrollToTopTrigger = it.scrollToTopTrigger + 1
                    )
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        error = e.message ?: "Failed to load ${tab.label}"
                    )
                }
            }
        }
    }

    private fun loadHome(forceFresh: Boolean, isPullRefresh: Boolean) {
        fetchJob?.cancel()
        loadMoreJob?.cancel()

        fetchJob = viewModelScope.launch {
            val currentVideos = _uiState.value.videos
            if (forceFresh) {
                rememberSeenHomeVideos(currentVideos)
            }

            _uiState.update {
                it.copy(
                    activeTab = FeedTab.HOME,
                    activeQuery = null,
                    isLoading = !isPullRefresh,
                    isRefreshing = isPullRefresh,
                    isLoadingMore = false,
                    error = null
                )
            }

            runCatching {
                val firstPage = InnerTubeClient.getHomeFeedPage(activeChip)
                if (!forceFresh) {
                    rememberSeenHomeVideos(firstPage.videos)
                    firstPage
                } else {
                    collectFreshHomeBatch(firstPage)
                }
            }.onSuccess { page ->
                continuationToken = page.continuationToken
                isSearchContinuation = false
                _uiState.update { current ->
                    val updatedChips = if (page.chips.isNotEmpty()) page.chips else current.chips
                    val selectedTitle = current.selectedChipTitle
                        ?: updatedChips.firstOrNull { it.isSelected }?.title
                        ?: updatedChips.firstOrNull()?.title

                    current.copy(
                        videos = page.videos,
                        chips = updatedChips,
                        selectedChipTitle = selectedTitle,
                        isLoading = false,
                        isRefreshing = false,
                        hasMore = !page.continuationToken.isNullOrBlank(),
                        error = null,
                        scrollToTopTrigger = current.scrollToTopTrigger + 1
                    )
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        error = e.message ?: "Failed to load Home feed"
                    )
                }
            }
        }
    }

    /**
     * YouTube Page-1 cache එකේ එකම වීඩියෝ ආයේ ආවොත්, ඒවා skip කරලා
     * continuation token හරහා ඊළඟ pages වලින් brand-new වීඩියෝ අරන් එනවා.
     */
    private suspend fun collectFreshHomeBatch(firstPage: FeedPage): FeedPage {
        val fresh = ArrayList<VideoItem>(24)
        val batchIds = HashSet<String>(32)

        fun collectUnseen(list: List<VideoItem>) {
            for (video in list) {
                if (!seenHomeVideoIds.contains(video.videoId) && batchIds.add(video.videoId)) {
                    fresh.add(video)
                }
            }
        }

        collectUnseen(firstPage.videos)
        var nextToken = firstPage.continuationToken
        var hops = 0

        while (fresh.size < 12 && !nextToken.isNullOrBlank() && hops < 4) {
            val nextPage = runCatching { InnerTubeClient.continueBrowse(nextToken!!) }.getOrNull()
                ?: break
            collectUnseen(nextPage.videos)
            nextToken = nextPage.continuationToken
            hops++
        }

        if (fresh.isEmpty()) {
            // Seen history එක පිරිලා නම් reset කරලා fresh list එක පෙන්නනවා
            seenHomeVideoIds.clear()
            rememberSeenHomeVideos(firstPage.videos)
            return firstPage
        }

        rememberSeenHomeVideos(fresh)
        return FeedPage(
            videos = fresh,
            continuationToken = nextToken,
            chips = firstPage.chips
        )
    }

    private fun rememberSeenHomeVideos(videos: List<VideoItem>) {
        for (v in videos) {
            seenHomeVideoIds.add(v.videoId)
        }
        // Memory අඩුවෙන් තියාගන්න උපරිම 250ක් විතරක් මතක තියාගැනීම
        while (seenHomeVideoIds.size > 250) {
            val first = seenHomeVideoIds.firstOrNull() ?: break
            seenHomeVideoIds.remove(first)
        }
    }

    fun search(query: String) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            loadTab(_uiState.value.activeTab)
            return
        }
        fetchJob?.cancel()
        loadMoreJob?.cancel()
        continuationToken = null

        fetchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    isRefreshing = false,
                    isLoadingMore = false,
                    hasMore = false,
                    error = null,
                    activeQuery = cleanQuery
                )
            }
            runCatching { InnerTubeClient.searchPage(cleanQuery) }
                .onSuccess { page ->
                    continuationToken = page.continuationToken
                    isSearchContinuation = true
                    _uiState.update {
                        it.copy(
                            videos = page.videos,
                            isLoading = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            error = null,
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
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
        val state = _uiState.value
        val currentQuery = state.activeQuery
        when {
            currentQuery != null -> search(currentQuery)
            state.activeTab == FeedTab.HOME -> {
                val hasContent = state.videos.isNotEmpty()
                loadHome(forceFresh = true, isPullRefresh = hasContent)
            }
            else -> loadTab(state.activeTab)
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isLoading || state.isRefreshing || state.isLoadingMore) return
        val startToken = continuationToken ?: return

        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }

            val existingIds = HashSet<String>(_uiState.value.videos.size + 32)
            _uiState.value.videos.forEach { existingIds.add(it.videoId) }

            val newlyAdded = ArrayList<VideoItem>(24)
            var currentToken: String? = startToken
            var hops = 0

            val result = runCatching {
                while (newlyAdded.isEmpty() && !currentToken.isNullOrBlank() && hops < 3) {
                    val page = if (isSearchContinuation) {
                        InnerTubeClient.continueSearch(currentToken!!)
                    } else {
                        InnerTubeClient.continueBrowse(currentToken!!)
                    }
                    for (video in page.videos) {
                        if (existingIds.add(video.videoId)) {
                            newlyAdded.add(video)
                        }
                    }
                    currentToken = page.continuationToken
                    hops++
                }
            }

            result.onSuccess {
                continuationToken = currentToken
                if (_uiState.value.activeTab == FeedTab.HOME && _uiState.value.activeQuery == null) {
                    rememberSeenHomeVideos(newlyAdded)
                }
                _uiState.update { current ->
                    current.copy(
                        videos = if (newlyAdded.isNotEmpty()) current.videos + newlyAdded else current.videos,
                        isLoadingMore = false,
                        hasMore = !currentToken.isNullOrBlank()
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
    }
}
