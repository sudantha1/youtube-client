package com.mytube.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mytube.app.data.innertube.HomeFeedEntry
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.ui.components.AccentRed
import com.mytube.app.ui.components.AllSubscriptionsScreen
import com.mytube.app.ui.components.AppIcons
import com.mytube.app.ui.components.BellWithBadge
import com.mytube.app.ui.components.BgDark
import com.mytube.app.ui.components.ChannelAvatarStrip
import com.mytube.app.ui.components.CommunityPostCard
import com.mytube.app.ui.components.EmptySignInState
import com.mytube.app.ui.components.MainTopBar
import com.mytube.app.ui.components.ModernBottomNavBar
import com.mytube.app.ui.components.ModernVideoCard
import com.mytube.app.ui.components.PillBg
import com.mytube.app.ui.components.ShortsPairCard
import com.mytube.app.ui.components.StackedPlaylistCard
import com.mytube.app.ui.components.TextMuted
import com.mytube.app.ui.components.TopPillStrip
import com.mytube.app.ui.components.TopicChipsRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()

    var isSearchOpen by rememberSaveable { mutableStateOf(false) }
    var searchText by rememberSaveable { mutableStateOf("") }
    var showLoginScreen by rememberSaveable { mutableStateOf(false) }
    var showAccountDialog by rememberSaveable { mutableStateOf(false) }
    var showCreateSheet by rememberSaveable { mutableStateOf(false) }
    var selectedYouFilter by rememberSaveable { mutableStateOf("Recents") }

    val toast: (String) -> Unit = { msg ->
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(uiState.scrollToTopTrigger) {
        if (uiState.scrollToTopTrigger > 0) {
            listState.scrollToItem(0)
        }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4
        }
    }

    LaunchedEffect(shouldLoadMore, uiState.hasMore, uiState.isLoadingMore, uiState.isLoading) {
        if (shouldLoadMore && uiState.hasMore && !uiState.isLoadingMore && !uiState.isLoading) {
            viewModel.loadMore()
        }
    }

    if (showLoginScreen) {
        LoginScreen(
            onLoginSuccess = { session ->
                showLoginScreen = false
                viewModel.onLoginCompleted(session)
            },
            onClose = { showLoginScreen = false }
        )
        return
    }

    BackHandler(
        enabled = isSearchOpen ||
            uiState.activeQuery != null ||
            uiState.showAllSubscriptions ||
            uiState.selectedPlaylist != null ||
            uiState.bottomTab != BottomTab.HOME ||
            uiState.topPill != TopPill.HOME
    ) {
        when {
            uiState.showAllSubscriptions -> viewModel.closeAllSubscriptions()
            uiState.selectedPlaylist != null -> viewModel.closePlaylist()
            isSearchOpen || uiState.activeQuery != null -> {
                isSearchOpen = false
                searchText = ""
                viewModel.clearSearch()
            }
            uiState.bottomTab != BottomTab.HOME -> viewModel.selectBottomTab(BottomTab.HOME)
            uiState.topPill != TopPill.HOME -> viewModel.selectTopPill(TopPill.HOME)
        }
    }

    if (showAccountDialog) {
        val session = uiState.authSession
        AlertDialog(
            containerColor = Color(0xFF212121),
            onDismissRequest = { showAccountDialog = false },
            title = {
                Text(
                    text = if (session.isLoggedIn) {
                        session.accountName.ifBlank { "Signed in to YouTube" }
                    } else "Account",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    if (session.isLoggedIn) {
                        if (session.accountHandle.isNotBlank()) {
                            Text(text = session.accountHandle, color = TextMuted)
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        Text(
                            text = "Home, Shorts, Posts, Subscriptions & Playlists are synced.",
                            color = Color(0xFFDCDCDC)
                        )
                    } else {
                        Text(
                            text = "Sign in to load your YouTube subscriptions, playlists, and personalized algorithm feed.",
                            color = Color(0xFFDCDCDC)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAccountDialog = false
                        if (session.isLoggedIn) viewModel.logout() else showLoginScreen = true
                    }
                ) {
                    Text(
                        text = if (session.isLoggedIn) "Sign out" else "Sign in",
                        color = AccentRed
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showAccountDialog = false }) {
                    Text("Close", color = Color.White)
                }
            }
        )
    }

    if (showCreateSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCreateSheet = false },
            sheetState = sheetState,
            containerColor = Color(0xFF212121)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "Quick Actions",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(12.dp))
                SheetActionRow("Search YouTube") {
                    showCreateSheet = false
                    isSearchOpen = true
                    viewModel.selectBottomTab(BottomTab.HOME)
                }
                SheetActionRow("Refresh Feed") {
                    showCreateSheet = false
                    viewModel.refreshCurrentView()
                }
                SheetActionRow("Explore Shorts") {
                    showCreateSheet = false
                    viewModel.selectBottomTab(BottomTab.SHORTS)
                }
                SheetActionRow(
                    if (uiState.authSession.isLoggedIn) "Manage Account" else "Sign in to YouTube"
                ) {
                    showCreateSheet = false
                    if (uiState.authSession.isLoggedIn) showAccountDialog = true else showLoginScreen = true
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        // Main Content Area
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                uiState.showAllSubscriptions -> {
                    AllSubscriptionsScreen(
                        channels = uiState.allChannels.ifEmpty { uiState.channels },
                        sortMode = uiState.sortMode,
                        onSortChange = viewModel::setSortMode,
                        onBack = viewModel::closeAllSubscriptions,
                        onSearchClick = {
                            viewModel.closeAllSubscriptions()
                            viewModel.selectBottomTab(BottomTab.HOME)
                            isSearchOpen = true
                        },
                        onChannelClick = { ch ->
                            viewModel.closeAllSubscriptions()
                            viewModel.search(ch.name)
                        }
                    )
                }

                uiState.selectedPlaylist != null -> {
                    val pl = uiState.selectedPlaylist!!
                    Column(modifier = Modifier.fillMaxSize().background(BgDark)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .height(54.dp)
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = viewModel::closePlaylist) {
                                Icon(AppIcons.ArrowBack, contentDescription = "Back", tint = Color.White)
                            }
                            Text(
                                text = pl.title,
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        VideoListFeed(
                            videos = uiState.videos,
                            isLoading = uiState.isLoading,
                            isRefreshing = uiState.isRefreshing,
                            isLoadingMore = uiState.isLoadingMore,
                            error = uiState.error,
                            listState = listState,
                            isMusicStyle = false,
                            onRefresh = viewModel::refreshCurrentView,
                            onVideoClick = { toast("Selected: ${it.videoId}") }
                        )
                    }
                }

                uiState.bottomTab == BottomTab.SHORTS -> {
                    ShortsScreen(
                        shorts = uiState.shorts,
                        initialVideoId = uiState.initialShortId,
                        isLoading = uiState.isShortsLoading,
                        error = uiState.shortsError,
                        onRetry = viewModel::loadShorts,
                        onLoadMore = viewModel::loadMoreShorts,
                        onSearchClick = {
                            viewModel.selectBottomTab(BottomTab.HOME)
                            isSearchOpen = true
                        },
                        onActionMessage = toast
                    )
                }

                uiState.bottomTab == BottomTab.YOU -> {
                    YouLibraryScreen(
                        uiState = uiState,
                        selectedFilter = selectedYouFilter,
                        onSelectFilter = { selectedYouFilter = it },
                        onAccountClick = {
                            if (uiState.authSession.isLoggedIn) showAccountDialog = true
                            else showLoginScreen = true
                        },
                        onSearchClick = {
                            viewModel.selectBottomTab(BottomTab.HOME)
                            isSearchOpen = true
                        },
                        onBellClick = { toast("Notifications") },
                        onPlaylistClick = viewModel::openPlaylist,
                        onSignInClick = { showLoginScreen = true }
                    )
                }

                else -> {
                    Column(modifier = Modifier.fillMaxSize().background(BgDark)) {
                        MainTopBar(
                            isSearchOpen = isSearchOpen,
                            searchText = searchText,
                            onSearchTextChange = { searchText = it },
                            onSubmitSearch = {
                                keyboard?.hide()
                                viewModel.search(searchText)
                            },
                            onOpenSearch = { isSearchOpen = true },
                            onCloseSearch = {
                                isSearchOpen = false
                                searchText = ""
                                if (uiState.activeQuery != null) viewModel.clearSearch()
                            },
                            onBellClick = { toast("Notifications") }
                        )

                        if (uiState.activeQuery == null) {
                            TopPillStrip(
                                selectedPill = uiState.topPill,
                                onPlusClick = { viewModel.selectTopPill(TopPill.MORE) },
                                onSelectPill = viewModel::selectTopPill
                            )
                            if (uiState.topPill == TopPill.MORE && uiState.chips.isNotEmpty()) {
                                TopicChipsRow(
                                    chips = uiState.chips,
                                    selectedChipTitle = uiState.selectedChipTitle,
                                    onSelectChip = viewModel::selectChip
                                )
                            }
                        }

                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when {
                                uiState.activeQuery != null -> {
                                    VideoListFeed(
                                        videos = uiState.videos,
                                        isLoading = uiState.isLoading,
                                        isRefreshing = uiState.isRefreshing,
                                        isLoadingMore = uiState.isLoadingMore,
                                        error = uiState.error,
                                        listState = listState,
                                        isMusicStyle = false,
                                        onRefresh = viewModel::refreshCurrentView,
                                        onVideoClick = { toast("Selected: ${it.videoId}") }
                                    )
                                }

                                uiState.topPill == TopPill.HOME || uiState.topPill == TopPill.MORE -> {
                                    HomeMixedFeed(
                                        entries = uiState.homeEntries,
                                        isLoading = uiState.isLoading,
                                        isRefreshing = uiState.isRefreshing,
                                        isLoadingMore = uiState.isLoadingMore,
                                        error = uiState.error,
                                        listState = listState,
                                        onRefresh = viewModel::refreshCurrentView,
                                        onVideoClick = { toast("Selected: ${it.videoId}") },
                                        onShortClick = viewModel::openShortInShortsTab
                                    )
                                }

                                uiState.topPill == TopPill.POSTS -> {
                                    PostsFeed(
                                        uiState = uiState,
                                        listState = listState,
                                        onRefresh = viewModel::refreshCurrentView,
                                        onSignInClick = { showLoginScreen = true },
                                        onPostClick = { toast("Post: ${it.authorHandle}") }
                                    )
                                }

                                uiState.topPill == TopPill.SUBS -> {
                                    if (!uiState.authSession.isLoggedIn) {
                                        EmptySignInState(
                                            message = "Sign in to view your subscriptions feed",
                                            onSignInClick = { showLoginScreen = true }
                                        )
                                    } else {
                                        VideoListFeed(
                                            videos = uiState.videos,
                                            isLoading = uiState.isLoading,
                                            isRefreshing = uiState.isRefreshing,
                                            isLoadingMore = uiState.isLoadingMore,
                                            error = uiState.error,
                                            listState = listState,
                                            isMusicStyle = false,
                                            headerContent = {
                                                ChannelAvatarStrip(
                                                    channels = uiState.channels,
                                                    isLiveStyle = false,
                                                    showAllButton = true,
                                                    onAllClick = viewModel::openAllSubscriptions,
                                                    onChannelClick = { ch -> viewModel.search(ch.name) }
                                                )
                                            },
                                            onRefresh = viewModel::refreshCurrentView,
                                            onVideoClick = { toast("Selected: ${it.videoId}") }
                                        )
                                    }
                                }

                                uiState.topPill == TopPill.LIVE -> {
                                    val liveChannels = remember(uiState.videos) {
                                        uiState.videos.distinctBy { it.channelName }.take(10).mapIndexed { idx, v ->
                                            com.mytube.app.data.innertube.SubscribedChannel(
                                                channelId = "live_$idx",
                                                name = v.channelName.ifBlank { "Live" },
                                                handle = v.displayHandle,
                                                avatarUrl = v.channelAvatarUrl,
                                                isLive = true
                                            )
                                        }
                                    }
                                    VideoListFeed(
                                        videos = uiState.videos,
                                        isLoading = uiState.isLoading,
                                        isRefreshing = uiState.isRefreshing,
                                        isLoadingMore = uiState.isLoadingMore,
                                        error = uiState.error,
                                        listState = listState,
                                        isMusicStyle = false,
                                        headerContent = {
                                            ChannelAvatarStrip(
                                                channels = liveChannels,
                                                isLiveStyle = true,
                                                showAllButton = false,
                                                onChannelClick = { ch -> viewModel.search(ch.name) }
                                            )
                                        },
                                        onRefresh = viewModel::refreshCurrentView,
                                        onVideoClick = { toast("Live: ${it.videoId}") }
                                    )
                                }

                                uiState.topPill == TopPill.MUSIC -> {
                                    VideoListFeed(
                                        videos = uiState.videos,
                                        isLoading = uiState.isLoading,
                                        isRefreshing = uiState.isRefreshing,
                                        isLoadingMore = uiState.isLoadingMore,
                                        error = uiState.error,
                                        listState = listState,
                                        isMusicStyle = true,
                                        onRefresh = viewModel::refreshCurrentView,
                                        onVideoClick = { toast("Music: ${it.videoId}") }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Fixed Bottom Navigation Bar matching all screenshots
        ModernBottomNavBar(
            selectedTab = uiState.bottomTab,
            avatarUrl = uiState.authSession.avatarUrl,
            isLoggedIn = uiState.authSession.isLoggedIn,
            onSelectTab = viewModel::selectBottomTab,
            onCreateClick = { showCreateSheet = true }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeMixedFeed(
    entries: List<HomeFeedEntry>,
    isLoading: Boolean,
    isRefreshing: Boolean,
    isLoadingMore: Boolean,
    error: String?,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onRefresh: () -> Unit,
    onVideoClick: (VideoItem) -> Unit,
    onShortClick: (VideoItem) -> Unit
) {
    when {
        isLoading && entries.isEmpty() -> {
            Box(modifier = Modifier.fillMaxSize()) {
                CircularProgressIndicator(color = AccentRed, modifier = Modifier.align(Alignment.Center))
            }
        }
        error != null && entries.isEmpty() -> {
            ErrorRetryBox(message = error, onRetry = onRefresh)
        }
        else -> {
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(
                        items = entries,
                        key = { it.key },
                        contentType = { if (it is HomeFeedEntry.ShortsPairEntry) "shorts_pair" else "video" }
                    ) { entry ->
                        when (entry) {
                            is HomeFeedEntry.ShortsPairEntry -> {
                                ShortsPairCard(
                                    left = entry.left,
                                    right = entry.right,
                                    onShortClick = onShortClick
                                )
                            }
                            is HomeFeedEntry.VideoCardEntry -> {
                                ModernVideoCard(
                                    video = entry.video,
                                    onClick = { onVideoClick(entry.video) }
                                )
                            }
                        }
                    }
                    if (isLoadingMore) {
                        item(key = "home_more") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = AccentRed,
                                    modifier = Modifier.size(26.dp),
                                    strokeWidth = 2.5.dp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoListFeed(
    videos: List<VideoItem>,
    isLoading: Boolean,
    isRefreshing: Boolean,
    isLoadingMore: Boolean,
    error: String?,
    listState: androidx.compose.foundation.lazy.LazyListState,
    isMusicStyle: Boolean,
    headerContent: (@Composable () -> Unit)? = null,
    onRefresh: () -> Unit,
    onVideoClick: (VideoItem) -> Unit
) {
    when {
        isLoading && videos.isEmpty() -> {
            Box(modifier = Modifier.fillMaxSize()) {
                CircularProgressIndicator(color = AccentRed, modifier = Modifier.align(Alignment.Center))
            }
        }
        error != null && videos.isEmpty() -> {
            ErrorRetryBox(message = error, onRetry = onRefresh)
        }
        else -> {
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (headerContent != null) {
                        item(key = "header") { headerContent() }
                    }
                    items(
                        items = videos,
                        key = { it.videoId },
                        contentType = { "video" }
                    ) { video ->
                        ModernVideoCard(
                            video = video,
                            isMusicStyle = isMusicStyle,
                            onClick = { onVideoClick(video) }
                        )
                    }
                    if (isLoadingMore) {
                        item(key = "load_more") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = AccentRed,
                                    modifier = Modifier.size(26.dp),
                                    strokeWidth = 2.5.dp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PostsFeed(
    uiState: FeedUiState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onRefresh: () -> Unit,
    onSignInClick: () -> Unit,
    onPostClick: (com.mytube.app.data.innertube.CommunityPost) -> Unit
) {
    when {
        !uiState.authSession.isLoggedIn && uiState.posts.isEmpty() -> {
            EmptySignInState(
                message = "Sign in to view community Posts from creators you follow",
                onSignInClick = onSignInClick
            )
        }
        uiState.isLoading && uiState.posts.isEmpty() -> {
            Box(modifier = Modifier.fillMaxSize()) {
                CircularProgressIndicator(color = AccentRed, modifier = Modifier.align(Alignment.Center))
            }
        }
        uiState.posts.isEmpty() -> {
            ErrorRetryBox(
                message = uiState.error ?: "No community posts found right now",
                onRetry = onRefresh
            )
        }
        else -> {
            PullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(items = uiState.posts, key = { it.postId }) { post ->
                        CommunityPostCard(post = post, onClick = { onPostClick(post) })
                    }
                }
            }
        }
    }
}

@Composable
private fun YouLibraryScreen(
    uiState: FeedUiState,
    selectedFilter: String,
    onSelectFilter: (String) -> Unit,
    onAccountClick: () -> Unit,
    onSearchClick: () -> Unit,
    onBellClick: () -> Unit,
    onPlaylistClick: (com.mytube.app.data.innertube.PlaylistItem) -> Unit,
    onSignInClick: () -> Unit
) {
    val filters = listOf("Recents", "Downloaded", "Playlists", "Music")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        // Top header matching Screenshot 10
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(54.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(PillBg)
                    .clickable(onClick = onAccountClick)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (uiState.authSession.isLoggedIn && uiState.authSession.accountName.isNotBlank()) {
                        uiState.authSession.accountName.take(14)
                    } else "Accounts",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            BellWithBadge(badgeText = "9+", onClick = onBellClick)
            IconButton(onClick = onSearchClick) {
                Icon(AppIcons.Search, contentDescription = "Search", tint = Color.White, modifier = Modifier.size(23.dp))
            }
            IconButton(onClick = onAccountClick) {
                Icon(AppIcons.Settings, contentDescription = "Settings", tint = Color.White, modifier = Modifier.size(23.dp))
            }
        }

        // Filter Chips matching Screenshot 10
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(items = filters, key = { it }) { filter ->
                val isSelected = selectedFilter == filter
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) Color(0xFF3A3A3A) else PillBg)
                        .clickable { onSelectFilter(filter) }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = filter,
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (filter == "Recents") {
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = AppIcons.ChevronDown,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        if (!uiState.authSession.isLoggedIn) {
            EmptySignInState(
                message = "Sign in to access Liked videos, Watch later, Saved Shorts & Playlists",
                onSignInClick = onSignInClick
            )
        } else if (uiState.isLoading && uiState.playlists.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize()) {
                CircularProgressIndicator(color = AccentRed, modifier = Modifier.align(Alignment.Center))
            }
        } else {
            val filtered = remember(uiState.playlists, selectedFilter) {
                when (selectedFilter) {
                    "Playlists" -> uiState.playlists.filter {
                        it.playlistId != "LL" && it.playlistId != "WL"
                    }
                    "Music" -> uiState.playlists.filter {
                        it.title.contains("music", ignoreCase = true) ||
                            it.title.contains("song", ignoreCase = true)
                    }
                    else -> uiState.playlists
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)
            ) {
                items(items = filtered, key = { it.playlistId }) { pl ->
                    StackedPlaylistCard(
                        item = pl,
                        onClick = { onPlaylistClick(pl) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ErrorRetryBox(
    message: String,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(text = message, color = TextMuted)
        Spacer(modifier = Modifier.height(12.dp))
        Button(onClick = onRetry) {
            Text("Retry")
        }
    }
}

@Composable
private fun SheetActionRow(
    title: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, color = Color.White, fontSize = 16.sp)
    }
}
