package com.mytube.app.ui.player

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.ExoPlayer
import com.mytube.app.data.cache.FeedCacheStore
import com.mytube.app.data.cache.LocalLibraryStore
import com.mytube.app.data.innertube.CaptionTrack
import com.mytube.app.data.innertube.ChannelAbout
import com.mytube.app.data.innertube.Chapter
import com.mytube.app.data.innertube.CommentItem
import com.mytube.app.data.innertube.CommentPreview
import com.mytube.app.data.innertube.InnerTubeClient
import com.mytube.app.data.innertube.QualityOption
import com.mytube.app.data.innertube.RelatedTab
import com.mytube.app.data.innertube.TranscriptSegment
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.data.innertube.WatchDetails
import com.mytube.app.data.innertube.WatchPageData
import com.mytube.app.player.PlaybackController
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class PlayerUiState(
    val videoId: String = "",
    val seed: VideoItem? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val details: WatchDetails? = null,
    val related: List<VideoItem> = emptyList(),
    val dismissedRelatedIds: Set<String> = emptySet(),
    val chapters: List<Chapter> = emptyList(),
    val commentCountText: String = "",
    val commentPreview: CommentPreview? = null,
    val comments: List<CommentItem> = emptyList(),
    val isLoadingComments: Boolean = false,
    val isLoadingMoreComments: Boolean = false,
    val hasMoreComments: Boolean = false,
    val commentSort: String = "TOP",
    val repliesByCommentId: Map<String, List<CommentItem>> = emptyMap(),
    val loadingRepliesFor: Set<String> = emptySet(),
    val isPostingComment: Boolean = false,
    val canPostComments: Boolean = false,
    val transcript: List<TranscriptSegment> = emptyList(),
    val isLoadingTranscript: Boolean = false,
    val channelAbout: ChannelAbout? = null,
    val isLoadingAbout: Boolean = false,
    val captions: List<CaptionTrack> = emptyList(),
    val selectedCaption: String? = null,
    val qualityOptions: List<QualityOption> = listOf(QualityOption.AUTO, QualityOption.AUDIO_ONLY),
    val selectedQuality: QualityOption = QualityOption.AUTO,
    val autoQualityLabel: String = "Auto",
    val activeResolutionHeight: Int = 0,
    val playbackSpeed: Float = 1f,
    val isSpeedBoostActive: Boolean = false,
    val loopVideo: Boolean = false,
    val autoplayNext: Boolean = true,
    val backgroundPlayEnabled: Boolean = true,
    val ambientMode: Boolean = true,
    val stableVolume: Boolean = true,
    val sleepTimerMinutes: Int = 0,
    val isLocked: Boolean = false,
    val isSubscribed: Boolean = false,
    val notifyMode: String = "ALL",
    val isLiked: Boolean = false,
    val isDisliked: Boolean = false,
    val isSavedWatchLater: Boolean = false,
    val relatedTab: RelatedTab = RelatedTab.ALL,
    // Live synced playback fields from PlaybackController
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val playbackError: String? = null
)

class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    val player: ExoPlayer
        get() = PlaybackController.player

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var watchMetadataJob: Job? = null
    private var commentsJob: Job? = null
    private var transcriptJob: Job? = null
    private var aboutJob: Job? = null
    private var commentTokens: List<String> = emptyList()
    private var commentTopToken: String? = null
    private var commentNewestToken: String? = null
    private var nextCommentsToken: String? = null
    private var createCommentParams: String? = null
    private var transcriptParams: String? = null

    init {
        PlaybackController.init(application)

        // Live two-way sync with global PlaybackController (handles background notification skips & stream state)
        viewModelScope.launch {
            PlaybackController.snapshot.collectLatest { snap ->
                val active = snap.activeVideo
                val currentVid = _state.value.videoId
                if (active != null && active.videoId != currentVid) {
                    loadWatchMetadataOnly(active)
                }
                _state.update { s ->
                    s.copy(
                        isLoading = snap.isResolvingStream && s.positionMs == 0L && !snap.isPlaying,
                        isPlaying = snap.isPlaying,
                        isBuffering = snap.isBuffering || snap.isResolvingStream,
                        isEnded = snap.isEnded,
                        positionMs = snap.positionMs,
                        durationMs = snap.durationMs,
                        bufferedPositionMs = snap.bufferedPositionMs,
                        qualityOptions = snap.qualityOptions,
                        selectedQuality = snap.selectedQuality,
                        autoQualityLabel = snap.autoQualityLabel,
                        activeResolutionHeight = snap.activeResolutionHeight,
                        playbackSpeed = snap.playbackSpeed,
                        isSpeedBoostActive = snap.isSpeedBoostActive,
                        loopVideo = snap.loopVideo,
                        autoplayNext = snap.autoplayNext,
                        backgroundPlayEnabled = snap.backgroundPlayEnabled,
                        sleepTimerMinutes = snap.sleepTimerMinutes,
                        captions = snap.captions,
                        selectedCaption = snap.selectedCaption,
                        playbackError = snap.playbackError
                    )
                }
            }
        }
    }

    fun load(video: VideoItem) {
        if (video.videoId.isBlank()) return
        val alreadyActive = PlaybackController.snapshot.value.activeVideo?.videoId == video.videoId
        PlaybackController.openAndPlay(video, expandScreen = true, forceReload = false)
        if (!alreadyActive || _state.value.videoId != video.videoId || _state.value.details == null) {
            loadWatchMetadataOnly(video)
        }
    }

    private fun loadWatchMetadataOnly(video: VideoItem) {
        watchMetadataJob?.cancel()
        commentsJob?.cancel()
        transcriptJob?.cancel()
        aboutJob?.cancel()
        commentTokens = emptyList()
        commentTopToken = null
        commentNewestToken = null
        nextCommentsToken = null
        createCommentParams = null
        transcriptParams = null

        val cachedWatch = FeedCacheStore.getWatchPage(video.videoId)
        val initialDetails = cachedWatch?.details ?: seedToDetails(video)

        _state.update { prev ->
            prev.copy(
                videoId = video.videoId,
                seed = video,
                error = null,
                details = initialDetails,
                related = cachedWatch?.related ?: emptyList(),
                chapters = cachedWatch?.chapters ?: emptyList(),
                commentCountText = cachedWatch?.commentCountText.orEmpty(),
                commentPreview = cachedWatch?.commentPreview,
                comments = emptyList(),
                isLoadingComments = false,
                isLoadingMoreComments = false,
                hasMoreComments = false,
                commentSort = "TOP",
                repliesByCommentId = emptyMap(),
                loadingRepliesFor = emptySet(),
                canPostComments = !cachedWatch?.createCommentParams.isNullOrBlank(),
                transcript = emptyList(),
                isLoadingTranscript = false,
                channelAbout = null,
                isLoadingAbout = false,
                relatedTab = RelatedTab.ALL,
                isSubscribed = initialDetails.isSubscribed,
                isLiked = LocalLibraryStore.isLiked(video.videoId),
                isDisliked = false,
                isSavedWatchLater = LocalLibraryStore.isInWatchLater(video.videoId)
            )
        }

        if (cachedWatch != null && !cachedWatch.details?.likeCountText.isNullOrBlank() && !cachedWatch.details?.publishDateText.isNullOrBlank()) {
            commentTokens = cachedWatch.commentTokens
            commentTopToken = cachedWatch.commentTopToken
            commentNewestToken = cachedWatch.commentNewestToken
            createCommentParams = cachedWatch.createCommentParams
            transcriptParams = cachedWatch.transcriptParams
            PlaybackController.setUpNextQueue(cachedWatch.related)
            return
        }

        watchMetadataJob = viewModelScope.launch {
            val page = runCatching { InnerTubeClient.getWatchPage(video.videoId) }.getOrNull()
            if (page != null) {
                FeedCacheStore.putWatchPage(video.videoId, page)
                val merged = mergeSeedWithPage(video, page)
                commentTokens = page.commentTokens
                commentTopToken = page.commentTopToken
                commentNewestToken = page.commentNewestToken
                createCommentParams = page.createCommentParams
                transcriptParams = page.transcriptParams

                val enrichedSeed = video.copy(
                    title = merged.title.ifBlank { video.title },
                    channelId = merged.channelId.ifBlank { video.channelId },
                    channelName = merged.channelName.ifBlank { video.channelName },
                    channelHandle = merged.channelHandle.ifBlank { video.channelHandle },
                    channelAvatarUrl = merged.channelAvatarUrl.ifBlank { video.channelAvatarUrl },
                    viewCount = merged.viewCountText.ifBlank { video.viewCount },
                    publishedTime = merged.publishedText.ifBlank { video.publishedTime },
                    thumbnailUrl = merged.thumbnailUrl.ifBlank { video.thumbnailUrl },
                    isLive = merged.isLive || video.isLive
                )
                PlaybackController.updateActiveVideoMetadata(enrichedSeed)
                PlaybackController.setUpNextQueue(page.related)

                _state.update { s ->
                    if (s.videoId != video.videoId) return@update s
                    s.copy(
                        seed = enrichedSeed,
                        details = merged,
                        related = page.related,
                        chapters = page.chapters.takeIf { it.isNotEmpty() }
                            ?: chaptersFromDescriptionFallback(merged),
                        commentCountText = merged.commentCountText.ifBlank { page.commentCountText },
                        commentPreview = page.commentPreview,
                        canPostComments = !page.createCommentParams.isNullOrBlank() || s.canPostComments,
                        isSubscribed = merged.isSubscribed
                    )
                }
            }
        }
    }

    private fun seedToDetails(seed: VideoItem): WatchDetails = WatchDetails(
        videoId = seed.videoId,
        title = seed.title,
        channelId = seed.channelId,
        channelName = seed.channelName,
        channelHandle = seed.channelHandle,
        channelAvatarUrl = seed.channelAvatarUrl,
        subscriberText = "",
        description = "",
        viewCountText = seed.viewCount,
        likeCountText = "",
        publishedText = seed.publishedTime,
        publishDateText = "",
        durationSeconds = 0L,
        commentCountText = "",
        keywords = emptyList(),
        thumbnailUrl = seed.highResThumbnailUrl,
        isLive = seed.isLive
    )

    private fun mergeSeedWithPage(seed: VideoItem, page: WatchPageData): WatchDetails {
        val base = page.details ?: return seedToDetails(seed)
        return base.copy(
            title = base.title.ifBlank { seed.title },
            channelId = base.channelId.ifBlank { seed.channelId },
            channelName = base.channelName.ifBlank { seed.channelName },
            channelHandle = base.channelHandle.ifBlank { seed.channelHandle },
            channelAvatarUrl = base.channelAvatarUrl.ifBlank { seed.channelAvatarUrl },
            viewCountText = base.viewCountText.ifBlank { seed.viewCount },
            publishedText = base.publishedText.ifBlank { seed.publishedTime },
            thumbnailUrl = base.thumbnailUrl.ifBlank { seed.highResThumbnailUrl },
            isLive = base.isLive || seed.isLive
        )
    }

    private fun chaptersFromDescriptionFallback(details: WatchDetails?): List<Chapter> {
        val desc = details?.description ?: return emptyList()
        val thumb = details.thumbnailUrl
        val out = ArrayList<Chapter>(8)
        val regex = Regex("""(?m)^(?:(\d{1,2}):)?(\d{1,2}):(\d{2})\s+(.+)$""")
        for (match in regex.findAll(desc)) {
            val (h, m, s, title) = match.destructured
            val startMs = (h.ifBlank { "0" }.toLongOrNull() ?: 0L) * 3_600_000L +
                (m.toLongOrNull() ?: 0L) * 60_000L +
                (s.toLongOrNull() ?: 0L) * 1000L
            val clean = title.trim()
            if (clean.isNotEmpty()) out.add(Chapter(clean, startMs, thumb))
        }
        return if (out.size >= 2) out else emptyList()
    }

    fun retry() {
        PlaybackController.retryPlayback()
        _state.value.seed?.let(::loadWatchMetadataOnly)
    }

    fun retryPlayback() {
        PlaybackController.retryPlayback()
    }

    fun togglePlayPause() = PlaybackController.togglePlayPause()

    fun seekTo(positionMs: Long) = PlaybackController.seekTo(positionMs)

    fun seekBy(deltaMs: Long) = PlaybackController.seekBy(deltaMs)

    fun skipNext() = PlaybackController.skipNext()

    fun skipPrevious() = PlaybackController.skipPrevious()

    fun setQuality(option: QualityOption) = PlaybackController.setQuality(option)

    fun setSpeed(speed: Float) = PlaybackController.setPlaybackSpeed(speed)

    fun setSpeedBoost(active: Boolean) = PlaybackController.setSpeedBoost(active)

    fun selectCaption(languageCode: String?) = PlaybackController.selectCaption(languageCode)

    fun toggleLoop() = PlaybackController.toggleLoop()

    fun toggleAutoplayNext() = PlaybackController.toggleAutoplayNext()

    fun toggleBackgroundPlay() = PlaybackController.toggleBackgroundPlay()

    fun toggleAmbient() {
        _state.update { it.copy(ambientMode = !it.ambientMode) }
    }

    fun toggleStableVolume() {
        val next = !_state.value.stableVolume
        _state.update { it.copy(stableVolume = next) }
        player.volume = 1f
    }

    fun setSleepTimer(minutes: Int) = PlaybackController.setSleepTimer(minutes)

    fun setLocked(locked: Boolean) {
        _state.update { it.copy(isLocked = locked) }
    }

    fun setRelatedTab(tab: RelatedTab) {
        _state.update { it.copy(relatedTab = tab) }
    }

    fun visibleRelated(): List<VideoItem> {
        val s = _state.value
        val base = s.related.filter { it.videoId !in s.dismissedRelatedIds }
        val channelName = s.details?.channelName.orEmpty()
        return when (s.relatedTab) {
            RelatedTab.ALL -> base
            RelatedTab.FROM_CHANNEL -> {
                val filtered = base.filter {
                    channelName.isNotBlank() && it.channelName.equals(channelName, ignoreCase = true)
                }
                filtered.ifEmpty { base }
            }
            RelatedTab.RELATED -> base.filterIndexed { idx, _ -> idx % 2 == 0 }.ifEmpty { base }
            RelatedTab.FOR_YOU -> base.reversed()
        }
    }

    fun dismissRelated(videoId: String) {
        _state.update { it.copy(dismissedRelatedIds = it.dismissedRelatedIds + videoId) }
    }

    fun toggleWatchLater(onResult: (String) -> Unit) {
        val video = _state.value.seed ?: PlaybackController.snapshot.value.activeVideo ?: return
        val saved = LocalLibraryStore.toggleWatchLater(video)
        _state.update { it.copy(isSavedWatchLater = saved) }
        onResult(if (saved) "Saved to Watch later" else "Removed from Watch later")
        viewModelScope.launch {
            runCatching { InnerTubeClient.editPlaylist("WL", video.videoId, saved) }
        }
    }

    fun toggleLike() {
        val s = _state.value
        val video = s.seed ?: PlaybackController.snapshot.value.activeVideo ?: return
        val nowLiked = LocalLibraryStore.toggleLike(video)
        _state.update {
            it.copy(isLiked = nowLiked, isDisliked = if (nowLiked) false else it.isDisliked)
        }
        val details = s.details ?: return
        viewModelScope.launch {
            runCatching {
                InnerTubeClient.setVideoRating(
                    s.videoId,
                    details.likeParams,
                    if (nowLiked) "like" else "removeLike"
                )
            }
        }
    }

    fun toggleDislike() {
        val s = _state.value
        val wasDisliked = s.isDisliked
        if (!wasDisliked && s.isLiked) {
            s.seed?.let { LocalLibraryStore.toggleLike(it) }
        }
        _state.update {
            it.copy(isDisliked = !wasDisliked, isLiked = if (!wasDisliked) false else it.isLiked)
        }
        val details = s.details ?: return
        viewModelScope.launch {
            runCatching {
                InnerTubeClient.setVideoRating(
                    s.videoId,
                    details.dislikeParams,
                    if (wasDisliked) "removeDislike" else "dislike"
                )
            }
        }
    }

    fun toggleSubscribe(onResult: (String) -> Unit) {
        val s = _state.value
        val details = s.details ?: return
        if (details.channelId.isBlank()) {
            onResult("Channel unavailable")
            return
        }
        val wasSubscribed = s.isSubscribed
        _state.update { it.copy(isSubscribed = !wasSubscribed) }
        viewModelScope.launch {
            val result = runCatching {
                InnerTubeClient.setSubscription(
                    details.channelId,
                    !wasSubscribed,
                    if (wasSubscribed) details.unsubscribeParams else details.subscribeParams
                )
            }
            result.onSuccess {
                onResult(if (!wasSubscribed) "Subscribed" else "Unsubscribed")
            }.onFailure {
                onResult(if (!wasSubscribed) "Subscribed locally (sign in to sync)" else "Unsubscribed")
            }
        }
    }

    fun setNotifyMode(mode: String, onResult: (String) -> Unit) {
        _state.update {
            it.copy(
                notifyMode = mode,
                isSubscribed = if (mode == "UNSUBSCRIBED") false else it.isSubscribed
            )
        }
        onResult(
            when (mode) {
                "ALL" -> "Notifications set to All"
                "PERSONALIZED" -> "Notifications set to Personalized"
                "NONE" -> "Notifications turned off"
                else -> "Unsubscribed"
            }
        )
    }

    fun loadComments(forceReload: Boolean = false) {
        if (_state.value.isLoadingComments) return
        if (!forceReload && _state.value.comments.isNotEmpty()) return
        commentsJob?.cancel()
        commentsJob = viewModelScope.launch {
            _state.update { it.copy(isLoadingComments = true) }
            if (commentTokens.isEmpty()) {
                val page = runCatching { InnerTubeClient.getWatchPage(_state.value.videoId) }.getOrNull()
                if (page != null) {
                    commentTokens = page.commentTokens
                    commentTopToken = page.commentTopToken
                    commentNewestToken = page.commentNewestToken
                    if (!page.createCommentParams.isNullOrBlank()) {
                        createCommentParams = page.createCommentParams
                    }
                }
            }
            val activeSort = _state.value.commentSort
            val orderedTokens = buildList {
                if (activeSort == "NEWEST" && !commentNewestToken.isNullOrBlank()) {
                    add(commentNewestToken!!)
                } else if (!commentTopToken.isNullOrBlank()) {
                    add(commentTopToken!!)
                }
                commentTokens.forEach { if (!contains(it)) add(it) }
            }
            val result = runCatching {
                InnerTubeClient.getCommentsPage(orderedTokens)
            }.getOrDefault(InnerTubeClient.CommentsPageResult(emptyList()))
            nextCommentsToken = result.nextToken
            if (!result.createCommentParams.isNullOrBlank()) {
                createCommentParams = result.createCommentParams
            }
            _state.update {
                it.copy(
                    comments = result.comments,
                    isLoadingComments = false,
                    hasMoreComments = !result.nextToken.isNullOrBlank(),
                    canPostComments = !createCommentParams.isNullOrBlank()
                )
            }
        }
    }

    fun setCommentSort(sort: String) {
        if (_state.value.commentSort == sort) return
        _state.update { it.copy(commentSort = sort, comments = emptyList(), repliesByCommentId = emptyMap()) }
        loadComments(forceReload = true)
    }

    fun loadMoreComments() {
        val tok = nextCommentsToken ?: return
        if (_state.value.isLoadingMoreComments || _state.value.isLoadingComments) return
        viewModelScope.launch {
            _state.update { it.copy(isLoadingMoreComments = true) }
            val result = runCatching {
                InnerTubeClient.getCommentsPage(listOf(tok))
            }.getOrDefault(InnerTubeClient.CommentsPageResult(emptyList()))
            nextCommentsToken = result.nextToken
            _state.update { s ->
                val seen = s.comments.mapTo(HashSet()) { it.commentId.ifBlank { it.text.take(40) } }
                val fresh = result.comments.filter { seen.add(it.commentId.ifBlank { it.text.take(40) }) }
                s.copy(
                    comments = s.comments + fresh,
                    isLoadingMoreComments = false,
                    hasMoreComments = !result.nextToken.isNullOrBlank() && fresh.isNotEmpty()
                )
            }
        }
    }

    fun loadReplies(comment: CommentItem) {
        val cid = comment.commentId.ifBlank { return }
        val tok = comment.replyToken ?: return
        if (_state.value.loadingRepliesFor.contains(cid)) return
        if (_state.value.repliesByCommentId[cid]?.isNotEmpty() == true) return
        viewModelScope.launch {
            _state.update { it.copy(loadingRepliesFor = it.loadingRepliesFor + cid) }
            val replies = runCatching { InnerTubeClient.getCommentReplies(tok) }.getOrDefault(emptyList())
            _state.update { s ->
                s.copy(
                    loadingRepliesFor = s.loadingRepliesFor - cid,
                    repliesByCommentId = s.repliesByCommentId + (cid to replies)
                )
            }
        }
    }

    fun postComment(text: String, onResult: (String) -> Unit) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val params = createCommentParams
        if (params.isNullOrBlank()) {
            onResult("Sign in to your YouTube account to post comments")
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isPostingComment = true) }
            val res = runCatching { InnerTubeClient.createComment(params, clean) }
            res.onSuccess { posted ->
                _state.update { s ->
                    s.copy(
                        isPostingComment = false,
                        comments = listOf(posted) + s.comments
                    )
                }
                onResult("Comment posted")
            }.onFailure { err ->
                _state.update { it.copy(isPostingComment = false) }
                onResult(err.message ?: "Could not post comment")
            }
        }
    }

    fun postReply(parent: CommentItem, text: String, onResult: (String) -> Unit) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val params = parent.replyParams
        if (params.isNullOrBlank()) {
            onResult("Sign in to reply to comments")
            return
        }
        val cid = parent.commentId
        viewModelScope.launch {
            _state.update { it.copy(isPostingComment = true) }
            val res = runCatching { InnerTubeClient.createCommentReply(params, clean) }
            res.onSuccess { posted ->
                _state.update { s ->
                    val existing = s.repliesByCommentId[cid].orEmpty()
                    s.copy(
                        isPostingComment = false,
                        repliesByCommentId = s.repliesByCommentId + (cid to (existing + posted))
                    )
                }
                onResult("Reply posted")
            }.onFailure { err ->
                _state.update { it.copy(isPostingComment = false) }
                onResult(err.message ?: "Could not post reply")
            }
        }
    }

    fun loadTranscript() {
        val params = transcriptParams ?: return
        if (_state.value.isLoadingTranscript) return
        if (_state.value.transcript.isNotEmpty()) return
        transcriptJob = viewModelScope.launch {
            _state.update { it.copy(isLoadingTranscript = true) }
            val list = runCatching {
                InnerTubeClient.getTranscript(params)
            }.getOrDefault(emptyList())
            _state.update {
                it.copy(transcript = list, isLoadingTranscript = false)
            }
        }
    }

    fun loadChannelAbout() {
        val channelId = _state.value.details?.channelId ?: return
        if (channelId.isBlank()) return
        if (_state.value.isLoadingAbout) return
        aboutJob = viewModelScope.launch {
            _state.update { it.copy(isLoadingAbout = true) }
            val about = runCatching {
                InnerTubeClient.getChannelAbout(channelId)
            }.getOrNull()
            _state.update {
                it.copy(channelAbout = about, isLoadingAbout = false)
            }
        }
    }

    fun seekToTranscriptSegment(segment: TranscriptSegment) {
        seekTo(segment.startMs)
    }

    fun minimize() {
        PlaybackController.minimizeToMiniPlayer()
    }
}
