package com.mytube.app.ui.components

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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.mytube.app.data.innertube.ChannelSortMode
import com.mytube.app.data.innertube.CommunityPost
import com.mytube.app.data.innertube.FeedChip
import com.mytube.app.data.innertube.NotificationItem
import com.mytube.app.data.innertube.PlaylistBadgeType
import com.mytube.app.data.innertube.PlaylistItem
import com.mytube.app.data.innertube.SubscribedChannel
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.ui.BottomTab
import com.mytube.app.ui.TopPill

val BgDark = Color(0xFF0F0F0F)
val PillBg = Color(0xFF272727)
val AccentRed = Color(0xFFFF0033)
val LiveBlueDot = Color(0xFF3EA6FF)
val TextMuted = Color(0xFFAAAAAA)

@Composable
fun YouTubeBrandLogo(label: String = "MyTube") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .width(30.dp)
                .height(21.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(AccentRed),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = AppIcons.PlayFill,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(13.dp)
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.6).sp
        )
    }
}

@Composable
fun BellWithBadge(
    unseenCount: Int,
    onClick: () -> Unit
) {
    val badgeText = when {
        unseenCount <= 0 -> ""
        unseenCount > 9 -> "9+"
        else -> unseenCount.toString()
    }

    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = AppIcons.Bell,
            contentDescription = "Notifications",
            tint = Color.White,
            modifier = Modifier.size(24.dp)
        )
        if (badgeText.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-3).dp, y = 5.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(AccentRed)
                    .border(1.2.dp, BgDark, RoundedCornerShape(10.dp))
                    .padding(horizontal = 4.dp, vertical = 0.5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeText,
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 10.sp
                )
            }
        }
    }
}

@Composable
fun MainTopBar(
    unseenNotificationCount: Int,
    isPlayingInBackground: Boolean = false,
    onPlayingPillClick: () -> Unit = {},
    onOpenSearch: () -> Unit,
    onBellClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgDark)
            .statusBarsPadding()
            .height(52.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        YouTubeBrandLogo(label = "MyTube")
        Spacer(modifier = Modifier.weight(1f))

        if (isPlayingInBackground) {
            Row(
                modifier = Modifier
                    .padding(end = 6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(AccentRed.copy(alpha = 0.18f))
                    .border(0.8.dp, AccentRed.copy(alpha = 0.5f), RoundedCornerShape(50))
                    .clickable(onClick = onPlayingPillClick)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = AppIcons.Headphones,
                    contentDescription = "Now playing",
                    tint = AccentRed,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Playing",
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        BellWithBadge(unseenCount = unseenNotificationCount, onClick = onBellClick)
        Spacer(modifier = Modifier.width(2.dp))
        IconButton(onClick = onOpenSearch) {
            Icon(
                imageVector = AppIcons.Search,
                contentDescription = "Search",
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
fun TopPillStrip(
    selectedPill: TopPill,
    onPlusClick: () -> Unit,
    onSelectPill: (TopPill) -> Unit
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgDark),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(items = TopPill.entries, key = { it.name }) { pill ->
            val isSelected = selectedPill == pill
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSelected) Color.White else PillBg)
                    .clickable { onSelectPill(pill) }
                    .padding(horizontal = 13.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = pill.label,
                    color = if (isSelected) Color.Black else Color.White,
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun TopicChipsRow(
    chips: List<FeedChip>,
    selectedChipTitle: String?,
    onExploreClick: (() -> Unit)? = null,
    onSelectChip: (FeedChip) -> Unit
) {
    if (chips.isEmpty()) return
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgDark),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onExploreClick != null) {
            item(key = "explore_compass") {
                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(PillBg)
                        .clickable(onClick = onExploreClick)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.Sliders,
                        contentDescription = "Explore sections",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
        items(items = chips, key = { it.title }) { chip ->
            val selected = selectedChipTitle == chip.title ||
                (selectedChipTitle == null && chip.title.equals("All", ignoreCase = true))
            Box(
                modifier = Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) Color.White else PillBg)
                    .clickable { onSelectChip(chip) }
                    .padding(horizontal = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = chip.title,
                    color = if (selected) Color.Black else Color.White,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun ModernBottomNavBar(
    selectedTab: BottomTab,
    avatarUrl: String,
    isLoggedIn: Boolean,
    onSelectTab: (BottomTab) -> Unit,
    onCreateClick: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgDark)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = Color(0xFF222222), thickness = 0.6.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomNavItem(
                label = "Home",
                selected = selectedTab == BottomTab.HOME,
                icon = if (selectedTab == BottomTab.HOME) AppIcons.HomeFilled else AppIcons.HomeOutline,
                onClick = { onSelectTab(BottomTab.HOME) },
                modifier = Modifier.weight(1f)
            )
            BottomNavItem(
                label = "Shorts",
                selected = selectedTab == BottomTab.SHORTS,
                icon = if (selectedTab == BottomTab.SHORTS) AppIcons.ShortsFilled else AppIcons.ShortsOutline,
                onClick = { onSelectTab(BottomTab.SHORTS) },
                modifier = Modifier.weight(1f)
            )
            BottomNavItem(
                label = "Subscriptions",
                selected = selectedTab == BottomTab.SUBSCRIPTIONS,
                icon = AppIcons.PlaySquare,
                onClick = { onSelectTab(BottomTab.SUBSCRIPTIONS) },
                modifier = Modifier.weight(1f)
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .clickable { onSelectTab(BottomTab.YOU) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                val isYou = selectedTab == BottomTab.YOU
                val ringModifier = if (isYou) {
                    Modifier.border(1.6.dp, Color.White, CircleShape).padding(1.8.dp)
                } else {
                    Modifier
                }
                if (isLoggedIn && avatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = "You",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(24.dp)
                            .then(ringModifier)
                            .clip(CircleShape)
                    )
                } else {
                    Icon(
                        imageVector = AppIcons.AccountCircle,
                        contentDescription = "You",
                        tint = if (isYou) Color.White else TextMuted,
                        modifier = Modifier.size(23.dp)
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "You",
                    color = if (isYou) Color.White else TextMuted,
                    fontSize = 10.5.sp,
                    fontWeight = if (isYou) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    label: String,
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .height(54.dp)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) Color.White else TextMuted,
            modifier = Modifier.size(23.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = if (selected) Color.White else TextMuted,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

@Composable
fun ShortsShelfRow(
    shorts: List<VideoItem>,
    onShortClick: (VideoItem) -> Unit
) {
    if (shorts.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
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
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Shorts",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(items = shorts, key = { it.videoId }) { shortItem ->
                HomeShortShelfCard(
                    item = shortItem,
                    onClick = { onShortClick(shortItem) }
                )
            }
        }
    }
}

@Composable
private fun HomeShortShelfCard(
    item: VideoItem,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val request = remember(item.highResThumbnailUrl) {
        ImageRequest.Builder(context)
            .data(item.highResThumbnailUrl)
            .crossfade(true)
            .build()
    }

    Box(
        modifier = Modifier
            .width(154.dp)
            .aspectRatio(9f / 15.2f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF1A1A1A))
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = request,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.55f to Color.Transparent,
                        1.0f to Color.Black.copy(alpha = 0.85f)
                    )
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(10.dp)
        ) {
            if (item.title.isNotBlank()) {
                Text(
                    text = item.title,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (item.viewCount.isNotBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = item.viewCount,
                    color = Color(0xFFD6D6D6),
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun ShortsPairCard(
    left: VideoItem,
    right: VideoItem?,
    onShortClick: (VideoItem) -> Unit
) {
    ShortsShelfRow(
        shorts = listOfNotNull(left, right),
        onShortClick = onShortClick
    )
}

@Composable
fun ModernVideoCard(
    video: VideoItem,
    isMusicStyle: Boolean = false,
    watchedProgress: Float = 0f,
    onClick: () -> Unit,
    onOverflowClick: ((VideoItem) -> Unit)? = null
) {
    val context = LocalContext.current
    val thumbUrl = video.highResThumbnailUrl
    val imageRequest = remember(thumbUrl) {
        ImageRequest.Builder(context)
            .data(thumbUrl)
            .crossfade(true)
            .build()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgDark)
            .clickable(onClick = onClick)
            .padding(bottom = 6.dp)
    ) {
        // Modern YouTube 2026 Rounded Edge-Inset 16:9 Thumbnail
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1A1A1A))
        ) {
            AsyncImage(
                model = imageRequest,
                contentDescription = video.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            when {
                video.isLive -> {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(AccentRed.copy(alpha = 0.94f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = AppIcons.LiveBroadcast,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "LIVE",
                            color = Color.White,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                video.duration.isNotBlank() -> {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.80f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isMusicStyle) {
                            Icon(
                                imageVector = AppIcons.MusicNote,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                        }
                        Text(
                            text = video.duration,
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Red YouTube Watched Progress Bar at bottom of thumbnail
            if (watchedProgress > 0.02f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.25f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(watchedProgress.coerceIn(0f, 1f))
                            .height(3.dp)
                            .background(AccentRed)
                    )
                }
            }
        }

        // Authentic YouTube Metadata Block: Avatar | Title + Channel • Views • Date | ⋮
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 4.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(contentAlignment = Alignment.BottomCenter) {
                if (video.channelAvatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = video.channelAvatarUrl,
                        contentDescription = video.channelName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(38.dp)
                            .then(
                                if (video.isLive) {
                                    Modifier.border(1.6.dp, AccentRed, CircleShape).padding(2.dp)
                                } else Modifier
                            )
                            .clip(CircleShape)
                            .background(Color(0xFF262626))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF2A2A2A)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = video.displayAuthor.removePrefix("@").take(1).uppercase().ifBlank { "Y" },
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    color = Color.White,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 21.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val subLine = video.fullMetaLine
                if (subLine.isNotBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = subLine,
                        color = TextMuted,
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (onOverflowClick != null) {
                IconButton(
                    onClick = { onOverflowClick(video) },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.MoreVert,
                        contentDescription = "Video options",
                        tint = Color(0xFFD0D0D0),
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun CommunityPostCard(
    post: CommunityPost,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgDark)
            .clickable(onClick = onClick)
    ) {
        if (post.imageUrl.isNotBlank()) {
            AsyncImage(
                model = post.imageUrl,
                contentDescription = post.contentText,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(Color(0xFF1A1A1A))
            )
        }
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            if (post.contentText.isNotBlank()) {
                Text(
                    text = post.contentText,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(10.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (post.authorAvatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = post.authorAvatarUrl,
                        contentDescription = post.authorName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF2D2D2D)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = post.authorName.take(1).uppercase().ifBlank { "?" },
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = post.authorHandle.ifBlank { post.authorName },
                        color = TextMuted,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = listOfNotNull(
                        post.likeCount.takeIf { it.isNotBlank() },
                        post.publishedTime.takeIf { it.isNotBlank() }
                    ).joinToString(" • ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            color = TextMuted,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(AppIcons.ThumbUp, contentDescription = "Like", tint = Color.White, modifier = Modifier.size(19.dp))
                    Icon(AppIcons.ThumbDown, contentDescription = "Dislike", tint = Color.White, modifier = Modifier.size(19.dp))
                    Icon(AppIcons.Comment, contentDescription = "Comment", tint = Color.White, modifier = Modifier.size(19.dp))
                    Icon(AppIcons.MoreHoriz, contentDescription = "More", tint = Color.White, modifier = Modifier.size(19.dp))
                }
            }
        }
    }
}

@Composable
fun ChannelAvatarStrip(
    channels: List<SubscribedChannel>,
    isLiveStyle: Boolean = false,
    showAllButton: Boolean = true,
    onAllClick: () -> Unit = {},
    onChannelClick: (SubscribedChannel) -> Unit = {}
) {
    if (channels.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgDark)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LazyRow(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(items = channels.take(20), key = { it.channelId }) { ch ->
                Column(
                    modifier = Modifier
                        .width(62.dp)
                        .clickable { onChannelClick(ch) },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(modifier = Modifier.size(54.dp)) {
                        val ringModifier = if (isLiveStyle || ch.isLive) {
                            Modifier.border(2.dp, AccentRed, CircleShape).padding(2.5.dp)
                        } else Modifier

                        if (ch.avatarUrl.isNotBlank()) {
                            AsyncImage(
                                model = ch.avatarUrl,
                                contentDescription = ch.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(ringModifier)
                                    .clip(CircleShape)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(ringModifier)
                                    .clip(CircleShape)
                                    .background(Color(0xFF2D2D2D)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = ch.name.take(1).uppercase(),
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (!isLiveStyle && ch.hasNewActivity) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(LiveBlueDot)
                                    .border(1.8.dp, BgDark, CircleShape)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = ch.name,
                        color = Color(0xFFDCDCDC),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        if (showAllButton) {
            Text(
                text = "All",
                color = LiveBlueDot,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable(onClick = onAllClick)
                    .padding(horizontal = 14.dp, vertical = 16.dp)
            )
        }
    }
}

@Composable
fun StackedPlaylistCard(
    item: PlaylistItem,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(152.dp)
                .height(94.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(6.dp)
                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                    .background(Color(0xFF423A36))
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 4.dp, start = 8.dp, end = 8.dp)
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp))
                    .background(Color(0xFF6B5B53))
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(86.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (item.thumbnailUrl.isNotBlank()) Color(0xFF1F1F1F) else Color(0xFFEAEAEA)),
                contentAlignment = Alignment.Center
            ) {
                if (item.thumbnailUrl.isNotBlank()) {
                    AsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = when (item.badgeType) {
                            PlaylistBadgeType.LIKE -> AppIcons.ThumbUp
                            PlaylistBadgeType.CLOCK -> AppIcons.Clock
                            PlaylistBadgeType.SHORTS -> AppIcons.ShortsOutline
                            PlaylistBadgeType.PLAYLIST -> AppIcons.Playlist
                        },
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(30.dp)
                    )
                }
                if (item.thumbnailUrl.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .size(26.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when (item.badgeType) {
                                PlaylistBadgeType.LIKE -> AppIcons.ThumbUp
                                PlaylistBadgeType.CLOCK -> AppIcons.Clock
                                PlaylistBadgeType.SHORTS -> AppIcons.ShortsOutline
                                PlaylistBadgeType.PLAYLIST -> AppIcons.Playlist
                            },
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = Color.White,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = item.subtitle,
                color = TextMuted,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = AppIcons.MoreHoriz,
            contentDescription = "More",
            tint = Color.White,
            modifier = Modifier
                .padding(start = 6.dp)
                .size(20.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsSheet(
    notifications: List<NotificationItem>,
    isLoading: Boolean,
    isLoggedIn: Boolean,
    onDismiss: () -> Unit,
    onSignInClick: () -> Unit,
    onNotificationClick: (NotificationItem) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF181818)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = "Notifications",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            HorizontalDivider(color = Color(0xFF2B2B2B), thickness = 0.6.dp)

            when {
                !isLoggedIn -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                    ) {
                        EmptySignInState(
                            message = "Sign in to see your YouTube notifications",
                            onSignInClick = {
                                onDismiss()
                                onSignInClick()
                            }
                        )
                    }
                }
                isLoading && notifications.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = AccentRed)
                    }
                }
                notifications.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("No notifications", color = TextMuted)
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(420.dp)
                    ) {
                        items(items = notifications, key = { it.id }) { n ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onNotificationClick(n) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                if (n.avatarUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = n.avatarUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = n.message,
                                        color = Color.White,
                                        fontSize = 13.5.sp,
                                        lineHeight = 18.sp,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (n.timeText.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = n.timeText,
                                            color = TextMuted,
                                            fontSize = 11.5.sp
                                        )
                                    }
                                }
                                if (n.thumbnailUrl.isNotBlank()) {
                                    Spacer(modifier = Modifier.width(10.dp))
                                    AsyncImage(
                                        model = n.thumbnailUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .width(72.dp)
                                            .height(42.dp)
                                            .clip(RoundedCornerShape(6.dp))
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllSubscriptionsScreen(
    channels: List<SubscribedChannel>,
    isLoading: Boolean,
    sortMode: ChannelSortMode,
    onSortChange: (ChannelSortMode) -> Unit,
    onBack: () -> Unit,
    onSearchClick: () -> Unit,
    onChannelClick: (SubscribedChannel) -> Unit
) {
    var showSortSheet by remember { mutableStateOf(false) }

    val sortedChannels = remember(channels, sortMode) {
        when (sortMode) {
            ChannelSortMode.A_Z -> channels.sortedBy { it.name.lowercase() }
            ChannelSortMode.NEW_ACTIVITY -> channels.sortedByDescending { it.hasNewActivity }
            ChannelSortMode.MOST_RELEVANT -> channels
        }
    }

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
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(AppIcons.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text(
                text = "All subscriptions",
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onSearchClick) {
                Icon(AppIcons.Search, contentDescription = "Search", tint = Color.White)
            }
            IconButton(onClick = { showSortSheet = true }) {
                Icon(AppIcons.MoreVert, contentDescription = "Sort", tint = Color.White)
            }
        }

        Row(
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(PillBg)
                .clickable { showSortSheet = true }
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = sortMode.label,
                color = Color.White,
                fontSize = 13.5.sp,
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

        if (isLoading && sortedChannels.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AccentRed)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 18.dp)
            ) {
                items(items = sortedChannels, key = { it.channelId }) { ch ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onChannelClick(ch) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.size(48.dp)) {
                            if (ch.avatarUrl.isNotBlank()) {
                                AsyncImage(
                                    model = ch.avatarUrl,
                                    contentDescription = ch.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(Color(0xFF2D2D2D)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = ch.name.take(1).uppercase(),
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            if (ch.hasNewActivity) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(11.dp)
                                        .clip(CircleShape)
                                        .background(LiveBlueDot)
                                        .border(1.5.dp, BgDark, CircleShape)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = ch.name,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (ch.isVerified) {
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = AppIcons.Verified,
                                        contentDescription = "Verified",
                                        tint = Color.Unspecified,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                            if (ch.handle.isNotBlank()) {
                                Text(
                                    text = ch.handle,
                                    color = TextMuted,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(PillBg)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = AppIcons.Bell,
                                contentDescription = "Notifications",
                                tint = Color.White,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = AppIcons.ChevronDown,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSortSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSortSheet = false },
            sheetState = sheetState,
            containerColor = Color(0xFF212121),
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp, bottom = 6.dp)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF555555))
                )
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            ) {
                ChannelSortMode.entries.forEach { mode ->
                    val selected = mode == sortMode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSortChange(mode)
                                showSortSheet = false
                            }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.width(32.dp)) {
                            if (selected) {
                                Icon(
                                    imageVector = AppIcons.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Text(
                            text = mode.label,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
                HorizontalDivider(color = Color(0xFF333333), thickness = 0.6.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showSortSheet = false }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.width(32.dp)) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = "Cancel",
                        color = Color.White,
                        fontSize = 16.sp
                    )
                }
            }
        }
    }
}

@Composable
fun EmptySignInState(
    message: String,
    onSignInClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = message,
            color = Color.White,
            fontSize = 16.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(14.dp))
        Surface(
            color = Color.White,
            shape = RoundedCornerShape(50),
            modifier = Modifier.clickable(onClick = onSignInClick)
        ) {
            Text(
                text = "Sign in to YouTube",
                color = Color.Black,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
            )
        }
    }
}
