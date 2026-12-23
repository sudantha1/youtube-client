package com.mytube.app.ui

import android.app.Application
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mytube.app.data.auth.AuthSession
import com.mytube.app.data.auth.AuthStore
import com.mytube.app.data.innertube.ChannelSortMode
import com.mytube.app.data.innertube.CommunityPost
import com.mytube.app.data.innertube.FeedChip
import com.mytube.app.data.innertube.FeedPage
import com.mytube.app.data.innertube.HomeFeedEntry
import com.mytube.app.data.innertube.InnerTubeClient
import com.mytube.app.data.innertube.PlaylistItem
import com.mytube.app.data.innertube.SubscribedChannel
import com.mytube.app.data.innertube.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class BottomTab { HOME, SHORTS, YOU }

enum class TopPill(val label: String) {
    HOME("Home"),
    POSTS("Posts"),
    SUBS("Subs"),
    LIVE("Live"),
    MUSIC("Music"),
    MORE("More")
}

@Immutable
data class FeedUiState(
    val bottomTab: BottomTab = BottomTab.HOME,
    val topPill: TopPill = TopPill.HOME,
    val homeEntries: List<HomeFeedEntry> = emptyList(),
    val videos: List<VideoItem> = emptyList(),
    val shorts: List<VideoItem> = emptyList(),
    val posts: List<CommunityPost> = emptyList(),
    val channels: List<SubscribedChannel> = emptyList(),
    val allChannels: List<SubscribedChannel> = emptyList(),
    val playlists: List<PlaylistItem> = emptyList(),
    val chips: List<FeedChip> = emptyList(),
    val selectedChipTitle: String? = null,
    val showAllSubscriptions: Boolean = false,
    val sortMode: ChannelSortMode = ChannelSortMode.A_Z,
    val selectedPlaylist: PlaylistItem? = null,
    val initialShortId: String? = null,
    val activeQuery: String? = null,
    val isLoading: Boolean = true,
    val isShortsLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    val shortsError: String? = null,
    val authSession: AuthSession = AuthSession(),
    val scrollToTopTrigger: Int = 0
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val authStore = AuthStore(application)
    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState.asStateFlow()

    private var fetchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var shortsJob: Job? = null

    private var continuationToken: String? = null
    private var shortsContinuationToken: String? = null
    private var isSearchContinuation: Boolean = false
    private var activeChip: FeedChip? = null

    private val seenHomeVideoIds = LinkedHashSet<String>()
    private val seenHomeShortIds = LinkedHashSet<String>()

    init {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { authStore.load() }
            InnerTubeClient.setAuthSession(saved)
            _uiState.update { it.copy(authSession = saved) }
            loadHome(forceFresh = false, isPullRefresh = false)

            if (saved.isLoggedIn && saved.accountName.isBlank()) {
                refreshAccountProfile(saved)
            }
        }
    }

    fun onLoginCompleted(rawSession: AuthSession) {
        viewModelScope.launch {
            seenHomeVideoIds.clear()
            seenHomeShortIds.clear()
            activeChip = null
            InnerTubeClient.setAuthSession(rawSession)
            withContext(Dispatchers.IO) { authStore.save(rawSession) }
            _uiState.update {
                it.copy(
                    authSession = rawSession,
                    chips = emptyList(),
                    playlists = emptyList(),
                    allChannels = emptyList()
                )
            }
            refreshCurrentView()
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
            seenHomeShortIds.clear()
            activeChip = null
            continuationToken = null
            shortsContinuationToken = null
            InnerTubeClient.setAuthSession(empty)
            _uiState.update {
                FeedUiState(authSession = empty)
            }
            loadHome(forceFresh = false, isPullRefresh = false)
        }
    }

    fun selectBottomTab(tab: BottomTab) {
        _uiState.update {
            it.copy(
                bottomTab = tab,
                activeQuery = null,
                showAllSubscriptions = false,
                selectedPlaylist = null,
                initialShortId = if (tab != BottomTab.SHORTS) null else it.initialShortId
            )
        }
        when (tab) {
            BottomTab.HOME -> {
                if (_uiState.value.homeEntries.isEmpty() && _uiState.value.topPill == TopPill.HOME) {
                    loadHome(forceFresh = false, isPullRefresh = false)
                }
            }
            BottomTab.SHORTS -> {
                if (_uiState.value.shorts.isEmpty()) {
                    loadShorts()
                }
            }
            BottomTab.YOU -> loadLibrary()
        }
    }

    fun openShortInShortsTab(item: VideoItem) {
        _uiState.update { state ->
            val updatedShorts = if (state.shorts.any { it.videoId == item.videoId }) {
                state.shorts
            } else {
                listOf(item) + state.shorts
            }
            state.copy(
                bottomTab = BottomTab.SHORTS,
                shorts = updatedShorts,
                initialShortId = item.videoId,
                activeQuery = null
            )
        }
        if (_uiState.value.shorts.size < 4) {
            loadShorts()
        }
    }

    fun selectTopPill(pill: TopPill) {
        _uiState.update {
            it.copy(
                bottomTab = BottomTab.HOME,
                topPill = pill,
                activeQuery = null,
                showAllSubscriptions = false,
                selectedPlaylist = null
            )
        }
        when (pill) {
            TopPill.HOME -> loadHome(forceFresh = false, isPullRefresh = false)
            TopPill.POSTS -> loadPosts()
            TopPill.SUBS -> loadSubscriptions()
            TopPill.LIVE -> loadLive()
            TopPill.MUSIC -> loadMusic()
            TopPill.MORE -> {
                if (_uiState.value.homeEntries.isEmpty()) {
                    loadHome(forceFresh = false, isPullRefresh = false)
                }
            }
        }
    }

    fun selectChip(chip: FeedChip) {
        val isAllChip = chip.token == null && chip.params == null
        activeChip = if (isAllChip) null else chip
        _uiState.update {
            it.copy(
                selectedChipTitle = chip.title,
                activeQuery = null,
                bottomTab = BottomTab.HOME
            )
        }
        loadHome(forceFresh = isAllChip, isPullRefresh = false)
    }

    fun openAllSubscriptions() {
        _uiState.update { it.copy(showAllSubscriptions = true) }
        if (_uiState.value.allChannels.isEmpty()) {
            viewModelScope.launch {
                val list = runCatching { InnerTubeClient.getSubscribedChannels() }
                    .getOrDefault(emptyList())
                _uiState.update {
                    it.copy(allChannels = if (list.isNotEmpty()) list else it.channels)
                }
            }
        }
    }

    fun closeAllSubscriptions() {
        _uiState.update { it.copy(showAllSubscriptions = false) }
    }

    fun setSortMode(mode: ChannelSortMode) {
        _uiState.update { it.copy(sortMode = mode) }
    }

    fun openPlaylist(playlist: PlaylistItem) {
        fetchJob?.cancel()
        loadMoreJob?.cancel()
        continuationToken = null
        isSearchContinuation = false

        fetchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    selectedPlaylist = playlist,
                    isLoading = true,
                    error = null
                )
            }
            runCatching { InnerTubeClient.getPlaylistPage(playlist.playlistId) }
                .onSuccess { page ->
                    continuationToken = page.continuationToken
                    _uiState.update {
                        it.copy(
                            videos = page.videos,
                            isLoading = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "Failed to load playlist"
                        )
                    }
                }
        }
    }

    fun closePlaylist() {
        _uiState.update { it.copy(selectedPlaylist = null, error = null) }
    }

    fun loadHome(forceFresh: Boolean, isPullRefresh: Boolean) {
        fetchJob?.cancel()
        loadMoreJob?.cancel()

        fetchJob = viewModelScope.launch {
            if (forceFresh) {
                rememberSeen(_uiState.value.videos, seenHomeVideoIds)
                rememberSeen(_uiState.value.shorts, seenHomeShortIds)
            }
            _uiState.update {
                it.copy(
                    isLoading = !isPullRefresh,
                    isRefreshing = isPullRefresh,
                    isLoadingMore = false,
                    error = null
                )
            }

            runCatching {
                val firstPage = InnerTubeClient.getHomeFeedPage(activeChip)
                val basePage = if (!forceFresh) {
                    firstPage
                } else {
                    collectFreshHomeBatch(firstPage)
                }

                // Home feed එකේ Shorts නැත්නම් වෙනම fetch කරලා Home feed එකට mix කිරීම
                val shortsList = if (basePage.shorts.size >= 2) {
                    basePage.shorts
                } else {
                    val fetched = runCatching { InnerTubeClient.getShortsPage().shorts }
                        .getOrDefault(emptyList())
                    (basePage.shorts + fetched).distinctBy { it.videoId }
                }

                rememberSeen(basePage.videos, seenHomeVideoIds)
                rememberSeen(shortsList, seenHomeShortIds)
                basePage.copy(shorts = shortsList)
            }.onSuccess { page ->
                continuationToken = page.continuationToken
                isSearchContinuation = false
                val mixed = buildMixedHomeEntries(page.videos, page.shorts)
                _uiState.update { current ->
                    val updatedChips = if (page.chips.isNotEmpty()) page.chips else current.chips
                    val selectedTitle = current.selectedChipTitle
                        ?: updatedChips.firstOrNull { it.isSelected }?.title
                        ?: updatedChips.firstOrNull()?.title

                    current.copy(
                        videos = page.videos,
                        shorts = if (page.shorts.size >= current.shorts.size) page.shorts else current.shorts,
                        homeEntries = mixed,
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

    private suspend fun collectFreshHomeBatch(firstPage: FeedPage): FeedPage {
        val freshVideos = ArrayList<VideoItem>(24)
        val freshShorts = ArrayList<VideoItem>(16)
        val batchVIds = HashSet<String>(32)
        val batchSIds = HashSet<String>(24)

        fun collect(page: FeedPage) {
            for (v in page.videos) {
                if (!seenHomeVideoIds.contains(v.videoId) && batchVIds.add(v.videoId)) {
                    freshVideos.add(v)
                }
            }
            for (s in page.shorts) {
                if (!seenHomeShortIds.contains(s.videoId) && batchSIds.add(s.videoId)) {
                    freshShorts.add(s)
                }
            }
        }

        collect(firstPage)
        var nextToken = firstPage.continuationToken
        var hops = 0
        while (freshVideos.size < 10 && !nextToken.isNullOrBlank() && hops < 4) {
            val next = runCatching { InnerTubeClient.continueBrowse(nextToken!!) }.getOrNull() ?: break
            collect(next)
            nextToken = next.continuationToken
            hops++
        }

        if (freshVideos.isEmpty()) {
            seenHomeVideoIds.clear()
            return firstPage
        }

        return FeedPage(
            videos = freshVideos,
            shorts = freshShorts.ifEmpty { firstPage.shorts },
            continuationToken = nextToken,
            chips = firstPage.chips
        )
    }

    private fun buildMixedHomeEntries(
        videos: List<VideoItem>,
        shorts: List<VideoItem>
    ): List<HomeFeedEntry> {
        val entries = ArrayList<HomeFeedEntry>(videos.size + (shorts.size / 2) + 2)
        var shortIdx = 0

        fun addShortsPair() {
            if (shortIdx < shorts.size) {
                val left = shorts[shortIdx]
                val right = shorts.getOrNull(shortIdx + 1)
                shortIdx += 2
                entries.add(
                    HomeFeedEntry.ShortsPairEntry(
                        left = left,
                        right = right,
                        key = "sp_${left.videoId}_${right?.videoId ?: "x"}_$shortIdx"
                    )
                )
            }
        }

        // Screenshot 1 වගේම මුලින්ම 2-column Shorts pair එකක්
        addShortsPair()

        videos.forEachIndexed { index, video ->
            entries.add(HomeFeedEntry.VideoCardEntry(video = video, key = "v_${video.videoId}"))
            // සෑම වීඩියෝ 3කට පස්සෙම තැනින් තැන Shorts pair එකක්
            if ((index + 1) % 3 == 0) {
                addShortsPair()
            }
        }
        return entries
    }

    fun loadShorts() {
        shortsJob?.cancel()
        shortsJob = viewModelScope.launch {
            _uiState.update { it.copy(isShortsLoading = true, shortsError = null) }
            runCatching { InnerTubeClient.getShortsPage() }
                .onSuccess { page ->
                    shortsContinuationToken = page.continuationToken
                    _uiState.update { current ->
                        val merged = (current.shorts + page.shorts).distinctBy { it.videoId }
                        current.copy(
                            shorts = merged,
                            isShortsLoading = false,
                            shortsError = null
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isShortsLoading = false,
                            shortsError = e.message ?: "Failed to load Shorts"
                        )
                    }
                }
        }
    }

    fun loadMoreShorts() {
        val token = shortsContinuationToken ?: return
        if (shortsJob?.isActive == true) return
        shortsJob = viewModelScope.launch {
            runCatching { InnerTubeClient.continueBrowse(token) }
                .onSuccess { page ->
                    shortsContinuationToken = page.continuationToken
                    val extra = (page.shorts + page.videos.map { it.copy(isShort = true) })
                        .distinctBy { it.videoId }
                    if (extra.isNotEmpty()) {
                        _uiState.update { current ->
                            val merged = (current.shorts + extra).distinctBy { it.videoId }
                            current.copy(shorts = merged)
                        }
                    }
                }
        }
    }

    private fun loadPosts() {
        fetchJob?.cancel()
        loadMoreJob?.cancel()
        continuationToken = null
        isSearchContinuation = false

        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            runCatching { InnerTubeClient.getPostsPage() }
                .onSuccess { page ->
                    continuationToken = page.continuationToken
                    _uiState.update {
                        it.copy(
                            posts = page.posts,
                            isLoading = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "Failed to load Posts"
                        )
                    }
                }
        }
    }

    private fun loadSubscriptions() {
        if (!_uiState.value.authSession.isLoggedIn) {
            _uiState.update { it.copy(isLoading = false, error = null) }
            return
        }
        fetchJob?.cancel()
        loadMoreJob?.cancel()
        continuationToken = null
        isSearchContinuation = false

        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            runCatching { InnerTubeClient.getSubscriptionsPage() }
                .onSuccess { page ->
                    continuationToken = page.continuationToken
                    _uiState.update {
                        it.copy(
                            videos = page.videos,
                            posts = page.posts.ifEmpty { it.posts },
                            channels = page.channels.ifEmpty { it.channels },
                            isLoading = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "Failed to load Subscriptions"
                        )
                    }
                }
        }
    }

    private fun loadLive() {
        fetchJob?.cancel()
        loadMoreJob?.cancel()
        continuationToken = null
        isSearchContinuation = true

        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            runCatching { InnerTubeClient.getLivePage() }
                .onSuccess { page ->
                    continuationToken = page.continuationToken
                    _uiState.update {
                        it.copy(
                            videos = page.videos,
                            isLoading = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "Failed to load Live streams"
                        )
                    }
                }
        }
    }

    private fun loadMusic() {
        fetchJob?.cancel()
        loadMoreJob?.cancel()
        continuationToken = null
        isSearchContinuation = true

        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            runCatching { InnerTubeClient.getMusicPage(_uiState.value.chips) }
                .onSuccess { page ->
                    continuationToken = page.continuationToken
                    _uiState.update {
                        it.copy(
                            videos = page.videos,
                            isLoading = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "Failed to load Music"
                        )
                    }
                }
        }
    }

    private fun loadLibrary() {
        if (!_uiState.value.authSession.isLoggedIn) {
            _uiState.update { it.copy(isLoading = false, error = null) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            runCatching { InnerTubeClient.getLibraryPlaylists() }
                .onSuccess { list ->
                    _uiState.update {
                        it.copy(
                            playlists = list,
                            isLoading = false,
                            error = null
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "Failed to load library"
                        )
                    }
                }
        }
    }

    fun search(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        fetchJob?.cancel()
        loadMoreJob?.cancel()
        continuationToken = null
        isSearchContinuation = true

        fetchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    bottomTab = BottomTab.HOME,
                    activeQuery = clean,
                    showAllSubscriptions = false,
                    selectedPlaylist = null,
                    isLoading = true,
                    error = null
                )
            }
            runCatching { InnerTubeClient.searchPage(clean) }
                .onSuccess { page ->
                    continuationToken = page.continuationToken
                    _uiState.update {
                        it.copy(
                            videos = page.videos,
                            isLoading = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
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

    fun clearSearch() {
        _uiState.update { it.copy(activeQuery = null) }
        refreshCurrentView()
    }

    fun refreshCurrentView() {
        val s = _uiState.value
        when {
            s.activeQuery != null -> search(s.activeQuery)
            s.selectedPlaylist != null -> openPlaylist(s.selectedPlaylist)
            s.bottomTab == BottomTab.SHORTS -> loadShorts()
            s.bottomTab == BottomTab.YOU -> loadLibrary()
            else -> when (s.topPill) {
                TopPill.HOME, TopPill.MORE ->
                    loadHome(forceFresh = true, isPullRefresh = s.homeEntries.isNotEmpty())
                TopPill.POSTS -> loadPosts()
                TopPill.SUBS -> loadSubscriptions()
                TopPill.LIVE -> loadLive()
                TopPill.MUSIC -> loadMusic()
            }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isLoading || state.isRefreshing || state.isLoadingMore) return
        val startToken = continuationToken ?: return

        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }

            val existingVIds = HashSet<String>(state.videos.size + 32).apply {
                state.videos.forEach { add(it.videoId) }
            }
            val existingSIds = HashSet<String>(state.shorts.size + 24).apply {
                state.shorts.forEach { add(it.videoId) }
            }
            val existingPIds = HashSet<String>(state.posts.size + 16).apply {
                state.posts.forEach { add(it.postId) }
            }

            val addedVideos = ArrayList<VideoItem>()
            val addedShorts = ArrayList<VideoItem>()
            val addedPosts = ArrayList<CommunityPost>()
            var nextToken: String? = startToken
            var hops = 0

            val res = runCatching {
                while (addedVideos.isEmpty() && addedPosts.isEmpty() && !nextToken.isNullOrBlank() && hops < 3) {
                    val page = if (isSearchContinuation) {
                        InnerTubeClient.continueSearch(nextToken!!)
                    } else {
                        InnerTubeClient.continueBrowse(nextToken!!)
                    }
                    page.videos.forEach { if (existingVIds.add(it.videoId)) addedVideos.add(it) }
                    page.shorts.forEach { if (existingSIds.add(it.videoId)) addedShorts.add(it) }
                    page.posts.forEach { if (existingPIds.add(it.postId)) addedPosts.add(it) }
                    nextToken = page.continuationToken
                    hops++
                }
            }

            res.onSuccess {
                continuationToken = nextToken
                rememberSeen(addedVideos, seenHomeVideoIds)
                rememberSeen(addedShorts, seenHomeShortIds)
                _uiState.update { current ->
                    val newVideos = current.videos + addedVideos
                    val newShorts = current.shorts + addedShorts
                    val newPosts = current.posts + addedPosts
                    current.copy(
                        videos = newVideos,
                        shorts = newShorts,
                        posts = newPosts,
                        homeEntries = if (current.topPill == TopPill.HOME || current.topPill == TopPill.MORE) {
                            buildMixedHomeEntries(newVideos, newShorts)
                        } else {
                            current.homeEntries
                        },
                        isLoadingMore = false,
                        hasMore = !nextToken.isNullOrBlank()
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    private fun rememberSeen(items: List<VideoItem>, target: LinkedHashSet<String>) {
        items.forEach { target.add(it.videoId) }
        while (target.size > 250) {
            val first = target.firstOrNull() ?: break
            target.remove(first)
        }
    }
}
