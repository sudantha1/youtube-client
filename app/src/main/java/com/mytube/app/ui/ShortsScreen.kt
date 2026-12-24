@file:kotlin.OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.mytube.app.ui

import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbDownOffAlt
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.ThumbUpOffAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.mytube.app.data.NetworkClient
import com.mytube.app.data.cache.LocalLibraryStore
import com.mytube.app.data.innertube.CommentItem
import com.mytube.app.data.innertube.InnerTubeClient
import com.mytube.app.data.innertube.ShortDetails
import com.mytube.app.data.innertube.SubscribedChannel
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.data.stream.MyTubeStreamEngine
import com.mytube.app.data.stream.ResolvedVideoStream
import com.mytube.app.player.MyTubeMediaDataSource
import com.mytube.app.player.PlaybackController
import com.mytube.app.ui.components.AccentRed
import com.mytube.app.ui.components.AppIcons
import com.mytube.app.ui.components.PillBg
import com.mytube.app.ui.components.TextMuted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(UnstableApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ShortsScreen(
    shorts: List<VideoItem>,
    shortDetailsMap: Map<String, ShortDetails>,
    initialVideoId: String?,
    refreshTrigger: Int,
    isLoading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onShortVisible: (VideoItem) -> Unit,
    onLoadMore: () -> Unit,
    onSearchClick: () -> Unit,
    onOpenChannel: ((SubscribedChannel) -> Unit)? = null,
    onActionMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // Pause background/mini-player main video while watching Shorts
    LaunchedEffect(Unit) {
        PlaybackController.pauseForShorts()
    }

    var currentShortClockMs by remember { mutableLongStateOf(0L) }
    var isMuted by remember { mutableStateOf(false) }
    var userPaused by remember { mutableStateOf(false) }
    var isFirstFrameRendered by remember { mutableStateOf(false) }
    var isBufferingShort by remember { mutableStateOf(false) }
    var isSpeedBoost by remember { mutableStateOf(false) }
    var shortProgress by remember { mutableFloatStateOf(0f) }
    var shortAspectPortrait by remember { mutableStateOf(true) }
    var activePlayingShortId by remember { mutableStateOf("") }
    var shortPlaybackError by remember { mutableStateOf<String?>(null) }
    var retryNonce by remember { mutableStateOf(0) }

    // Comments Bottom Sheet state for Shorts
    var commentsShortId by remember { mutableStateOf<String?>(null) }
    var shortComments by remember { mutableStateOf<List<CommentItem>>(emptyList()) }
    var isLoadingShortComments by remember { mutableStateOf(false) }

    val shortsDataSourceFactory = remember(context) {
        MyTubeMediaDataSource.Factory(
            context = context.applicationContext,
            activeStreams = PlaybackController.activeStreams,
            streamPool = PlaybackController.streamPool,
            playbackClockMs = { currentShortClockMs }
        )
    }

    val shortsPlayer = remember(context) {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 8_000,
                /* maxBufferMs = */ 24_000,
                /* bufferForPlaybackMs = */ 400,
                /* bufferForPlaybackAfterRebufferMs = */ 1_000
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        ExoPlayer.Builder(context.applicationContext)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE
            }
    }

    DisposableEffect(shortsPlayer, lifecycleOwner) {
        val playerListener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                isFirstFrameRendered = true
                isBufferingShort = false
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBufferingShort = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    shortPlaybackError = null
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    shortAspectPortrait = videoSize.height >= videoSize.width
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val vid = activePlayingShortId
                if (vid.isNotBlank()) {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            PlaybackController.streamPool.evictVideo(vid)
                            MyTubeStreamEngine.streamResolver.reportPlaybackFailure(
                                videoId = vid,
                                clientName = null,
                                profileId = null,
                                httpStatus = 403
                            )
                        }
                        retryNonce++
                    }
                }
            }
        }
        shortsPlayer.addListener(playerListener)

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> shortsPlayer.pause()
                Lifecycle.Event.ON_RESUME -> {
                    if (!userPaused && activePlayingShortId.isNotBlank()) {
                        shortsPlayer.play()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            shortsPlayer.removeListener(playerListener)
            shortsPlayer.release()
        }
    }

    // Real-time Short progress bar poller
    LaunchedEffect(shortsPlayer) {
        while (isActive) {
            delay(200)
            val pos = shortsPlayer.currentPosition.coerceAtLeast(0L)
            currentShortClockMs = pos
            val dur = shortsPlayer.duration
            shortProgress = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
        }
    }

    LaunchedEffect(isMuted) {
        shortsPlayer.volume = if (isMuted) 0f else 1f
    }

    LaunchedEffect(isSpeedBoost) {
        shortsPlayer.playbackParameters = PlaybackParameters(if (isSpeedBoost) 2.0f else 1.0f)
    }

    fun attachShortStream(resolved: ResolvedVideoStream) {
        val reqHeight = resolved.requestedHeight
        PlaybackController.activeStreams["${resolved.videoId}:$reqHeight"] = resolved
        val okFactory = OkHttpDataSource.Factory(NetworkClient.hlsHttpClient)
            .setDefaultRequestProperties(resolved.headers)

        val source: MediaSource = when {
            resolved.isHls -> {
                val item = MediaItem.Builder()
                    .setUri(resolved.audioUrl)
                    .setMimeType(MimeTypes.APPLICATION_M3U8)
                    .build()
                HlsMediaSource.Factory(okFactory).createMediaSource(item)
            }
            resolved.isMuxedSingleStream -> {
                val item = MediaItem.Builder()
                    .setUri(resolved.videoUrl ?: resolved.audioUrl)
                    .build()
                ProgressiveMediaSource.Factory(okFactory).createMediaSource(item)
            }
            else -> {
                val vItem = MediaItem.Builder()
                    .setUri(MyTubeMediaDataSource.videoUri(resolved.videoId, reqHeight))
                    .build()
                val aItem = MediaItem.Builder()
                    .setUri(MyTubeMediaDataSource.audioUri(resolved.videoId, reqHeight))
                    .build()
                val prog = ProgressiveMediaSource.Factory(shortsDataSourceFactory)
                    .setContinueLoadingCheckIntervalBytes(65_536)
                MergingMediaSource(true, true, prog.createMediaSource(vItem), prog.createMediaSource(aItem))
            }
        }
        currentShortClockMs = 0L
        shortsPlayer.setMediaSource(source, 0L)
        shortsPlayer.prepare()
        shortsPlayer.playWhenReady = !userPaused
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        when {
            isLoading && shorts.isEmpty() -> {
                CircularProgressIndicator(
                    color = AccentRed,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            error != null && shorts.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(text = error, color = Color.White)
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onRefresh,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentRed)
                    ) {
                        Text("Retry", color = Color.White)
                    }
                }
            }
            shorts.isEmpty() -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Loading YouTube Shorts...", color = Color.White)
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = onRefresh,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentRed)
                    ) {
                        Text("Reload Shorts", color = Color.White)
                    }
                }
            }
            else -> {
                val startIndex = remember(initialVideoId) {
                    if (initialVideoId != null) {
                        shorts.indexOfFirst { it.videoId == initialVideoId }.coerceAtLeast(0)
                    } else 0
                }
                val pagerState = rememberPagerState(
                    initialPage = startIndex.coerceIn(0, (shorts.size - 1).coerceAtLeast(0)),
                    pageCount = { shorts.size }
                )

                LaunchedEffect(refreshTrigger) {
                    if (refreshTrigger > 0 && shorts.isNotEmpty()) {
                        pagerState.scrollToPage(0)
                    }
                }

                // Resolve & play current Short + proactively pre-resolve next 2 Shorts!
                val currentShort = shorts.getOrNull(pagerState.currentPage)
                LaunchedEffect(currentShort?.videoId, retryNonce) {
                    val active = currentShort ?: return@LaunchedEffect
                    onShortVisible(active)
                    shorts.getOrNull(pagerState.currentPage + 1)?.let { next1 ->
                        onShortVisible(next1)
                        MyTubeStreamEngine.streamResolver.prefetch(next1.videoId, defaultHeight = 720)
                    }
                    shorts.getOrNull(pagerState.currentPage + 2)?.let { next2 ->
                        MyTubeStreamEngine.streamResolver.prefetch(next2.videoId, defaultHeight = 720)
                    }
                    if (pagerState.currentPage >= shorts.size - 4) {
                        onLoadMore()
                    }

                    activePlayingShortId = active.videoId
                    userPaused = false
                    isFirstFrameRendered = false
                    isBufferingShort = true
                    shortProgress = 0f
                    shortAspectPortrait = true
                    shortPlaybackError = null

                    shortsPlayer.stop()
                    shortsPlayer.clearMediaItems()
                    LocalLibraryStore.recordWatch(active.copy(isShort = true))

                    val result = runCatching {
                        MyTubeStreamEngine.streamResolver.resolve(
                            videoId = active.videoId,
                            requestedHeight = 720,
                            forceRefresh = retryNonce > 0
                        )
                    }
                    val resolved = result.getOrNull()
                    if (resolved != null && activePlayingShortId == active.videoId) {
                        attachShortStream(resolved)
                    } else if (activePlayingShortId == active.videoId) {
                        isBufferingShort = false
                        shortPlaybackError = result.exceptionOrNull()?.message ?: "Could not load Short"
                    }
                }

                VerticalPager(
                    state = pagerState,
                    key = { index -> shorts.getOrNull(index)?.videoId ?: index },
                    beyondViewportPageCount = 1,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    val item = shorts.getOrNull(page) ?: return@VerticalPager
                    val isCurrentPage = page == pagerState.currentPage
                    ShortVideoPage(
                        item = item,
                        details = shortDetailsMap[item.videoId],
                        isCurrentPage = isCurrentPage,
                        shortsPlayer = shortsPlayer,
                        isFirstFrameRendered = isCurrentPage && isFirstFrameRendered,
                        isBuffering = isCurrentPage && isBufferingShort,
                        isUserPaused = isCurrentPage && userPaused,
                        isSpeedBoost = isCurrentPage && isSpeedBoost,
                        isAspectPortrait = shortAspectPortrait,
                        progress = if (isCurrentPage) shortProgress else 0f,
                        playbackError = if (isCurrentPage) shortPlaybackError else null,
                        onTogglePause = {
                            if (shortsPlayer.isPlaying) {
                                userPaused = true
                                shortsPlayer.pause()
                            } else {
                                userPaused = false
                                shortsPlayer.play()
                            }
                        },
                        onSpeedBoostChange = { isSpeedBoost = it },
                        onRetry = { retryNonce++ },
                        onOpenComments = {
                            commentsShortId = item.videoId
                            shortComments = emptyList()
                            isLoadingShortComments = true
                            scope.launch {
                                val list = runCatching {
                                    val pageData = InnerTubeClient.getWatchPage(item.videoId)
                                    InnerTubeClient.getComments(pageData.commentTokens)
                                }.getOrDefault(emptyList())
                                if (commentsShortId == item.videoId) {
                                    shortComments = list
                                    isLoadingShortComments = false
                                }
                            }
                        },
                        onOpenChannel = onOpenChannel,
                        onShare = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "https://youtube.com/shorts/${item.videoId}")
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(send, "Share Short"))
                            }.onFailure {
                                onActionMessage("https://youtube.com/shorts/${item.videoId}")
                            }
                        },
                        onActionMessage = onActionMessage
                    )
                }
            }
        }

        // Top Translucent Shorts Header Bar
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onRefresh)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(AccentRed),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.ShortsFilled,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = "Shorts",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            if (isLoading && shorts.isNotEmpty()) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }

            IconButton(
                onClick = { isMuted = !isMuted },
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.36f))
            ) {
                Icon(
                    imageVector = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = if (isMuted) "Unmute" else "Mute",
                    tint = Color.White,
                    modifier = Modifier.size(21.dp)
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            IconButton(
                onClick = onSearchClick,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.36f))
            ) {
                Icon(
                    imageVector = AppIcons.Search,
                    contentDescription = "Search",
                    tint = Color.White,
                    modifier = Modifier.size(21.dp)
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            var showShortsMenu by remember { mutableStateOf(false) }
            IconButton(
                onClick = { showShortsMenu = true },
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.36f))
            ) {
                Icon(
                    imageVector = AppIcons.MoreVert,
                    contentDescription = "More options",
                    tint = Color.White,
                    modifier = Modifier.size(21.dp)
                )
            }

            if (showShortsMenu) {
                val activeItem = shorts.firstOrNull { it.videoId == activePlayingShortId } ?: shorts.firstOrNull()
                ModalBottomSheet(
                    onDismissRequest = { showShortsMenu = false },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    containerColor = Color(0xFF1F1F1F)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(bottom = 14.dp)
                    ) {
                        val menuRows = listOf(
                            Triple(Icons.Rounded.Refresh, "Refresh Shorts feed", "REFRESH"),
                            Triple(Icons.Rounded.Bookmark, if (activeItem != null && LocalLibraryStore.isShortSaved(activeItem.videoId)) "Remove from Saved Shorts" else "Save to Saved Shorts", "SAVE"),
                            Triple(Icons.AutoMirrored.Rounded.VolumeUp, if (isMuted) "Unmute audio" else "Mute audio", "MUTE"),
                            Triple(Icons.Rounded.FastForward, if (isSpeedBoost) "Normal speed (1x)" else "2x playback speed", "SPEED")
                        )
                        menuRows.forEach { (icon, label, action) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showShortsMenu = false
                                        when (action) {
                                            "REFRESH" -> onRefresh()
                                            "SAVE" -> activeItem?.let { item ->
                                                val saved = LocalLibraryStore.toggleSavedShort(item)
                                                onActionMessage(if (saved) "Saved to Saved Shorts" else "Removed from Saved Shorts")
                                            }
                                            "MUTE" -> isMuted = !isMuted
                                            "SPEED" -> {
                                                isSpeedBoost = !isSpeedBoost
                                                shortsPlayer.playbackParameters = PlaybackParameters(if (isSpeedBoost) 2.0f else 1.0f)
                                            }
                                        }
                                    }
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Text(
                                    text = label,
                                    color = Color.White,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }

        // Shorts Comments Modal Bottom Sheet
        if (commentsShortId != null) {
            ModalBottomSheet(
                onDismissRequest = { commentsShortId = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = Color(0xFF1F1F1F)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .heightIn(min = 280.dp, max = 520.dp)
                ) {
                    Text(
                        text = "Comments",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                    HorizontalDivider(color = Color(0xFF323232), thickness = 0.6.dp)

                    when {
                        isLoadingShortComments -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = AccentRed)
                            }
                        }
                        shortComments.isEmpty() -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(200.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("No comments yet on this Short", color = TextMuted)
                            }
                        }
                        else -> {
                            LazyColumn(
                                contentPadding = PaddingValues(vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(shortComments) { c ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        if (c.avatarUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = c.avatarUrl,
                                                contentDescription = c.author,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .background(PillBg)
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .background(PillBg),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = c.author.take(1).uppercase().ifBlank { "U" },
                                                    color = Color.White,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = c.author.ifBlank { "@user" },
                                                    color = TextMuted,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                if (c.publishedTime.isNotBlank()) {
                                                    Text(
                                                        text = " • ${c.publishedTime}",
                                                        color = TextMuted,
                                                        fontSize = 11.5.sp
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = c.text,
                                                color = Color.White,
                                                fontSize = 13.5.sp,
                                                lineHeight = 18.sp
                                            )
                                            if (c.likes.isNotBlank()) {
                                                Spacer(modifier = Modifier.height(4.dp))
                                                Text(
                                                    text = "👍 ${c.likes}",
                                                    color = TextMuted,
                                                    fontSize = 11.5.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ShortVideoPage(
    item: VideoItem,
    details: ShortDetails?,
    isCurrentPage: Boolean,
    shortsPlayer: ExoPlayer,
    isFirstFrameRendered: Boolean,
    isBuffering: Boolean,
    isUserPaused: Boolean,
    isSpeedBoost: Boolean,
    isAspectPortrait: Boolean,
    progress: Float,
    playbackError: String?,
    onTogglePause: () -> Unit,
    onSpeedBoostChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onOpenComments: () -> Unit,
    onOpenChannel: ((SubscribedChannel) -> Unit)?,
    onShare: () -> Unit,
    onActionMessage: (String) -> Unit
) {
    val libraryState by LocalLibraryStore.state.collectAsState()
    val isLiked = remember(item.videoId, libraryState.likedVideos) {
        libraryState.likedVideos.any { it.videoId == item.videoId }
    }
    val isSaved = remember(item.videoId, libraryState.savedShorts) {
        libraryState.savedShorts.any { it.videoId == item.videoId }
    }
    var isDisliked by remember(item.videoId) { mutableStateOf(false) }
    var isSubscribed by remember(item.videoId, details?.isSubscribed) {
        mutableStateOf(details?.isSubscribed == true)
    }
    var showHeartBurst by remember(item.videoId) { mutableStateOf(false) }
    val heartScale = remember { Animatable(0.4f) }

    LaunchedEffect(showHeartBurst) {
        if (showHeartBurst) {
            heartScale.snapTo(0.4f)
            heartScale.animateTo(1.25f, tween(220))
            heartScale.animateTo(1.0f, tween(110))
            delay(360)
            showHeartBurst = false
        }
    }

    val realTitle = details?.title?.ifBlank { item.title } ?: item.title
    val realAuthor = details?.channelHandle?.ifBlank { details.channelName }
        ?.ifBlank { item.displayAuthor }
        ?: item.displayAuthor
    val realAvatar = details?.channelAvatarUrl?.ifBlank { item.channelAvatarUrl }
        ?: item.channelAvatarUrl
    val likeLabel = details?.likeCount?.ifBlank { "Like" } ?: "Like"
    val commentLabel = details?.commentCount?.ifBlank { "Comments" } ?: "Comments"

    val enrichedItem = remember(item, realTitle, realAuthor, realAvatar) {
        item.copy(
            title = realTitle.ifBlank { item.title },
            channelName = realAuthor.ifBlank { item.channelName },
            channelAvatarUrl = realAvatar.ifBlank { item.channelAvatarUrl },
            isShort = true
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(item.videoId, isCurrentPage) {
                if (!isCurrentPage) return@pointerInput
                detectTapGestures(
                    onTap = { onTogglePause() },
                    onDoubleTap = {
                        showHeartBurst = true
                        if (!LocalLibraryStore.isLiked(item.videoId)) {
                            LocalLibraryStore.toggleLike(enrichedItem)
                        }
                        isDisliked = false
                    },
                    onPress = {
                        val quickRelease = withTimeoutOrNull(420L) { tryAwaitRelease() }
                        if (quickRelease == null) {
                            onSpeedBoostChange(true)
                            try {
                                tryAwaitRelease()
                            } finally {
                                onSpeedBoostChange(false)
                            }
                        }
                    }
                )
            }
    ) {
        // Real Live ExoPlayer Video Surface for Active Page
        if (isCurrentPage) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = if (isAspectPortrait) {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        } else {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        keepScreenOn = true
                        player = shortsPlayer
                    }
                },
                update = { pv ->
                    pv.resizeMode = if (isAspectPortrait) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    } else {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                    if (pv.player !== shortsPlayer) {
                        pv.player = shortsPlayer
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Smooth Thumbnail Preview ONLY until first video frame renders
        if (!isFirstFrameRendered) {
            AsyncImage(
                model = item.highResThumbnailUrl,
                contentDescription = realTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Top & Bottom Cinematic Legibility Gradients
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.45f),
                        0.18f to Color.Transparent,
                        0.60f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.84f)
                    )
                )
        )

        // 2x Speed Boost Pill
        AnimatedVisibility(
            visible = isSpeedBoost,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("2x", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.width(4.dp))
                Icon(Icons.Rounded.FastForward, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }

        // Buffering Spinner
        if (isBuffering && playbackError == null) {
            CircularProgressIndicator(
                color = AccentRed,
                strokeWidth = 3.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(38.dp)
            )
        }

        // Paused Badge
        AnimatedVisibility(
            visible = isUserPaused && playbackError == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.PlayFill,
                    contentDescription = "Play",
                    tint = Color.White,
                    modifier = Modifier.size(38.dp)
                )
            }
        }

        // Double-Tap Heart Burst Animation
        if (showHeartBurst) {
            Icon(
                imageVector = Icons.Rounded.Favorite,
                contentDescription = null,
                tint = AccentRed,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(92.dp)
                    .graphicsLayer {
                        scaleX = heartScale.value
                        scaleY = heartScale.value
                    }
            )
        }

        // Error Retry Overlay
        if (playbackError != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(text = playbackError, color = Color.White, fontSize = 13.5.sp)
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(AccentRed)
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                ) {
                    Text("Retry", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }

        // Right-Rail YouTube 2026 Shorts Action Column
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ShortGlassActionButton(
                icon = if (isLiked) Icons.Rounded.ThumbUp else Icons.Rounded.ThumbUpOffAlt,
                tint = if (isLiked) AccentRed else Color.White,
                label = likeLabel,
                onClick = {
                    val liked = LocalLibraryStore.toggleLike(enrichedItem)
                    if (liked) isDisliked = false
                }
            )
            ShortGlassActionButton(
                icon = if (isDisliked) Icons.Rounded.ThumbDown else Icons.Rounded.ThumbDownOffAlt,
                tint = Color.White,
                label = "Dislike",
                onClick = {
                    isDisliked = !isDisliked
                    if (isDisliked && isLiked) {
                        LocalLibraryStore.toggleLike(enrichedItem)
                    }
                }
            )
            ShortGlassActionButton(
                icon = AppIcons.Comment,
                tint = Color.White,
                label = commentLabel,
                onClick = onOpenComments
            )
            ShortGlassActionButton(
                icon = if (isSaved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                tint = if (isSaved) AccentRed else Color.White,
                label = if (isSaved) "Saved" else "Save",
                onClick = {
                    val saved = LocalLibraryStore.toggleSavedShort(enrichedItem)
                    onActionMessage(if (saved) "Saved Short to Library" else "Removed from Saved Shorts")
                }
            )
            ShortGlassActionButton(
                icon = AppIcons.Share,
                tint = Color.White,
                label = "Share",
                onClick = onShare
            )

            // Channel Audio Disc
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.6.dp, Color.White, RoundedCornerShape(8.dp))
                    .background(Color(0xFF1F1F1F)),
                contentAlignment = Alignment.Center
            ) {
                if (realAvatar.isNotBlank()) {
                    AsyncImage(
                        model = realAvatar,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = AppIcons.MusicNote,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // Bottom-Left Channel Handle + Subscribe Pill + Title
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, end = 78.dp, bottom = 20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val chId = details?.channelId?.ifBlank { item.channelId } ?: item.channelId
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clickable(enabled = chId.startsWith("UC") && onOpenChannel != null) {
                            onOpenChannel?.invoke(
                                SubscribedChannel(
                                    channelId = chId,
                                    name = details?.channelName?.ifBlank { realAuthor } ?: realAuthor,
                                    handle = details?.channelHandle.orEmpty(),
                                    avatarUrl = realAvatar
                                )
                            )
                        }
                ) {
                    if (realAvatar.isNotBlank()) {
                        AsyncImage(
                            model = realAvatar,
                            contentDescription = realAuthor,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF282828))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF282828)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = realAuthor.removePrefix("@").take(1).uppercase().ifBlank { "S" },
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(9.dp))
                    if (realAuthor.isNotBlank()) {
                        Text(
                            text = if (realAuthor.startsWith("@")) realAuthor else "@${realAuthor.replace(" ", "")}",
                            color = Color.White,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (isSubscribed) Color.White.copy(alpha = 0.22f) else Color.White)
                        .clickable {
                            isSubscribed = !isSubscribed
                            onActionMessage(if (isSubscribed) "Subscribed" else "Unsubscribed")
                        }
                        .padding(horizontal = 13.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (isSubscribed) "Subscribed" else "Subscribe",
                        color = if (isSubscribed) Color.White else Color.Black,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (realTitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(9.dp))
                Text(
                    text = realTitle,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Bottom Live Scrub Progress Strip
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(2.5.dp)
                .background(Color.White.copy(alpha = 0.20f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .fillMaxHeight()
                    .background(AccentRed)
            )
        }
    }
}

@Composable
private fun ShortGlassActionButton(
    icon: ImageVector,
    tint: Color,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.34f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
