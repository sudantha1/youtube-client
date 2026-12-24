package com.mytube.app.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.mytube.app.data.innertube.RelatedTab
import com.mytube.app.data.innertube.SubscribedChannel
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.ui.components.AccentRed
import com.mytube.app.ui.components.AppIcons
import com.mytube.app.ui.components.BgDark
import com.mytube.app.ui.components.ModernVideoCard
import com.mytube.app.ui.components.PillBg
import com.mytube.app.ui.components.TextMuted
import java.util.Locale

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

@Composable
fun PlayerScreen(
    seed: VideoItem,
    vm: PlayerViewModel = viewModel(),
    onClose: () -> Unit,
    onOpenChannel: (SubscribedChannel) -> Unit,
    onMessage: (String) -> Unit
) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val view = LocalView.current

    var controlsVisible by remember { mutableStateOf(true) }
    var isFullscreen by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(PlayerSheet.NONE) }
    var showDetails by remember { mutableStateOf(false) }
    var detailsMode by remember { mutableStateOf(DetailsMode.DETAILS) }
    var showAbout by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    var showChapterMenu by remember { mutableStateOf(false) }
    var seekFlash by remember { mutableStateOf<String?>(null) }
    var cardOverflowVideo by remember { mutableStateOf<VideoItem?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(seed.videoId) {
        vm.load(seed)
    }

    fun applyFullscreen(on: Boolean) {
        val act = activity ?: return
        act.requestedOrientation = if (on) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        WindowCompat.getInsetsController(act.window, view).apply {
            if (on) {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(isFullscreen) {
        applyFullscreen(isFullscreen)
    }

    DisposableEffect(Unit) {
        onDispose {
            applyFullscreen(false)
            vm.close()
        }
    }

    // Auto-hide controls while playing
    LaunchedEffect(controlsVisible, state.isPlaying, state.videoId) {
        if (controlsVisible && state.isPlaying && sheet == PlayerSheet.NONE) {
            kotlinx.coroutines.delay(3_000)
            controlsVisible = false
        }
    }

    LaunchedEffect(seekFlash) {
        if (seekFlash != null) {
            kotlinx.coroutines.delay(700)
            seekFlash = null
        }
    }

    BackHandler(enabled = true) {
        when {
            sheet != PlayerSheet.NONE -> sheet = PlayerSheet.NONE
            showAbout -> showAbout = false
            showDetails -> showDetails = false
            state.isLocked -> vm.setLocked(false)
            isFullscreen -> {
                isFullscreen = false
            }
            else -> onClose()
        }
    }

    val relatedVideos = vm.visibleRelated()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        // Ambient mode glow behind everything
        val ambientThumb = state.details?.thumbnailUrl ?: state.seed?.thumbnailUrl
        if (state.ambientMode && !ambientThumb.isNullOrBlank()) {
            AsyncImage(
                model = ambientThumb,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(60.dp)
                    .graphicsLayer { alpha = 0.5f }
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f))
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (!isFullscreen) Modifier.statusBarsPadding() else Modifier)
        ) {
            // ---------------------------------------------------------------
            // Player area
            // ---------------------------------------------------------------
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (isFullscreen) Modifier.fillMaxSize()
                        else Modifier.aspectRatio(16f / 9f)
                    )
                    .background(Color.Black)
            ) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            surfaceType = PlayerView.SURFACE_TYPE_TEXTURE_VIEW
                            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                            player = vm.player
                        }
                    },
                    update = { pv -> pv.player = vm.player },
                    modifier = Modifier.fillMaxSize()
                )

                // Tap / double-tap layer (below controls)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(state.videoId) {
                            detectTapGestures(
                                onTap = {
                                    if (!state.isLocked) controlsVisible = !controlsVisible
                                },
                                onDoubleTap = { offset ->
                                    if (state.isLocked) return@detectTapGestures
                                    if (offset.x < size.width / 2f) {
                                        vm.seekBy(-10_000)
                                        seekFlash = "−10s"
                                    } else {
                                        vm.seekBy(10_000)
                                        seekFlash = "+10s"
                                    }
                                    controlsVisible = true
                                }
                            )
                        }
                )

                // Loading overlay
                if (state.isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        val thumb = state.seed?.thumbnailUrl
                        if (!thumb.isNullOrBlank()) {
                            AsyncImage(
                                model = thumb,
                                contentDescription = null,
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        CircularProgressIndicator(
                            color = AccentRed,
                            modifier = Modifier.size(38.dp),
                            strokeWidth = 3.dp
                        )
                    }
                }

                // Buffering spinner
                if (!state.isLoading && state.isBuffering && state.playbackError == null) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.size(38.dp),
                            strokeWidth = 3.dp
                        )
                    }
                }

                // Seek feedback flash
                seekFlash?.let { label ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .background(
                                    Color.Black.copy(alpha = 0.6f),
                                    RoundedCornerShape(50)
                                )
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }

                // Playback error
                val playError = state.playbackError
                if (!state.isLoading && playError != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.85f))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = playError,
                            color = Color.White,
                            fontSize = 14.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Box(
                            modifier = Modifier
                                .background(AccentRed, RoundedCornerShape(50))
                                .clickable { vm.retryPlayback() }
                                .padding(horizontal = 22.dp, vertical = 9.dp)
                        ) {
                            Text(
                                text = "Retry",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Load error (no stream / watch data)
                val loadError = state.error
                if (!state.isLoading && loadError != null && state.details == null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = loadError,
                            color = Color.White,
                            fontSize = 14.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Box(
                            modifier = Modifier
                                .background(AccentRed, RoundedCornerShape(50))
                                .clickable { vm.retry() }
                                .padding(horizontal = 22.dp, vertical = 9.dp)
                        ) {
                            Text(
                                text = "Retry",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Locked overlay
                if (state.isLocked) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.88f))
                            .clickable { vm.setLocked(false) },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = AppIcons.Lock,
                                contentDescription = "Unlock",
                                tint = Color.White,
                                modifier = Modifier.size(44.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Screen locked",
                                color = TextMuted,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                // -----------------------------------------------------------
                // Custom YouTube-style controls
                // -----------------------------------------------------------
                AnimatedVisibility(
                    visible = controlsVisible && !state.isLocked &&
                        state.error == null && state.playbackError == null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Top bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Black.copy(alpha = 0.62f),
                                            Color.Transparent
                                        )
                                    )
                                )
                                .then(
                                    if (isFullscreen) Modifier.statusBarsPadding()
                                    else Modifier
                                )
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = AppIcons.ChevronDown,
                                contentDescription = "Minimize",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(46.dp)
                                    .clickable {
                                        if (isFullscreen) isFullscreen = false else onClose()
                                    }
                                    .padding(11.dp)
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            Icon(
                                imageVector = AppIcons.Cast,
                                contentDescription = "Cast",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(42.dp)
                                    .clickable { onMessage("Cast") }
                                    .padding(10.dp)
                            )
                            Icon(
                                imageVector = AppIcons.CcBox,
                                contentDescription = "Captions",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(42.dp)
                                    .clickable { sheet = PlayerSheet.CAPTIONS }
                                    .padding(10.dp)
                            )
                            Icon(
                                imageVector = AppIcons.Settings,
                                contentDescription = "Settings",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(42.dp)
                                    .clickable { sheet = PlayerSheet.SETTINGS }
                                    .padding(10.dp)
                            )
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        // Center: skip prev / play-pause / skip next
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = AppIcons.SkipPrev,
                                contentDescription = "Previous",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clickable { vm.skipPrevious() }
                                    .padding(6.dp)
                            )
                            Spacer(modifier = Modifier.width(44.dp))
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clickable { vm.togglePlayPause() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (state.isPlaying) {
                                        AppIcons.PauseFill
                                    } else {
                                        AppIcons.PlayFill
                                    },
                                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                                    tint = Color.White,
                                    modifier = Modifier.size(48.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(44.dp))
                            Icon(
                                imageVector = AppIcons.SkipNext,
                                contentDescription = "Next",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clickable { vm.skipNext() }
                                    .padding(6.dp)
                            )
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        // Bottom: time, chapter, fullscreen + progress bar
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Transparent,
                                            Color.Black.copy(alpha = 0.68f)
                                        )
                                    )
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 6.dp, top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${formatTime(state.positionMs)} / " +
                                        formatTime(state.durationMs),
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                val currentChapter = state.chapters
                                    .lastOrNull { it.startMs <= state.positionMs }
                                if (state.chapters.isNotEmpty()) {
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Box {
                                        Row(
                                            modifier = Modifier
                                                .background(
                                                    Color.Black.copy(alpha = 0.55f),
                                                    RoundedCornerShape(50)
                                                )
                                                .clickable { showChapterMenu = true }
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = currentChapter?.title
                                                    ?: "Chapters",
                                                color = Color.White,
                                                fontSize = 12.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.widthIn(max = 160.dp)
                                            )
                                            Icon(
                                                imageVector = AppIcons.ChevronRight,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = showChapterMenu,
                                            onDismissRequest = { showChapterMenu = false },
                                            containerColor = Color(0xFF2B2B2B)
                                        ) {
                                            state.chapters.forEach { chapter ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            text = "${formatTime(chapter.startMs)}  " +
                                                                chapter.title,
                                                            color = Color.White,
                                                            fontSize = 14.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    },
                                                    onClick = {
                                                        showChapterMenu = false
                                                        vm.seekTo(chapter.startMs)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.weight(1f))
                                Icon(
                                    imageVector = if (isFullscreen) {
                                        AppIcons.Expand
                                    } else {
                                        AppIcons.Expand
                                    },
                                    contentDescription = "Fullscreen",
                                    tint = Color.White,
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clickable { isFullscreen = !isFullscreen }
                                        .padding(9.dp)
                                )
                            }

                            var dragProgress by remember { mutableStateOf<Float?>(null) }
                            val safeDuration = state.durationMs
                            val baseProgress = if (safeDuration > 0) {
                                (state.positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
                            } else 0f
                            val shownProgress = dragProgress ?: baseProgress

                            Slider(
                                value = shownProgress,
                                onValueChange = { dragProgress = it },
                                onValueChangeFinished = {
                                    val target =
                                        ((dragProgress ?: baseProgress) * safeDuration).toLong()
                                    vm.seekTo(target)
                                    dragProgress = null
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.Red,
                                    activeTrackColor = Color.Red,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.32f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(22.dp)
                                    .padding(horizontal = 10.dp)
                            )
                        }
                    }
                }
            }

            // ---------------------------------------------------------------
            // Below player content (portrait)
            // ---------------------------------------------------------------
            if (!isFullscreen) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Related tabs appear once the user scrolls
                        val showTabs by remember {
                            derivedStateOf {
                                listState.firstVisibleItemIndex >= 1 ||
                                    listState.firstVisibleItemScrollOffset > 80
                            }
                        }
                        AnimatedVisibility(
                            visible = showTabs,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            RelatedTabsRow(
                                selected = state.relatedTab,
                                onSelect = vm::setRelatedTab
                            )
                        }

                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item(key = "meta") {
                                VideoMetaBlock(
                                    state = state,
                                    onOpenDetails = { showDetails = true },
                                    onOpenChannelPanel = {
                                        showDetails = true
                                        detailsMode = DetailsMode.CHANNEL
                                    },
                                    onShowNotifications = { sheet = PlayerSheet.NOTIFICATIONS },
                                    onToggleSubscribe = {
                                        vm.toggleSubscribe { msg -> onMessage(msg) }
                                    },
                                    onLike = vm::toggleLike,
                                    onDislike = vm::toggleDislike,
                                    onShare = {
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(
                                                Intent.EXTRA_TEXT,
                                                "https://youtu.be/${state.videoId}"
                                            )
                                        }
                                        runCatching {
                                            context.startActivity(
                                                Intent.createChooser(send, "Share")
                                            )
                                        }.onFailure { onMessage("Share") }
                                    },
                                    onOverflow = { showOverflow = true },
                                    overflowExpanded = showOverflow,
                                    onOverflowDismiss = { showOverflow = false },
                                    onMessage = onMessage
                                )
                            }

                            if (state.commentCountText.isNotBlank() ||
                                state.commentPreview != null
                            ) {
                                item(key = "comments") {
                                    CommentsCard(
                                        countText = state.commentCountText,
                                        preview = state.commentPreview,
                                        onClick = {
                                            sheet = PlayerSheet.COMMENTS
                                            vm.loadComments()
                                        }
                                    )
                                }
                            }

                            items(
                                items = relatedVideos,
                                key = { it.videoId }
                            ) { video ->
                                ModernVideoCard(
                                    video = video,
                                    onClick = { vm.load(video) },
                                    onOverflowClick = { cardOverflowVideo = video }
                                )
                            }
                        }
                    }

                    // Details sheet slides over the content area
                    AnimatedVisibility(
                        visible = showDetails,
                        enter = slideInVertically(initialOffsetY = { it }),
                        exit = slideOutVertically(targetOffsetY = { it })
                    ) {
                        DetailsPanel(
                            state = state,
                            mode = detailsMode,
                            onModeChange = { detailsMode = it },
                            onClose = {
                                showDetails = false
                                detailsMode = DetailsMode.DETAILS
                            },
                            onOpenTranscript = {
                                vm.loadTranscript()
                            },
                            onSeek = { ms -> vm.seekTo(ms) },
                            onShowNotifications = { sheet = PlayerSheet.NOTIFICATIONS },
                            onToggleSubscribe = {
                                vm.toggleSubscribe { msg -> onMessage(msg) }
                            },
                            onOpenChannelVideos = { ch ->
                                onOpenChannel(ch)
                            },
                            onLoadAbout = vm::loadChannelAbout,
                            onShowAbout = { showAbout = true },
                            vm = vm,
                            onMessage = onMessage
                        )
                    }
                }
            }
        }

        // ---------------------------------------------------------------
        // Full-screen About page (screenshot 17)
        // ---------------------------------------------------------------
        AnimatedVisibility(
            visible = showAbout,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            AboutPage(
                state = state,
                onBack = { showAbout = false },
                onMessage = onMessage
            )
        }

        // Options bottom sheet for a related/feed video card (screenshots 2 & 11)
        cardOverflowVideo?.let { cardVideo ->
            VideoOptionsSheet(
                video = cardVideo,
                onDismiss = { cardOverflowVideo = null },
                onAction = { label ->
                    cardOverflowVideo = null
                    when (label) {
                        "Share" -> {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "https://youtu.be/${cardVideo.videoId}"
                                )
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(send, "Share"))
                            }.onFailure { onMessage("Share") }
                        }
                        "Not interested" -> vm.dismissRelated(cardVideo.videoId)
                        else -> onMessage(label)
                    }
                }
            )
        }

        // ---------------------------------------------------------------
        // Bottom sheets
        // ---------------------------------------------------------------
        when (sheet) {
            PlayerSheet.SETTINGS -> PlayerSettingsSheet(
                state = state,
                onDismiss = { sheet = PlayerSheet.NONE },
                onOpenQuality = { sheet = PlayerSheet.QUALITY },
                onOpenSpeed = { sheet = PlayerSheet.SPEED },
                onOpenCaptions = { sheet = PlayerSheet.CAPTIONS },
                onOpenMore = { sheet = PlayerSheet.MORE },
                onLock = {
                    vm.setLocked(true)
                    sheet = PlayerSheet.NONE
                },
                onMessage = onMessage
            )

            PlayerSheet.MORE -> PlayerMoreSheet(
                state = state,
                onDismiss = { sheet = PlayerSheet.NONE },
                onBack = { sheet = PlayerSheet.SETTINGS },
                onToggleLoop = vm::toggleLoop,
                onToggleAmbient = vm::toggleAmbient,
                onToggleStable = vm::toggleStableVolume,
                onOpenSleep = { sheet = PlayerSheet.SLEEP },
                onMessage = onMessage
            )

            PlayerSheet.QUALITY -> QualitySheet(
                state = state,
                onDismiss = { sheet = PlayerSheet.NONE },
                onSelect = { option ->
                    vm.setQuality(option)
                    sheet = PlayerSheet.SETTINGS
                }
            )

            PlayerSheet.SPEED -> SpeedSheet(
                state = state,
                onDismiss = { sheet = PlayerSheet.NONE },
                onSelect = { speed ->
                    vm.setSpeed(speed)
                    sheet = PlayerSheet.SETTINGS
                }
            )

            PlayerSheet.CAPTIONS -> CaptionsSheet(
                state = state,
                onDismiss = { sheet = PlayerSheet.NONE },
                onSelect = { code ->
                    vm.selectCaption(code)
                    sheet = PlayerSheet.NONE
                }
            )

            PlayerSheet.SLEEP -> SleepTimerSheet(
                state = state,
                onDismiss = { sheet = PlayerSheet.NONE },
                onSelect = { minutes ->
                    vm.setSleepTimer(minutes)
                    sheet = PlayerSheet.MORE
                }
            )

            PlayerSheet.NOTIFICATIONS -> ChannelNotificationsSheet(
                state = state,
                onDismiss = { sheet = PlayerSheet.NONE },
                onSelect = { mode ->
                    vm.setNotifyMode(mode) { msg -> onMessage(msg) }
                    if (mode == "UNSUBSCRIBED") sheet = PlayerSheet.NONE
                }
            )

            PlayerSheet.COMMENTS -> CommentsSheet(
                state = state,
                onDismiss = { sheet = PlayerSheet.NONE },
                onRetry = vm::loadComments
            )

            PlayerSheet.NONE -> Unit
        }
    }
}

@Composable
private fun RelatedTabsRow(
    selected: RelatedTab,
    onSelect: (RelatedTab) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgDark)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RelatedTab.entries.forEach { tab ->
            val isSelected = tab == selected
            Box(
                modifier = Modifier
                    .background(
                        if (isSelected) Color.White else PillBg,
                        RoundedCornerShape(8.dp)
                    )
                    .clickable { onSelect(tab) }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = tab.label,
                    color = if (isSelected) Color.Black else Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun VideoMetaBlock(
    state: PlayerUiState,
    onOpenDetails: () -> Unit,
    onOpenChannelPanel: () -> Unit,
    onShowNotifications: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onLike: () -> Unit,
    onDislike: () -> Unit,
    onShare: () -> Unit,
    onOverflow: () -> Unit,
    overflowExpanded: Boolean,
    onOverflowDismiss: () -> Unit,
    onMessage: (String) -> Unit
) {
    val details = state.details
    val seed = state.seed

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgDark)
    ) {
        // Title
        Text(
            text = details?.title ?: seed?.title.orEmpty(),
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 22.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenDetails)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        )

        // Meta row: @handle • views • likes • date • #tag • more
        val handle = details?.channelHandle?.let { "@$it" }
            ?: seed?.channelHandle?.let { "@$it" }
            ?: details?.channelName
            ?: seed?.channelName.orEmpty()
        val views = details?.viewCountText ?: seed?.viewCount.orEmpty()
        val likesRaw = details?.likeCountText.orEmpty()
        val likes = when {
            likesRaw.isBlank() -> ""
            likesRaw.contains("like", ignoreCase = true) -> likesRaw
            else -> "$likesRaw likes"
        }
        val date = details?.publishedText ?: seed?.publishedTime.orEmpty()
        val hashtag = details?.keywords?.firstOrNull()
            ?.let { kw -> if (kw.startsWith("#")) kw else "#$kw" }
            .orEmpty()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenDetails)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = handle,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 130.dp)
            )
            listOf(views, likes, date, hashtag).filter { it.isNotBlank() }.forEach { part ->
                Text(
                    text = "  $part",
                    color = TextMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "  more",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }

        // Actions row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val avatar = details?.channelAvatarUrl ?: seed?.channelAvatarUrl.orEmpty()
            if (avatar.isNotBlank()) {
                AsyncImage(
                    model = avatar,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenChannelPanel)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(PillBg)
                        .clickable(onClick = onOpenChannelPanel),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = (details?.channelName ?: seed?.channelName ?: "?")
                            .take(1).uppercase(),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))

            if (state.isSubscribed) {
                Row(
                    modifier = Modifier
                        .background(PillBg, RoundedCornerShape(50))
                        .clickable(onClick = onShowNotifications)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = AppIcons.Bell,
                        contentDescription = "Notifications",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = AppIcons.ChevronDown,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .background(Color.White, RoundedCornerShape(50))
                        .clickable(onClick = onToggleSubscribe)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Subscribe",
                        color = Color.Black,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Like
            Icon(
                imageVector = if (state.isLiked) AppIcons.ThumbUpFilled else AppIcons.ThumbUp,
                contentDescription = "Like",
                tint = Color.White,
                modifier = Modifier
                    .size(38.dp)
                    .clickable(onClick = onLike)
                    .padding(8.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            // Dislike
            Icon(
                imageVector = if (state.isDisliked) {
                    AppIcons.ThumbDownFilled
                } else {
                    AppIcons.ThumbDown
                },
                contentDescription = "Dislike",
                tint = Color.White,
                modifier = Modifier
                    .size(38.dp)
                    .clickable(onClick = onDislike)
                    .padding(8.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            // Share
            Icon(
                imageVector = AppIcons.Share,
                contentDescription = "Share",
                tint = Color.White,
                modifier = Modifier
                    .size(38.dp)
                    .clickable(onClick = onShare)
                    .padding(8.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            // AI sparkle
            Icon(
                imageVector = AppIcons.Sparkles,
                contentDescription = "Ask",
                tint = Color.White,
                modifier = Modifier
                    .size(38.dp)
                    .clickable { onMessage("Ask about this video") }
                    .padding(8.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            // Overflow menu (screenshot 13)
            Box {
                Icon(
                    imageVector = AppIcons.MoreVert,
                    contentDescription = "More",
                    tint = Color.White,
                    modifier = Modifier
                        .size(38.dp)
                        .clickable(onClick = onOverflow)
                        .padding(8.dp)
                )
                WatchOverflowMenu(
                    expanded = overflowExpanded,
                    onDismiss = onOverflowDismiss,
                    onMessage = onMessage,
                    videoId = state.videoId
                )
            }
        }
    }
}

@Composable
private fun CommentsCard(
    countText: String,
    preview: com.mytube.app.data.innertube.CommentPreview?,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .background(Color(0xFF1F1F1F), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Comments",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (countText.isNotBlank()) {
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = countText.replace(Regex("^Comments\\s*"), ""),
                    color = TextMuted,
                    fontSize = 15.sp
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            // page dots like the screenshots
            Box(
                modifier = Modifier
                    .width(16.dp)
                    .height(6.dp)
                    .background(Color.White, RoundedCornerShape(50))
            )
            Spacer(modifier = Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(Color(0xFF555555), CircleShape)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(Color(0xFF555555), CircleShape)
            )
        }

        if (preview != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (preview.avatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = preview.avatarUrl,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(PillBg)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = preview.text,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
