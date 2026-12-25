package io.github.aedev.flow.data.auth

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.aedev.flow.data.local.ChannelSubscription
import io.github.aedev.flow.data.local.LikedVideoInfo
import io.github.aedev.flow.data.local.LikedVideosRepository
import io.github.aedev.flow.data.local.NotificationRepository
import io.github.aedev.flow.data.local.PlaylistRepository
import io.github.aedev.flow.data.local.SubscriptionRepository
import io.github.aedev.flow.data.local.VideoHistoryEntry
import io.github.aedev.flow.data.local.ViewHistory
import io.github.aedev.flow.data.local.entity.NotificationEntity
import io.github.aedev.flow.data.model.Video
import io.github.aedev.flow.innertube.YouTube
import io.github.aedev.flow.innertube.models.PlaylistItem
import io.github.aedev.flow.innertube.models.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps Flow's reactive repositories (Subscriptions, Watch History, Liked Videos, Liked Music,
 * Watch Later, YouTube Playlists, YouTube Music Playlists, and Notifications) synchronized with
 * the signed-in Google Account.
 */
@Singleton
class GoogleAccountSyncService
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val subscriptionRepository: SubscriptionRepository,
        private val likedVideosRepository: LikedVideosRepository,
        private val playlistRepository: PlaylistRepository,
        private val viewHistory: ViewHistory,
        private val notificationRepository: NotificationRepository,
    ) {
        private companion object {
            const val TAG = "GoogleAccountSync"
        }

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private val _isSyncing = MutableStateFlow(false)
        val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

        private val _lastSyncedAt = MutableStateFlow(0L)
        val lastSyncedAt: StateFlow<Long> = _lastSyncedAt.asStateFlow()

        @Volatile
        private var started = false

        fun startObserving() {
            if (started) return
            started = true
            scope.launch {
                GoogleAuthManager.sessionVersion.collect {
                    if (GoogleAuthManager.isLoggedIn) {
                        syncAll()
                    } else {
                        clearLocalMirror()
                    }
                }
            }
        }

        fun triggerSyncAsync() {
            if (!GoogleAuthManager.isLoggedIn) return
            scope.launch { syncAll() }
        }

        suspend fun syncAll() {
            if (!GoogleAuthManager.isLoggedIn) return
            if (_isSyncing.value) return
            _isSyncing.value = true
            try {
                coroutineScope {
                    listOf(
                        async { runCatching { syncSubscriptions() }.onFailure { Log.w(TAG, "syncSubscriptions failed", it) } },
                        async { runCatching { syncWatchHistory() }.onFailure { Log.w(TAG, "syncWatchHistory failed", it) } },
                        async { runCatching { syncLikedVideos() }.onFailure { Log.w(TAG, "syncLikedVideos failed", it) } },
                        async { runCatching { syncWatchLater() }.onFailure { Log.w(TAG, "syncWatchLater failed", it) } },
                        async { runCatching { syncYouTubePlaylists() }.onFailure { Log.w(TAG, "syncYouTubePlaylists failed", it) } },
                        async { runCatching { syncMusicLibrary() }.onFailure { Log.w(TAG, "syncMusicLibrary failed", it) } },
                        async { runCatching { syncNotifications() }.onFailure { Log.w(TAG, "syncNotifications failed", it) } },
                    ).awaitAll()
                }
                _lastSyncedAt.value = System.currentTimeMillis()
            } finally {
                _isSyncing.value = false
            }
        }

        suspend fun syncSubscriptions() {
            val remoteChannels = GoogleAccountYouTubeClient.getSubscribedChannels()
            if (remoteChannels.isEmpty()) return
            val remoteIds = remoteChannels.mapTo(HashSet()) { it.id }
            val existingIds = subscriptionRepository.getAllSubscriptionIds()
            // Remove any local-only subscriptions not present in Google Account
            for (oldId in existingIds) {
                if (oldId !in remoteIds) {
                    subscriptionRepository.unsubscribe(oldId)
                }
            }
            subscriptionRepository.subscribeAll(
                remoteChannels.map { ch ->
                    ChannelSubscription(
                        channelId = ch.id,
                        channelName = ch.name,
                        channelThumbnail = ch.thumbnailUrl,
                    )
                },
            )
        }

        suspend fun syncWatchHistory() {
            val page = GoogleAccountYouTubeClient.getWatchHistoryPage()
            if (page.videos.isEmpty()) return
            val now = System.currentTimeMillis()
            val entries = page.videos.mapIndexed { idx, v ->
                VideoHistoryEntry(
                    videoId = v.id,
                    position = 0L,
                    duration = (v.duration.coerceAtLeast(0) * 1_000L),
                    timestamp = now - (idx * 1_000L),
                    title = v.title,
                    thumbnailUrl = v.thumbnailUrl,
                    channelName = v.channelName,
                    channelId = v.channelId,
                    isMusic = v.isMusic,
                    isShort = v.isShort,
                    isLocal = false,
                )
            }
            viewHistory.bulkSaveHistoryEntries(entries)
        }

        suspend fun syncLikedVideos() {
            val page = GoogleAccountYouTubeClient.getPlaylistPage("LL")
            if (page.videos.isEmpty()) return
            val likes = page.videos.map { v ->
                LikedVideoInfo(
                    videoId = v.id,
                    title = v.title,
                    thumbnail = v.thumbnailUrl,
                    channelName = v.channelName,
                    channelId = v.channelId.takeIf { it.isNotBlank() },
                    isMusic = false,
                )
            }
            likedVideosRepository.importLikes(likes)
        }

        suspend fun syncWatchLater() {
            val page = GoogleAccountYouTubeClient.getPlaylistPage("WL")
            if (page.videos.isEmpty()) return
            playlistRepository.clearWatchLater()
            for (v in page.videos) {
                playlistRepository.addToWatchLater(v)
            }
        }

        suspend fun syncYouTubePlaylists() {
            val playlists = GoogleAccountYouTubeClient.getLibraryPlaylists()
            for (pl in playlists) {
                val id = pl.id.removePrefix("VL")
                if (id.isBlank() || id == "LL" || id == "WL" || id == "LM") continue
                val detail = runCatching { GoogleAccountYouTubeClient.getPlaylistPage(id) }.getOrNull()
                val videos = detail?.videos.orEmpty()
                if (videos.isNotEmpty()) {
                    playlistRepository.saveExternalPlaylist(
                        id = id,
                        name = pl.name,
                        description = pl.description,
                        thumbnailUrl = pl.thumbnailUrl,
                        isMusic = false,
                        videos = videos,
                    )
                }
            }
        }

        suspend fun syncMusicLibrary() {
            // 1. Liked Music ("LM")
            runCatching {
                val lmPage = YouTube.playlist("LM").getOrNull()
                val songs = lmPage?.songs.orEmpty()
                if (songs.isNotEmpty()) {
                    likedVideosRepository.importLikes(
                        songs.map { s ->
                            LikedVideoInfo(
                                videoId = s.id,
                                title = s.title,
                                thumbnail = s.thumbnail,
                                channelName = s.artists.joinToString(", ") { it.name },
                                channelId = s.artists.firstOrNull()?.id,
                                isMusic = true,
                            )
                        },
                    )
                }
            }

            // 2. YouTube Music Library Playlists
            runCatching {
                val lib = YouTube.library("FEmusic_liked_playlists").getOrNull()
                val playlists = lib?.items?.filterIsInstance<PlaylistItem>().orEmpty()
                for (pl in playlists) {
                    val plId = pl.id.removePrefix("VL")
                    if (plId.isBlank() || plId == "LM" || plId == "SE") continue
                    val songs = runCatching { YouTube.playlist(plId).getOrNull()?.songs }.getOrNull().orEmpty()
                    if (songs.isNotEmpty()) {
                        playlistRepository.saveExternalPlaylist(
                            id = plId,
                            name = pl.title,
                            description = pl.author?.name.orEmpty(),
                            thumbnailUrl = pl.thumbnail.orEmpty(),
                            isMusic = true,
                            videos = songs.map { it.toMusicVideo() },
                        )
                    }
                }
            }
        }

        suspend fun syncNotifications() {
            val remote = GoogleAccountYouTubeClient.getNotifications()
            if (remote.isEmpty()) return
            val now = System.currentTimeMillis()
            val entities = remote.mapIndexed { idx, n ->
                NotificationEntity(
                    videoId = n.videoId.ifBlank { n.id },
                    title = n.message,
                    channelName = n.timeText,
                    thumbnailUrl = n.thumbnailUrl.ifBlank { n.avatarUrl }.takeIf { it.isNotBlank() },
                    timestamp = now - (idx * 60_000L),
                    isRead = false,
                    type = "NEW_VIDEO",
                )
            }
            notificationRepository.recordNew(entities)
        }

        private suspend fun clearLocalMirror() {
            runCatching {
                val subIds = subscriptionRepository.getAllSubscriptionIds()
                subIds.forEach { subscriptionRepository.unsubscribe(it) }
            }
            runCatching {
                val likes = likedVideosRepository.getAllLikedVideos().first()
                likes.forEach { likedVideosRepository.removeLikeState(it.videoId) }
            }
            runCatching { playlistRepository.clearWatchLater() }
            runCatching { viewHistory.clearAllHistory() }
            runCatching { notificationRepository.clearAll() }
        }

        private fun SongItem.toMusicVideo(): Video =
            Video(
                id = id,
                title = title,
                channelName = artists.joinToString(", ") { it.name },
                channelId = artists.firstOrNull()?.id.orEmpty(),
                thumbnailUrl = thumbnail,
                duration = duration ?: 0,
                viewCount = 0L,
                uploadDate = "",
                isMusic = true,
            )
    }
