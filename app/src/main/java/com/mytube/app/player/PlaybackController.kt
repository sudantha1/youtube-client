package com.mytube.app.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.CountDownTimer
import android.util.Log
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.metrolist.innertubex.sabr.findSabrProtocolException
import com.mytube.app.data.NetworkClient
import com.mytube.app.data.cache.LocalLibraryStore
import com.mytube.app.data.innertube.CaptionTrack
import com.mytube.app.data.innertube.InnerTubeClient
import com.mytube.app.data.innertube.QualityOption
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.data.stream.MyTubeStreamEngine
import com.mytube.app.data.stream.ResolvedVideoStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

@Immutable
data class PlaybackProgress(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L
)

@Immutable
data class PlaybackSnapshot(
    val activeVideo: VideoItem? = null,
    val isExpanded: Boolean = false,
    val isResolvingStream: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val qualityOptions: List<QualityOption> = listOf(QualityOption.AUTO, QualityOption.AUDIO_ONLY),
    val selectedQuality: QualityOption = QualityOption.AUTO,
    val autoQualityLabel: String = "Auto",
    val activeResolutionHeight: Int = 0,
    val playbackSpeed: Float = 1f,
    val isSpeedBoostActive: Boolean = false,
    val loopVideo: Boolean = false,
    val autoplayNext: Boolean = true,
    val backgroundPlayEnabled: Boolean = true,
    val sleepTimerMinutes: Int = 0,
    val captions: List<CaptionTrack> = emptyList(),
    val selectedCaption: String? = null,
    val playbackError: String? = null,
    val activeClientLabel: String = ""
)

@OptIn(UnstableApi::class)
object PlaybackController {

    private const val TAG = "PlaybackController"
    private const val MAX_RECOVERY_ATTEMPTS = 4

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _snapshot = MutableStateFlow(PlaybackSnapshot())
    val snapshot: StateFlow<PlaybackSnapshot> = _snapshot.asStateFlow()

    private val _progress = MutableStateFlow(PlaybackProgress())
    val progress: StateFlow<PlaybackProgress> = _progress.asStateFlow()

    val activeStreams = ConcurrentHashMap<String, ResolvedVideoStream>()
    val streamPool = ActiveStreamPool(maxEntries = 6)
    private val retryCounts = ConcurrentHashMap<String, Int>()
    private val sessionListeners = CopyOnWriteArraySet<Player.Listener>()

    @Volatile
    private var initialized = false

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var currentClockPosMs: Long = 0L

    @Volatile
    private var appInBackground: Boolean = false

    @Volatile
    private var mediaControllerFuture: ListenableFuture<MediaController>? = null

    lateinit var player: ExoPlayer
        private set
    lateinit var sessionPlayer: Player
        private set
    private lateinit var trackSelector: DefaultTrackSelector
    lateinit var dataSourceFactory: MyTubeMediaDataSource.Factory
        private set

    private var resolveJob: Job? = null
    private var stallWatchdogJob: Job? = null
    private var positionPollJob: Job? = null
    private var sleepTimer: CountDownTimer? = null
    private var currentResolved: ResolvedVideoStream? = null

    private val playHistoryStack = ArrayDeque<VideoItem>()
    private var upNextQueue: List<VideoItem> = emptyList()
    private var onAutoAdvanceCallback: ((VideoItem) -> Unit)? = null

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val ctx = context.applicationContext
            appContext = ctx
            MyTubeStreamEngine.init(ctx)

            dataSourceFactory = MyTubeMediaDataSource.Factory(
                context = ctx,
                activeStreams = activeStreams,
                streamPool = streamPool,
                playbackClockMs = { currentClockPosMs }
            )

            trackSelector = DefaultTrackSelector(ctx)

            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 14_000,
                    /* maxBufferMs = */ 48_000,
                    /* bufferForPlaybackMs = */ 550,
                    /* bufferForPlaybackAfterRebufferMs = */ 1_500
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()

            val audioAttrs = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build()

            player = ExoPlayer.Builder(ctx)
                .setTrackSelector(trackSelector)
                .setLoadControl(loadControl)
                .setAudioAttributes(audioAttrs, /* handleAudioFocus = */ true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .setSeekBackIncrementMs(10_000)
                .setSeekForwardIncrementMs(10_000)
                .build()

            sessionPlayer = buildForwardingSessionPlayer(player)
            attachPlayerListeners()
            startPositionPoller()
            initialized = true
        }
    }

    private fun buildForwardingSessionPlayer(delegate: ExoPlayer): Player =
        object : ForwardingPlayer(delegate) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands()
                    .buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .add(Player.COMMAND_GET_METADATA)
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> upNextQueue.isNotEmpty()
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun hasNextMediaItem(): Boolean = upNextQueue.isNotEmpty()

            override fun hasPreviousMediaItem(): Boolean = true

            override fun seekToNext() {
                skipNext()
            }

            override fun seekToNextMediaItem() {
                skipNext()
            }

            override fun seekToPrevious() {
                skipPrevious()
            }

            override fun seekToPreviousMediaItem() {
                skipPrevious()
            }

            override fun addListener(listener: Player.Listener) {
                sessionListeners.add(listener)
                super.addListener(listener)
            }

            override fun removeListener(listener: Player.Listener) {
                sessionListeners.remove(listener)
                super.removeListener(listener)
            }

            override fun getMediaMetadata(): MediaMetadata {
                return buildCurrentMediaMetadata() ?: super.getMediaMetadata()
            }

            override fun getCurrentMediaItem(): MediaItem? {
                val base = super.getCurrentMediaItem() ?: return null
                val meta = buildCurrentMediaMetadata() ?: return base
                return base.buildUpon().setMediaMetadata(meta).build()
            }
        }

    private fun notifyMediaMetadataChanged() {
        val meta = buildCurrentMediaMetadata() ?: return
        sessionListeners.forEach { listener ->
            runCatching { listener.onMediaMetadataChanged(meta) }
        }
    }

    private fun buildCurrentMediaMetadata(): MediaMetadata? {
        val video = _snapshot.value.activeVideo ?: return null
        val thumbUri = video.highResThumbnailUrl.takeIf { it.isNotBlank() }?.let(Uri::parse)
        return MediaMetadata.Builder()
            .setTitle(video.title.ifBlank { "MyTube Video" })
            .setArtist(video.displayAuthor.ifBlank { "YouTube" })
            .setDisplayTitle(video.title.ifBlank { "MyTube Video" })
            .setSubtitle(video.displayAuthor.ifBlank { "YouTube" })
            .setAlbumTitle(video.displayAuthor.ifBlank { "YouTube" })
            .apply {
                if (thumbUri != null) setArtworkUri(thumbUri)
            }
            .build()
    }

    private fun attachPlayerListeners() {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                syncPlayerState(updateSnapshotPosition = true)
                when (playbackState) {
                    Player.STATE_READY -> {
                        val vid = _snapshot.value.activeVideo?.videoId.orEmpty()
                        retryCounts.remove(vid)
                        currentResolved?.let { stream ->
                            MyTubeStreamEngine.streamResolver.reportPlaybackSuccess(stream.profileId)
                        }
                        if (player.playWhenReady) {
                            ensurePlaybackServiceRunning()
                            armStallWatchdog()
                        }
                    }
                    Player.STATE_BUFFERING -> {
                        if (player.playWhenReady) armStallWatchdog()
                    }
                    Player.STATE_ENDED -> {
                        stallWatchdogJob?.cancel()
                        if (_snapshot.value.autoplayNext && !_snapshot.value.loopVideo) {
                            skipNext()
                        }
                    }
                    Player.STATE_IDLE -> {
                        stallWatchdogJob?.cancel()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncPlayerState(updateSnapshotPosition = true)
                if (isPlaying) {
                    ensurePlaybackServiceRunning()
                    notifyMediaMetadataChanged()
                    armStallWatchdog()
                } else if (!player.playWhenReady) {
                    stallWatchdogJob?.cancel()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0) {
                    _snapshot.update { s ->
                        s.copy(
                            activeResolutionHeight = videoSize.height,
                            autoQualityLabel = if (s.selectedQuality.isAuto) "Auto (${videoSize.height}p)" else "Auto"
                        )
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                stallWatchdogJob?.cancel()
                handlePlaybackException(error)
            }
        })
    }

    private fun startPositionPoller() {
        positionPollJob?.cancel()
        positionPollJob = mainScope.launch {
            while (isActive) {
                delay(500)
                if (_snapshot.value.activeVideo != null && (player.isPlaying || player.playbackState == Player.STATE_BUFFERING)) {
                    syncProgressOnly()
                }
            }
        }
    }

    private fun syncProgressOnly() {
        val video = _snapshot.value.activeVideo ?: return
        val pos = player.currentPosition.coerceAtLeast(0L)
        currentClockPosMs = pos
        val dur = player.duration.takeIf { it > 0L }
            ?: (currentResolved?.durationSeconds?.times(1000L) ?: _progress.value.durationMs)
        val buf = player.bufferedPosition.coerceAtLeast(pos)

        val prev = _progress.value
        if (prev.positionMs != pos || prev.durationMs != dur || prev.bufferedPositionMs != buf) {
            _progress.value = PlaybackProgress(pos, dur, buf)
        }

        if (dur > 0L && pos > 1_000L) {
            LocalLibraryStore.updatePlaybackProgress(video.videoId, pos, dur)
        }
    }

    private fun syncPlayerState(updateSnapshotPosition: Boolean = false) {
        val video = _snapshot.value.activeVideo ?: return
        val pos = player.currentPosition.coerceAtLeast(0L)
        currentClockPosMs = pos
        val dur = player.duration.takeIf { it > 0L }
            ?: (currentResolved?.durationSeconds?.times(1000L) ?: _snapshot.value.durationMs)
        val buf = player.bufferedPosition.coerceAtLeast(pos)

        _progress.value = PlaybackProgress(pos, dur, buf)

        val playing = player.isPlaying
        val buffering = player.playbackState == Player.STATE_BUFFERING
        val ended = player.playbackState == Player.STATE_ENDED

        _snapshot.update { s ->
            if (!updateSnapshotPosition &&
                s.isPlaying == playing &&
                s.isBuffering == buffering &&
                s.isEnded == ended &&
                s.durationMs == dur
            ) {
                s
            } else {
                s.copy(
                    isPlaying = playing,
                    isBuffering = buffering,
                    isEnded = ended,
                    positionMs = if (updateSnapshotPosition) pos else s.positionMs,
                    durationMs = dur,
                    bufferedPositionMs = if (updateSnapshotPosition) buf else s.bufferedPositionMs
                )
            }
        }

        if (dur > 0L && pos > 1_000L) {
            LocalLibraryStore.updatePlaybackProgress(video.videoId, pos, dur)
        }
    }

    fun setUpNextQueue(queue: List<VideoItem>, onAutoAdvance: ((VideoItem) -> Unit)? = null) {
        upNextQueue = queue
        if (onAutoAdvance != null) {
            onAutoAdvanceCallback = onAutoAdvance
        }
        // Pre-resolve the first Up Next video stream in background so skipping / autoplay is instant!
        queue.firstOrNull()?.let { firstNext ->
            MyTubeStreamEngine.streamResolver.prefetch(firstNext.videoId)
        }
    }

    fun updateActiveVideoMetadata(updated: VideoItem) {
        val current = _snapshot.value.activeVideo ?: return
        if (current.videoId != updated.videoId) return
        _snapshot.update { it.copy(activeVideo = updated) }
        LocalLibraryStore.recordWatch(updated, _progress.value.positionMs, _progress.value.durationMs)
        notifyMediaMetadataChanged()
    }

    fun openAndPlay(
        video: VideoItem,
        expandScreen: Boolean = true,
        forceReload: Boolean = false
    ) {
        if (video.videoId.isBlank()) return
        val existing = _snapshot.value.activeVideo
        if (!forceReload && existing?.videoId == video.videoId && _snapshot.value.playbackError == null) {
            if (expandScreen) {
                _snapshot.update { it.copy(isExpanded = true) }
            }
            if (!player.isPlaying && player.playbackState == Player.STATE_READY) {
                player.play()
            }
            return
        }

        if (existing != null && existing.videoId != video.videoId) {
            playHistoryStack.addLast(existing)
            while (playHistoryStack.size > 25) playHistoryStack.removeFirst()
        }

        resolveJob?.cancel()
        stallWatchdogJob?.cancel()

        val resumeAtMs = LocalLibraryStore.getResumePositionMs(video.videoId)
        LocalLibraryStore.recordWatch(video)

        val prev = _snapshot.value
        val keepQuality = if (prev.selectedQuality.isAudioOnly) QualityOption.AUDIO_ONLY else QualityOption.AUTO
        _snapshot.update {
            it.copy(
                activeVideo = video,
                isExpanded = expandScreen,
                isResolvingStream = true,
                isPlaying = false,
                isBuffering = true,
                isEnded = false,
                positionMs = resumeAtMs,
                durationMs = 0L,
                bufferedPositionMs = resumeAtMs,
                selectedQuality = keepQuality,
                autoQualityLabel = "Auto",
                captions = emptyList(),
                selectedCaption = null,
                playbackError = null
            )
        }

        player.stop()
        player.clearMediaItems()
        _progress.value = PlaybackProgress(resumeAtMs, 0L, resumeAtMs)

        resolveJob = mainScope.launch {
            val captionsDeferred = async(Dispatchers.IO) {
                runCatching { InnerTubeClient.getCaptionTracks(video.videoId) }.getOrDefault(emptyList())
            }

            // Report playback to signed-in YouTube account watch history in background
            launch(Dispatchers.IO) {
                runCatching { InnerTubeClient.reportWatchHistory(video.videoId) }
            }

            val streamResult = runCatching {
                MyTubeStreamEngine.streamResolver.resolve(
                    videoId = video.videoId,
                    requestedHeight = keepQuality.height,
                    isLiveHint = video.isLive
                )
            }

            val resolved = streamResult.getOrNull()
            if (resolved == null) {
                val msg = streamResult.exceptionOrNull()?.message
                    ?: "No playable stream found for this video"
                _snapshot.update {
                    it.copy(
                        isResolvingStream = false,
                        isBuffering = false,
                        playbackError = msg
                    )
                }
                return@launch
            }

            currentResolved = resolved
            val qualityOpts = buildQualityOptions(resolved)
            val initialCaptions = resolved.captions.ifEmpty {
                withContext(Dispatchers.IO) {
                    if (captionsDeferred.isCompleted) captionsDeferred.await() else emptyList()
                }
            }

            _snapshot.update { s ->
                val enrichedVideo = s.activeVideo?.let { av ->
                    av.copy(
                        title = av.title.ifBlank { resolved.title },
                        channelName = av.channelName.ifBlank { resolved.author },
                        channelId = av.channelId.ifBlank { resolved.channelId },
                        thumbnailUrl = av.thumbnailUrl.ifBlank { resolved.thumbnailUrl },
                        isLive = av.isLive || resolved.isLive
                    )
                }
                s.copy(
                    activeVideo = enrichedVideo,
                    isResolvingStream = false,
                    qualityOptions = qualityOpts,
                    autoQualityLabel = if (resolved.actualHeight > 0) "Auto (${resolved.actualHeight}p)" else "Auto",
                    activeResolutionHeight = resolved.actualHeight,
                    durationMs = (resolved.durationSeconds ?: 0L) * 1000L,
                    captions = initialCaptions,
                    playbackError = null,
                    activeClientLabel = resolved.clientName
                )
            }

            attachResolvedStreamToExoPlayer(resolved, resumeAtMs)

            // Populate captions asynchronously if they finished slightly after stream resolution
            if (initialCaptions.isEmpty()) {
                val fetchedCaps = captionsDeferred.await()
                if (fetchedCaps.isNotEmpty() && _snapshot.value.activeVideo?.videoId == video.videoId) {
                    _snapshot.update { it.copy(captions = fetchedCaps) }
                }
            }
        }
    }

    private fun buildQualityOptions(resolved: ResolvedVideoStream): List<QualityOption> {
        val list = ArrayList<QualityOption>(resolved.availableVideoHeights.size + 2)
        list.add(QualityOption.AUTO)
        resolved.availableVideoHeights
            .filter { it > 0 }
            .distinct()
            .sortedDescending()
            .forEach { h ->
                list.add(QualityOption.forHeight(h))
            }
        list.add(QualityOption.AUDIO_ONLY)
        return list
    }

    private fun attachResolvedStreamToExoPlayer(
        resolved: ResolvedVideoStream,
        resumeAtMs: Long
    ) {
        val reqHeight = resolved.requestedHeight
        activeStreams["${resolved.videoId}:$reqHeight"] = resolved
        updateTrackSelectorParameters()

        val metadata = buildCurrentMediaMetadata() ?: MediaMetadata.EMPTY
        val okHttpFactory = OkHttpDataSource.Factory(NetworkClient.hlsHttpClient)
            .setDefaultRequestProperties(resolved.headers)

        val baseSource: MediaSource = when {
            resolved.isHls -> {
                val item = MediaItem.Builder()
                    .setMediaId(resolved.videoId)
                    .setUri(resolved.audioUrl)
                    .setMimeType(MimeTypes.APPLICATION_M3U8)
                    .setMediaMetadata(metadata)
                    .build()
                HlsMediaSource.Factory(okHttpFactory).createMediaSource(item)
            }
            resolved.isDash -> {
                val item = MediaItem.Builder()
                    .setMediaId(resolved.videoId)
                    .setUri(resolved.audioUrl)
                    .setMimeType(MimeTypes.APPLICATION_MPD)
                    .setMediaMetadata(metadata)
                    .build()
                DashMediaSource.Factory(okHttpFactory).createMediaSource(item)
            }
            resolved.isAudioOnly -> {
                val item = MediaItem.Builder()
                    .setMediaId(resolved.videoId)
                    .setUri(MyTubeMediaDataSource.audioUri(resolved.videoId, reqHeight))
                    .setMediaMetadata(metadata)
                    .build()
                ProgressiveMediaSource.Factory(dataSourceFactory)
                    .setContinueLoadingCheckIntervalBytes(65_536)
                    .createMediaSource(item)
            }
            resolved.isMuxedSingleStream -> {
                val item = MediaItem.Builder()
                    .setMediaId(resolved.videoId)
                    .setUri(resolved.videoUrl ?: resolved.audioUrl)
                    .setMediaMetadata(metadata)
                    .build()
                ProgressiveMediaSource.Factory(okHttpFactory).createMediaSource(item)
            }
            else -> {
                // True HD/Full HD/4K Dual-Track MergingMediaSource (Video + Audio)
                val videoItem = MediaItem.Builder()
                    .setMediaId("${resolved.videoId}:video")
                    .setUri(MyTubeMediaDataSource.videoUri(resolved.videoId, reqHeight))
                    .setMediaMetadata(metadata)
                    .build()
                val audioItem = MediaItem.Builder()
                    .setMediaId("${resolved.videoId}:audio")
                    .setUri(MyTubeMediaDataSource.audioUri(resolved.videoId, reqHeight))
                    .setMediaMetadata(metadata)
                    .build()

                val progFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
                    .setContinueLoadingCheckIntervalBytes(65_536)

                val vSource = progFactory.createMediaSource(videoItem)
                val aSource = progFactory.createMediaSource(audioItem)
                MergingMediaSource(
                    /* adjustPeriodTimeOffsets = */ true,
                    /* clipDurations = */ true,
                    vSource,
                    aSource
                )
            }
        }

        val subtitleConfigs = buildSelectedSubtitles()
        val finalSource: MediaSource = if (subtitleConfigs.isEmpty()) {
            baseSource
        } else {
            val subSources = subtitleConfigs.map { cfg ->
                SingleSampleMediaSource.Factory(okHttpFactory).createMediaSource(cfg, C.TIME_UNSET)
            }
            MergingMediaSource(baseSource, *subSources.toTypedArray())
        }

        currentClockPosMs = resumeAtMs.coerceAtLeast(0L)
        player.setMediaSource(finalSource, currentClockPosMs)
        player.prepare()
        player.playWhenReady = true
        val effectiveSpeed = if (_snapshot.value.isSpeedBoostActive) 2.0f else _snapshot.value.playbackSpeed
        player.playbackParameters = PlaybackParameters(effectiveSpeed)
        ensurePlaybackServiceRunning()
        notifyMediaMetadataChanged()
    }

    private fun buildSelectedSubtitles(): List<MediaItem.SubtitleConfiguration> {
        val code = _snapshot.value.selectedCaption ?: return emptyList()
        val track = _snapshot.value.captions.firstOrNull { it.languageCode == code } ?: return emptyList()
        val vttUrl = withVttFormat(track.baseUrl)
        return listOf(
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(vttUrl))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(track.languageCode)
                .setLabel(track.name)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        )
    }

    private fun withVttFormat(baseUrl: String): String {
        val sep = if (baseUrl.contains("?")) "&" else "?"
        return if (baseUrl.contains("fmt=")) {
            baseUrl.replace(Regex("""fmt=[^&]*"""), "fmt=vtt")
        } else {
            "$baseUrl${sep}fmt=vtt"
        }
    }

    private fun updateTrackSelectorParameters() {
        val ctx = appContext ?: return
        val s = _snapshot.value
        val resolved = currentResolved
        val builder = DefaultTrackSelector.Parameters.Builder(ctx)

        val disableVideo = s.selectedQuality.isAudioOnly || (appInBackground && s.backgroundPlayEnabled)
        builder.setRendererDisabled(C.TRACK_TYPE_VIDEO, disableVideo)

        if (!disableVideo && s.selectedQuality.height > 0 && resolved?.isHls == true) {
            builder.setMaxVideoSize((s.selectedQuality.height * 16) / 9, s.selectedQuality.height)
        }

        if (s.selectedCaption == null) {
            builder.setRendererDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            builder.setRendererDisabled(C.TRACK_TYPE_TEXT, false)
            builder.setPreferredTextLanguage(s.selectedCaption)
        }
        trackSelector.parameters = builder.build()
    }

    /**
     * Called from MainActivity onStop/onStart so background playback continues with 0 frame stalls
     * and 0 wasted video bandwidth while the screen is off or MyTube is minimized!
     */
    fun setAppInBackground(inBackground: Boolean) {
        if (!initialized) return
        if (appInBackground == inBackground) return
        appInBackground = inBackground
        if (!_snapshot.value.backgroundPlayEnabled && inBackground && player.isPlaying) {
            player.pause()
        } else {
            updateTrackSelectorParameters()
        }
    }

    fun setQuality(option: QualityOption) {
        val video = _snapshot.value.activeVideo ?: return
        val prevOption = _snapshot.value.selectedQuality
        if (prevOption == option) return

        val resumePos = player.currentPosition.coerceAtLeast(0L)
        _snapshot.update {
            it.copy(
                selectedQuality = option,
                isBuffering = true,
                playbackError = null
            )
        }

        // If current stream is HLS and neither old nor new is Audio-only, DefaultTrackSelector handles it instantly!
        val cur = currentResolved
        if (cur != null && cur.isHls && !option.isAudioOnly && !prevOption.isAudioOnly) {
            updateTrackSelectorParameters()
            _snapshot.update { it.copy(isBuffering = player.playbackState == Player.STATE_BUFFERING) }
            return
        }

        resolveJob?.cancel()
        resolveJob = mainScope.launch {
            val res = runCatching {
                MyTubeStreamEngine.streamResolver.resolve(
                    videoId = video.videoId,
                    requestedHeight = option.height,
                    isLiveHint = video.isLive
                )
            }.getOrNull()

            if (res != null) {
                currentResolved = res
                _snapshot.update {
                    it.copy(
                        activeResolutionHeight = res.actualHeight,
                        autoQualityLabel = if (option.isAuto && res.actualHeight > 0) "Auto (${res.actualHeight}p)" else it.autoQualityLabel,
                        activeClientLabel = res.clientName
                    )
                }
                attachResolvedStreamToExoPlayer(res, resumePos)
            } else {
                _snapshot.update {
                    it.copy(
                        selectedQuality = prevOption,
                        isBuffering = false,
                        playbackError = "Selected quality unavailable; tap Retry"
                    )
                }
            }
        }
    }

    fun selectCaption(languageCode: String?) {
        val cur = currentResolved ?: return
        val resumePos = player.currentPosition.coerceAtLeast(0L)
        _snapshot.update { it.copy(selectedCaption = languageCode) }
        attachResolvedStreamToExoPlayer(cur, resumePos)
    }

    fun setPlaybackSpeed(speed: Float) {
        _snapshot.update { it.copy(playbackSpeed = speed) }
        if (!_snapshot.value.isSpeedBoostActive) {
            player.playbackParameters = PlaybackParameters(speed)
        }
    }

    fun setSpeedBoost(active: Boolean) {
        if (_snapshot.value.isSpeedBoostActive == active) return
        _snapshot.update { it.copy(isSpeedBoostActive = active) }
        val target = if (active) 2.0f else _snapshot.value.playbackSpeed
        player.playbackParameters = PlaybackParameters(target)
    }

    fun toggleLoop() {
        val next = !_snapshot.value.loopVideo
        _snapshot.update { it.copy(loopVideo = next) }
        player.repeatMode = if (next) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    fun toggleAutoplayNext() {
        _snapshot.update { it.copy(autoplayNext = !it.autoplayNext) }
    }

    fun toggleBackgroundPlay() {
        _snapshot.update { it.copy(backgroundPlayEnabled = !it.backgroundPlayEnabled) }
    }

    fun setSleepTimer(minutes: Int) {
        val ctx = appContext ?: return
        sleepTimer?.cancel()
        sleepTimer = null
        _snapshot.update { it.copy(sleepTimerMinutes = minutes) }
        if (minutes > 0) {
            sleepTimer = object : CountDownTimer(minutes * 60_000L, 1_000L) {
                override fun onTick(millisUntilFinished: Long) = Unit
                override fun onFinish() {
                    player.pause()
                    _snapshot.update { it.copy(sleepTimerMinutes = 0) }
                    Toast.makeText(ctx, "Sleep timer ended • Playback paused", Toast.LENGTH_SHORT).show()
                }
            }.start()
        }
    }

    fun togglePlayPause() {
        if (!initialized) return
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
            player.play()
        } else if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_IDLE && currentResolved != null) {
                player.prepare()
            }
            player.play()
        }
        syncPlayerState()
    }

    fun pauseForShorts() {
        if (initialized && player.isPlaying) {
            player.pause()
            syncPlayerState()
        }
    }

    fun seekTo(positionMs: Long) {
        if (!initialized) return
        val target = positionMs.coerceAtLeast(0L)
        currentClockPosMs = target
        player.seekTo(target)
        syncPlayerState()
    }

    fun seekBy(deltaMs: Long) {
        if (!initialized) return
        val maxDur = player.duration.takeIf { it > 0L } ?: _snapshot.value.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (player.currentPosition + deltaMs).coerceIn(0L, maxDur)
        seekTo(target)
    }

    fun skipNext() {
        val currentId = _snapshot.value.activeVideo?.videoId.orEmpty()
        val idx = upNextQueue.indexOfFirst { it.videoId == currentId }
        val next = if (idx >= 0 && idx + 1 < upNextQueue.size) {
            upNextQueue[idx + 1]
        } else {
            upNextQueue.firstOrNull { it.videoId != currentId }
        }
        if (next != null) {
            onAutoAdvanceCallback?.invoke(next)
            openAndPlay(next, expandScreen = _snapshot.value.isExpanded)
        }
    }

    fun skipPrevious() {
        if (player.currentPosition > 4_000L || playHistoryStack.isEmpty()) {
            seekTo(0L)
            return
        }
        val prev = playHistoryStack.removeLastOrNull() ?: return
        onAutoAdvanceCallback?.invoke(prev)
        openAndPlay(prev, expandScreen = _snapshot.value.isExpanded)
    }

    fun expandPlayer() {
        if (_snapshot.value.activeVideo != null) {
            _snapshot.update { it.copy(isExpanded = true) }
        }
    }

    fun minimizeToMiniPlayer() {
        _snapshot.update { it.copy(isExpanded = false) }
    }

    fun stopAndDismiss() {
        resolveJob?.cancel()
        stallWatchdogJob?.cancel()
        sleepTimer?.cancel()
        sleepTimer = null
        if (initialized) {
            player.stop()
            player.clearMediaItems()
        }
        mediaControllerFuture?.let { future ->
            runCatching { MediaController.releaseFuture(future) }
        }
        mediaControllerFuture = null
        currentResolved = null
        _progress.value = PlaybackProgress()
        _snapshot.update {
            PlaybackSnapshot(
                autoplayNext = it.autoplayNext,
                backgroundPlayEnabled = it.backgroundPlayEnabled
            )
        }
    }

    fun retryPlayback() {
        val active = _snapshot.value.activeVideo ?: return
        streamPool.evictVideo(active.videoId)
        openAndPlay(active, expandScreen = _snapshot.value.isExpanded, forceReload = true)
    }

    private fun armStallWatchdog() {
        stallWatchdogJob?.cancel()
        val video = _snapshot.value.activeVideo ?: return
        val startPos = player.currentPosition

        stallWatchdogJob = mainScope.launch {
            delay(1_800L)
            if (_snapshot.value.activeVideo?.videoId != video.videoId || !player.playWhenReady) return@launch
            if (player.isPlaying && player.currentPosition > startPos + 250L) return@launch

            delay(7_500L)
            if (_snapshot.value.activeVideo?.videoId != video.videoId || !player.playWhenReady) return@launch
            if (player.currentPosition > startPos + 250L) return@launch

            val stuck = player.playbackState == Player.STATE_BUFFERING ||
                (player.playbackState == Player.STATE_READY && player.isPlaying)
            if (!stuck) return@launch

            Log.w(TAG, "Playback stall detected for ${video.videoId}; switching stream profile")
            recoverFromFailure(video, httpCode = null, isSabrAttestation = currentResolved?.isSabrAudio == true)
        }
    }

    private fun handlePlaybackException(error: PlaybackException) {
        val video = _snapshot.value.activeVideo ?: return
        val httpCode = findHttpCode(error)
        val isSabr = error.findSabrProtocolException() != null
        recoverFromFailure(video, httpCode = httpCode, isSabrAttestation = isSabr, fallbackError = error)
    }

    private fun recoverFromFailure(
        video: VideoItem,
        httpCode: Int?,
        isSabrAttestation: Boolean,
        fallbackError: PlaybackException? = null
    ) {
        val attempt = (retryCounts[video.videoId] ?: 0) + 1
        if (attempt > MAX_RECOVERY_ATTEMPTS) {
            val detail = fallbackError?.cause?.message ?: fallbackError?.message ?: "Stream unavailable"
            _snapshot.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    playbackError = "Playback error — $detail"
                )
            }
            return
        }
        retryCounts[video.videoId] = attempt
        val failed = currentResolved
        val resumePos = player.currentPosition.coerceAtLeast(0L)
        val reqHeight = _snapshot.value.selectedQuality.height

        resolveJob?.cancel()
        resolveJob = mainScope.launch {
            _snapshot.update { it.copy(isBuffering = true, playbackError = null) }
            withContext(Dispatchers.IO) {
                streamPool.evictVideo(video.videoId)
                MyTubeStreamEngine.streamResolver.reportPlaybackFailure(
                    videoId = video.videoId,
                    clientName = failed?.clientName,
                    profileId = failed?.profileId,
                    httpStatus = httpCode,
                    isSabrAttestation = isSabrAttestation
                )
            }
            val fresh = runCatching {
                MyTubeStreamEngine.streamResolver.resolve(
                    videoId = video.videoId,
                    requestedHeight = reqHeight,
                    isLiveHint = video.isLive,
                    forceRefresh = true
                )
            }.getOrNull()

            if (fresh != null && _snapshot.value.activeVideo?.videoId == video.videoId) {
                currentResolved = fresh
                _snapshot.update { it.copy(activeClientLabel = fresh.clientName) }
                attachResolvedStreamToExoPlayer(fresh, resumePos)
            } else if (_snapshot.value.activeVideo?.videoId == video.videoId) {
                _snapshot.update {
                    it.copy(
                        isBuffering = false,
                        isPlaying = false,
                        playbackError = "Could not play stream. Tap Retry."
                    )
                }
            }
        }
    }

    private fun findHttpCode(error: Throwable): Int? =
        generateSequence(error) { it.cause?.takeUnless { c -> c === it } }
            .mapNotNull { cause ->
                when (cause) {
                    is HttpMediaStatusException -> cause.httpStatusCode
                    is HttpDataSource.InvalidResponseCodeException -> cause.responseCode
                    else -> null
                }
            }
            .firstOrNull()

    private fun ensurePlaybackServiceRunning() {
        val ctx = appContext ?: return
        if (mediaControllerFuture != null) return
        runCatching {
            val token = SessionToken(ctx, ComponentName(ctx, MyTubePlaybackService::class.java))
            val future = MediaController.Builder(ctx, token).buildAsync()
            mediaControllerFuture = future
            future.addListener({
                runCatching { future.get() }.onFailure { e ->
                    Log.w(TAG, "MediaController connection failed: ${e.message}")
                    mediaControllerFuture = null
                }
            }, androidx.core.content.ContextCompat.getMainExecutor(ctx))
        }.onFailure { e ->
            Log.w(TAG, "Could not connect to MyTubePlaybackService: ${e.message}")
            mediaControllerFuture = null
        }
    }
}
