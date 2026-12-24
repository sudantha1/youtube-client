package com.mytube.app.data.cache

import android.content.Context
import androidx.compose.runtime.Immutable
import com.mytube.app.data.NetworkClient
import com.mytube.app.data.innertube.VideoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

@Immutable
@Serializable
data class WatchedVideoEntry(
    val video: VideoItem,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val watchedAtMs: Long = System.currentTimeMillis()
) {
    val progressFraction: Float
        get() = if (durationMs > 1_000L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0.03f, 1f)
        } else 0f
}

@Immutable
@Serializable
data class LocalLibrarySnapshot(
    val history: List<WatchedVideoEntry> = emptyList(),
    val likedVideos: List<VideoItem> = emptyList(),
    val watchLater: List<VideoItem> = emptyList(),
    val savedShorts: List<VideoItem> = emptyList()
)

object LocalLibraryStore {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(LocalLibrarySnapshot())
    val state: StateFlow<LocalLibrarySnapshot> = _state.asStateFlow()

    @Volatile
    private var storageFile: File? = null

    fun init(context: Context) {
        val file = File(context.applicationContext.filesDir, "mytube_local_library.json")
        storageFile = file
        ioScope.launch {
            if (file.exists()) {
                runCatching {
                    NetworkClient.sharedJson.decodeFromString<LocalLibrarySnapshot>(file.readText())
                }.getOrNull()?.let { loaded ->
                    _state.value = loaded
                }
            }
        }
    }

    fun recordWatch(video: VideoItem, positionMs: Long = 0L, durationMs: Long = 0L) {
        if (video.videoId.isBlank()) return
        _state.update { current ->
            val previous = current.history.firstOrNull { it.video.videoId == video.videoId }
            val mergedVideo = if (video.title.isBlank() && previous != null) previous.video else video
            val entry = WatchedVideoEntry(
                video = mergedVideo,
                positionMs = if (positionMs > 0L) positionMs else previous?.positionMs ?: 0L,
                durationMs = if (durationMs > 0L) durationMs else previous?.durationMs ?: 0L,
                watchedAtMs = System.currentTimeMillis()
            )
            val updated = (listOf(entry) + current.history.filterNot { it.video.videoId == video.videoId })
                .take(120)
            current.copy(history = updated)
        }
        persistAsync()
    }

    fun updatePlaybackProgress(videoId: String, positionMs: Long, durationMs: Long) {
        if (videoId.isBlank() || durationMs <= 0L) return
        val existing = _state.value.history.firstOrNull { it.video.videoId == videoId } ?: return
        if (kotlin.math.abs(existing.positionMs - positionMs) < 3_000L && existing.durationMs == durationMs) return
        _state.update { current ->
            current.copy(
                history = current.history.map { entry ->
                    if (entry.video.videoId == videoId) {
                        entry.copy(positionMs = positionMs, durationMs = durationMs)
                    } else entry
                }
            )
        }
        persistAsync()
    }

    fun getWatchProgress(videoId: String): Float =
        _state.value.history.firstOrNull { it.video.videoId == videoId }?.progressFraction ?: 0f

    fun getResumePositionMs(videoId: String): Long {
        val entry = _state.value.history.firstOrNull { it.video.videoId == videoId } ?: return 0L
        if (entry.durationMs <= 0L) return 0L
        // Don't resume near the very end (>93%) or very start (<5s)
        if (entry.positionMs < 5_000L || entry.positionMs > (entry.durationMs * 93L) / 100L) return 0L
        return entry.positionMs
    }

    fun clearHistory() {
        _state.update { it.copy(history = emptyList()) }
        persistAsync()
    }

    fun isLiked(videoId: String): Boolean =
        _state.value.likedVideos.any { it.videoId == videoId }

    fun toggleLike(video: VideoItem): Boolean {
        var nowLiked = false
        _state.update { current ->
            val exists = current.likedVideos.any { it.videoId == video.videoId }
            nowLiked = !exists
            val updated = if (exists) {
                current.likedVideos.filterNot { it.videoId == video.videoId }
            } else {
                (listOf(video) + current.likedVideos).take(200)
            }
            current.copy(likedVideos = updated)
        }
        persistAsync()
        return nowLiked
    }

    fun isInWatchLater(videoId: String): Boolean =
        _state.value.watchLater.any { it.videoId == videoId }

    fun toggleWatchLater(video: VideoItem): Boolean {
        var nowSaved = false
        _state.update { current ->
            val exists = current.watchLater.any { it.videoId == video.videoId }
            nowSaved = !exists
            val updated = if (exists) {
                current.watchLater.filterNot { it.videoId == video.videoId }
            } else {
                (listOf(video) + current.watchLater).take(200)
            }
            current.copy(watchLater = updated)
        }
        persistAsync()
        return nowSaved
    }

    fun isShortSaved(videoId: String): Boolean =
        _state.value.savedShorts.any { it.videoId == videoId }

    fun toggleSavedShort(shortItem: VideoItem): Boolean {
        var nowSaved = false
        _state.update { current ->
            val exists = current.savedShorts.any { it.videoId == shortItem.videoId }
            nowSaved = !exists
            val updated = if (exists) {
                current.savedShorts.filterNot { it.videoId == shortItem.videoId }
            } else {
                (listOf(shortItem.copy(isShort = true)) + current.savedShorts).take(200)
            }
            current.copy(savedShorts = updated)
        }
        persistAsync()
        return nowSaved
    }

    fun mergeAccountHistory(remoteVideos: List<VideoItem>) {
        if (remoteVideos.isEmpty()) return
        _state.update { current ->
            val existingById = current.history.associateBy { it.video.videoId }
            val merged = ArrayList<WatchedVideoEntry>(remoteVideos.size + current.history.size)
            val seen = HashSet<String>()
            val cutoff = System.currentTimeMillis() - 120_000L
            for (local in current.history) {
                if (local.watchedAtMs >= cutoff && seen.add(local.video.videoId)) {
                    merged.add(local)
                }
            }
            for (v in remoteVideos) {
                if (v.videoId.isNotBlank() && seen.add(v.videoId)) {
                    val prev = existingById[v.videoId]
                    merged.add(
                        WatchedVideoEntry(
                            video = v,
                            positionMs = prev?.positionMs ?: 0L,
                            durationMs = prev?.durationMs ?: 0L,
                            watchedAtMs = prev?.watchedAtMs ?: System.currentTimeMillis()
                        )
                    )
                }
            }
            for (local in current.history) {
                if (seen.add(local.video.videoId)) {
                    merged.add(local)
                }
            }
            current.copy(history = merged.take(150))
        }
        persistAsync()
    }

    fun mergeAccountLiked(remoteVideos: List<VideoItem>) {
        if (remoteVideos.isEmpty()) return
        _state.update { current ->
            val seen = HashSet<String>()
            val merged = ArrayList<VideoItem>(remoteVideos.size + current.likedVideos.size)
            for (v in remoteVideos) {
                if (v.videoId.isNotBlank() && seen.add(v.videoId)) merged.add(v)
            }
            for (v in current.likedVideos) {
                if (v.videoId.isNotBlank() && seen.add(v.videoId)) merged.add(v)
            }
            current.copy(likedVideos = merged.take(250))
        }
        persistAsync()
    }

    fun mergeAccountWatchLater(remoteVideos: List<VideoItem>) {
        if (remoteVideos.isEmpty()) return
        _state.update { current ->
            val seen = HashSet<String>()
            val merged = ArrayList<VideoItem>(remoteVideos.size + current.watchLater.size)
            for (v in remoteVideos) {
                if (v.videoId.isNotBlank() && seen.add(v.videoId)) merged.add(v)
            }
            for (v in current.watchLater) {
                if (v.videoId.isNotBlank() && seen.add(v.videoId)) merged.add(v)
            }
            current.copy(watchLater = merged.take(250))
        }
        persistAsync()
    }

    fun mergeAccountSavedShorts(remoteShorts: List<VideoItem>) {
        if (remoteShorts.isEmpty()) return
        _state.update { current ->
            val seen = HashSet<String>()
            val merged = ArrayList<VideoItem>(remoteShorts.size + current.savedShorts.size)
            for (v in remoteShorts) {
                if (v.videoId.isNotBlank() && seen.add(v.videoId)) merged.add(v.copy(isShort = true))
            }
            for (v in current.savedShorts) {
                if (v.videoId.isNotBlank() && seen.add(v.videoId)) merged.add(v)
            }
            current.copy(savedShorts = merged.take(250))
        }
        persistAsync()
    }

    private fun persistAsync() {
        val file = storageFile ?: return
        val snapshot = _state.value
        ioScope.launch {
            runCatching {
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(NetworkClient.sharedJson.encodeToString(snapshot))
                tmp.renameTo(file)
            }
        }
    }
}
