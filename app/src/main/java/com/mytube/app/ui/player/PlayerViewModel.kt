package com.mytube.app.ui.player

import android.app.Application
import android.net.Uri
import android.os.CountDownTimer
import android.widget.Toast
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mytube.app.data.innertube.CaptionTrack
import com.mytube.app.data.innertube.ChannelAbout
import com.mytube.app.data.innertube.Chapter
import com.mytube.app.data.innertube.CommentItem
import com.mytube.app.data.innertube.CommentPreview
import com.mytube.app.data.innertube.InnerTubeClient
import com.mytube.app.data.innertube.QualityOption
import com.mytube.app.data.innertube.RelatedTab
import com.mytube.app.data.innertube.StreamManifest
import com.mytube.app.data.innertube.TranscriptSegment
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.data.innertube.WatchDetails
import com.mytube.app.data.innertube.WatchPageData
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource

@Immutable
data class PlayerUiState(
    val videoId: String = "",
    val seed: VideoItem? = null,
    val isLoading: Boolean = true,
    val error: String? = null,
    val details: WatchDetails? = null,
    val related: List<VideoItem> = emptyList(),
    val dismissedRelatedIds: Set<String> = emptySet(),
    val chapters: List<Chapter> = emptyList(),
    val commentCountText: String = "",
    val commentPreview: CommentPreview? = null,
    val comments: List<CommentItem> = emptyList(),
    val isLoadingComments: Boolean = false,
    val transcript: List<TranscriptSegment> = emptyList(),
    val isLoadingTranscript: Boolean = false,
    val channelAbout: ChannelAbout? = null,
    val isLoadingAbout: Boolean = false,
    val captions: List<CaptionTrack> = emptyList(),
    val selectedCaption: String? = null,
    val qualityOptions: List<QualityOption> = listOf(QualityOption.AUTO),
    val selectedQuality: QualityOption = QualityOption.AUTO,
    val autoQualityLabel: String = "Auto",
    val playbackSpeed: Float = 1f,
    val loopVideo: Boolean = false,
    val ambientMode: Boolean = true,
    val stableVolume: Boolean = true,
    val sleepTimerMinutes: Int = 0,
    val isLocked: Boolean = false,
    val isSubscribed: Boolean = false,
    val notifyMode: String = "ALL",
    val isLiked: Boolean = false,
    val isDisliked: Boolean = false,
    val relatedTab: RelatedTab = RelatedTab.ALL,
    // polled playback values
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackError: String? = null
)

class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    val player: ExoPlayer
    private val trackSelector: DefaultTrackSelector

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var commentsJob: Job? = null
    private var transcriptJob: Job? = null
    private var aboutJob: Job? = null
    private var currentManifest: StreamManifest? = null
    private var currentCaptions: List<CaptionTrack> = emptyList()
    private var commentTokens: List<String> = emptyList()
    private var transcriptParams: String? = null
    private var sleepTimer: CountDownTimer? = null
    private var usingAdaptiveSource = false

    // googlevideo enforces the User-Agent of the InnerTube client the URL was
    // issued to — requests with ExoPlayer's default UA get HTTP 403.
    private val httpFactory = DefaultHttpDataSource.Factory()
        .setConnectTimeoutMs(8_000)
        .setReadTimeoutMs(8_000)
    private var currentUa: String = ""
    private val urlFallbackQueue = ArrayDeque<String>()

    init {
        trackSelector = DefaultTrackSelector(getApplication())
        player = ExoPlayer.Builder(getApplication())
            .setTrackSelector(trackSelector)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                syncPlaybackState()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncPlaybackState()
            }

            override fun onPlayerError(error: PlaybackException) {
                val manifest = currentManifest
                val nextUrl = urlFallbackQueue.removeFirstOrNull()
                if (nextUrl != null && manifest != null && !_state.value.isLoading) {
                    // Silent fallback: HLS → DASH → progressive (or vice versa)
                    playUrl(nextUrl, player.currentPosition, manifest)
                    return
                }
                val detail = error.cause?.message ?: error.message ?: "Playback failed"
                _state.update {
                    it.copy(
                        playbackError = "Source error — $detail",
                        isBuffering = false,
                        isPlaying = false
                    )
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0 && _state.value.selectedQuality.height == 0) {
                    _state.update { it.copy(autoQualityLabel = "Auto (${videoSize.height}p)") }
                }
            }
        })

        // Poll playback position while the player is open
        viewModelScope.launch {
            while (isActive) {
                delay(500)
                if (_state.value.videoId.isNotBlank()) {
                    syncPlaybackState()
                }
            }
        }
    }

    private fun syncPlaybackState() {
        _state.update { s ->
            if (s.videoId.isBlank()) return@update s
            val duration = player.duration.takeIf { it > 0 } ?: s.durationMs
            s.copy(
                isPlaying = player.isPlaying,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
                isEnded = player.playbackState == Player.STATE_ENDED,
                positionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = duration
            )
        }
    }

    // ------------------------------------------------------------------
    // Loading
    // ------------------------------------------------------------------

    fun load(video: VideoItem) {
        if (video.videoId.isBlank()) return
        if (video.videoId == _state.value.videoId && _state.value.error == null) return

        loadJob?.cancel()
        commentsJob?.cancel()
        transcriptJob?.cancel()
        aboutJob?.cancel()
        sleepTimer?.cancel()
        sleepTimer = null

        val previous = _state.value
        _state.update {
            PlayerUiState(
                videoId = video.videoId,
                seed = video,
                isLoading = true,
                ambientMode = previous.ambientMode,
                stableVolume = previous.stableVolume,
                relatedTab = RelatedTab.ALL
            )
        }
        currentManifest = null
        currentCaptions = emptyList()
        commentTokens = emptyList()
        transcriptParams = null
        currentUa = ""
        urlFallbackQueue.clear()

        player.stop()
        player.clearMediaItems()

        loadJob = viewModelScope.launch {
            var streamPayload = runCatching {
                InnerTubeClient.getStreamPayload(video.videoId)
            }
            var watch = runCatching { InnerTubeClient.getWatchPage(video.videoId) }

            val stream = streamPayload.getOrNull()
            val page = watch.getOrNull()

            if (stream == null && page == null) {
                val message = (streamPayload.exceptionOrNull() ?: watch.exceptionOrNull())
                    ?.message
                    ?: "Could not load this video"
                _state.update {
                    it.copy(isLoading = false, error = message)
                }
                return@launch
            }

            // Merge stream + watch page data into WatchDetails
            val merged = mergeDetails(video, stream?.let { s ->
                com.mytube.app.data.innertube.WatchDetails(
                    videoId = video.videoId,
                    title = s.title,
                    channelId = s.channelId,
                    channelName = s.author,
                    channelHandle = "",
                    channelAvatarUrl = "",
                    subscriberText = "",
                    description = s.description,
                    viewCountText = "",
                    likeCountText = "",
                    publishedText = "",
                    publishDateText = formatIsoDate(s.publishDateIso),
                    durationSeconds = s.durationSeconds,
                    commentCountText = "",
                    keywords = s.keywords,
                    thumbnailUrl = s.thumbnailUrl,
                    isLive = s.isLive
                )
            }, page)

            currentManifest = stream?.manifest
            currentCaptions = stream?.captions ?: emptyList()
            currentUa = stream?.userAgent.orEmpty()
            commentTokens = page?.commentTokens ?: emptyList()
            transcriptParams = page?.transcriptParams

            val qualityOptions = buildQualityOptions(currentManifest)

            _state.update {
                it.copy(
                    isLoading = false,
                    error = null,
                    details = merged,
                    related = page?.related ?: emptyList(),
                    chapters = page?.chapters?.takeIf { it.isNotEmpty() }
                        ?: chaptersFromDescriptionFallback(merged),
                    commentCountText = merged?.commentCountText
                        ?: page?.commentCountText.orEmpty(),
                    commentPreview = page?.commentPreview,
                    captions = currentCaptions,
                    qualityOptions = qualityOptions,
                    autoQualityLabel = "Auto",
                    playbackError = null,
                    isSubscribed = merged?.isSubscribed ?: false,
                    isLiked = false,
                    isDisliked = false
                )
            }

            if (stream != null && stream.manifest.playable) {
                applySource(quality = QualityOption.AUTO, resumeAt = 0L)
            } else {
                _state.update {
                    it.copy(playbackError = "No playable stream found for this video")
                }
            }
        }
    }

    fun retry() {
        val seed = _state.value.seed ?: return
        val videoId = _state.value.videoId
        _state.update { it.copy(videoId = "", error = null, playbackError = null) }
        load(seed.copy(videoId = videoId))
    }

    private fun mergeDetails(
        seed: VideoItem,
        streamDetails: WatchDetails?,
        page: WatchPageData?
    ): WatchDetails? {
        val base = page?.details ?: streamDetails ?: return WatchDetails(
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
            thumbnailUrl = seed.thumbnailUrl,
            isLive = seed.isLive
        )

        val stream = streamDetails
        return base.copy(
            title = base.title.ifBlank { stream?.title ?: seed.title },
            channelId = base.channelId.ifBlank { stream?.channelId ?: seed.channelId },
            channelName = base.channelName.ifBlank { stream?.channelName ?: seed.channelName },
            channelHandle = base.channelHandle.ifBlank { seed.channelHandle },
            channelAvatarUrl = base.channelAvatarUrl.ifBlank { seed.channelAvatarUrl },
            viewCountText = base.viewCountText.ifBlank { seed.viewCount },
            publishedText = base.publishedText.ifBlank { seed.publishedTime },
            publishDateText = base.publishDateText.ifBlank {
                stream?.publishDateText.orEmpty()
            },
            description = base.description.ifBlank { stream?.description.orEmpty() },
            durationSeconds = base.durationSeconds.takeIf { it > 0 }
                ?: stream?.durationSeconds ?: 0L,
            keywords = if (base.keywords.isNotEmpty()) base.keywords
            else stream?.keywords ?: emptyList(),
            thumbnailUrl = base.thumbnailUrl.ifBlank {
                stream?.thumbnailUrl ?: seed.thumbnailUrl
            },
            isLive = base.isLive || stream?.isLive == true || seed.isLive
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

    private fun formatIsoDate(iso: String): String {
        if (iso.isBlank()) return ""
        return try {
            val parser = java.text.SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.US
            )
            val date = parser.parse(iso.substringBefore("+").let {
                if (iso.contains("Z")) iso else iso
            }) ?: return iso.substring(0, 10)
            val formatter = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US)
            formatter.format(date)
        } catch (ignored: Exception) {
            iso.take(10)
        }
    }

    // ------------------------------------------------------------------
    // Playback control
    // ------------------------------------------------------------------

    private fun buildQualityOptions(manifest: StreamManifest?): List<QualityOption> {
        if (manifest == null) return listOf(QualityOption.AUTO)
        val heights = LinkedHashSet<Int>()
        manifest.progressive.forEach { if (it.height > 0) heights.add(it.height) }
        if (!manifest.hlsUrl.isNullOrBlank() || !manifest.dashUrl.isNullOrBlank()) {
            listOf(1080, 720, 480, 360, 240).forEach { heights.add(it) }
        }
        val options = ArrayList<QualityOption>(heights.size + 1)
        options.add(QualityOption.AUTO)
        heights.sortedDescending().forEach { options.add(QualityOption("${it}p", it)) }
        return options
    }

    private fun withVtt(baseUrl: String): String {
        val separator = if (baseUrl.contains("?")) "&" else "?"
        return if (baseUrl.contains("fmt=")) {
            baseUrl.replace(Regex("""fmt=[^&]*"""), "fmt=vtt")
        } else {
            "$baseUrl${separator}fmt=vtt"
        }
    }

    private fun buildMediaItem(url: String): MediaItem {
        val builder = MediaItem.Builder().setUri(url)
        val subs = buildSubtitles()
        if (subs.isNotEmpty()) {
            builder.setSubtitleConfigurations(subs)
        }
        return builder.build()
    }

    private fun buildSubtitles(): List<MediaItem.SubtitleConfiguration> {
        val captionCode = _state.value.selectedCaption
        val track = currentCaptions.firstOrNull { it.languageCode == captionCode }
            ?: return emptyList()
        return listOf(
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(withVtt(track.baseUrl)))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(track.languageCode)
                .setLabel(track.name)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        )
    }

    private fun updateTrackSelectorParams() {
        val state = _state.value
        val builder = DefaultTrackSelector.Parameters.Builder(getApplication())
        val quality = state.selectedQuality
        if (quality.height > 0 && usingAdaptiveSource) {
            builder.setMaxVideoSize((quality.height * 16) / 9, quality.height)
        }
        val caption = state.selectedCaption
        if (caption == null) {
            builder.setRendererDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            builder.setRendererDisabled(C.TRACK_TYPE_TEXT, false)
            builder.setPreferredTextLanguage(caption)
        }
        trackSelector.parameters = builder.build()
    }

    private fun applySource(quality: QualityOption, resumeAt: Long) {
        val manifest = currentManifest ?: return
        val candidates = LinkedHashSet<String>()

        if (quality.height == 0) {
            manifest.hlsUrl?.let { candidates.add(it) }
            manifest.dashUrl?.let { candidates.add(it) }
            manifest.bestProgressive()?.url?.let { candidates.add(it) }
        } else {
            manifest.progressiveForHeight(quality.height)?.url?.let { candidates.add(it) }
            manifest.dashUrl?.let { candidates.add(it) }
            manifest.hlsUrl?.let { candidates.add(it) }
            manifest.bestProgressive()?.url?.let { candidates.add(it) }
        }

        if (candidates.isEmpty()) {
            _state.update { it.copy(playbackError = "No stream available") }
            return
        }

        urlFallbackQueue.clear()
        urlFallbackQueue.addAll(candidates.drop(1))
        playUrl(candidates.first(), resumeAt, manifest)
    }

    private fun playUrl(url: String, resumeAt: Long, manifest: StreamManifest) {
        usingAdaptiveSource = url == manifest.hlsUrl || url == manifest.dashUrl

        // Use the exact client UA the URL was issued with (403 otherwise),
        // plus a YouTube Referer for browser-issued (WEB/MWEB) URLs.
        val ua = currentUa.ifBlank {
            "com.google.android.youtube/19.09.37 (Linux; U; Android 14; en_US) gzip"
        }
        httpFactory.setUserAgent(ua)
        if (ua.startsWith("Mozilla")) {
            httpFactory.setDefaultRequestProperties(
                mapOf("Referer" to "https://www.youtube.com/watch?v=${_state.value.videoId}")
            )
        } else {
            httpFactory.setDefaultRequestProperties(emptyMap())
        }

        updateTrackSelectorParams()

        // Create the source explicitly by type — googlevideo manifest URLs are
        // extension-less sometimes, so content-type inference can misfire.
        val plainItem = MediaItem.Builder().setUri(url).build()
        val base: MediaSource = when {
            isHlsUrl(url) -> HlsMediaSource.Factory(httpFactory).createMediaSource(plainItem)
            isDashUrl(url) -> DashMediaSource.Factory(httpFactory).createMediaSource(plainItem)
            else -> ProgressiveMediaSource.Factory(httpFactory).createMediaSource(plainItem)
        }

        // Attach caption tracks when one is selected
        val subs = buildSubtitles()
        val source: MediaSource = if (subs.isEmpty()) {
            base
        } else {
            val subSources = subs.map { cfg ->
                SingleSampleMediaSource.Factory(httpFactory)
                    .createMediaSource(cfg, C.TIME_UNSET)
            }
            MergingMediaSource(base, *subSources.toTypedArray())
        }

        player.setMediaSource(source, resumeAt.coerceAtLeast(0L))
        player.prepare()
        player.playWhenReady = true
        player.playbackParameters = PlaybackParameters(_state.value.playbackSpeed)
        _state.update { it.copy(playbackError = null) }
    }

    private fun isHlsUrl(url: String): Boolean =
        url.contains(".m3u8", ignoreCase = true) || url.contains("/hls/", ignoreCase = true)

    private fun isDashUrl(url: String): Boolean =
        url.contains(".mpd", ignoreCase = true) || url.contains("/dash/", ignoreCase = true)

    fun togglePlayPause() {
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0)
            player.play()
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
        syncPlaybackState()
    }

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs.coerceAtLeast(0L))
        syncPlaybackState()
    }

    fun seekBy(deltaMs: Long) {
        val target = (player.currentPosition + deltaMs)
            .coerceIn(0L, player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        player.seekTo(target)
        syncPlaybackState()
    }

    fun skipNext() {
        val list = visibleRelated()
        val currentId = _state.value.videoId
        val idx = list.indexOfFirst { it.videoId == currentId }
        val next = if (idx >= 0 && idx + 1 < list.size) list[idx + 1] else list.firstOrNull()
        if (next != null) load(next)
    }

    fun skipPrevious() {
        val list = visibleRelated()
        val currentId = _state.value.videoId
        val idx = list.indexOfFirst { it.videoId == currentId }
        if (idx > 0) load(list[idx - 1]) else seekTo(0L)
    }

    fun setQuality(option: QualityOption) {
        val resumeAt = player.currentPosition
        _state.update { it.copy(selectedQuality = option) }
        applySource(option, resumeAt)
    }

    fun setSpeed(speed: Float) {
        _state.update { it.copy(playbackSpeed = speed) }
        player.playbackParameters = PlaybackParameters(speed)
    }

    fun selectCaption(languageCode: String?) {
        val resumeAt = player.currentPosition
        _state.update { it.copy(selectedCaption = languageCode) }
        applySource(_state.value.selectedQuality, resumeAt)
    }

    fun toggleLoop() {
        val next = !_state.value.loopVideo
        _state.update { it.copy(loopVideo = next) }
        player.repeatMode = if (next) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    fun toggleAmbient() {
        _state.update { it.copy(ambientMode = !it.ambientMode) }
    }

    fun toggleStableVolume() {
        val next = !_state.value.stableVolume
        _state.update { it.copy(stableVolume = next) }
        player.volume = 1f
    }

    fun setSleepTimer(minutes: Int) {
        sleepTimer?.cancel()
        sleepTimer = null
        _state.update { it.copy(sleepTimerMinutes = minutes) }
        if (minutes > 0) {
            sleepTimer = object : CountDownTimer(minutes * 60_000L, 1_000L) {
                override fun onTick(millisUntilFinished: Long) = Unit

                override fun onFinish() {
                    player.pause()
                    _state.update { it.copy(sleepTimerMinutes = 0) }
                    Toast.makeText(
                        getApplication(),
                        "Sleep timer ended",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }.start()
        }
    }

    fun setLocked(locked: Boolean) {
        _state.update { it.copy(isLocked = locked) }
    }

    fun setRelatedTab(tab: RelatedTab) {
        _state.update { it.copy(relatedTab = tab) }
    }

    fun visibleRelated(): List<VideoItem> {
        val state = _state.value
        return state.related.filter { it.videoId !in state.dismissedRelatedIds }
    }

    fun dismissRelated(videoId: String) {
        _state.update { it.copy(dismissedRelatedIds = it.dismissedRelatedIds + videoId) }
    }

    fun retryPlayback() {
        val manifest = currentManifest ?: run { retry(); return }
        if (!manifest.playable) {
            retry()
            return
        }
        _state.update { it.copy(playbackError = null) }
        applySource(_state.value.selectedQuality, player.currentPosition)
    }

    // ------------------------------------------------------------------
    // Like / subscribe
    // ------------------------------------------------------------------

    fun toggleLike() {
        val state = _state.value
        val wasLiked = state.isLiked
        _state.update {
            it.copy(isLiked = !wasLiked, isDisliked = if (wasLiked) false else it.isDisliked)
        }
        val details = state.details ?: return
        if (!wasLiked) {
            viewModelScope.launch {
                runCatching {
                    InnerTubeClient.setVideoRating(
                        state.videoId, details.likeParams, "like"
                    )
                }
            }
        } else {
            viewModelScope.launch {
                runCatching {
                    InnerTubeClient.setVideoRating(
                        state.videoId, details.likeParams, "removeLike"
                    )
                }
            }
        }
    }

    fun toggleDislike() {
        val state = _state.value
        val wasDisliked = state.isDisliked
        _state.update {
            it.copy(isDisliked = !wasDisliked, isLiked = if (wasDisliked) false else it.isLiked)
        }
        val details = state.details ?: return
        viewModelScope.launch {
            runCatching {
                InnerTubeClient.setVideoRating(
                    state.videoId,
                    details.dislikeParams,
                    if (wasDisliked) "removeDislike" else "dislike"
                )
            }
        }
    }

    fun toggleSubscribe(onResult: (String) -> Unit) {
        val state = _state.value
        val details = state.details ?: return
        if (details.channelId.isBlank()) {
            onResult("Channel unavailable")
            return
        }
        val wasSubscribed = state.isSubscribed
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
            }.onFailure { e ->
                _state.update { it.copy(isSubscribed = wasSubscribed) }
                onResult(e.message ?: "Could not update subscription")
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

    // ------------------------------------------------------------------
    // Comments / transcript / about
    // ------------------------------------------------------------------

    fun loadComments() {
        if (_state.value.isLoadingComments) return
        if (_state.value.comments.isNotEmpty()) return
        if (commentTokens.isEmpty()) return
        commentsJob = viewModelScope.launch {
            _state.update { it.copy(isLoadingComments = true) }
            val list = runCatching {
                InnerTubeClient.getComments(commentTokens)
            }.getOrDefault(emptyList())
            _state.update {
                it.copy(comments = list, isLoadingComments = false)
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

    fun close() {
        player.pause()
        sleepTimer?.cancel()
        sleepTimer = null
        _state.update {
            it.copy(videoId = "", isLocked = false, positionMs = 0L, durationMs = 0L)
        }
        player.stop()
        player.clearMediaItems()
    }

    override fun onCleared() {
        sleepTimer?.cancel()
        player.release()
        super.onCleared()
    }
}
