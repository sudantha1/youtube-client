package com.mytube.app.ui

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.mytube.app.data.cache.LocalLibrarySnapshot
import com.mytube.app.data.cache.LocalLibraryStore
import com.mytube.app.data.cache.WatchedVideoEntry
import com.mytube.app.data.innertube.CommunityPost
import com.mytube.app.data.innertube.HomeFeedEntry
import com.mytube.app.data.innertube.PlaylistItem
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.player.PlaybackController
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
import com.mytube.app.ui.components.ShortsShelfRow
import com.mytube.app.ui.components.StackedPlaylistCard
import com.mytube.app.ui.components.TextMuted
import com.mytube.app.ui.components.TopPillStrip
import com.mytube.app.ui.components.TopicChipsRow
import com.mytube.app.ui.player.MiniPlayerBar
import com.mytube.app.ui.player.PlayerScreen
import com.mytube.app.ui.player.VideoOptionsSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val playbackSnapshot by PlaybackController.snapshot.collectAsState()
    val localLibrary by LocalLibraryStore.state.collectAsState()

    val context = LocalContext.current
    val listState = rememberLazyListState()

    var isSearchOpen by rememberSaveable { mutableStateOf(false) }
    var showLoginScreen by rememberSaveable { mutableStateOf(false) }
    var showAccountDialog by rememberSaveable { mutableStateOf(false) }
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

    val shouldLoadMore by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 7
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

    // Expanded Full-Screen YouTube Watch Player
    val activeVideo = playbackSnapshot.activeVideo
    if (activeVideo != null && playbackSnapshot.isExpanded) {
        PlayerScreen(
            seed = activeVideo,
            onMinimize = viewModel::minimizePlayer,
            onOpenChannel = { channel ->
                viewModel.minimizePlayer()
                isSearchOpen = false
                viewModel.openChannel(channel)
            },
            onMessage = toast
        )
        return
    }

    cardOverflowVideo?.let { overflowVideo ->
        VideoOptionsSheet(
            video = overflowVideo,
            onDismiss = { cardOverflowVideo = null },
            onAction = { label ->
                cardOverflowVideo = null
                when (label) {
                    "Share" -> {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "https://youtu.be/${overflowVideo.videoId}")
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(send, "Share"))
                        }.onFailure { toast("Share") }
                    }
                    "Save to Watch later", "Save to playlist" -> {
                        val saved = LocalLibraryStore.toggleWatchLater(overflowVideo)
                        toast(if (saved) "Saved to Watch later" else "Removed from Watch later")
                    }
                    else -> toast(label)
                }
            }
        )
    }

    if (isSearchOpen) {
        Column(modifier = Modifier.fillMaxSize().background(BgDark)) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
            }
            if (activeVideo != null && !playbackSnapshot.isExpanded) {
                MiniPlayerBar(
                    snapshot = playbackSnapshot,
                    onExpand = PlaybackController::expandPlayer,
                    onTogglePlayPause = PlaybackController::togglePlayPause,
                    onNext = PlaybackController::skipNext,
                    onClose = PlaybackController::stopAndDismiss,
                    modifier = Modifier.navigationBarsPadding()
                )
            }
        }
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
                    } else "MyTube Settings & Account",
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
                            text = "Connected to your YouTube account.",
                            color = Color(0xFFDCDCDC),
                            fontSize = 14.sp
                        )
                    } else {
                        Text(
                            text = "Sign in to sync your personal YouTube subscriptions, cloud playlists & likes.",
                            color = Color(0xFFDCDCDC),
                            fontSize = 14.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(color = Color(0xFF343434))
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { PlaybackController.toggleBackgroundPlay() },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Background play", color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            Text("Keep playing with media notification", color = TextMuted, fontSize = 11.5.sp)
                        }
                        Switch(
                            checked = playbackSnapshot.backgroundPlayEnabled,
                            onCheckedChange = { PlaybackController.toggleBackgroundPlay() },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = Color.White
                            )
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
                        color = AccentRed,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showAccountDialog = false }) {
                    Text("Done", color = Color.White)
                }
            }
        )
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
                            if (ch.avatarUrl.isNotBlank()) {
                                AsyncImage(
                                    model = ch.avatarUrl,
                                    contentDescription = ch.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ch.name,
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (ch.handle.isNotBlank()) {
                                    Text(text = ch.handle, color = TextMuted, fontSize = 12.sp)
                                }
                            }
                            IconButton(onClick = { isSearchOpen = true }) {
                                Icon(AppIcons.Search, contentDescription = "Search", tint = Color.White)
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
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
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
                        onOpenChannel = viewModel::openChannel,
                        onActionMessage = toast
                    )
                }

                uiState.bottomTab == BottomTab.SUBSCRIPTIONS -> {
                    SubscriptionsTabScreen(
                        uiState = uiState,
                        listState = listState,
                        isPlayingInBackground = activeVideo != null && !playbackSnapshot.isExpanded,
                        onPlayingPillClick = PlaybackController::expandPlayer,
                        onOpenSearch = { isSearchOpen = true },
                        onBellClick = openNotifications,
                        onSignInClick = { showLoginScreen = true },
                        onAllChannelsClick = viewModel::openAllSubscriptions,
                        onChannelClick = viewModel::openChannel,
                        onRefresh = viewModel::refreshCurrentView,
                        onVideoClick = viewModel::openVideo,
                        onVideoOverflow = { cardOverflowVideo = it }
                    )
                }

                uiState.bottomTab == BottomTab.YOU -> {
                    YouLibraryScreen(
                        uiState = uiState,
                        localLibrary = localLibrary,
                        listState = listState,
                        onSelectFilter = viewModel::selectYouFilter,
                        onAccountClick = { showAccountDialog = true },
                        onSearchClick = { isSearchOpen = true },
                        onBellClick = openNotifications,
                        onPlaylistClick = viewModel::openPlaylist,
                        onVideoClick = viewModel::openVideo,
                        onShortClick = viewModel::openShortInShortsTab,
                        onVideoOverflow = { cardOverflowVideo = it },
                        onClearHistory = {
                            LocalLibraryStore.clearHistory()
                            toast("Watch history cleared")
                        },
                        onRefresh = viewModel::refreshCurrentView,
                        onSignInClick = { showLoginScreen = true }
                    )
                }

                else -> {
                    Column(modifier = Modifier.fillMaxSize().background(BgDark)) {
                        MainTopBar(
                            unseenNotificationCount = uiState.unseenNotificationCount,
                            isPlayingInBackground = activeVideo != null && !playbackSnapshot.isExpanded,
                            onPlayingPillClick = PlaybackController::expandPlayer,
                            onOpenSearch = { isSearchOpen = true },
                            onBellClick = openNotifications
                        )

                        // Sticky Category Filter Chips (authentic YouTube Home layout!)
                        if (uiState.chips.isNotEmpty() && uiState.topPill == TopPill.HOME) {
                            TopicChipsRow(
                                chips = uiState.chips,
                                selectedChipTitle = uiState.selectedChipTitle,
                                onExploreClick = viewModel::toggleExplorePills,
                                onSelectChip = viewModel::selectChip
                            )
                        }

                        AnimatedVisibility(
                            visible = uiState.showExplorePills || uiState.topPill != TopPill.HOME
                        ) {
                            TopPillStrip(
                                selectedPill = uiState.topPill,
                                onPlusClick = viewModel::toggleExplorePills,
                                onSelectPill = viewModel::selectTopPill
                            )
                        }

                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when (uiState.topPill) {
                                TopPill.HOME -> {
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
                                        onPostClick = { toast("Post by ${it.authorHandle.ifBlank { it.authorName }}") }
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

        // Docked Floating YouTube Mini-Player Bar (visible across all non-Shorts tabs!)
        AnimatedVisibility(
            visible = activeVideo != null && !playbackSnapshot.isExpanded && uiState.bottomTab != BottomTab.SHORTS,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
        ) {
            MiniPlayerBar(
                snapshot = playbackSnapshot,
                onExpand = PlaybackController::expandPlayer,
                onTogglePlayPause = PlaybackController::togglePlayPause,
                onNext = PlaybackController::skipNext,
                onClose = PlaybackController::stopAndDismiss
            )
        }

        ModernBottomNavBar(
            selectedTab = uiState.bottomTab,
            avatarUrl = uiState.authSession.avatarUrl,
            isLoggedIn = uiState.authSession.isLoggedIn,
            onSelectTab = viewModel::selectBottomTab
        )
    }
}

@Composable
private fun SubscriptionsTabScreen(
    uiState: FeedUiState,
    listState: LazyListState,
    isPlayingInBackground: Boolean,
    onPlayingPillClick: () -> Unit,
    onOpenSearch: () -> Unit,
    onBellClick: () -> Unit,
    onSignInClick: () -> Unit,
    onAllChannelsClick: () -> Unit,
    onChannelClick: (com.mytube.app.data.innertube.SubscribedChannel) -> Unit,
    onRefresh: () -> Unit,
    onVideoClick: (VideoItem) -> Unit,
    onVideoOverflow: (VideoItem) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().background(BgDark)) {
        MainTopBar(
            unseenNotificationCount = uiState.unseenNotificationCount,
            isPlayingInBackground = isPlayingInBackground,
            onPlayingPillClick = onPlayingPillClick,
            onOpenSearch = onOpenSearch,
            onBellClick = onBellClick
        )

        if (uiState.authSession.isLoggedIn) {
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
                        onAllClick = onAllChannelsClick,
                        onChannelClick = onChannelClick
                    )
                },
                onRefresh = onRefresh,
                onVideoClick = onVideoClick,
                onVideoOverflow = onVideoOverflow
            )
        } else {
            // Even when signed out, show a clean Sign-In card + Live creator streams!
            VideoListFeed(
                videos = uiState.liveVideos.ifEmpty { uiState.homeVideos },
                isLoading = uiState.isLoading && uiState.homeVideos.isEmpty(),
                isRefreshing = uiState.isRefreshing,
                isLoadingMore = uiState.isLoadingMore,
                error = uiState.error,
                listState = listState,
                isMusicStyle = false,
                headerContent = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF1C1C1C))
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Don't miss new videos",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Sign in to see updates from your favorite channels",
                                    color = TextMuted,
                                    fontSize = 12.5.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.White)
                                    .clickable(onClick = onSignInClick)
                                    .padding(horizontal = 15.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = "Sign in",
                                    color = Color.Black,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        if (uiState.liveChannels.isNotEmpty()) {
                            ChannelAvatarStrip(
                                channels = uiState.liveChannels,
                                isLiveStyle = true,
                                showAllButton = false,
                                onChannelClick = onChannelClick
                            )
                        }
                    }
                },
                onRefresh = onRefresh,
                onVideoClick = onVideoClick,
                onVideoOverflow = onVideoOverflow
            )
        }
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
    val library by LocalLibraryStore.state.collectAsState()
    val progressMap = remember(library.history) {
        library.history.associate { it.video.videoId to it.progressFraction }
    }

    when {
        isLoading && entries.isEmpty() -> {
            FeedShimmerPlaceholder(showShortsPairFirst = false)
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
                    contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(
                        items = entries,
                        key = { it.key },
                        contentType = { entry ->
                            when (entry) {
                                is HomeFeedEntry.ShortsShelfEntry -> "shorts_shelf"
                                is HomeFeedEntry.ShortsPairEntry -> "shorts_pair"
                                is HomeFeedEntry.VideoCardEntry -> "video"
                            }
                        }
                    ) { entry ->
                        when (entry) {
                            is HomeFeedEntry.ShortsShelfEntry -> {
                                ShortsShelfRow(
                                    shorts = entry.shorts,
                                    onShortClick = onShortClick
                                )
                            }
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
                                    watchedProgress = progressMap[entry.video.videoId] ?: 0f,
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
    val library by LocalLibraryStore.state.collectAsState()
    val progressMap = remember(library.history) {
        library.history.associate { it.video.videoId to it.progressFraction }
    }

    when {
        isLoading && videos.isEmpty() -> {
            FeedShimmerPlaceholder(showShortsPairFirst = false)
        }
        error != null && videos.isEmpty() -> {
            ErrorRetryBox(message = error, onRetry = onRefresh)
        }
        videos.isEmpty() -> {
            ErrorRetryBox(message = "No videos yet", onRetry = onRefresh)
        }
        else -> {
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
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
                            watchedProgress = progressMap[video.videoId] ?: 0f,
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
                message = uiState.error ?: "No community posts right now",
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
    localLibrary: LocalLibrarySnapshot,
    listState: LazyListState,
    onSelectFilter: (YouFilter) -> Unit,
    onAccountClick: () -> Unit,
    onSearchClick: () -> Unit,
    onBellClick: () -> Unit,
    onPlaylistClick: (PlaylistItem) -> Unit,
    onVideoClick: (VideoItem) -> Unit,
    onShortClick: (VideoItem) -> Unit,
    onVideoOverflow: ((VideoItem) -> Unit)? = null,
    onClearHistory: () -> Unit,
    onRefresh: () -> Unit,
    onSignInClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(54.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "You",
                color = Color.White,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.weight(1f))
            BellWithBadge(unseenCount = uiState.unseenNotificationCount, onClick = onBellClick)
            IconButton(onClick = onSearchClick) {
                Icon(AppIcons.Search, contentDescription = "Search", tint = Color.White, modifier = Modifier.size(23.dp))
            }
            IconButton(onClick = onAccountClick) {
                Icon(AppIcons.Settings, contentDescription = "Settings", tint = Color.White, modifier = Modifier.size(23.dp))
            }
        }

        // Filter Chips Row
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
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        when (uiState.youFilter) {
            YouFilter.OVERVIEW -> {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Profile Banner Card
                    item(key = "profile_card") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFF1A1A1A))
                                .clickable(onClick = if (uiState.authSession.isLoggedIn) onAccountClick else onSignInClick)
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (uiState.authSession.isLoggedIn && uiState.authSession.avatarUrl.isNotBlank()) {
                                AsyncImage(
                                    model = uiState.authSession.avatarUrl,
                                    contentDescription = "Profile",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(54.dp)
                                        .clip(CircleShape)
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(54.dp)
                                        .clip(CircleShape)
                                        .background(PillBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = AppIcons.AccountCircle,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(32.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (uiState.authSession.isLoggedIn) {
                                        uiState.authSession.accountName.ifBlank { "YouTube Account" }
                                    } else "MyTube Local & Cloud Library",
                                    color = Color.White,
                                    fontSize = 16.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (uiState.authSession.isLoggedIn) {
                                        uiState.authSession.accountHandle.ifBlank { "Tap to manage account & settings" }
                                    } else "History, Likes & Watch later saved automatically",
                                    color = TextMuted,
                                    fontSize = 12.5.sp
                                )
                            }
                            if (!uiState.authSession.isLoggedIn) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Color.White)
                                        .clickable(onClick = onSignInClick)
                                        .padding(horizontal = 14.dp, vertical = 7.dp)
                                ) {
                                    Text("Sign in", color = Color.Black, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // Horizontal Watch History Carousel (just like YouTube 2026 "You" tab!)
                    item(key = "history_carousel") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.History,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(21.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "History",
                                    color = Color.White,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                if (localLibrary.history.isNotEmpty()) {
                                    IconButton(
                                        onClick = onClearHistory,
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Clear history",
                                            tint = TextMuted,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(50))
                                            .clickable { onSelectFilter(YouFilter.HISTORY) }
                                            .padding(horizontal = 12.dp, vertical = 5.dp)
                                    ) {
                                        Text("View all", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            if (localLibrary.history.isEmpty()) {
                                Text(
                                    text = "Videos and Shorts you watch will appear right here.",
                                    color = TextMuted,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                )
                            } else {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(
                                        items = localLibrary.history.take(20),
                                        key = { "hist_${it.video.videoId}" }
                                    ) { entry ->
                                        HistoryCarouselCard(
                                            entry = entry,
                                            onClick = {
                                                if (entry.video.isShort) onShortClick(entry.video)
                                                else onVideoClick(entry.video)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Smart Quick-Collections Grid
                    item(key = "collections_section") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Playlists & Collections",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                LibraryCollectionTile(
                                    title = "Liked videos",
                                    subtitle = "${localLibrary.likedVideos.size} saved",
                                    icon = Icons.Rounded.ThumbUp,
                                    thumbnailUrl = localLibrary.likedVideos.firstOrNull()?.highResThumbnailUrl.orEmpty(),
                                    onClick = { onSelectFilter(YouFilter.LIKED) },
                                    modifier = Modifier.weight(1f)
                                )
                                LibraryCollectionTile(
                                    title = "Watch later",
                                    subtitle = "${localLibrary.watchLater.size} videos",
                                    icon = Icons.Rounded.WatchLater,
                                    thumbnailUrl = localLibrary.watchLater.firstOrNull()?.highResThumbnailUrl.orEmpty(),
                                    onClick = { onSelectFilter(YouFilter.WATCH_LATER) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            LibraryCollectionTile(
                                title = "Saved Shorts",
                                subtitle = "${localLibrary.savedShorts.size} Shorts",
                                icon = Icons.Rounded.Bookmark,
                                thumbnailUrl = localLibrary.savedShorts.firstOrNull()?.highResThumbnailUrl.orEmpty(),
                                onClick = { onSelectFilter(YouFilter.SAVED_SHORTS) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    // Cloud YouTube Playlists if signed in
                    if (uiState.playlists.isNotEmpty()) {
                        items(items = uiState.playlists, key = { it.playlistId }) { pl ->
                            StackedPlaylistCard(
                                item = pl,
                                onClick = { onPlaylistClick(pl) }
                            )
                        }
                    }
                }
            }

            YouFilter.PLAYLISTS -> {
                if (!uiState.authSession.isLoggedIn && uiState.playlists.isEmpty()) {
                    EmptySignInState(
                        message = "Sign in to load your cloud YouTube playlists (local Likes & Watch later are in Overview)",
                        onSignInClick = onSignInClick
                    )
                } else if (uiState.isLoading && uiState.playlists.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        PlaylistShimmerPlaceholder()
                    }
                } else if (uiState.playlists.isEmpty()) {
                    ErrorRetryBox(
                        message = uiState.error ?: "No cloud playlists found",
                        onRetry = onRefresh
                    )
                } else {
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

            YouFilter.HISTORY -> {
                val combined = remember(localLibrary.history, uiState.detailVideos) {
                    (localLibrary.history.map { it.video } + uiState.detailVideos).distinctBy { it.videoId }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    VideoListFeed(
                        videos = combined,
                        isLoading = uiState.isLoading && combined.isEmpty(),
                        isRefreshing = uiState.isRefreshing,
                        isLoadingMore = uiState.isLoadingMore,
                        error = if (combined.isEmpty()) "No watch history yet" else null,
                        listState = listState,
                        isMusicStyle = false,
                        onRefresh = onRefresh,
                        onVideoClick = onVideoClick,
                        onVideoOverflow = onVideoOverflow
                    )
                }
            }

            YouFilter.LIKED -> {
                val combined = remember(localLibrary.likedVideos, uiState.detailVideos) {
                    (localLibrary.likedVideos + uiState.detailVideos).distinctBy { it.videoId }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    VideoListFeed(
                        videos = combined,
                        isLoading = uiState.isLoading && combined.isEmpty(),
                        isRefreshing = uiState.isRefreshing,
                        isLoadingMore = uiState.isLoadingMore,
                        error = if (combined.isEmpty()) "No liked videos yet" else null,
                        listState = listState,
                        isMusicStyle = false,
                        onRefresh = onRefresh,
                        onVideoClick = onVideoClick,
                        onVideoOverflow = onVideoOverflow
                    )
                }
            }

            YouFilter.WATCH_LATER -> {
                val combined = remember(localLibrary.watchLater, uiState.detailVideos) {
                    (localLibrary.watchLater + uiState.detailVideos).distinctBy { it.videoId }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    VideoListFeed(
                        videos = combined,
                        isLoading = uiState.isLoading && combined.isEmpty(),
                        isRefreshing = uiState.isRefreshing,
                        isLoadingMore = uiState.isLoadingMore,
                        error = if (combined.isEmpty()) "No videos saved to Watch later yet" else null,
                        listState = listState,
                        isMusicStyle = false,
                        onRefresh = onRefresh,
                        onVideoClick = onVideoClick,
                        onVideoOverflow = onVideoOverflow
                    )
                }
            }

            YouFilter.SAVED_SHORTS -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (localLibrary.savedShorts.isEmpty()) {
                        ErrorRetryBox(
                            message = "Tap Save on any Short to bookmark it here",
                            onRetry = { onSelectFilter(YouFilter.OVERVIEW) }
                        )
                    } else {
                        ShortsShelfRow(
                            shorts = localLibrary.savedShorts,
                            onShortClick = onShortClick
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryCarouselCard(
    entry: WatchedVideoEntry,
    onClick: () -> Unit
) {
    val video = entry.video
    Column(
        modifier = Modifier
            .width(158.dp)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF1F1F1F))
        ) {
            AsyncImage(
                model = video.highResThumbnailUrl,
                contentDescription = video.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (video.duration.isNotBlank()) {
                Text(
                    text = video.duration,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 5.dp, vertical = 1.5.dp)
                )
            }
            if (entry.progressFraction > 0.02f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.25f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(entry.progressFraction)
                            .height(3.dp)
                            .background(AccentRed)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = video.title.ifBlank { "Watched video" },
            color = Color.White,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (video.displayAuthor.isNotBlank()) {
            Text(
                text = video.displayAuthor,
                color = TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LibraryCollectionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    thumbnailUrl: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF1B1B1B))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(PillBg),
            contentAlignment = Alignment.Center
        ) {
            if (thumbnailUrl.isNotBlank()) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f))
                )
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = TextMuted,
                fontSize = 11.5.sp,
                maxLines = 1
            )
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
        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(containerColor = AccentRed)
        ) {
            Text("Retry", color = Color.White)
        }
    }
}
