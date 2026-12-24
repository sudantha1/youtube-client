package com.mytube.app.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.util.Rational
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.mytube.app.data.cache.LocalLibraryStore
import com.mytube.app.data.innertube.QualityOption
import com.mytube.app.data.innertube.RelatedTab
import com.mytube.app.data.innertube.SubscribedChannel
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.player.PlaybackController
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

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    seed: VideoItem,
    vm: PlayerViewModel = viewModel(),
    onMinimize: () -> Unit,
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
    var swipeDownOffset by remember { mutableFloatStateOf(0f) }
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

    fun minimizePlayer() {
        if (isFullscreen) {
            isFullscreen = false
        } else {
            vm.minimize()
            onMinimize()
        }
    }

    LaunchedEffect(isFullscreen) {
        applyFullscreen(isFullscreen)
    }

    DisposableEffect(Unit) {
        onDispose {
            applyFullscreen(false)
            vm.setSpeedBoost(false)
        }
    }

    LaunchedEffect(controlsVisible, state.isPlaying, state.videoId) {
        if (controlsVisible && state.isPlaying && sheet == PlayerSheet.NONE && !state.isSpeedBoostActive) {
            kotlinx.coroutines.delay(3_200)
            controlsVisible = false
        }
    }

    LaunchedEffect(seekFlash) {
        if (seekFlash != null) {
            kotlinx.coroutines.delay(750)
            seekFlash = null
        }
    }

    BackHandler(enabled = true) {
        when {
            sheet != PlayerSheet.NONE -> sheet = PlayerSheet.NONE
            showAbout -> showAbout = false
            showDetails -> showDetails = false
            state.isLocked -> vm.setLocked(false)
            isFullscreen -> isFullscreen = false
            else -> minimizePlayer()
        }
    }

    val relatedVideos = vm.visibleRelated()
    val qualityBadgeText = when {
        state.selectedQuality.isAudioOnly -> "Audio"
        state.selectedQuality.isAuto -> {
            if (state.activeResolutionHeight > 0) "${state.activeResolutionHeight}p" else "Auto"
        }
        else -> state.selectedQuality.label
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        // Ambient Mode dynamic blurred backdrop
        val ambientThumb = state.details?.thumbnailUrl?.ifBlank { null }
            ?: state.seed?.highResThumbnailUrl
            ?: seed.highResThumbnailUrl
        if (state.ambientMode && ambientThumb.isNotBlank()) {
            AsyncImage(
                model = ambientThumb,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(68.dp)
                    .graphicsLayer { alpha = 0.48f }
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.55f),
                            0.38f to BgDark.copy(alpha = 0.92f),
                            1.0f to BgDark
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (!isFullscreen) Modifier.statusBarsPadding() else Modifier)
        ) {
            // ===============================================================
            // 16:9 / Fullscreen Video Stage
            // ===============================================================
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (isFullscreen) Modifier.fillMaxSize()
                        else Modifier.aspectRatio(16f / 9f)
                    )
                    .background(Color.Black)
                    .pointerInput(isFullscreen, state.isLocked) {
                        if (!isFullscreen && !state.isLocked) {
                            detectVerticalDragGestures(
                                onDragStart = { swipeDownOffset = 0f },
                                onVerticalDrag = { _, dragAmount -> swipeDownOffset += dragAmount },
                                onDragEnd = {
                                    if (swipeDownOffset > 110f) {
                                        minimizePlayer()
                                    }
                                    swipeDownOffset = 0f
                                }
                            )
                        }
                    }
            ) {
                if (!state.selectedQuality.isAudioOnly) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                                keepScreenOn = true
                                player = vm.player
                            }
                        },
                        update = { pv ->
                            if (pv.player !== vm.player) {
                                pv.player = vm.player
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Thumbnail backdrop while initial stream resolves (zero black blink!)
                if ((state.isLoading || (state.isBuffering && state.positionMs == 0L && !state.isPlaying)) &&
                    !state.selectedQuality.isAudioOnly &&
                    state.playbackError == null
                ) {
                    AsyncImage(
                        model = ambientThumb,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = 0.72f }
                    )
                }

                // Audio-Only Background Saver Mode Stage
                if (state.selectedQuality.isAudioOnly) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AsyncImage(
                            model = ambientThumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .blur(28.dp)
                                .graphicsLayer { alpha = 0.55f }
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.52f))
                        )
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Headphones,
                                    contentDescription = "Audio only",
                                    tint = Color.White,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Listening in Audio-Only Mode",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.White)
                                    .clickable { vm.setQuality(QualityOption.AUTO) }
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Videocam,
                                    contentDescription = null,
                                    tint = Color.Black,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "Switch to Video",
                                    color = Color.Black,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Gesture Layer: Tap (toggle controls), Double-Tap (-10s / +10s), Hold (2x Speed Boost!)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(state.videoId, state.isLocked) {
                            detectTapGestures(
                                onTap = {
                                    if (!state.isLocked) controlsVisible = !controlsVisible
                                },
                                onDoubleTap = { offset ->
                                    if (state.isLocked) return@detectTapGestures
                                    if (offset.x < size.width / 2f) {
                                        vm.seekBy(-10_000)
                                        seekFlash = "⏪  −10s"
                                    } else {
                                        vm.seekBy(10_000)
                                        seekFlash = "+10s  ⏩"
                                    }
                                },
                                onPress = {
                                    if (state.isLocked) return@detectTapGestures
                                    val releasedQuickly = kotlinx.coroutines.withTimeoutOrNull(420L) {
                                        tryAwaitRelease()
                                    }
                                    if (releasedQuickly == null) {
                                        // Finger held down > 420ms -> YouTube 2x speed boost!
                                        vm.setSpeedBoost(true)
                                        try {
                                            tryAwaitRelease()
                                        } finally {
                                            vm.setSpeedBoost(false)
                                        }
                                    }
                                }
                            )
                        }
                )

                // 2x Speed Boost Floating Pill (YouTube 2026 style)
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.isSpeedBoostActive,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "2x",
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.FastForward,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // Buffering spinner
                if ((state.isLoading || state.isBuffering) && state.playbackError == null) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = AccentRed,
                            modifier = Modifier.size(40.dp),
                            strokeWidth = 3.dp
                        )
                    }
                }

                // Double-tap seek feedback pill
                seekFlash?.let { label ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .background(
                                    Color.Black.copy(alpha = 0.68f),
                                    RoundedCornerShape(50)
                                )
                                .padding(horizontal = 18.dp, vertical = 9.dp)
                        )
                    }
                }

                // Playback error overlay
                val playError = state.playbackError
                if (!state.isLoading && playError != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.88f))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = playError,
                            color = Color.White,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(AccentRed)
                                .clickable { vm.retryPlayback() }
                                .padding(horizontal = 24.dp, vertical = 9.dp)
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

                // Screen Locked overlay
                if (state.isLocked) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.55f))
                            .clickable { vm.setLocked(false) },
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(bottom = 22.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White)
                                .padding(horizontal = 18.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = AppIcons.Lock,
                                contentDescription = "Unlock",
                                tint = Color.Black,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Tap to unlock",
                                color = Color.Black,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // ===========================================================
                // YouTube 2026 Custom Overlay Controls
                // ===========================================================
                androidx.compose.animation.AnimatedVisibility(
                    visible = controlsVisible && !state.isLocked && state.playbackError == null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.34f))
                    ) {
                        // Top Controls Row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)
                                    )
                                )
                                .then(if (isFullscreen) Modifier.statusBarsPadding() else Modifier)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = AppIcons.ChevronDown,
                                contentDescription = "Minimize to Mini-Player",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .clickable { minimizePlayer() }
                                    .padding(10.dp)
                            )

                            if (isFullscreen) {
                                Text(
                                    text = state.details?.title ?: seed.title,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 8.dp)
                                )
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }

                            // Autoplay Quick Switch (just like YouTube top-right pill!)
                            Switch(
                                checked = state.autoplayNext,
                                onCheckedChange = { vm.toggleAutoplayNext() },
                                modifier = Modifier.graphicsLayer {
                                    scaleX = 0.72f
                                    scaleY = 0.72f
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = AccentRed.copy(alpha = 0.85f),
                                    uncheckedThumbColor = Color(0xFFCCCCCC),
                                    uncheckedTrackColor = Color.Black.copy(alpha = 0.5f)
                                )
                            )

                            // 1-Tap Quality Pill right on Player Overlay!
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.Black.copy(alpha = 0.58f))
                                    .border(0.8.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                                    .clickable { sheet = PlayerSheet.QUALITY }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = qualityBadgeText,
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
                                Icon(
                                    imageVector = Icons.Rounded.PictureInPictureAlt,
                                    contentDescription = "Picture-in-Picture",
                                    tint = Color.White,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            runCatching {
                                                val params = PictureInPictureParams.Builder()
                                                    .setAspectRatio(Rational(16, 9))
                                                    .build()
                                                activity.enterPictureInPictureMode(params)
                                            }.onFailure {
                                                minimizePlayer()
                                            }
                                        }
                                        .padding(10.dp)
                                )
                            }

                            Icon(
                                imageVector = AppIcons.CcBox,
                                contentDescription = "Captions",
                                tint = if (state.selectedCaption != null) AccentRed else Color.White,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .clickable { sheet = PlayerSheet.CAPTIONS }
                                    .padding(9.dp)
                            )

                            Icon(
                                imageVector = AppIcons.Settings,
                                contentDescription = "Settings",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .clickable { sheet = PlayerSheet.SETTINGS }
                                    .padding(9.dp)
                            )
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        // Center Skip Prev / Play-Pause / Skip Next
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.42f))
                                    .clickable { vm.skipPrevious() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = AppIcons.SkipPrev,
                                    contentDescription = "Previous",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(38.dp))

                            Box(
                                modifier = Modifier
                                    .size(62.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.52f))
                                    .clickable { vm.togglePlayPause() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (state.isPlaying) AppIcons.PauseFill else AppIcons.PlayFill,
                                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                                    tint = Color.White,
                                    modifier = Modifier.size(36.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(38.dp))

                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.42f))
                                    .clickable { vm.skipNext() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = AppIcons.SkipNext,
                                    contentDescription = "Next",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        // Bottom Time + Chapter + Fullscreen + Scrub Bar
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                                    )
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 6.dp, top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (state.details?.isLive == true) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(AccentRed)
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = "● LIVE",
                                            color = Color.White,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                } else {
                                    val liveProg by PlaybackController.progress.collectAsState()
                                    val livePosMs = liveProg.positionMs.takeIf { it > 0L } ?: state.positionMs
                                    val liveDurMs = liveProg.durationMs.takeIf { it > 0L } ?: state.durationMs
                                    Text(
                                        text = "${formatTime(livePosMs)} / ${formatTime(liveDurMs)}",
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                val liveChapProg by PlaybackController.progress.collectAsState()
                                val currentChapter = state.chapters
                                    .lastOrNull { it.startMs <= (liveChapProg.positionMs.takeIf { p -> p > 0L } ?: state.positionMs) }
                                if (state.chapters.isNotEmpty()) {
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Box {
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(Color.Black.copy(alpha = 0.55f))
                                                .clickable { showChapterMenu = true }
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = currentChapter?.title ?: "Chapters",
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.widthIn(max = 155.dp)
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
                                            containerColor = Color(0xFF282828)
                                        ) {
                                            state.chapters.forEach { chapter ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            text = "${formatTime(chapter.startMs)}  ${chapter.title}",
                                                            color = Color.White,
                                                            fontSize = 13.5.sp,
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
                                    imageVector = AppIcons.Expand,
                                    contentDescription = "Fullscreen",
                                    tint = Color.White,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .clickable { isFullscreen = !isFullscreen }
                                        .padding(9.dp)
                                )
                            }

                            val liveProgSlider by PlaybackController.progress.collectAsState()
                            var dragProgress by remember { mutableStateOf<Float?>(null) }
                            val safeDuration = liveProgSlider.durationMs.takeIf { it > 0L } ?: state.durationMs
                            val safePos = liveProgSlider.positionMs.takeIf { it > 0L } ?: state.positionMs
                            val baseProgress = if (safeDuration > 0) {
                                (safePos.toFloat() / safeDuration).coerceIn(0f, 1f)
                            } else 0f
                            val shownProgress = dragProgress ?: baseProgress

                            Slider(
                                value = shownProgress,
                                onValueChange = { dragProgress = it },
                                onValueChangeFinished = {
                                    val target = ((dragProgress ?: baseProgress) * safeDuration).toLong()
                                    vm.seekTo(target)
                                    dragProgress = null
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = AccentRed,
                                    activeTrackColor = AccentRed,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.30f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(22.dp)
                                    .padding(horizontal = 8.dp)
                            )
                        }
                    }
                }
            }

            // ===============================================================
            // Below-Player Modern YouTube 2026 Watch Page (Portrait)
            // ===============================================================
            if (!isFullscreen) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item(key = "watch_meta") {
                            ModernWatchMetaSection(
                                state = state,
                                qualityBadgeText = qualityBadgeText,
                                onOpenDetails = { showDetails = true },
                                onOpenChannelPanel = {
                                    val d = state.details
                                    if (d != null && d.channelId.startsWith("UC")) {
                                        onOpenChannel(
                                            SubscribedChannel(
                                                channelId = d.channelId,
                                                name = d.channelName.ifBlank { seed.channelName },
                                                handle = d.channelHandle,
                                                avatarUrl = d.channelAvatarUrl
                                            )
                                        )
                                    } else {
                                        showDetails = true
                                        detailsMode = DetailsMode.CHANNEL
                                    }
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
                                        putExtra(Intent.EXTRA_TEXT, "https://youtu.be/${state.videoId}")
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(send, "Share video"))
                                    }.onFailure { onMessage("https://youtu.be/${state.videoId}") }
                                },
                                onOpenQuality = { sheet = PlayerSheet.QUALITY },
                                onToggleAudioMode = {
                                    if (state.selectedQuality.isAudioOnly) {
                                        vm.setQuality(QualityOption.AUTO)
                                        onMessage("Switched to Video stream")
                                    } else {
                                        vm.setQuality(QualityOption.AUDIO_ONLY)
                                        onMessage("Audio-only background stream active")
                                    }
                                },
                                onSaveWatchLater = {
                                    vm.toggleWatchLater { msg -> onMessage(msg) }
                                },
                                onOpenSpeed = { sheet = PlayerSheet.SPEED },
                                onToggleLoop = {
                                    vm.toggleLoop()
                                    onMessage(if (!state.loopVideo) "Loop video On" else "Loop video Off")
                                },
                                onOverflow = { showOverflow = true },
                                overflowExpanded = showOverflow,
                                onOverflowDismiss = { showOverflow = false },
                                onMessage = onMessage
                            )
                        }

                        item(key = "comments_preview") {
                            CommentsPreviewPillCard(
                                countText = state.commentCountText,
                                preview = state.commentPreview,
                                onClick = {
                                    sheet = PlayerSheet.COMMENTS
                                    vm.loadComments()
                                }
                            )
                        }

                        item(key = "related_header") {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                RelatedFilterChipsRow(
                                    selected = state.relatedTab,
                                    autoplayNext = state.autoplayNext,
                                    onSelect = vm::setRelatedTab,
                                    onToggleAutoplay = vm::toggleAutoplayNext
                                )
                            }
                        }

                        items(
                            items = relatedVideos,
                            key = { it.videoId }
                        ) { video ->
                            ModernVideoCard(
                                video = video,
                                watchedProgress = LocalLibraryStore.getWatchProgress(video.videoId),
                                onClick = { vm.load(video) },
                                onOverflowClick = { cardOverflowVideo = video }
                            )
                        }
                    }

                    // Description / Chapters / Transcript Slide-Up Panel
                    androidx.compose.animation.AnimatedVisibility(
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
                            onOpenTranscript = vm::loadTranscript,
                            onSeek = vm::seekTo,
                            onShowNotifications = { sheet = PlayerSheet.NOTIFICATIONS },
                            onToggleSubscribe = {
                                vm.toggleSubscribe { msg -> onMessage(msg) }
                            },
                            onOpenChannelVideos = onOpenChannel,
                            onLoadAbout = vm::loadChannelAbout,
                            onShowAbout = { showAbout = true },
                            vm = vm,
                            onMessage = onMessage
                        )
                    }
                }
            }
        }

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
                                putExtra(Intent.EXTRA_TEXT, "https://youtu.be/${cardVideo.videoId}")
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(send, "Share"))
                            }.onFailure { onMessage("Share") }
                        }
                        "Save to Watch later", "Save to playlist" -> {
                            val saved = LocalLibraryStore.toggleWatchLater(cardVideo)
                            onMessage(if (saved) "Saved to Watch later" else "Removed from Watch later")
                        }
                        "Not interested" -> vm.dismissRelated(cardVideo.videoId)
                        else -> onMessage(label)
                    }
                }
            )
        }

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
                    sheet = PlayerSheet.NONE
                    onMessage("Quality: ${if (option.isAuto) "Auto" else option.label}")
                }
            )

            PlayerSheet.SPEED -> SpeedSheet(
                state = state,
                onDismiss = { sheet = PlayerSheet.NONE },
                onSelect = { speed ->
                    vm.setSpeed(speed)
                    sheet = PlayerSheet.NONE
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
                    sheet = PlayerSheet.NONE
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
                onRetry = { vm.loadComments(forceReload = true) },
                onSortChange = vm::setCommentSort,
                onLoadMore = vm::loadMoreComments,
                onLoadReplies = vm::loadReplies,
                onPostComment = { text -> vm.postComment(text, onMessage) },
                onPostReply = { parent, text -> vm.postReply(parent, text, onMessage) }
            )

            PlayerSheet.NONE -> Unit
        }
    }
}

@Composable
private fun ModernWatchMetaSection(
    state: PlayerUiState,
    qualityBadgeText: String,
    onOpenDetails: () -> Unit,
    onOpenChannelPanel: () -> Unit,
    onShowNotifications: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onLike: () -> Unit,
    onDislike: () -> Unit,
    onShare: () -> Unit,
    onOpenQuality: () -> Unit,
    onToggleAudioMode: () -> Unit,
    onSaveWatchLater: () -> Unit,
    onOpenSpeed: () -> Unit,
    onToggleLoop: () -> Unit,
    onOverflow: () -> Unit,
    overflowExpanded: Boolean,
    onOverflowDismiss: () -> Unit,
    onMessage: (String) -> Unit
) {
    val details = state.details
    val seed = state.seed

    Column(modifier = Modifier.fillMaxWidth()) {
        // Video Title
        Text(
            text = (details?.title?.ifBlank { null } ?: seed?.title.orEmpty()).ifBlank { "Loading title..." },
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 23.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenDetails)
                .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp)
        )

        // Views • Date • Hashtag ...more
        val views = details?.viewCountText?.ifBlank { null } ?: seed?.viewCount.orEmpty()
        val date = details?.publishedText?.ifBlank { null }
            ?: details?.publishDateText?.ifBlank { null }
            ?: seed?.publishedTime.orEmpty()
        val tag = details?.keywords?.firstOrNull()?.let { if (it.startsWith("#")) it else "#$it" }.orEmpty()
        val metaSummary = listOf(views, date, tag).filter { it.isNotBlank() }.joinToString("  ")

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenDetails)
                .padding(horizontal = 14.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (metaSummary.isNotBlank()) {
                Text(
                    text = metaSummary,
                    color = TextMuted,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = "...more",
                color = Color.White,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Channel Avatar + Name + Subscriber Count + Subscribe Pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val avatar = details?.channelAvatarUrl?.ifBlank { null } ?: seed?.channelAvatarUrl.orEmpty()
            val channelTitle = (details?.channelName?.ifBlank { null } ?: seed?.displayAuthor.orEmpty())
                .ifBlank { "YouTube Channel" }
            val subCount = details?.subscriberText.orEmpty()

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenChannelPanel)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (avatar.isNotBlank()) {
                    AsyncImage(
                        model = avatar,
                        contentDescription = channelTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(PillBg)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(PillBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = channelTitle.take(1).uppercase(),
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = channelTitle,
                        color = Color.White,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (subCount.isNotBlank()) {
                        Text(
                            text = subCount,
                            color = TextMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            if (state.isSubscribed) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(PillBg)
                        .clickable(onClick = onShowNotifications)
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = AppIcons.Bell,
                        contentDescription = "Notifications",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Subscribed",
                        color = Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.width(3.dp))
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
                        .clip(RoundedCornerShape(50))
                        .background(Color.White)
                        .clickable(onClick = onToggleSubscribe)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Subscribe",
                        color = Color.Black,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // YouTube 2026 Horizontal Frosted Action Pills Row
        val likeLabel = details?.likeCountText
            ?.replace("likes", "", ignoreCase = true)
            ?.trim()
            ?.ifBlank { "Like" }
            ?: "Like"

        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Segmented Like | Dislike Pill
            item(key = "pill_like_dislike") {
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(50))
                        .background(PillBg),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .clickable(onClick = onLike)
                            .padding(start = 13.dp, end = 11.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (state.isLiked) AppIcons.ThumbUpFilled else AppIcons.ThumbUp,
                            contentDescription = "Like",
                            tint = if (state.isLiked) AccentRed else Color.White,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = likeLabel,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(Color.White.copy(alpha = 0.16f))
                    )
                    Box(
                        modifier = Modifier
                            .clickable(onClick = onDislike)
                            .padding(start = 11.dp, end = 13.dp, top = 7.dp, bottom = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (state.isDisliked) AppIcons.ThumbDownFilled else AppIcons.ThumbDown,
                            contentDescription = "Dislike",
                            tint = Color.White,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }

            item(key = "pill_share") {
                WatchActionPill(
                    icon = AppIcons.Share,
                    label = "Share",
                    onClick = onShare
                )
            }

            item(key = "pill_quality") {
                WatchActionPill(
                    icon = Icons.Rounded.HighQuality,
                    label = qualityBadgeText,
                    highlighted = !state.selectedQuality.isAuto,
                    onClick = onOpenQuality
                )
            }

            item(key = "pill_audio_bg") {
                WatchActionPill(
                    icon = Icons.Rounded.Headphones,
                    label = if (state.selectedQuality.isAudioOnly) "Audio On" else "Background",
                    highlighted = state.selectedQuality.isAudioOnly,
                    onClick = onToggleAudioMode
                )
            }

            item(key = "pill_save") {
                WatchActionPill(
                    icon = if (state.isSavedWatchLater) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                    label = if (state.isSavedWatchLater) "Saved" else "Save",
                    highlighted = state.isSavedWatchLater,
                    onClick = onSaveWatchLater
                )
            }

            item(key = "pill_speed") {
                WatchActionPill(
                    icon = Icons.Rounded.Speed,
                    label = if (state.playbackSpeed == 1f) "Speed" else "${state.playbackSpeed}x",
                    highlighted = state.playbackSpeed != 1f,
                    onClick = onOpenSpeed
                )
            }

            item(key = "pill_loop") {
                WatchActionPill(
                    icon = if (state.loopVideo) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    label = if (state.loopVideo) "Looping" else "Loop",
                    highlighted = state.loopVideo,
                    onClick = onToggleLoop
                )
            }

            item(key = "pill_more") {
                Box {
                    WatchActionPill(
                        icon = AppIcons.MoreHoriz,
                        label = "More",
                        onClick = onOverflow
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
}

@Composable
private fun WatchActionPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(50))
            .background(if (highlighted) Color.White else PillBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (highlighted) Color.Black else Color.White,
            modifier = Modifier.size(17.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = if (highlighted) Color.Black else Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun CommentsPreviewPillCard(
    countText: String,
    preview: com.mytube.app.data.innertube.CommentPreview?,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF1E1E1E))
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
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold
            )
            if (countText.isNotBlank()) {
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = countText.replace(Regex("^Comments\\s*"), ""),
                    color = TextMuted,
                    fontSize = 13.5.sp
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = "Open comments",
                tint = TextMuted,
                modifier = Modifier.size(18.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        if (preview != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (preview.avatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = preview.avatarUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(PillBg)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(PillBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = preview.author.take(1).uppercase(),
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.width(9.dp))
                Text(
                    text = preview.text,
                    color = Color(0xFFE5E5E5),
                    fontSize = 13.sp,
                    maxLines = 2,
                    lineHeight = 17.sp,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Text(
                text = "Tap to view comments",
                color = TextMuted,
                fontSize = 12.5.sp
            )
        }
    }
}

@Composable
private fun RelatedFilterChipsRow(
    selected: RelatedTab,
    autoplayNext: Boolean,
    onSelect: (RelatedTab) -> Unit,
    onToggleAutoplay: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = Color(0xFF1F1F1F), thickness = 0.6.dp)
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 2.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(items = RelatedTab.entries, key = { it.name }) { tab ->
                val isSelected = tab == selected
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) Color.White else PillBg)
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = tab.label,
                        color = if (isSelected) Color.Black else Color.White,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }

            item(key = "autoplay_chip") {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(PillBg)
                        .clickable(onClick = onToggleAutoplay)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (autoplayNext) "Autoplay: On" else "Autoplay: Off",
                        color = if (autoplayNext) Color.White else TextMuted,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
