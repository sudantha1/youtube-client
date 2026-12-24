package com.mytube.app.data.innertube

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class VideoItem(
    val videoId: String,
    val title: String,
    val channelName: String,
    val viewCount: String,
    val publishedTime: String,
    val duration: String,
    val thumbnailUrl: String,
    val channelId: String = "",
    val channelHandle: String = "",
    val channelAvatarUrl: String = "",
    val isShort: Boolean = false,
    val isLive: Boolean = false,
    val reelParams: String = ""
) {
    val displayAuthor: String
        get() = channelName.ifBlank { channelHandle }

    val compactMeta: String
        get() = listOf(viewCount, publishedTime)
            .filter { it.isNotBlank() }
            .joinToString(" • ")

    val fullMetaLine: String
        get() = listOf(displayAuthor, viewCount, publishedTime)
            .filter { it.isNotBlank() }
            .joinToString(" • ")

    val highResThumbnailUrl: String
        get() = when {
            thumbnailUrl.isNotBlank() -> thumbnailUrl
            videoId.isNotBlank() -> "https://i.ytimg.com/vi/$videoId/hq720.jpg"
            else -> ""
        }
}

@Immutable
@Serializable
data class ShortDetails(
    val videoId: String,
    val title: String = "",
    val channelId: String = "",
    val channelName: String = "",
    val channelHandle: String = "",
    val channelAvatarUrl: String = "",
    val likeCount: String = "",
    val commentCount: String = "",
    val isSubscribed: Boolean = false,
    val sequenceContinuation: String? = null
)

@Immutable
@Serializable
data class NotificationItem(
    val id: String,
    val message: String,
    val timeText: String,
    val avatarUrl: String,
    val thumbnailUrl: String,
    val videoId: String
)

@Immutable
@Serializable
data class CommunityPost(
    val postId: String,
    val authorName: String,
    val authorHandle: String,
    val authorAvatarUrl: String,
    val contentText: String,
    val imageUrl: String,
    val publishedTime: String,
    val likeCount: String,
    val commentCount: String
)

@Immutable
@Serializable
data class SubscribedChannel(
    val channelId: String,
    val name: String,
    val handle: String,
    val avatarUrl: String,
    val isVerified: Boolean = false,
    val hasNewActivity: Boolean = false,
    val isLive: Boolean = false
)

@Serializable
enum class PlaylistBadgeType {
    LIKE, CLOCK, SHORTS, PLAYLIST
}

@Immutable
@Serializable
data class PlaylistItem(
    val playlistId: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String,
    val badgeType: PlaylistBadgeType = PlaylistBadgeType.PLAYLIST
)

enum class ChannelSortMode(val label: String) {
    MOST_RELEVANT("Most relevant"),
    NEW_ACTIVITY("New activity"),
    A_Z("A-Z")
}

@Immutable
@Serializable
data class FeedChip(
    val title: String,
    val token: String? = null,
    val params: String? = null,
    val isSelected: Boolean = false
)

sealed interface HomeFeedEntry {
    val key: String

    @Immutable
    data class VideoCardEntry(
        val video: VideoItem,
        override val key: String
    ) : HomeFeedEntry

    @Immutable
    data class ShortsShelfEntry(
        val shorts: List<VideoItem>,
        override val key: String
    ) : HomeFeedEntry

    @Immutable
    data class ShortsPairEntry(
        val left: VideoItem,
        val right: VideoItem?,
        override val key: String
    ) : HomeFeedEntry
}

@Immutable
@Serializable
data class FeedPage(
    val videos: List<VideoItem>,
    val shorts: List<VideoItem> = emptyList(),
    val posts: List<CommunityPost> = emptyList(),
    val channels: List<SubscribedChannel> = emptyList(),
    val playlists: List<PlaylistItem> = emptyList(),
    val continuationToken: String? = null,
    val chips: List<FeedChip> = emptyList()
)
