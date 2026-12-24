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
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mytube.app.data.innertube.CommunityPost
import com.mytube.app.data.innertube.HomeFeedEntry
import com.mytube.app.data.innertube.PlaylistItem
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.ui.components.AccentRed
import com.mytube.app.ui.components.AllSubscriptionsScreen
import com.mytube.app.ui.components.AppIcons
import com.mytube.app.ui.components.BellWithBadge
import com.mytube.app.ui.components.BgDark
import com.mytube.app.ui.components.ChannelAvatarStrip
import com.mytube.app.ui.components.CommunityPostCard
import com.mytube.app.ui.components.EmptySignInState
import com.mytube.app.ui.components.FeedShimmerPlaceholder
import com.mytube.app.ui.components.MainTopBar
import com.mytube.app.ui.components.ModernBottomNavBar
import com.mytube.app.ui.components.ModernVideoCard
import com.mytube.app.ui.components.NotificationsSheet
import com.mytube.app.ui.components.PillBg
import com.mytube.app.ui.components.PlaylistShimmerPlaceholder
import com.mytube.app.ui.components.ShortsPairCard
import com.mytube.app.ui.components.StackedPlaylistCard
import com.mytube.app.ui.components.TextMuted
import com.mytube.app.ui.components.TopPillStrip
import com.mytube.app.ui.components.TopicChipsRow
import com.mytube.app.ui.player.PlayerScreen
import com.mytube.app.ui.player.VideoOptionsSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val listState = rememberLazyListState()

    var isSearchOpen by rememberSaveable { mutableStateOf(false) }
    var showLoginScreen by rememberSaveable { mutableStateOf(false) }
    var showAccountDialog by rememberSaveable { mutableStateOf(false) }
    var showCreateSheet by rememberSaveable { mutableStateOf(false) }
    var showNotificationsSheet by rememberSaveable { mutableStateOf(false) }
    var cardOverflowVideo by remember { mutableStateOf<VideoItem?>(null) }

    val toast: (String) -> Unit = { msg ->
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(uiState.scrollToTopTrigger) {
        if (uiState.scrollToTopTrigger > 0 && !isSearchOpen) {
            listState.scrollToItem(0)
        }
    }

    // Trigger next page earlier (8 items before bottom) so user never hits a bottom spinner
    val shouldLoadMore by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 8
        }
    }

    LaunchedEffect(shouldLoadMore, uiState.hasMore, uiState.isLoadingMore, uiState.isLoading, isSearchOpen) {
        if (!isSearchOpen && shouldLoadMore && uiState.hasMore && !uiState.isLoadingMore && !uiState.isLoading) {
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

    // Full-screen video player (YouTube watch page)
    val activeVideo = uiState.activeVideo
    if (activeVideo != null) {
        PlayerScreen(
            seed = activeVideo,
            onClose = viewModel::closePlayer,
            onOpenChannel = { channel ->
                viewModel.closePlayer()
                viewModel.openChannel(channel)
            },
            onMessage = toast
        )
        return
    }

    // Options bottom sheet for feed video cards (Download / Save / Report ...)
    cardOverflowVideo?.let { overflowVideo ->
        VideoOptionsSheet(
            video = overflowVideo,
            onDismiss = { cardOverflowVideo = null },
            onAction = { label ->
                cardOverflowVideo = null
                when (label) {
                    "Share" -> {
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                            .apply {
                                type = "text/plain"
                                putExtra(
                                    android.content.Intent.EXTRA_TEXT,
                                    "https://youtu.be/${overflowVideo.videoId}"
                                )
                            }
                        runCatching {
                            context.startActivity(
                                android.content.Intent.createChooser(send, "Share")
                            )
                        }.onFailure { toast("Share") }
                    }
                    else -> toast(label)
                }
            }
        )
    }

    if (isSearchOpen) {
        SearchScreen(
            uiState = uiState,
            onQueryChange = viewModel::fetchSearchSuggestions,
            onSubmitSearch = viewModel::search,
            onRemoveRecent = viewModel::removeRecentSearch,
            onLoadMore = viewModel::loadMoreSearch,
            onRefresh = { uiState.activeQuery?.let(viewModel::search) },
            onVideoClick = viewModel::openVideo,
            onClose = {
                isSearchOpen = false
                viewModel.clearSearch()
            }
        )
        return
    }

    BackHandler(
        enabled = uiState.showAllSubscriptions ||
            uiState.selectedPlaylist != null ||
            uiState.selectedChannel != null ||
            uiState.bottomTab != BottomTab.HOME ||
            uiState.topPill != TopPill.HOME
    ) {
        when {
            uiState.selectedChannel != null -> viewModel.closeChannel()
            uiState.showAllSubscriptions -> viewModel.closeAllSubscriptions()
            uiState.selectedPlaylist != null -> viewModel.closePlaylist()
            uiState.bottomTab != BottomTab.HOME -> viewModel.selectBottomTab(BottomTab.HOME)
            uiState.topPill != TopPill.HOME -> viewModel.selectTopPill(TopPill.HOME)
        }
    }

    if (showNotificationsSheet) {
        NotificationsSheet(
            notifications = uiState.notifications,
            isLoading = uiState.isNotificationsLoading,
            isLoggedIn = uiState.authSession.isLoggedIn,
            onDismiss = { showNotificationsSheet = false },
            onSignInClick = { showLoginScreen = true },
            onNotificationClick = { n ->
                showNotificationsSheet = false
                if (n.videoId.isNotBlank()) {
                    viewModel.openVideoById(n.videoId, n.message, n.thumbnailUrl)
                }
            }
        )
    }

    if (showAccountDialog) {
        val session = uiState.authSession
        AlertDialog(
            containerColor = Color(0xFF212121),
            onDismissRequest = { showAccountDialog = false },
            title = {
                Text(
                    text = if (session.isLoggedIn) {
                        session.accountName.ifBlank { "YouTube Account" }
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
                            text = "Connected directly to your YouTube account.",
                            color = Color(0xFFDCDCDC)
                        )
                    } else {
                        Text(
                            text = "Sign in to load your real YouTube feed, subscriptions, playlists, and history.",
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
                }
                SheetActionRow("Refresh Feed") {
                    showCreateSheet = false
                    viewModel.refreshCurrentView()
                }
                SheetActionRow("Watch History") {
                    showCreateSheet = false
                    viewModel.selectBottomTab(BottomTab.YOU)
                    viewModel.selectYouFilter(YouFilter.HISTORY)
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

    val openNotifications: () -> Unit = {
        showNotificationsSheet = true
        viewModel.loadNotifications()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                uiState.selectedChannel != null -> {
                    val ch = uiState.selectedChannel!!
                    Column(modifier = Modifier.fillMaxSize().background(BgDark)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .height(54.dp)
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = viewModel::closeChannel) {
                                Icon(AppIcons.ArrowBack, contentDescription = "Back", tint = Color.White)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ch.name,
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                if (ch.handle.isNotBlank()) {
                                    Text(text = ch.handle, color = TextMuted, fontSize = 12.sp)
                                }
                            }
                        }
                        VideoListFeed(
                            videos = uiState.detailVideos,
                            isLoading = uiState.isLoading,
                            isRefreshing = uiState.isRefreshing,
                            isLoadingMore = uiState.isLoadingMore,
                            error = uiState.error,
                            listState = listState,
                            isMusicStyle = false,
                            onRefresh = viewModel::refreshCurrentView,
                            onVideoClick = viewModel::openVideo,
                            onVideoOverflow = { cardOverflowVideo = it }
                        )
                    }
                }

                uiState.showAllSubscriptions -> {
                    AllSubscriptionsScreen(
                        channels = uiState.allChannels.ifEmpty { uiState.channels },
                        isLoading = uiState.isLoadingAllChannels,
                        sortMode = uiState.sortMode,
                        onSortChange = viewModel::setSortMode,
                        onBack = viewModel::closeAllSubscriptions,
                        onSearchClick = { isSearchOpen = true },
                        onChannelClick = viewModel::openChannel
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
                            videos = uiState.detailVideos,
                            isLoading = uiState.isLoading,
                            isRefreshing = uiState.isRefreshing,
                            isLoadingMore = uiState.isLoadingMore,
                            error = uiState.error,
                            listState = listState,
                            isMusicStyle = false,
                            onRefresh = viewModel::refreshCurrentView,
                            onVideoClick = viewModel::openVideo,
                            onVideoOverflow = { cardOverflowVideo = it }
                        )
                    }
                }

                uiState.bottomTab == BottomTab.SHORTS -> {
                    ShortsScreen(
                        shorts = uiState.shorts,
                        shortDetailsMap = uiState.shortDetails,
                        initialVideoId = uiState.initialShortId,
                        refreshTrigger = uiState.shortsRefreshTrigger,
                        isLoading = uiState.isShortsLoading,
                        error = uiState.shortsError,
                        onRefresh = { viewModel.loadShorts(forceRefresh = true) },
                        onShortVisible = viewModel::loadShortDetails,
                        onLoadMore = viewModel::loadMoreShorts,
                        onSearchClick = { isSearchOpen = true },
                        onActionMessage = toast
                    )
                }

                uiState.bottomTab == BottomTab.YOU -> {
                    YouLibraryScreen(
                        uiState = uiState,
                        listState = listState,
                        onSelectFilter = viewModel::selectYouFilter,
                        onAccountClick = {
                            if (uiState.authSession.isLoggedIn) showAccountDialog = true
                            else showLoginScreen = true
                        },
                        onSearchClick = { isSearchOpen = true },
                        onBellClick = openNotifications,
                        onPlaylistClick = viewModel::openPlaylist,
                        onVideoClick = viewModel::openVideo,
                        onVideoOverflow = { cardOverflowVideo = it },
                        onRefresh = viewModel::refreshCurrentView,
                        onSignInClick = { showLoginScreen = true }
                    )
                }

                else -> {
                    Column(modifier = Modifier.fillMaxSize().background(BgDark)) {
                        MainTopBar(
                            unseenNotificationCount = uiState.unseenNotificationCount,
                            onOpenSearch = { isSearchOpen = true },
                            onBellClick = openNotifications
                        )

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

                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when (uiState.topPill) {
                                TopPill.HOME, TopPill.MORE -> {
                                    HomeMixedFeed(
                                        entries = uiState.homeEntries,
                                        isLoading = uiState.isLoading,
                                        isRefreshing = uiState.isRefreshing,
                                        isLoadingMore = uiState.isLoadingMore,
                                        error = uiState.error,
                                        listState = listState,
                                        onRefresh = viewModel::refreshCurrentView,
                                        onVideoClick = viewModel::openVideo,
                                        onVideoOverflow = { cardOverflowVideo = it },
                                        onShortClick = viewModel::openShortInShortsTab
                                    )
                                }

                                TopPill.POSTS -> {
                                    PostsFeed(
                                        uiState = uiState,
                                        listState = listState,
                                        onRefresh = viewModel::refreshCurrentView,
                                        onSignInClick = { showLoginScreen = true },
                                        onPostClick = { toast("Post: ${it.authorHandle}") }
                                    )
                                }

                                TopPill.SUBS -> {
                                    if (!uiState.authSession.isLoggedIn) {
                                        EmptySignInState(
                                            message = "Sign in to view your subscriptions feed",
                                            onSignInClick = { showLoginScreen = true }
                                        )
                                    } else {
                                        VideoListFeed(
                                            videos = uiState.subsVideos,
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
                                                    onChannelClick = viewModel::openChannel
                                                )
                                            },
                                            onRefresh = viewModel::refreshCurrentView,
                                            onVideoClick = viewModel::openVideo,
                                            onVideoOverflow = { cardOverflowVideo = it }
                                        )
                                    }
                                }

                                TopPill.LIVE -> {
                                    VideoListFeed(
                                        videos = uiState.liveVideos,
                                        isLoading = uiState.isLoading,
                                        isRefreshing = uiState.isRefreshing,
                                        isLoadingMore = uiState.isLoadingMore,
                                        error = uiState.error,
                                        listState = listState,
                                        isMusicStyle = false,
                                        headerContent = {
                                            ChannelAvatarStrip(
                                                channels = uiState.liveChannels,
                                                isLiveStyle = true,
                                                showAllButton = false,
                                                onChannelClick = viewModel::openChannel
                                            )
                                        },
                                        onRefresh = viewModel::refreshCurrentView,
                                        onVideoClick = viewModel::openVideo,
                                        onVideoOverflow = { cardOverflowVideo = it }
                                    )
                                }

                                TopPill.MUSIC -> {
                                    VideoListFeed(
                                        videos = uiState.musicVideos,
                                        isLoading = uiState.isLoading,
                                        isRefreshing = uiState.isRefreshing,
                                        isLoadingMore = uiState.isLoadingMore,
                                        error = uiState.error,
                                        listState = listState,
                                        isMusicStyle = true,
                                        onRefresh = viewModel::refreshCurrentView,
                                        onVideoClick = viewModel::openVideo,
                                        onVideoOverflow = { cardOverflowVideo = it }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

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
    listState: LazyListState,
    onRefresh: () -> Unit,
    onVideoClick: (VideoItem) -> Unit,
    onVideoOverflow: ((VideoItem) -> Unit)? = null,
    onShortClick: (VideoItem) -> Unit
) {
    when {
        isLoading && entries.isEmpty() -> {
            FeedShimmerPlaceholder(showShortsPairFirst = true)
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
                                    onClick = { onVideoClick(entry.video) },
                                    onOverflowClick = onVideoOverflow
                                )
                            }
                        }
                    }
                    if (isLoadingMore) {
                        item(key = "home_more") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = AccentRed,
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp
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
internal fun VideoListFeed(
    videos: List<VideoItem>,
    isLoading: Boolean,
    isRefreshing: Boolean,
    isLoadingMore: Boolean,
    error: String?,
    listState: LazyListState,
    isMusicStyle: Boolean,
    headerContent: (@Composable () -> Unit)? = null,
    onRefresh: () -> Unit,
    onVideoClick: (VideoItem) -> Unit,
    onVideoOverflow: ((VideoItem) -> Unit)? = null
) {
    when {
        isLoading && videos.isEmpty() -> {
            FeedShimmerPlaceholder(showShortsPairFirst = false)
        }
        error != null && videos.isEmpty() -> {
            ErrorRetryBox(message = error, onRetry = onRefresh)
        }
        videos.isEmpty() -> {
            ErrorRetryBox(message = "No videos available", onRetry = onRefresh)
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
                            onClick = { onVideoClick(video) },
                            onOverflowClick = onVideoOverflow
                        )
                    }
                    if (isLoadingMore) {
                        item(key = "load_more") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = AccentRed,
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp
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
    listState: LazyListState,
    onRefresh: () -> Unit,
    onSignInClick: () -> Unit,
    onPostClick: (CommunityPost) -> Unit
) {
    when {
        !uiState.authSession.isLoggedIn && uiState.posts.isEmpty() -> {
            EmptySignInState(
                message = "Sign in to view community Posts from channels you follow",
                onSignInClick = onSignInClick
            )
        }
        uiState.isLoading && uiState.posts.isEmpty() -> {
            FeedShimmerPlaceholder(showShortsPairFirst = false)
        }
        uiState.posts.isEmpty() -> {
            ErrorRetryBox(
                message = uiState.error ?: "No community posts from your subscriptions right now",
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
    listState: LazyListState,
    onSelectFilter: (YouFilter) -> Unit,
    onAccountClick: () -> Unit,
    onSearchClick: () -> Unit,
    onBellClick: () -> Unit,
    onPlaylistClick: (PlaylistItem) -> Unit,
    onVideoClick: (VideoItem) -> Unit,
    onVideoOverflow: ((VideoItem) -> Unit)? = null,
    onRefresh: () -> Unit,
    onSignInClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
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
                        uiState.authSession.accountName.take(16)
                    } else "Sign in",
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
            BellWithBadge(unseenCount = uiState.unseenNotificationCount, onClick = onBellClick)
            IconButton(onClick = onSearchClick) {
                Icon(AppIcons.Search, contentDescription = "Search", tint = Color.White, modifier = Modifier.size(23.dp))
            }
            IconButton(onClick = onAccountClick) {
                Icon(AppIcons.Settings, contentDescription = "Account", tint = Color.White, modifier = Modifier.size(23.dp))
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(items = YouFilter.entries, key = { it.name }) { filter ->
                val isSelected = uiState.youFilter == filter
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) Color.White else PillBg)
                        .clickable { onSelectFilter(filter) }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = filter.label,
                        color = if (isSelected) Color.Black else Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        if (!uiState.authSession.isLoggedIn) {
            EmptySignInState(
                message = "Sign in to load your YouTube playlists, watch history, liked videos & watch later",
                onSignInClick = onSignInClick
            )
        } else if (uiState.youFilter == YouFilter.PLAYLISTS) {
            when {
                uiState.isLoading && uiState.playlists.isEmpty() -> {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        PlaylistShimmerPlaceholder()
                    }
                }
                uiState.playlists.isEmpty() -> {
                    ErrorRetryBox(
                        message = uiState.error ?: "No playlists found in your account",
                        onRetry = onRefresh
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)
                    ) {
                        items(items = uiState.playlists, key = { it.playlistId }) { pl ->
                            StackedPlaylistCard(
                                item = pl,
                                onClick = { onPlaylistClick(pl) }
                            )
                        }
                    }
                }
            }
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                VideoListFeed(
                    videos = uiState.detailVideos,
                    isLoading = uiState.isLoading,
                    isRefreshing = uiState.isRefreshing,
                    isLoadingMore = uiState.isLoadingMore,
                    error = uiState.error,
                    listState = listState,
                    isMusicStyle = false,
                    onRefresh = onRefresh,
                    onVideoClick = onVideoClick,
                    onVideoOverflow = onVideoOverflow
                )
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
