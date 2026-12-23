package com.mytube.app.data.innertube

import androidx.compose.runtime.Immutable

@Immutable
data class VideoItem(
    val videoId: String,
    val title: String,
    val channelName: String,
    val viewCount: String,
    val publishedTime: String,
    val duration: String,
    val thumbnailUrl: String
) {
    val subtitle: String
        get() = listOf(channelName, viewCount, publishedTime)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
}

@Immutable
data class FeedChip(
    val title: String,
    val token: String? = null,
    val params: String? = null,
    val isSelected: Boolean = false
)

@Immutable
data class FeedPage(
    val videos: List<VideoItem>,
    val continuationToken: String? = null,
    val chips: List<FeedChip> = emptyList()
)
