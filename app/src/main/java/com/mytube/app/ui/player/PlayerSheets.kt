package com.mytube.app.ui.player

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mytube.app.data.innertube.SubscribedChannel
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.ui.components.AccentRed
import com.mytube.app.ui.components.AppIcons
import com.mytube.app.ui.components.BgDark
import com.mytube.app.ui.components.PillBg
import com.mytube.app.ui.components.TextMuted

enum class PlayerSheet {
    NONE, SETTINGS, MORE, QUALITY, SPEED, CAPTIONS, SLEEP, NOTIFICATIONS, COMMENTS
}

enum class DetailsMode { DETAILS, CHANNEL }

private val SheetBg = Color(0xFF212121)

@Composable
private fun SheetHandle() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(4.dp)
                .background(Color(0xFF5A5A5A), RoundedCornerShape(50))
        )
    }
}

@Composable
private fun SheetRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    showChevron: Boolean = true,
    showCheck: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(18.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = TextMuted,
                    fontSize = 12.5.sp
                )
            }
        }
        if (trailingText != null) {
            Text(
                text = trailingText,
                color = TextMuted,
                fontSize = 14.5.sp
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        if (showCheck) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = "Selected",
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        } else if (showChevron) {
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = TextMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Player settings sheet (screenshot 4)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSettingsSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onOpenQuality: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenCaptions: () -> Unit,
    onOpenMore: () -> Unit,
    onLock: () -> Unit,
    onMessage: (String) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            SheetHandle()
            SheetRow(
                icon = AppIcons.Sliders,
                title = "Quality",
                subtitle = "Select 144p up to 4K Ultra HD or Audio only",
                trailingText = when {
                    state.selectedQuality.isAuto -> state.autoQualityLabel
                    else -> state.selectedQuality.label
                },
                onClick = onOpenQuality
            )
            SheetRow(
                icon = AppIcons.Gauge,
                title = "Playback speed",
                trailingText = if (state.playbackSpeed == 1f) {
                    "Normal"
                } else {
                    "${state.playbackSpeed}x"
                },
                onClick = onOpenSpeed
            )
            SheetRow(
                icon = AppIcons.CcBox,
                title = "Captions",
                trailingText = state.selectedCaption?.let { code ->
                    state.captions.firstOrNull { it.languageCode == code }?.name
                } ?: "Off",
                onClick = onOpenCaptions
            )
            SheetToggleRow(
                icon = AppIcons.Headphones,
                title = "Background play & notification",
                checked = state.backgroundPlayEnabled,
                onToggle = {
                    com.mytube.app.player.PlaybackController.toggleBackgroundPlay()
                    onMessage(
                        if (!state.backgroundPlayEnabled) "Background playback enabled"
                        else "Background playback paused when minimized"
                    )
                }
            )
            SheetToggleRow(
                icon = AppIcons.SkipNext,
                title = "Autoplay next video",
                checked = state.autoplayNext,
                onToggle = { com.mytube.app.player.PlaybackController.toggleAutoplayNext() }
            )
            SheetRow(
                icon = AppIcons.Lock,
                title = "Lock screen",
                showChevron = false,
                onClick = onLock
            )
            SheetRow(
                icon = AppIcons.Settings,
                title = "Additional settings",
                subtitle = "Loop, Ambient mode, Sleep timer, Stable volume",
                onClick = onOpenMore
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerMoreSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onBack: () -> Unit,
    onToggleLoop: () -> Unit,
    onToggleAmbient: () -> Unit,
    onToggleStable: () -> Unit,
    onOpenSleep: () -> Unit,
    onMessage: (String) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            SheetHandle()

            SheetToggleRow(
                icon = AppIcons.LoopVideo,
                title = "Loop video",
                checked = state.loopVideo,
                onToggle = onToggleLoop
            )
            SheetToggleRow(
                icon = AppIcons.AmbientTv,
                title = "Ambient mode",
                checked = state.ambientMode,
                onToggle = onToggleAmbient
            )
            SheetToggleRow(
                icon = AppIcons.VolumeWave,
                title = "Stable volume",
                checked = state.stableVolume,
                onToggle = onToggleStable
            )
            SheetRow(
                icon = AppIcons.Moon,
                title = "Sleep timer",
                trailingText = if (state.sleepTimerMinutes > 0) {
                    "${state.sleepTimerMinutes} min"
                } else {
                    "Off"
                },
                onClick = onOpenSleep
            )
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                color = Color(0xFF3A3A3A)
            )
            SheetRow(
                icon = AppIcons.ArrowBack,
                title = "Back to settings",
                showChevron = false,
                onClick = onBack
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SheetToggleRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    checked: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(18.dp))
        Text(
            text = title,
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0F0F0F),
                checkedTrackColor = Color.White,
                checkedBorderColor = Color.White,
                uncheckedThumbColor = Color(0xFF9E9E9E),
                uncheckedTrackColor = Color(0xFF3F3F3F),
                uncheckedBorderColor = Color(0xFF3F3F3F)
            )
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualitySheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onSelect: (com.mytube.app.data.innertube.QualityOption) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
        ) {
            SheetHandle()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Quality for current video",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val activeLabel = when {
                        state.selectedQuality.isAudioOnly -> "Audio only"
                        state.activeResolutionHeight > 0 -> "${state.activeResolutionHeight}p"
                        else -> state.autoQualityLabel
                    }
                    Text(
                        text = "Current stream: $activeLabel",
                        color = TextMuted,
                        fontSize = 12.5.sp
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))

            state.qualityOptions.forEach { option ->
                val isSelected = state.selectedQuality.height == option.height
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(option) }
                        .background(if (isSelected) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                        .padding(horizontal = 20.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.width(34.dp), contentAlignment = Alignment.CenterStart) {
                        if (isSelected) {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = "Selected",
                                tint = AccentRed,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            Icon(
                                imageVector = if (option.isAudioOnly) AppIcons.Headphones else AppIcons.PlaySquare,
                                contentDescription = null,
                                tint = TextMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (option.isAuto) state.autoQualityLabel else option.label,
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                            if (option.badge.isNotBlank()) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            if (option.height >= 1080) AccentRed.copy(alpha = 0.22f)
                                            else PillBg
                                        )
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = option.badge,
                                        color = if (option.height >= 1080) Color(0xFFFF6B81) else Color(0xFFE0E0E0),
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        if (option.subtitle.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = option.subtitle,
                                color = TextMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onSelect: (Float) -> Unit
) {
    val speeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            SheetHandle()
            SheetTitle("Playback speed")
            speeds.forEach { speed ->
                val label = if (speed == 1f) "Normal" else "${speed}x"
                val selected = kotlin.math.abs(state.playbackSpeed - speed) < 0.01f
                SheetRow(
                    icon = if (selected) AppIcons.Check else AppIcons.Gauge,
                    title = label,
                    showChevron = false,
                    showCheck = selected,
                    onClick = { onSelect(speed) }
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptionsSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            SheetHandle()
            SheetTitle("Captions")
            val offSelected = state.selectedCaption == null
            SheetRow(
                icon = if (offSelected) AppIcons.Check else AppIcons.CcBox,
                title = "Off",
                showChevron = false,
                showCheck = offSelected,
                onClick = { onSelect(null) }
            )
            if (state.captions.isEmpty()) {
                Text(
                    text = "No captions available for this video",
                    color = TextMuted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }
            state.captions.forEach { track ->
                val label = if (track.isAutoGenerated) {
                    "${track.name} (auto-generated)"
                } else {
                    track.name
                }
                val selected = state.selectedCaption == track.languageCode
                SheetRow(
                    icon = if (selected) AppIcons.Check else AppIcons.CcBox,
                    title = label,
                    showChevron = false,
                    showCheck = selected,
                    onClick = { onSelect(track.languageCode) }
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit
) {
    val options = listOf(0, 10, 15, 30, 45, 60, 90)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            SheetHandle()
            SheetTitle("Sleep timer")
            options.forEach { minutes ->
                val label = if (minutes == 0) "Off" else "$minutes minutes"
                val selected = state.sleepTimerMinutes == minutes
                SheetRow(
                    icon = if (selected) AppIcons.Check else AppIcons.Moon,
                    title = label,
                    showChevron = false,
                    showCheck = selected,
                    onClick = { onSelect(minutes) }
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SheetTitle(text: String) {
    Text(
        text = text,
        color = Color.White,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
    )
}

// ---------------------------------------------------------------------------
// Channel notifications sheet (screenshot 14)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelNotificationsSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            SheetHandle()
            Text(
                text = "Notifications",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            Text(
                text = "Choose how often you want to be notified when this channel " +
                    "uploads new content.",
                color = TextMuted,
                fontSize = 14.5.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            )
            Text(
                text = "Learn more",
                color = Color(0xFF3EA6FF),
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .clickable { }
            )
            Spacer(modifier = Modifier.height(6.dp))

            NotificationRow(
                icon = AppIcons.BellRing,
                title = "All",
                selected = state.notifyMode == "ALL",
                onClick = { onSelect("ALL") }
            )
            NotificationRow(
                icon = AppIcons.Bell,
                title = "Personalized",
                selected = state.notifyMode == "PERSONALIZED",
                onClick = { onSelect("PERSONALIZED") }
            )
            NotificationRow(
                icon = AppIcons.BellOff,
                title = "None",
                selected = state.notifyMode == "NONE",
                onClick = { onSelect("NONE") }
            )
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                color = Color(0xFF3A3A3A)
            )
            NotificationRow(
                icon = AppIcons.PersonCross,
                title = "Unsubscribe",
                selected = false,
                showCheck = false,
                onClick = { onSelect("UNSUBSCRIBED") }
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun NotificationRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    selected: Boolean,
    showCheck: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(26.dp)
        )
        Spacer(modifier = Modifier.width(18.dp))
        Text(
            text = title,
            color = Color.White,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        if (selected && showCheck) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = "Selected",
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Comments sheet
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentsSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onSortChange: (String) -> Unit = {},
    onLoadMore: () -> Unit = {},
    onLoadReplies: (com.mytube.app.data.innertube.CommentItem) -> Unit = {},
    onPostComment: (String) -> Unit = {},
    onPostReply: (com.mytube.app.data.innertube.CommentItem, String) -> Unit = { _, _ -> }
) {
    var draftText by remember { mutableStateOf("") }
    var replyingTo by remember { mutableStateOf<com.mytube.app.data.innertube.CommentItem?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            SheetHandle()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Comments",
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                if (state.commentCountText.isNotBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = state.commentCountText.replace(Regex("^Comments\\s*"), ""),
                        color = TextMuted,
                        fontSize = 15.5.sp
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Icon(
                    imageVector = AppIcons.Close,
                    contentDescription = "Close comments",
                    tint = Color.White,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss)
                        .padding(6.dp)
                )
            }

            // Top / Newest Sort Chips (Official YouTube style)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("TOP" to "Top", "NEWEST" to "Newest").forEach { (key, label) ->
                    val selected = state.commentSort == key
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) Color.White else Color(0xFF272727))
                            .clickable { onSortChange(key) }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Color.Black else Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            when {
                state.isLoadingComments -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = AccentRed,
                            modifier = Modifier.size(30.dp),
                            strokeWidth = 2.5.dp
                        )
                    }
                }

                state.comments.isNotEmpty() -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                    ) {
                        items(
                            items = state.comments,
                            key = { it.commentId.ifBlank { "${it.author}:${it.text.hashCode()}" } },
                            contentType = { "comment_item" }
                        ) { comment ->
                            val cid = comment.commentId
                            val replies = state.repliesByCommentId[cid].orEmpty()
                            val loadingReplies = state.loadingRepliesFor.contains(cid)
                            CommentRow(
                                comment = comment,
                                replies = replies,
                                isLoadingReplies = loadingReplies,
                                onLoadReplies = { onLoadReplies(comment) },
                                onReplyClick = { replyingTo = comment }
                            )
                        }
                        if (state.hasMoreComments) {
                            item(key = "load_more_comments") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (state.isLoadingMoreComments) {
                                        CircularProgressIndicator(
                                            color = AccentRed,
                                            modifier = Modifier.size(22.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Text(
                                            text = "Load more comments",
                                            color = Color(0xFF3EA6FF),
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .clickable(onClick = onLoadMore)
                                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "comments_bottom_space") {
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                    }
                }

                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "No comments yet or comments unavailable",
                            color = TextMuted,
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Retry",
                            color = Color(0xFF3EA6FF),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(onClick = onRetry)
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Bottom Comment / Reply Composer Bar (matches YouTube screenshot)
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            if (replyingTo != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1A1A1A))
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Replying to ${replyingTo?.author.orEmpty()}",
                        color = Color(0xFF3EA6FF),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Cancel",
                        color = TextMuted,
                        fontSize = 12.5.sp,
                        modifier = Modifier
                            .clickable { replyingTo = null }
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SheetBg)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF272727))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (draftText.isEmpty()) {
                        Text(
                            text = if (replyingTo != null) "Add a reply..." else "Add a comment...",
                            color = TextMuted,
                            fontSize = 14.sp
                        )
                    }
                    androidx.compose.foundation.text.BasicTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        textStyle = androidx.compose.ui.text.TextStyle(
                            color = Color.White,
                            fontSize = 14.sp
                        ),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                val canSend = draftText.isNotBlank() && !state.isPostingComment
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (canSend) Color(0xFF3EA6FF) else Color(0xFF272727))
                        .clickable(enabled = canSend) {
                            val textToSend = draftText.trim()
                            val targetReply = replyingTo
                            draftText = ""
                            replyingTo = null
                            if (targetReply != null) {
                                onPostReply(targetReply, textToSend)
                            } else {
                                onPostComment(textToSend)
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    if (state.isPostingComment) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Text(
                            text = "Post",
                            color = if (canSend) Color.Black else TextMuted,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(
    comment: com.mytube.app.data.innertube.CommentItem,
    replies: List<com.mytube.app.data.innertube.CommentItem>,
    isLoadingReplies: Boolean,
    onLoadReplies: () -> Unit,
    onReplyClick: () -> Unit
) {
    var repliesExpanded by remember(comment.commentId) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 9.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            if (comment.avatarUrl.isNotBlank()) {
                AsyncImage(
                    model = comment.avatarUrl,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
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
                        text = comment.author.removePrefix("@").take(1).uppercase().ifBlank { "Y" },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = comment.author,
                        color = if (comment.isCreator) Color.Black else Color(0xFFCCCCCC),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (comment.isCreator) {
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White)
                                .padding(horizontal = 7.dp, vertical = 1.dp)
                        } else Modifier
                    )
                    if (comment.publishedTime.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "• ${comment.publishedTime}",
                            color = TextMuted,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = comment.text,
                    color = Color.White,
                    fontSize = 14.sp,
                    lineHeight = 19.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.ThumbUp,
                            contentDescription = "Likes",
                            tint = TextMuted,
                            modifier = Modifier.size(14.dp)
                        )
                        if (comment.likes.isNotBlank()) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = comment.likes,
                                color = TextMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                    Text(
                        text = "Reply",
                        color = TextMuted,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onReplyClick)
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }

                // Expandable Replies Button + Thread
                if (comment.replyCount.isNotBlank() || replies.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (repliesExpanded) "Hide replies" else comment.replyCount.ifBlank { "${replies.size} replies" },
                        color = Color(0xFF3EA6FF),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (!repliesExpanded) {
                                    repliesExpanded = true
                                    if (replies.isEmpty()) onLoadReplies()
                                } else {
                                    repliesExpanded = false
                                }
                            }
                            .padding(vertical = 3.dp)
                    )
                    if (repliesExpanded) {
                        if (isLoadingReplies) {
                            CircularProgressIndicator(
                                color = AccentRed,
                                strokeWidth = 2.dp,
                                modifier = Modifier
                                    .padding(vertical = 8.dp)
                                    .size(18.dp)
                            )
                        } else {
                            replies.forEach { reply ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp, start = 4.dp)
                                ) {
                                    if (reply.avatarUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = reply.avatarUrl,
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
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = listOf(reply.author, reply.publishedTime)
                                                .filter { it.isNotBlank() }
                                                .joinToString(" • "),
                                            color = TextMuted,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = reply.text,
                                            color = Color.White,
                                            fontSize = 13.5.sp,
                                            lineHeight = 18.sp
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

// ---------------------------------------------------------------------------
// Video options bottom sheet (screenshots 2 & 11)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoOptionsSheet(
    video: VideoItem,
    onDismiss: () -> Unit,
    onAction: (String) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            SheetHandle()
            SheetRow(
                icon = AppIcons.DownloadBar,
                title = "Download",
                showChevron = false,
                onClick = { onAction("Download") }
            )
            SheetRow(
                icon = AppIcons.Bookmark,
                title = "Save",
                showChevron = false,
                onClick = { onAction("Save") }
            )
            SheetRow(
                icon = AppIcons.Flag,
                title = "Report",
                showChevron = false,
                onClick = { onAction("Report") }
            )
            SheetRow(
                icon = AppIcons.Share,
                title = "Share",
                showChevron = false,
                onClick = { onAction("Share") }
            )
            SheetRow(
                icon = AppIcons.NoEntry,
                title = "Not interested",
                showChevron = false,
                onClick = { onAction("Not interested") }
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// Watch page overflow menu (screenshot 13)
// ---------------------------------------------------------------------------

@Composable
fun WatchOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
    videoId: String
) {
    val context = LocalContext.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF2B2B2B),
        modifier = Modifier.width(280.dp)
    ) {
        OverflowItem(AppIcons.Cast, "Play on different device") {
            onMessage("No devices found")
        }
        OverflowItem(AppIcons.QueueNext, "Play next in queue") {
            onMessage("Added to queue")
        }
        OverflowItem(AppIcons.QueueLast, "Play last in queue") {
            onMessage("Added to queue")
        }
        OverflowItem(AppIcons.Clock, "Save to Watch later") {
            onMessage("Saved to Watch later")
        }
        OverflowItem(AppIcons.Bookmark, "Save to playlist") {
            onMessage("Saved to playlist")
        }
        OverflowItem(AppIcons.DownloadBar, "Download") {
            onMessage("Download")
        }
        OverflowItem(AppIcons.Share, "Share") {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "https://youtu.be/$videoId")
            }
            runCatching {
                context.startActivity(Intent.createChooser(send, "Share"))
            }.onFailure { onMessage("Share") }
        }
        OverflowItem(AppIcons.NoEntry, "Not interested") {
            onMessage("Not interested")
        }
        OverflowItem(AppIcons.Flag, "Report") {
            onMessage("Report")
        }
    }
}

@Composable
private fun OverflowItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                color = Color.White,
                fontSize = 14.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        },
        onClick = onClick
    )
}

// ---------------------------------------------------------------------------
// Video details panel (screenshots 6, 15, 16) + channel panel (7, 8, 9)
// ---------------------------------------------------------------------------

@Composable
fun DetailsPanel(
    state: PlayerUiState,
    mode: DetailsMode,
    onModeChange: (DetailsMode) -> Unit,
    onClose: () -> Unit,
    onOpenTranscript: () -> Unit,
    onSeek: (Long) -> Unit,
    onShowNotifications: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onOpenChannelVideos: (SubscribedChannel) -> Unit,
    onLoadAbout: () -> Unit,
    onShowAbout: () -> Unit,
    vm: PlayerViewModel,
    onMessage: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        SheetHandle()
        when (mode) {
            DetailsMode.DETAILS -> DetailsContent(
                state = state,
                onClose = onClose,
                onOpenTranscript = onOpenTranscript,
                onSeek = onSeek,
                onOpenChannelPanel = { onModeChange(DetailsMode.CHANNEL) },
                vm = vm,
                onMessage = onMessage
            )

            DetailsMode.CHANNEL -> ChannelPanelContent(
                state = state,
                onCloseToDetails = { onModeChange(DetailsMode.DETAILS) },
                onShowNotifications = onShowNotifications,
                onToggleSubscribe = onToggleSubscribe,
                onOpenChannelVideos = onOpenChannelVideos,
                onLoadAbout = onLoadAbout,
                onShowAbout = onShowAbout
            )
        }
    }
}

@Composable
private fun DetailsContent(
    state: PlayerUiState,
    onClose: () -> Unit,
    onOpenTranscript: () -> Unit,
    onSeek: (Long) -> Unit,
    onOpenChannelPanel: () -> Unit,
    vm: PlayerViewModel,
    onMessage: (String) -> Unit
) {
    val details = state.details
    var descExpanded by remember { mutableStateOf(false) }
    var chaptersExpanded by remember { mutableStateOf(false) }
    var transcriptVisible by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        // Title + close
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 2.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text(
                text = details?.title ?: state.seed?.title.orEmpty(),
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 25.sp,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = "Close",
                tint = Color.White,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClose)
                    .padding(8.dp)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Channel row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenChannelPanel)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val avatar = details?.channelAvatarUrl ?: state.seed?.channelAvatarUrl.orEmpty()
            if (avatar.isNotBlank()) {
                AsyncImage(
                    model = avatar,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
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
                        text = (details?.channelName ?: "?").take(1).uppercase(),
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = details?.channelName ?: state.seed?.channelName.orEmpty(),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Stats row: Likes / Views / Date
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
        ) {
            StatColumn(
                value = (details?.likeCountText.orEmpty())
                    .replace(Regex("""\s*likes?"""), "")
                    .ifBlank { "—" },
                label = "Likes"
            )
            StatColumn(
                value = (details?.viewCountText.orEmpty())
                    .replace(Regex("""\s*views?"""), "")
                    .ifBlank { "—" },
                label = "Views"
            )
            val dateText = details?.publishDateText?.ifBlank { details.publishedText }.orEmpty()
            StatColumn(
                value = dateText.substringBeforeLast(",").trim().ifBlank {
                    dateText.ifBlank { "—" }
                },
                label = if (dateText.contains(",")) {
                    dateText.substringAfterLast(",").trim().ifBlank { "Date" }
                } else "Date"
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Description card
        val description = details?.description.orEmpty()
        if (description.isNotBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .background(Color(0xFF1F1F1F), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Text(
                    text = description,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp,
                    maxLines = if (descExpanded) Int.MAX_VALUE else 6,
                    overflow = TextOverflow.Ellipsis
                )
                if (!descExpanded) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "more",
                        color = Color.White,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.End)
                            .clickable { descExpanded = true }
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        // Google Lens + Transcript buttons (screenshot 15)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlineChip(
                icon = AppIcons.Lens,
                label = "Google Lens",
                modifier = Modifier.weight(1f)
            ) {
                onMessage("Google Lens")
            }
            OutlineChip(
                icon = AppIcons.TranscriptDoc,
                label = "Transcript",
                modifier = Modifier.weight(1f)
            ) {
                transcriptVisible = true
                onOpenTranscript()
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Transcript section
        if (transcriptVisible) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .background(Color(0xFF1F1F1F), RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Text(
                    text = "Transcript",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                when {
                    state.isLoadingTranscript -> {
                        CircularProgressIndicator(
                            color = AccentRed,
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.5.dp
                        )
                    }

                    state.transcript.isEmpty() -> {
                        Text(
                            text = "Transcript not available for this video",
                            color = TextMuted,
                            fontSize = 13.5.sp
                        )
                    }

                    else -> {
                        state.transcript.take(200).forEach { segment ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSeek(segment.startMs) }
                                    .padding(vertical = 4.dp)
                            ) {
                                Text(
                                    text = formatSegmentTime(segment.startMs),
                                    color = TextMuted,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.width(56.dp)
                                )
                                Text(
                                    text = segment.text,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        if (state.transcript.size > 200) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Showing first 200 lines",
                                color = TextMuted,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        // Chapters (screenshot 15)
        if (state.chapters.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { chaptersExpanded = !chaptersExpanded }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Chapters",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = if (chaptersExpanded) {
                        AppIcons.ChevronDown
                    } else {
                        AppIcons.ChevronRight
                    },
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (chaptersExpanded) {
                Spacer(modifier = Modifier.height(4.dp))
                state.chapters.forEach { chapter ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSeek(chapter.startMs) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = formatSegmentTime(chapter.startMs),
                            color = TextMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.width(60.dp)
                        )
                        Text(
                            text = chapter.title,
                            color = Color.White,
                            fontSize = 14.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        // Summarize pill (screenshots 6 & 16)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 18.dp)
                .background(PillBg, RoundedCornerShape(50))
                .clickable { onMessage("Summarize the video") }
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = AppIcons.Sparkles,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Summarize the video",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.StatColumn(
    value: String,
    label: String
) {
    Column(
        modifier = Modifier.weight(1f),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            color = Color.White,
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = TextMuted,
            fontSize = 13.5.sp
        )
    }
}

@Composable
private fun OutlineChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .background(Color(0xFF1F1F1F), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(19.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatSegmentTime(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L)) / 1000
    val m = totalSec / 60
    val s = totalSec % 60
    return "%d:%02d".format(java.util.Locale.US, m, s)
}

@Composable
private fun ChannelPanelContent(
    state: PlayerUiState,
    onCloseToDetails: () -> Unit,
    onShowNotifications: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onOpenChannelVideos: (SubscribedChannel) -> Unit,
    onLoadAbout: () -> Unit,
    onShowAbout: () -> Unit
) {
    val details = state.details
    val thumb = details?.thumbnailUrl ?: state.seed?.thumbnailUrl.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        // Mini thumbnail + close (screenshot 7)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(156.dp)
                    .height(88.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1F1F1F))
            ) {
                if (thumb.isNotBlank()) {
                    AsyncImage(
                        model = thumb,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF3A3A3A))
                    .clickable(onClick = onCloseToDetails),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.Close,
                    contentDescription = "Close",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Channel + subscribe row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val avatar = details?.channelAvatarUrl ?: state.seed?.channelAvatarUrl.orEmpty()
            if (avatar.isNotBlank()) {
                AsyncImage(
                    model = avatar,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(PillBg),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = (details?.channelName ?: "?").take(1).uppercase(),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = details?.channelName ?: state.seed?.channelName.orEmpty(),
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subs = details?.subscriberText.orEmpty()
                if (subs.isNotBlank()) {
                    Text(
                        text = subs,
                        color = TextMuted,
                        fontSize = 13.5.sp,
                        maxLines = 1
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))

            if (state.isSubscribed) {
                Row(
                    modifier = Modifier
                        .background(PillBg, RoundedCornerShape(50))
                        .clickable(onClick = onShowNotifications)
                        .padding(horizontal = 14.dp, vertical = 9.dp),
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
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = "Subscribe",
                        color = Color.Black,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Videos / About pills
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val channel = SubscribedChannel(
                channelId = details?.channelId.orEmpty(),
                name = details?.channelName.orEmpty(),
                handle = details?.channelHandle.orEmpty(),
                avatarUrl = details?.channelAvatarUrl.orEmpty()
            )
            OutlineChip(
                icon = AppIcons.PlaySquare,
                label = "Videos"
            ) {
                if (channel.channelId.isNotBlank()) {
                    onOpenChannelVideos(channel)
                }
            }
            OutlineChip(
                icon = AppIcons.PersonOutline,
                label = "About"
            ) {
                onLoadAbout()
                onShowAbout()
            }
        }

        Spacer(modifier = Modifier.height(22.dp))

        Text(
            text = "Video details",
            color = Color.White,
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))

        DetailRow(
            icon = AppIcons.Calendar,
            label = "Date",
            value = details?.publishDateText.orEmpty().ifBlank { "—" }
        )
        DetailRow(
            icon = AppIcons.PlaySquare,
            label = "Views",
            value = details?.viewCountText.orEmpty().ifBlank { "—" }
        )
        DetailRow(
            icon = AppIcons.ThumbUp,
            label = "Likes",
            value = details?.likeCountText.orEmpty().ifBlank { "—" }
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun DetailRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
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
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            color = Color.White,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ---------------------------------------------------------------------------
// Channel About page (screenshot 17)
// ---------------------------------------------------------------------------

@Composable
fun AboutPage(
    state: PlayerUiState,
    onBack: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val about = state.channelAbout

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
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = AppIcons.ArrowBack,
                contentDescription = "Back",
                tint = Color.White,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack)
                    .padding(10.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = state.details?.channelName
                    ?: state.seed?.channelName.orEmpty(),
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        when {
            state.isLoadingAbout -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = AccentRed,
                        modifier = Modifier.size(32.dp),
                        strokeWidth = 2.5.dp
                    )
                }
            }

            about == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "About information unavailable",
                        color = TextMuted,
                        fontSize = 14.sp
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                ) {
                    Text(
                        text = "Description",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = about.description.ifBlank { "No description" },
                        color = Color.White,
                        fontSize = 15.sp,
                        lineHeight = 22.sp
                    )

                    Spacer(modifier = Modifier.height(24.dp))
                    Text(
                        text = "More info",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    if (about.websiteUrl.isNotBlank()) {
                        InfoRow(icon = AppIcons.Globe) {
                            val url = if (about.websiteUrl.startsWith("http")) {
                                about.websiteUrl
                            } else {
                                "https://${about.websiteUrl}"
                            }
                            Text(
                                text = about.websiteUrl.removePrefix("https://")
                                    .removePrefix("http://"),
                                color = Color(0xFF3EA6FF),
                                fontSize = 15.sp,
                                modifier = Modifier.clickable {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                        )
                                    }.onFailure { onMessage(about.websiteUrl) }
                                }
                            )
                        }
                    }
                    if (about.joinedText.isNotBlank()) {
                        InfoRow(icon = AppIcons.Clock) {
                            Text(
                                text = about.joinedText,
                                color = Color.White,
                                fontSize = 15.sp
                            )
                        }
                    }
                    if (about.viewCountText.isNotBlank()) {
                        InfoRow(icon = AppIcons.Trending) {
                            Text(
                                text = about.viewCountText,
                                color = Color.White,
                                fontSize = 15.sp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(32.dp))
                }
            }
        }
    }
}

@Composable
private fun InfoRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        content()
    }
}
