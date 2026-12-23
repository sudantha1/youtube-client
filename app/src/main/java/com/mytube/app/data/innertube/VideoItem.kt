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
