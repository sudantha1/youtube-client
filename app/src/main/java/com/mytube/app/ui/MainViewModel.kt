package com.mytube.app.ui

import android.app.Application
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mytube.app.data.auth.AuthSession
import com.mytube.app.data.auth.AuthStore
import com.mytube.app.data.cache.FeedCacheStore
import com.mytube.app.data.cache.LocalLibraryStore
import com.mytube.app.data.innertube.ChannelSortMode
import com.mytube.app.data.innertube.CommunityPost
import com.mytube.app.data.innertube.FeedChip
import com.mytube.app.data.innertube.FeedPage
import com.mytube.app.data.innertube.HomeFeedEntry
import com.mytube.app.data.innertube.InnerTubeClient
import com.mytube.app.data.innertube.NotificationItem
import com.mytube.app.data.innertube.PlaylistItem
import com.mytube.app.data.innertube.ShortDetails
import com.mytube.app.data.innertube.SubscribedChannel
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.data.stream.MyTubeStreamEngine
import com.mytube.app.player.PlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class BottomTab { HOME, SHORTS, SUBSCRIPTIONS, YOU }

enum class TopPill(val label: String) {
    HOME("All"),
    LIVE("Live"),
    MUSIC("Music"),
    POSTS("Posts"),
    SUBS("Subscriptions")
}

enum class YouFilter(val label: String) {
    OVERVIEW("Overview"),
    PLAYLISTS("Playlists"),
    HISTORY("History"),
    LIKED("Liked"),
    WATCH_LATER("Watch later"),
    SAVED_SHORTS("Saved Shorts")
}

@Immutable
data class FeedUiState(
    val bottomTab: BottomTab = BottomTab.HOME,
    val topPill: TopPill = TopPill.HOME,
    val showExplorePills: Boolean = false,
    val youFilter: YouFilter = YouFilter.OVERVIEW,
    val homeEntries: List<HomeFeedEntry> = emptyList(),
    val homeVideos: List<VideoItem> = emptyList(),
    val subsVideos: List<VideoItem> = emptyList(),
    val liveVideos: List<VideoItem> = emptyList(),
    val musicVideos: List<VideoItem> = emptyList(),
    val detailVideos: List<VideoItem> = emptyList(),
    val shorts: List<VideoItem> = emptyList(),
    val shortsRefreshTrigger: Int = 0,
    val shortDetails: Map<String, ShortDetails> = emptyMap(),
    val posts: List<CommunityPost> = emptyList(),
    val channels: List<SubscribedChannel> = emptyList(),
    val liveChannels: List<SubscribedChannel> = emptyList(),
    val allChannels: List<SubscribedChannel> = emptyList(),
    val playlists: List<PlaylistItem> = emptyList(),
    val notifications: List<NotificationItem> = emptyList(),
    val unseenNotificationCount: Int = 0,
    val isNotificationsLoading: Boolean = false,
    val chips: List<FeedChip> = emptyList(),
    val selectedChipTitle: String? = "All",
    val showAllSubscriptions: Boolean = false,
    val isLoadingAllChannels: Boolean = false,
    val sortMode: ChannelSortMode = ChannelSortMode.A_Z,
    val selectedPlaylist: PlaylistItem? = null,
    val selectedChannel: SubscribedChannel? = null,
    val initialShortId: String? = null,
    val activeQuery: String? = null,
    val searchResults: List<VideoItem> = emptyList(),
    val searchSuggestions: List<String> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val isSearchLoading: Boolean = false,
    val searchError: String? = null,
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
    private val searchPrefs = application.applicationContext
        .getSharedPreferences("mytube_search_prefs", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState.asStateFlow()

    private var fetchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var shortsJob: Job? = null
    private var searchJob: Job? = null
    private var suggestionJob: Job? = null

    private val tabContinuations = HashMap<String, String?>()
    private var searchContinuationToken: String? = null
    private var shortsSequenceContinuation: String? = null
    private var activeChip: FeedChip? = null

    private val seenHomeVideoIds = LinkedHashSet<String>()
    private val seenHomeShortIds = LinkedHashSet<String>()
    private val seenShortsTabIds = LinkedHashSet<String>()
    private val loadingShortDetailIds = HashSet<String>()

    private var hasPrefetched = false

    init {
        PlaybackController.init(application)

        // 0ms Instant Cold-Start: Hydrate from persisted disk snapshots immediately!
        viewModelScope.launch {
            val cachedHome = withContext(Dispatchers.IO) { FeedCacheStore.getHomeSnapshot() }
            val cachedShorts = withContext(Dispatchers.IO) { FeedCacheStore.getShortsSnapshot() }
            val cachedSubs = withContext(Dispatchers.IO) { FeedCacheStore.getSubsSnapshot() }
            val saved = withContext(Dispatchers.IO) { authStore.load() }
            val recent = withContext(Dispatchers.IO) { loadRecentSearches() }

            InnerTubeClient.setAuthSession(saved)

            if (cachedHome != null && (cachedHome.videos.isNotEmpty() || cachedHome.shorts.isNotEmpty())) {
                val initialShorts = cachedShorts.ifEmpty { cachedHome.shorts }
                _uiState.update {
                    it.copy(
                        authSession = saved,
                        recentSearches = recent,
                        homeVideos = cachedHome.videos,
                        shorts = initialShorts,
                        homeEntries = buildMixedHomeEntries(cachedHome.videos, initialShorts),
                        chips = cachedHome.chips,
                        subsVideos = cachedSubs?.videos.orEmpty(),
                        channels = cachedSubs?.channels.orEmpty(),
                        isLoading = false
                    )
                }
                // Silently refresh in background without clearing cached cards!
                loadHome(forceFresh = false, isPullRefresh = false, silentBackgroundRefresh = true)
            } else {
                _uiState.update { it.copy(authSession = saved, recentSearches = recent) }
                loadHome(forceFresh = false, isPullRefresh = false, silentBackgroundRefresh = false)
            }

            if (saved.isLoggedIn) {
                syncAccountExtras(saved)
            }
        }
    }

    private fun prefetchInBackground() {
        // Warm up the #1 visible Home video stream + #1 Short stream so first tap plays almost instantly!
        _uiState.value.homeVideos.firstOrNull()?.let { topVideo ->
            MyTubeStreamEngine.streamResolver.prefetch(topVideo.videoId)
        }
        _uiState.value.shorts.firstOrNull()?.let { topShort ->
            MyTubeStreamEngine.streamResolver.prefetch(topShort.videoId, defaultHeight = 720)
        }

        if (hasPrefetched) return
        hasPrefetched = true

        viewModelScope.launch {
            delay(300)
            if (_uiState.value.shorts.size < 6) {
                runCatching { InnerTubeClient.getFreshShortsFeed(seenShortsTabIds) }
                    .onSuccess { (list, nextSeq) ->
                        if (list.isNotEmpty()) {
                            shortsSequenceContinuation = nextSeq
                            rememberSeen(list, seenShortsTabIds)
                            FeedCacheStore.saveShortsSnapshot(list)
                            _uiState.update {
                                val merged = (it.shorts + list).distinctBy { s -> s.videoId }
                                it.copy(shorts = merged)
                            }
                            list.firstOrNull()?.let { firstShort ->
                                MyTubeStreamEngine.streamResolver.prefetch(firstShort.videoId, defaultHeight = 720)
                            }
                        }
                    }
            }
        }

        if (_uiState.value.authSession.isLoggedIn) {
            viewModelScope.launch {
                delay(600)
                if (_uiState.value.subsVideos.isEmpty()) {
                    runCatching { InnerTubeClient.getSubscriptionsPage() }
                        .onSuccess { page ->
                            tabContinuations["SUBS"] = page.continuationToken
                            FeedCacheStore.saveSubsSnapshot(page)
                            _uiState.update {
                                it.copy(
                                    subsVideos = if (it.subsVideos.isEmpty()) page.videos else it.subsVideos,
                                    channels = if (it.channels.isEmpty()) page.channels else it.channels
                                )
                            }
                        }
                }
            }
        }
    }

    private fun loadRecentSearches(): List<String> {
        val raw = searchPrefs.getString("recent_list", "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.take(15)
    }

    private fun saveRecentSearches(list: List<String>) {
        searchPrefs.edit().putString("recent_list", list.take(15).joinToString("\n")).apply()
    }

    private fun addRecentSearch(query: String) {
        val updated = (listOf(query) + _uiState.value.recentSearches.filterNot {
            it.equals(query, ignoreCase = true)
        }).take(15)
        _uiState.update { it.copy(recentSearches = updated) }
        viewModelScope.launch(Dispatchers.IO) { saveRecentSearches(updated) }
    }

    fun removeRecentSearch(query: String) {
        val updated = _uiState.value.recentSearches.filterNot { it == query }
        _uiState.update { it.copy(recentSearches = updated) }
        viewModelScope.launch(Dispatchers.IO) { saveRecentSearches(updated) }
    }

    fun fetchSearchSuggestions(query: String) {
        suggestionJob?.cancel()
        val clean = query.trim()
        if (clean.isEmpty()) {
            _uiState.update { it.copy(searchSuggestions = emptyList()) }
            return
        }
        suggestionJob = viewModelScope.launch {
            delay(140)
            val list = runCatching { InnerTubeClient.getSearchSuggestions(clean) }
                .getOrDefault(emptyList())
            _uiState.update { it.copy(searchSuggestions = list) }
        }
    }

    private fun syncAccountExtras(baseSession: AuthSession) {
        viewModelScope.launch {
            if (baseSession.accountName.isBlank()) {
                val profile = runCatching { InnerTubeClient.getAccountProfile() }.getOrNull()
                if (profile != null) {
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
        }
        viewModelScope.launch {
            val count = runCatching { InnerTubeClient.getUnseenNotificationCount() }.getOrDefault(0)
            _uiState.update { it.copy(unseenNotificationCount = count) }
        }
        viewModelScope.launch {
            val guide = runCatching { InnerTubeClient.getGuideData() }.getOrNull()
            if (guide != null) {
                _uiState.update {
                    it.copy(
                        channels = if (guide.channels.isNotEmpty()) guide.channels else it.channels,
                        playlists = if (it.playlists.isEmpty()) guide.playlists else it.playlists
                    )
                }
            }
        }
        // Sync YouTube Account Search History
        viewModelScope.launch {
            val remoteSearches = runCatching { InnerTubeClient.getAccountSearchHistory() }.getOrDefault(emptyList())
            if (remoteSearches.isNotEmpty()) {
                val merged = (remoteSearches + _uiState.value.recentSearches)
                    .distinctBy { it.lowercase() }
                    .take(20)
                _uiState.update { it.copy(recentSearches = merged) }
                withContext(Dispatchers.IO) { saveRecentSearches(merged) }
            }
        }
        // Sync YouTube Account Watch History, Liked Videos, Watch Later, Saved Shorts & Playlists
        viewModelScope.launch {
            val historyDeferred = async { runCatching { InnerTubeClient.getHistoryPage() }.getOrNull() }
            val likedDeferred = async { runCatching { InnerTubeClient.getPlaylistPage("LL") }.getOrNull() }
            val wlDeferred = async { runCatching { InnerTubeClient.getPlaylistPage("WL") }.getOrNull() }
            val playlistsDeferred = async { runCatching { InnerTubeClient.getLibraryPlaylists() }.getOrDefault(emptyList()) }

            historyDeferred.await()?.videos?.takeIf { it.isNotEmpty() }?.let {
                LocalLibraryStore.mergeAccountHistory(it)
            }
            likedDeferred.await()?.videos?.takeIf { it.isNotEmpty() }?.let {
                LocalLibraryStore.mergeAccountLiked(it)
            }
            wlDeferred.await()?.videos?.takeIf { it.isNotEmpty() }?.let {
                LocalLibraryStore.mergeAccountWatchLater(it)
            }
            val playlists = playlistsDeferred.await()
            if (playlists.isNotEmpty()) {
                _uiState.update { it.copy(playlists = playlists) }
                // Check for Saved Shorts playlist if present on the user's YouTube account
                val savedShortsPl = playlists.firstOrNull {
                    it.title.contains("Saved Shorts", ignoreCase = true) || it.playlistId.equals("SS", ignoreCase = true)
                }
                if (savedShortsPl != null) {
                    val shortsPage = runCatching { InnerTubeClient.getPlaylistPage(savedShortsPl.playlistId) }.getOrNull()
                    val shortsItems = (shortsPage?.videos.orEmpty() + shortsPage?.shorts.orEmpty())
                    if (shortsItems.isNotEmpty()) {
                        LocalLibraryStore.mergeAccountSavedShorts(shortsItems)
                    }
                }
            }
        }
    }

    fun onLoginCompleted(rawSession: AuthSession) {
        viewModelScope.launch {
            seenHomeVideoIds.clear()
            seenHomeShortIds.clear()
            seenShortsTabIds.clear()
            loadingShortDetailIds.clear()
            tabContinuations.clear()
            hasPrefetched = false
            activeChip = null
            FeedCacheStore.clearAccountCaches()
            InnerTubeClient.setAuthSession(rawSession)
            withContext(Dispatchers.IO) { authStore.save(rawSession) }
            _uiState.update {
                it.copy(
                    authSession = rawSession,
                    chips = emptyList(),
                    playlists = emptyList(),
                    channels = emptyList(),
                    allChannels = emptyList(),
                    subsVideos = emptyList(),
                    posts = emptyList(),
                    notifications = emptyList(),
                    shortDetails = emptyMap()
                )
            }
            syncAccountExtras(rawSession)
            refreshCurrentView()
        }
    }

    fun logout() {
        CookieManager.getInstance().apply {
            removeAllCookies(null)
            flush()
        }
        WebStorage.getInstance().deleteAllData()
        FeedCacheStore.clearAccountCaches()

        viewModelScope.launch {
            withContext(Dispatchers.IO) { authStore.clear() }
            val empty = AuthSession()
            val recent = _uiState.value.recentSearches
            seenHomeVideoIds.clear()
            seenHomeShortIds.clear()
            seenShortsTabIds.clear()
            loadingShortDetailIds.clear()
            tabContinuations.clear()
            hasPrefetched = false
            activeChip = null
            searchContinuationToken = null
            shortsSequenceContinuation = null
            InnerTubeClient.setAuthSession(empty)
            _uiState.update { FeedUiState(authSession = empty, recentSearches = recent) }
            loadHome(forceFresh = false, isPullRefresh = false)
        }
    }

    fun loadNotifications() {
        if (!_uiState.value.authSession.isLoggedIn) return
        viewModelScope.launch {
            _uiState.update { it.copy(isNotificationsLoading = true) }
            val list = runCatching { InnerTubeClient.getNotifications() }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    notifications = list,
                    isNotificationsLoading = false,
                    unseenNotificationCount = 0
                )
            }
        }
    }

    fun toggleExplorePills() {
        _uiState.update { it.copy(showExplorePills = !it.showExplorePills) }
    }

    fun selectBottomTab(tab: BottomTab) {
        val wasAlreadyOnShorts = _uiState.value.bottomTab == BottomTab.SHORTS && tab == BottomTab.SHORTS
        _uiState.update {
            it.copy(
                bottomTab = tab,
                showAllSubscriptions = false,
                selectedPlaylist = null,
                selectedChannel = null,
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
                if (wasAlreadyOnShorts || _uiState.value.shorts.isEmpty()) {
                    loadShorts(forceRefresh = wasAlreadyOnShorts)
                }
            }
            BottomTab.SUBSCRIPTIONS -> {
                if (_uiState.value.authSession.isLoggedIn) {
                    if (_uiState.value.subsVideos.isEmpty()) {
                        loadSubscriptions(isPullRefresh = false)
                    }
                } else if (_uiState.value.liveVideos.isEmpty()) {
                    loadLive(isPullRefresh = false)
                }
            }
            BottomTab.YOU -> {
                if (_uiState.value.authSession.isLoggedIn && _uiState.value.playlists.isEmpty()) {
                    viewModelScope.launch {
                        runCatching { InnerTubeClient.getLibraryPlaylists() }
                            .onSuccess { list ->
                                _uiState.update { it.copy(playlists = list) }
                            }
                    }
                }
                if (_uiState.value.youFilter != YouFilter.OVERVIEW &&
                    _uiState.value.youFilter != YouFilter.SAVED_SHORTS
                ) {
                    loadYouFilter(_uiState.value.youFilter)
                }
            }
        }
    }

    fun selectYouFilter(filter: YouFilter) {
        _uiState.update {
            it.copy(
                youFilter = filter,
                selectedPlaylist = null,
                detailVideos = emptyList(),
                error = null
            )
        }
        if (filter == YouFilter.OVERVIEW || filter == YouFilter.SAVED_SHORTS) {
            _uiState.update { it.copy(isLoading = false) }
            return
        }
        if (filter == YouFilter.PLAYLISTS && _uiState.value.playlists.isNotEmpty()) {
            _uiState.update { it.copy(isLoading = false, error = null) }
        } else {
            loadYouFilter(filter)
        }
    }

    private fun loadYouFilter(filter: YouFilter) {
        if (!_uiState.value.authSession.isLoggedIn) {
            _uiState.update { it.copy(isLoading = false, error = null) }
            return
        }
        fetchJob?.cancel()
        loadMoreJob?.cancel()

        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            when (filter) {
                YouFilter.OVERVIEW, YouFilter.SAVED_SHORTS -> {
                    _uiState.update { it.copy(isLoading = false) }
                }
                YouFilter.PLAYLISTS -> {
                    runCatching { InnerTubeClient.getLibraryPlaylists() }
                        .onSuccess { list ->
                            _uiState.update { it.copy(playlists = list, isLoading = false, error = null) }
                        }
                        .onFailure { e ->
                            _uiState.update { it.copy(isLoading = false, error = e.message ?: "Failed to load playlists") }
                        }
                }
                YouFilter.HISTORY -> {
                    runCatching { InnerTubeClient.getHistoryPage() }
                        .onSuccess { page ->
                            tabContinuations["DETAIL"] = page.continuationToken
                            _uiState.update {
                                it.copy(
                                    detailVideos = page.videos,
                                    isLoading = false,
                                    hasMore = !page.continuationToken.isNullOrBlank(),
                                    scrollToTopTrigger = it.scrollToTopTrigger + 1
                                )
                            }
                        }
                        .onFailure { e ->
                            _uiState.update { it.copy(isLoading = false, error = e.message ?: "Failed to load history") }
                        }
                }
                YouFilter.LIKED -> {
                    runCatching { InnerTubeClient.getPlaylistPage("LL") }
                        .onSuccess { page ->
                            tabContinuations["DETAIL"] = page.continuationToken
                            _uiState.update {
                                it.copy(
                                    detailVideos = page.videos,
                                    isLoading = false,
                                    hasMore = !page.continuationToken.isNullOrBlank(),
                                    scrollToTopTrigger = it.scrollToTopTrigger + 1
                                )
                            }
                        }
                        .onFailure { e ->
                            _uiState.update { it.copy(isLoading = false, error = e.message ?: "Failed to load liked videos") }
                        }
                }
                YouFilter.WATCH_LATER -> {
                    runCatching { InnerTubeClient.getPlaylistPage("WL") }
                        .onSuccess { page ->
                            tabContinuations["DETAIL"] = page.continuationToken
                            _uiState.update {
                                it.copy(
                                    detailVideos = page.videos,
                                    isLoading = false,
                                    hasMore = !page.continuationToken.isNullOrBlank(),
                                    scrollToTopTrigger = it.scrollToTopTrigger + 1
                                )
                            }
                        }
                        .onFailure { e ->
                            _uiState.update { it.copy(isLoading = false, error = e.message ?: "Failed to load watch later") }
                        }
                }
            }
        }
    }

    fun openShortInShortsTab(item: VideoItem) {
        MyTubeStreamEngine.streamResolver.prefetch(item.videoId, defaultHeight = 720)
        _uiState.update { state ->
            val updatedShorts = if (state.shorts.any { it.videoId == item.videoId }) {
                state.shorts
            } else {
                listOf(item.copy(isShort = true)) + state.shorts
            }
            state.copy(
                bottomTab = BottomTab.SHORTS,
                shorts = updatedShorts,
                initialShortId = item.videoId
            )
        }
        loadShortDetails(item)
        if (_uiState.value.shorts.size < 4) {
            loadShorts(forceRefresh = false)
        }
    }

    fun loadShortDetails(item: VideoItem) {
        if (_uiState.value.shortDetails.containsKey(item.videoId)) return
        if (!loadingShortDetailIds.add(item.videoId)) return

        viewModelScope.launch {
            val details = runCatching {
                InnerTubeClient.getShortDetails(item.videoId, item.reelParams)
            }.getOrNull()

            if (details != null) {
                if (!details.sequenceContinuation.isNullOrBlank() && shortsSequenceContinuation.isNullOrBlank()) {
                    shortsSequenceContinuation = details.sequenceContinuation
                }
                _uiState.update { state ->
                    state.copy(shortDetails = state.shortDetails + (item.videoId to details))
                }
            } else {
                loadingShortDetailIds.remove(item.videoId)
            }
        }
    }

    fun selectTopPill(pill: TopPill) {
        val current = _uiState.value
        val samePill = current.topPill == pill && current.bottomTab == BottomTab.HOME
        val activeCont = tabContinuations[pill.name]

        _uiState.update {
            it.copy(
                bottomTab = BottomTab.HOME,
                topPill = pill,
                showAllSubscriptions = false,
                selectedPlaylist = null,
                selectedChannel = null,
                isLoading = false,
                isRefreshing = false,
                hasMore = !activeCont.isNullOrBlank(),
                error = null
            )
        }

        when (pill) {
            TopPill.HOME -> {
                if (samePill || current.homeEntries.isEmpty()) {
                    loadHome(forceFresh = samePill, isPullRefresh = samePill && current.homeEntries.isNotEmpty())
                }
            }
            TopPill.POSTS -> {
                if (samePill || current.posts.isEmpty()) loadPosts(isPullRefresh = samePill && current.posts.isNotEmpty())
            }
            TopPill.SUBS -> {
                if (samePill || current.subsVideos.isEmpty()) loadSubscriptions(isPullRefresh = samePill && current.subsVideos.isNotEmpty())
            }
            TopPill.LIVE -> {
                if (samePill || current.liveVideos.isEmpty()) loadLive(isPullRefresh = samePill && current.liveVideos.isNotEmpty())
            }
            TopPill.MUSIC -> {
                if (samePill || current.musicVideos.isEmpty()) loadMusic(isPullRefresh = samePill && current.musicVideos.isNotEmpty())
            }
        }
    }

    fun selectChip(chip: FeedChip) {
        val isAllChip = chip.title.equals("All", ignoreCase = true) || (chip.token == null && chip.params == null)
        activeChip = if (isAllChip) null else chip
        _uiState.update {
            it.copy(
                selectedChipTitle = chip.title,
                topPill = TopPill.HOME,
                bottomTab = BottomTab.HOME
            )
        }

        // Instant cached chip switching!
        if (!isAllChip) {
            val cached = FeedCacheStore.getChipFeed(chip.title)
            if (cached != null) {
                tabContinuations["HOME"] = cached.continuationToken
                _uiState.update { current ->
                    current.copy(
                        homeVideos = cached.videos,
                        homeEntries = buildMixedHomeEntries(cached.videos, cached.shorts),
                        isLoading = false,
                        hasMore = !cached.continuationToken.isNullOrBlank(),
                        scrollToTopTrigger = current.scrollToTopTrigger + 1
                    )
                }
                return
            }
        }
        loadHome(forceFresh = false, isPullRefresh = false)
    }

    fun openAllSubscriptions() {
        val hasCached = _uiState.value.allChannels.isNotEmpty()
        _uiState.update { it.copy(showAllSubscriptions = true, isLoadingAllChannels = !hasCached) }
        if (!hasCached) {
            viewModelScope.launch {
                val list = runCatching { InnerTubeClient.getSubscribedChannels() }
                    .getOrDefault(emptyList())
                _uiState.update {
                    it.copy(
                        allChannels = if (list.isNotEmpty()) list else it.channels,
                        channels = if (list.isNotEmpty()) list else it.channels,
                        isLoadingAllChannels = false
                    )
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

    fun openChannel(channel: SubscribedChannel) {
        if (!channel.channelId.startsWith("UC")) return
        fetchJob?.cancel()
        loadMoreJob?.cancel()

        fetchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    selectedChannel = channel,
                    showAllSubscriptions = false,
                    detailVideos = emptyList(),
                    isLoading = true,
                    error = null
                )
            }
            runCatching { InnerTubeClient.getChannelVideosPage(channel.channelId) }
                .onSuccess { page ->
                    tabContinuations["DETAIL"] = page.continuationToken
                    _uiState.update {
                        it.copy(
                            detailVideos = page.videos,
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
                            error = e.message ?: "Failed to load channel"
                        )
                    }
                }
        }
    }

    fun closeChannel() {
        _uiState.update { it.copy(selectedChannel = null, error = null) }
    }

    fun openVideo(video: VideoItem) {
        if (video.videoId.isBlank()) return
        if (video.isShort) {
            openShortInShortsTab(video)
            return
        }
        PlaybackController.openAndPlay(video, expandScreen = true)
    }

    fun openVideoById(videoId: String, title: String = "", thumbnailUrl: String = "") {
        if (videoId.isBlank()) return
        openVideo(
            VideoItem(
                videoId = videoId,
                title = title,
                channelName = "",
                viewCount = "",
                publishedTime = "",
                duration = "",
                thumbnailUrl = thumbnailUrl.ifBlank {
                    "https://i.ytimg.com/vi/$videoId/hq720.jpg"
                }
            )
        )
    }

    fun minimizePlayer() {
        PlaybackController.minimizeToMiniPlayer()
    }

    fun openPlaylist(playlist: PlaylistItem) {
        fetchJob?.cancel()
        loadMoreJob?.cancel()

        fetchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    selectedPlaylist = playlist,
                    detailVideos = emptyList(),
                    isLoading = true,
                    error = null
                )
            }
            runCatching { InnerTubeClient.getPlaylistPage(playlist.playlistId) }
                .onSuccess { page ->
                    tabContinuations["DETAIL"] = page.continuationToken
                    _uiState.update {
                        it.copy(
                            detailVideos = page.videos,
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

    fun loadHome(
        forceFresh: Boolean,
        isPullRefresh: Boolean,
        silentBackgroundRefresh: Boolean = false
    ) {
        fetchJob?.cancel()
        loadMoreJob?.cancel()

        fetchJob = viewModelScope.launch {
            if (forceFresh) {
                rememberSeen(_uiState.value.homeVideos, seenHomeVideoIds)
                rememberSeen(_uiState.value.shorts, seenHomeShortIds)
            }
            if (!silentBackgroundRefresh) {
                _uiState.update {
                    it.copy(
                        isLoading = !isPullRefresh,
                        isRefreshing = isPullRefresh,
                        isLoadingMore = false,
                        error = null
                    )
                }
            }

            runCatching {
                val chip = activeChip
                val firstPage = InnerTubeClient.getHomeFeedPage(chip)
                val basePage = if (!forceFresh) firstPage else collectFreshHomeBatch(firstPage)

                rememberSeen(basePage.videos, seenHomeVideoIds)
                rememberSeen(basePage.shorts, seenHomeShortIds)

                if (chip == null) {
                    FeedCacheStore.saveHomeSnapshot(basePage)
                    if (basePage.shorts.isNotEmpty()) {
                        FeedCacheStore.saveShortsSnapshot(basePage.shorts)
                    }
                } else {
                    FeedCacheStore.putChipFeed(chip.title, basePage)
                }
                basePage
            }.onSuccess { page ->
                tabContinuations["HOME"] = page.continuationToken
                val mergedShorts = page.shorts.ifEmpty { _uiState.value.shorts }
                val mixed = buildMixedHomeEntries(page.videos, if (activeChip == null) mergedShorts else page.shorts)

                _uiState.update { current ->
                    val updatedChips = if (page.chips.isNotEmpty()) page.chips else current.chips
                    val selectedTitle = current.selectedChipTitle
                        ?: updatedChips.firstOrNull { it.isSelected }?.title
                        ?: updatedChips.firstOrNull()?.title
                        ?: "All"

                    current.copy(
                        homeVideos = page.videos,
                        shorts = if (current.shorts.isEmpty() && page.shorts.isNotEmpty()) page.shorts else current.shorts,
                        homeEntries = mixed,
                        chips = updatedChips,
                        selectedChipTitle = selectedTitle,
                        isLoading = false,
                        isRefreshing = false,
                        hasMore = !page.continuationToken.isNullOrBlank(),
                        error = null,
                        scrollToTopTrigger = if (silentBackgroundRefresh) current.scrollToTopTrigger else current.scrollToTopTrigger + 1
                    )
                }
                prefetchInBackground()
            }.onFailure { e ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        error = if (it.homeEntries.isEmpty()) (e.message ?: "Failed to load Home feed") else null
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
        while (freshVideos.size < 10 && !nextToken.isNullOrBlank() && hops < 3) {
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
        val entries = ArrayList<HomeFeedEntry>(videos.size + 4)
        val firstShelf = shorts.take(10)
        val secondShelf = shorts.drop(10).take(10)

        if (videos.isEmpty() && firstShelf.isNotEmpty()) {
            entries.add(HomeFeedEntry.ShortsShelfEntry(firstShelf, key = "shelf_0"))
            return entries
        }

        videos.forEachIndexed { index, video ->
            entries.add(HomeFeedEntry.VideoCardEntry(video = video, key = "v_${video.videoId}"))
            if (index == 1 && firstShelf.isNotEmpty()) {
                entries.add(
                    HomeFeedEntry.ShortsShelfEntry(
                        shorts = firstShelf,
                        key = "shelf_1_${firstShelf.first().videoId}"
                    )
                )
            } else if (index == 7 && secondShelf.isNotEmpty()) {
                entries.add(
                    HomeFeedEntry.ShortsShelfEntry(
                        shorts = secondShelf,
                        key = "shelf_2_${secondShelf.first().videoId}"
                    )
                )
            }
        }
        return entries
    }

    fun loadShorts(forceRefresh: Boolean = false) {
        shortsJob?.cancel()
        shortsJob = viewModelScope.launch {
            if (forceRefresh) {
                rememberSeen(_uiState.value.shorts, seenShortsTabIds)
                shortsSequenceContinuation = null
            }
            _uiState.update {
                it.copy(
                    isShortsLoading = true,
                    shortsError = null,
                    initialShortId = if (forceRefresh) null else it.initialShortId
                )
            }
            runCatching { InnerTubeClient.getFreshShortsFeed(seenShortsTabIds) }
                .onSuccess { (freshList, nextSeq) ->
                    shortsSequenceContinuation = nextSeq
                    rememberSeen(freshList, seenShortsTabIds)
                    FeedCacheStore.saveShortsSnapshot(freshList)
                    _uiState.update { current ->
                        val updated = if (forceRefresh || current.shorts.isEmpty()) {
                            freshList
                        } else {
                            (current.shorts + freshList).distinctBy { it.videoId }
                        }
                        current.copy(
                            shorts = updated,
                            isShortsLoading = false,
                            shortsError = null,
                            shortsRefreshTrigger = if (forceRefresh) current.shortsRefreshTrigger + 1 else current.shortsRefreshTrigger
                        )
                    }
                    _uiState.value.shorts.firstOrNull()?.let { first ->
                        loadShortDetails(first)
                        MyTubeStreamEngine.streamResolver.prefetch(first.videoId, defaultHeight = 720)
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
        if (shortsJob?.isActive == true) return
        val seqToken = shortsSequenceContinuation
        shortsJob = viewModelScope.launch {
            if (!seqToken.isNullOrBlank()) {
                val res = runCatching { InnerTubeClient.getShortsSequence(seqToken) }.getOrNull()
                if (res != null && res.first.isNotEmpty()) {
                    shortsSequenceContinuation = res.second
                    rememberSeen(res.first, seenShortsTabIds)
                    _uiState.update { current ->
                        current.copy(shorts = (current.shorts + res.first).distinctBy { it.videoId })
                    }
                    return@launch
                }
            }
            val (extra, nextSeq) = runCatching {
                InnerTubeClient.getFreshShortsFeed(seenShortsTabIds)
            }.getOrDefault(emptyList<VideoItem>() to null)
            if (extra.isNotEmpty()) {
                shortsSequenceContinuation = nextSeq
                rememberSeen(extra, seenShortsTabIds)
                _uiState.update { current ->
                    current.copy(shorts = (current.shorts + extra).distinctBy { it.videoId })
                }
            }
        }
    }

    private fun loadPosts(isPullRefresh: Boolean = false) {
        fetchJob?.cancel()
        loadMoreJob?.cancel()

        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = !isPullRefresh, isRefreshing = isPullRefresh, error = null) }
            val knownChannels = _uiState.value.channels.ifEmpty {
                runCatching { InnerTubeClient.getGuideData().channels }.getOrDefault(emptyList())
            }
            runCatching { InnerTubeClient.getPostsPage(knownChannels) }
                .onSuccess { page ->
                    tabContinuations["POSTS"] = page.continuationToken
                    _uiState.update {
                        it.copy(
                            posts = page.posts,
                            channels = knownChannels.ifEmpty { it.channels },
                            isLoading = false,
                            isRefreshing = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = e.message ?: "Failed to load Posts"
                        )
                    }
                }
        }
    }

    private fun loadSubscriptions(isPullRefresh: Boolean = false) {
        if (!_uiState.value.authSession.isLoggedIn) {
            _uiState.update { it.copy(isLoading = false, isRefreshing = false, error = null) }
            return
        }
        fetchJob?.cancel()
        loadMoreJob?.cancel()

        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = !isPullRefresh, isRefreshing = isPullRefresh, error = null) }
            runCatching { InnerTubeClient.getSubscriptionsPage() }
                .onSuccess { page ->
                    tabContinuations["SUBS"] = page.continuationToken
                    FeedCacheStore.saveSubsSnapshot(page)
                    _uiState.update {
                        it.copy(
                            subsVideos = page.videos,
                            posts = page.posts.ifEmpty { it.posts },
                            channels = page.channels.ifEmpty { it.channels },
                            isLoading = false,
                            isRefreshing = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = e.message ?: "Failed to load Subscriptions"
                        )
                    }
                }
        }
    }

    private fun loadLive(isPullRefresh: Boolean = false) {
        fetchJob?.cancel()
        loadMoreJob?.cancel()

        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = !isPullRefresh, isRefreshing = isPullRefresh, error = null) }
            val knownChannels = _uiState.value.channels.ifEmpty {
                runCatching { InnerTubeClient.getGuideData().channels }.getOrDefault(emptyList())
            }
            runCatching { InnerTubeClient.getLivePage(knownChannels, _uiState.value.chips) }
                .onSuccess { page ->
                    tabContinuations["LIVE"] = page.continuationToken
                    _uiState.update {
                        it.copy(
                            liveVideos = page.videos,
                            liveChannels = page.channels,
                            channels = knownChannels.ifEmpty { it.channels },
                            isLoading = false,
                            isRefreshing = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = e.message ?: "Failed to load Live streams"
                        )
                    }
                }
        }
    }

    private fun loadMusic(isPullRefresh: Boolean = false) {
        fetchJob?.cancel()
        loadMoreJob?.cancel()

        fetchJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = !isPullRefresh, isRefreshing = isPullRefresh, error = null) }
            runCatching { InnerTubeClient.getMusicPage(_uiState.value.chips) }
                .onSuccess { page ->
                    tabContinuations["MUSIC"] = page.continuationToken
                    _uiState.update {
                        it.copy(
                            musicVideos = page.videos,
                            isLoading = false,
                            isRefreshing = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = e.message ?: "Failed to load Music"
                        )
                    }
                }
        }
    }

    fun search(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        addRecentSearch(clean)

        searchJob?.cancel()
        loadMoreJob?.cancel()
        searchContinuationToken = null

        searchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeQuery = clean,
                    isSearchLoading = true,
                    searchError = null,
                    searchSuggestions = emptyList(),
                    hasMore = false
                )
            }
            runCatching { InnerTubeClient.searchPage(clean) }
                .onSuccess { page ->
                    searchContinuationToken = page.continuationToken
                    page.videos.firstOrNull()?.let { first ->
                        MyTubeStreamEngine.streamResolver.prefetch(first.videoId)
                    }
                    _uiState.update {
                        it.copy(
                            searchResults = page.videos,
                            isSearchLoading = false,
                            hasMore = !page.continuationToken.isNullOrBlank(),
                            scrollToTopTrigger = it.scrollToTopTrigger + 1
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isSearchLoading = false,
                            searchError = e.message ?: "Search failed"
                        )
                    }
                }
        }
    }

    fun loadMoreSearch() {
        val state = _uiState.value
        if (state.isSearchLoading || state.isLoadingMore) return
        val token = searchContinuationToken ?: return

        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            val existingIds = state.searchResults.mapTo(HashSet()) { it.videoId }
            val res = runCatching { InnerTubeClient.continueSearch(token) }
            res.onSuccess { page ->
                searchContinuationToken = page.continuationToken
                val extra = page.videos.filter { existingIds.add(it.videoId) }
                _uiState.update { current ->
                    current.copy(
                        searchResults = current.searchResults + extra,
                        isLoadingMore = false,
                        hasMore = !page.continuationToken.isNullOrBlank()
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        suggestionJob?.cancel()
        searchContinuationToken = null
        val activeCont = tabContinuations[_uiState.value.topPill.name]
        _uiState.update {
            it.copy(
                activeQuery = null,
                searchResults = emptyList(),
                searchSuggestions = emptyList(),
                isSearchLoading = false,
                searchError = null,
                hasMore = !activeCont.isNullOrBlank()
            )
        }
    }

    fun refreshCurrentView() {
        val s = _uiState.value
        when {
            s.selectedChannel != null -> openChannel(s.selectedChannel)
            s.selectedPlaylist != null -> openPlaylist(s.selectedPlaylist)
            s.bottomTab == BottomTab.SHORTS -> loadShorts(forceRefresh = true)
            s.bottomTab == BottomTab.SUBSCRIPTIONS -> {
                if (s.authSession.isLoggedIn) loadSubscriptions(isPullRefresh = s.subsVideos.isNotEmpty())
                else loadLive(isPullRefresh = s.liveVideos.isNotEmpty())
            }
            s.bottomTab == BottomTab.YOU -> loadYouFilter(s.youFilter)
            else -> when (s.topPill) {
                TopPill.HOME ->
                    loadHome(forceFresh = true, isPullRefresh = s.homeEntries.isNotEmpty())
                TopPill.POSTS -> loadPosts(isPullRefresh = s.posts.isNotEmpty())
                TopPill.SUBS -> loadSubscriptions(isPullRefresh = s.subsVideos.isNotEmpty())
                TopPill.LIVE -> loadLive(isPullRefresh = s.liveVideos.isNotEmpty())
                TopPill.MUSIC -> loadMusic(isPullRefresh = s.musicVideos.isNotEmpty())
            }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isLoading || state.isRefreshing || state.isLoadingMore) return

        val tabKey = when {
            state.selectedChannel != null || state.selectedPlaylist != null || state.bottomTab == BottomTab.YOU -> "DETAIL"
            state.bottomTab == BottomTab.SUBSCRIPTIONS -> if (state.authSession.isLoggedIn) "SUBS" else "LIVE"
            else -> state.topPill.name
        }
        val startToken = tabContinuations[tabKey] ?: return

        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }

            val activeVideoList = when (tabKey) {
                "DETAIL" -> state.detailVideos
                "SUBS" -> state.subsVideos
                "LIVE" -> state.liveVideos
                "MUSIC" -> state.musicVideos
                else -> state.homeVideos
            }

            val existingVIds = activeVideoList.mapTo(HashSet()) { it.videoId }
            val existingSIds = state.shorts.mapTo(HashSet()) { it.videoId }
            val existingPIds = state.posts.mapTo(HashSet()) { it.postId }

            val addedVideos = ArrayList<VideoItem>()
            val addedShorts = ArrayList<VideoItem>()
            val addedPosts = ArrayList<CommunityPost>()
            var nextToken: String? = startToken
            var hops = 0

            val res = runCatching {
                while (addedVideos.isEmpty() && addedPosts.isEmpty() && !nextToken.isNullOrBlank() && hops < 3) {
                    val page = InnerTubeClient.continueBrowse(nextToken!!)
                    page.videos.forEach { if (existingVIds.add(it.videoId)) addedVideos.add(it) }
                    page.shorts.forEach { if (existingSIds.add(it.videoId)) addedShorts.add(it) }
                    page.posts.forEach { if (existingPIds.add(it.postId)) addedPosts.add(it) }
                    nextToken = page.continuationToken
                    hops++
                }
            }

            res.onSuccess {
                tabContinuations[tabKey] = nextToken
                _uiState.update { current ->
                    when (tabKey) {
                        "DETAIL" -> current.copy(
                            detailVideos = current.detailVideos + addedVideos,
                            isLoadingMore = false,
                            hasMore = !nextToken.isNullOrBlank()
                        )
                        "SUBS" -> current.copy(
                            subsVideos = current.subsVideos + addedVideos,
                            isLoadingMore = false,
                            hasMore = !nextToken.isNullOrBlank()
                        )
                        "LIVE" -> current.copy(
                            liveVideos = current.liveVideos + addedVideos.map { it.copy(isLive = true) },
                            isLoadingMore = false,
                            hasMore = !nextToken.isNullOrBlank()
                        )
                        "MUSIC" -> current.copy(
                            musicVideos = current.musicVideos + addedVideos,
                            isLoadingMore = false,
                            hasMore = !nextToken.isNullOrBlank()
                        )
                        "POSTS" -> current.copy(
                            posts = current.posts + addedPosts,
                            isLoadingMore = false,
                            hasMore = !nextToken.isNullOrBlank()
                        )
                        else -> {
                            rememberSeen(addedVideos, seenHomeVideoIds)
                            rememberSeen(addedShorts, seenHomeShortIds)
                            val newHomeVideos = current.homeVideos + addedVideos
                            val newShorts = (current.shorts + addedShorts).distinctBy { it.videoId }
                            current.copy(
                                homeVideos = newHomeVideos,
                                shorts = newShorts,
                                homeEntries = buildMixedHomeEntries(newHomeVideos, newShorts),
                                isLoadingMore = false,
                                hasMore = !nextToken.isNullOrBlank()
                            )
                        }
                    }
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
