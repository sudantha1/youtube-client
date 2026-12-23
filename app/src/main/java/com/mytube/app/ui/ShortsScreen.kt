package com.mytube.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.ui.components.AccentRed
import com.mytube.app.ui.components.AppIcons

@Composable
fun ShortsScreen(
    shorts: List<VideoItem>,
    initialVideoId: String?,
    isLoading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onSearchClick: () -> Unit,
    onActionMessage: (String) -> Unit
) {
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
                    Button(onClick = onRetry) {
                        Text("Retry")
                    }
                }
            }
            shorts.isEmpty() -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("No Shorts loaded", color = Color.White)
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(onClick = onRetry) {
                        Text("Reload Shorts")
                    }
                }
            }
            else -> {
                val startIndex = remember(initialVideoId, shorts.size) {
                    if (initialVideoId != null) {
                        shorts.indexOfFirst { it.videoId == initialVideoId }.coerceAtLeast(0)
                    } else 0
                }
                val pagerState = rememberPagerState(
                    initialPage = startIndex,
                    pageCount = { shorts.size }
                )

                LaunchedEffect(pagerState.currentPage, shorts.size) {
                    if (pagerState.currentPage >= shorts.size - 3) {
                        onLoadMore()
                    }
                }

                VerticalPager(
                    state = pagerState,
                    key = { index -> shorts.getOrNull(index)?.videoId ?: index },
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    val item = shorts.getOrNull(page) ?: return@VerticalPager
                    ShortPageItem(
                        item = item,
                        onActionMessage = onActionMessage
                    )
                }
            }
        }

        // Floating top-right controls matching Screenshot 2
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 6.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { onActionMessage("Shorts Remix / Effects") }) {
                Icon(
                    imageVector = AppIcons.Sparkles,
                    contentDescription = "Sparkles",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            IconButton(onClick = onSearchClick) {
                Icon(
                    imageVector = AppIcons.Search,
                    contentDescription = "Search",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            IconButton(onClick = { onActionMessage("Shorts Options") }) {
                Icon(
                    imageVector = AppIcons.MoreHoriz,
                    contentDescription = "More",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
private fun ShortPageItem(
    item: VideoItem,
    onActionMessage: (String) -> Unit
) {
    var isPaused by remember(item.videoId) { mutableStateOf(true) }
    var isLiked by remember(item.videoId) { mutableStateOf(false) }
    var isSaved by remember(item.videoId) { mutableStateOf(false) }
    var isSubscribed by remember(item.videoId) { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) {
                isPaused = !isPaused
            }
    ) {
        AsyncImage(
            model = item.thumbnailUrl,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        // Subtle top & bottom gradients for readability
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.42f),
                        0.18f to Color.Transparent,
                        0.60f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.78f)
                    )
                )
        )

        // Center Play / Download indicator overlay matching Screenshot 2
        if (isPaused) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = AppIcons.PlayFill,
                    contentDescription = "Play",
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(44.dp)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Icon(
                    imageVector = AppIcons.DownloadBar,
                    contentDescription = "Save offline",
                    tint = Color.White.copy(alpha = 0.88f),
                    modifier = Modifier
                        .size(26.dp)
                        .clickable { onActionMessage("Download ready after player integration") }
                )
            }
        }

        // Right-side vertical action bar
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ShortActionItem(
                icon = if (isLiked) AppIcons.HeartFilled else AppIcons.HeartOutline,
                tint = if (isLiked) AccentRed else Color.White,
                label = item.likeCount.ifBlank { item.viewCount.ifBlank { "Like" } },
                onClick = { isLiked = !isLiked }
            )
            ShortActionItem(
                icon = AppIcons.Comment,
                tint = Color.White,
                label = item.commentCount.ifBlank { "0" },
                onClick = { onActionMessage("Comments: ${item.videoId}") }
            )
            ShortActionItem(
                icon = if (isSaved) AppIcons.BookmarkFilled else AppIcons.Bookmark,
                tint = Color.White,
                label = item.bookmarkCount.ifBlank { "Save" },
                onClick = { isSaved = !isSaved }
            )
            ShortActionItem(
                icon = AppIcons.Share,
                tint = Color.White,
                label = "Share",
                onClick = { onActionMessage("https://youtube.com/shorts/${item.videoId}") }
            )
            ShortActionItem(
                icon = AppIcons.Remix,
                tint = Color.White,
                label = "Remix",
                onClick = { onActionMessage("Remix: ${item.videoId}") }
            )
            // Square album/channel avatar badge
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .border(1.5.dp, Color.White, RoundedCornerShape(6.dp))
                    .background(Color(0xFF1F1F1F)),
                contentAlignment = Alignment.Center
            ) {
                if (item.channelAvatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = item.channelAvatarUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = item.displayHandle.removePrefix("@").take(4).uppercase(),
                        color = Color.White,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Bottom-left creator handle + Subscribe pill + Title
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, end = 82.dp, bottom = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.channelAvatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = item.channelAvatarUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF282828)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = item.displayHandle.removePrefix("@").take(1).uppercase(),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = item.displayHandle,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (isSubscribed) Color(0xFF2E2E2E) else Color.White)
                        .clickable { isSubscribed = !isSubscribed }
                        .padding(horizontal = 13.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (isSubscribed) "Subscribed" else "Subscribe",
                        color = if (isSubscribed) Color.White else Color.Black,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = item.title,
                color = Color.White,
                fontSize = 14.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Thin white playback line right above bottom bar
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(2.dp)
                .background(Color.White.copy(alpha = 0.25f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.32f)
                    .height(2.dp)
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun ShortActionItem(
    icon: ImageVector,
    tint: Color,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(27.dp)
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
