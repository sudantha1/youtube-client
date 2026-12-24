package com.mytube.app.data.stream

import android.util.Log
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.bodyAsTextLimited
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.PlaybackTrackingData
import com.metrolist.innertubex.extraction.StreamExtractor
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.strategy.ClientFailureKind
import com.metrolist.innertubex.extraction.strategy.ClientHealthScope
import com.metrolist.innertubex.extraction.strategy.PlaybackClientCatalog
import com.metrolist.innertubex.extraction.strategy.PlaybackTransport
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.sabr.SabrBootstrap
import com.mytube.app.data.NetworkClient
import com.mytube.app.data.innertube.CaptionTrack
import com.mytube.app.data.innertube.QualityOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.encoding.Base64

data class ResolvedVideoStream(
    val videoId: String,
    val requestedHeight: Int,
    val actualHeight: Int,
    val audioUrl: String,
    val videoUrl: String?,
    val headers: Map<String, String>,
    val audioContentLength: Long? = null,
    val videoContentLength: Long? = null,
    val audioItag: Int? = null,
    val videoItag: Int? = null,
    val audioMimeType: String? = null,
    val videoMimeType: String? = null,
    val audioBitrate: Int? = null,
    val videoBitrate: Int? = null,
    val durationSeconds: Long? = null,
    val availableVideoHeights: List<Int> = emptyList(),
    val captions: List<CaptionTrack> = emptyList(),
    val title: String = "",
    val author: String = "",
    val channelId: String = "",
    val thumbnailUrl: String = "",
    val isLive: Boolean = false,
    val isMuxedSingleStream: Boolean = false,
    val clientName: String = "unknown",
    val profileId: String = "unknown",
    val requireBoundedRange: Boolean = true,
    val useRangeChunks: Boolean = false,
    val rangeChunkSizeBytes: Long = 1_048_576L,
    val expiresAtMs: Long,
    val playbackTracking: PlaybackTrackingData? = null,
    val sabrAudioBootstrap: SabrBootstrap? = null,
    val sabrVideoBootstrap: SabrBootstrap? = null,
    val sabrTokenSupplier: (suspend () -> ByteArray?)? = null,
    val onSabrAttestationPending: (() -> Unit)? = null,
) {
    val isSabrAudio: Boolean get() = sabrAudioBootstrap != null
    val isSabrVideo: Boolean get() = sabrVideoBootstrap != null
    val isAudioOnly: Boolean get() = requestedHeight == QualityOption.AUDIO_ONLY_HEIGHT || (videoUrl == null && !isHls && !isDash)

    val isHls: Boolean
        get() = !isSabrAudio && (
            audioMimeType.orEmpty().contains("mpegurl", ignoreCase = true) ||
                audioUrl.contains("/hls_playlist/", ignoreCase = true) ||
                audioUrl.contains("/hls_variant/", ignoreCase = true) ||
                audioUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
            )

    val isDash: Boolean
        get() = !isSabrAudio && (
            audioMimeType.orEmpty().contains("dash+xml", ignoreCase = true) ||
                audioUrl.contains("/dash/", ignoreCase = true) ||
                audioUrl.substringBefore('?').endsWith(".mpd", ignoreCase = true)
            )

    val hasSeparateVideoAndAudio: Boolean
        get() = !isHls && !isDash && !isMuxedSingleStream && !isAudioOnly &&
            (!videoUrl.isNullOrBlank() || isSabrVideo)
}

object WebPoTokenHealth {
    private const val REJECTION_TTL_MS = 30 * 60_000L

    @Volatile
    private var rejectedUntilMs = 0L

    fun recordRejection() {
        rejectedUntilMs = System.currentTimeMillis() + REJECTION_TTL_MS
    }

    fun tokensRejected(): Boolean = System.currentTimeMillis() < rejectedUntilMs

    fun reset() {
        rejectedUntilMs = 0L
    }
}

class VideoStreamResolver(
    private val extractor: StreamExtractor,
    private val innerTube: InnerTube,
    private val tokenProvider: TokenProvider?,
    private val clientHealthTracker: ClientHealthTracker,
    private val cipherService: YouTubeCipherService,
) {
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateMutex = Mutex()
    private val resourceCache = LinkedHashMap<String, ResolvedVideoStream>()
    private val inFlight = ConcurrentHashMap<String, Deferred<ResolvedVideoStream>>()
    private val failedProfiles = ConcurrentHashMap<String, MutableMap<String, Long>>()

    /**
     * Background fire-and-forget pre-resolution for visible Home cards, Up Next, and upcoming Shorts.
     * If the user taps the card while prefetch is running, [resolve] awaits the same Deferred!
     */
    fun prefetch(videoId: String, defaultHeight: Int = 0) {
        if (videoId.isBlank()) return
        val sessionGen = innerTube.sessionSnapshot().generation
        val cacheKey = buildCacheKey(videoId, sessionGen, defaultHeight)
        if (inFlight.containsKey(cacheKey)) return
        prefetchScope.async {
            runCatching { resolve(videoId, requestedHeight = defaultHeight) }
        }
    }

    fun peekCached(videoId: String, requestedHeight: Int = 0): ResolvedVideoStream? {
        val nowMs = System.currentTimeMillis()
        val sessionGen = innerTube.sessionSnapshot().generation
        val key = buildCacheKey(videoId, sessionGen, requestedHeight)
        return synchronized(resourceCache) {
            resourceCache[key]?.takeIf { nowMs < it.expiresAtMs - CACHE_EXPIRY_SAFETY_WINDOW_MS }
        }
    }

    suspend fun resolve(
        videoId: String,
        requestedHeight: Int = 0,
        isLiveHint: Boolean = false,
        forceRefresh: Boolean = false,
    ): ResolvedVideoStream = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        val sessionGen = innerTube.sessionSnapshot().generation
        val cacheKey = buildCacheKey(videoId, sessionGen, requestedHeight)

        if (!forceRefresh) {
            stateMutex.withLock {
                synchronized(resourceCache) {
                    resourceCache[cacheKey]?.let { cached ->
                        if (nowMs < cached.expiresAtMs - CACHE_EXPIRY_SAFETY_WINDOW_MS) {
                            return@withContext cached
                        }
                        resourceCache.remove(cacheKey)
                    }
                }
            }
            inFlight[cacheKey]?.let { existing ->
                runCatching { existing.await() }.getOrNull()?.let { return@withContext it }
            }
        } else {
            stateMutex.withLock {
                synchronized(resourceCache) {
                    resourceCache.keys.removeAll { it.startsWith("$videoId:") }
                }
            }
        }

        val deferred = prefetchScope.async {
            val resolved = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                resolveUncached(videoId, requestedHeight, isLiveHint)
            } ?: throw StreamResolveException(
                reason = StreamResolveException.Reason.NETWORK,
                message = "Timed out resolving video stream"
            )
            stateMutex.withLock {
                synchronized(resourceCache) {
                    while (resourceCache.size >= MAX_CACHE_ENTRIES) {
                        resourceCache.remove(resourceCache.keys.first())
                    }
                    resourceCache[cacheKey] = resolved
                }
            }
            resolved
        }

        inFlight[cacheKey] = deferred
        try {
            deferred.await()
        } finally {
            inFlight.remove(cacheKey, deferred)
        }
    }

    suspend fun reportPlaybackFailure(
        videoId: String,
        clientName: String?,
        profileId: String?,
        httpStatus: Int?,
        isSabrAttestation: Boolean = false,
    ) {
        val untokenizedProfile403 = httpStatus == 403 && profileId?.endsWith("_nopo") == true
        if (isSabrAttestation || (httpStatus == 403 && profileId?.endsWith("__po") == true)) {
            WebPoTokenHealth.recordRejection()
        }

        val directProfile = PlaybackClientCatalog.manifests
            .firstOrNull { it.id == PlaybackClientCatalog.manifestIdFromProfileId(profileId) }
            ?.transports
            ?.contains(PlaybackTransport.DIRECT) == true

        val failureKeys = buildSet {
            if (httpStatus == 410) return@buildSet
            profileId?.takeIf { it.isNotBlank() }?.let(::add)
            if ((!untokenizedProfile403 && httpStatus == 403 && !directProfile) || isEmpty()) {
                clientName?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }

        stateMutex.withLock {
            synchronized(resourceCache) {
                resourceCache.keys.removeAll { it.startsWith("$videoId:") }
            }
        }

        if (failureKeys.isNotEmpty()) {
            val expiresAt = System.currentTimeMillis() + FAILED_PROFILE_TTL_MS
            val map = failedProfiles.getOrPut(videoId) { ConcurrentHashMap() }
            failureKeys.forEach { map[it] = expiresAt }
        }

        if (httpStatus == 403 && !untokenizedProfile403) {
            runCatching { tokenProvider?.invalidateAttestation() }
            runCatching { cipherService.refreshAfterStreamRejection() }
        }

        if (httpStatus != 410) {
            PlaybackClientCatalog.manifestIdFromProfileId(profileId)?.let { manifestId ->
                val kind = when {
                    httpStatus == 403 -> ClientFailureKind.MEDIA_FORBIDDEN
                    isSabrAttestation -> ClientFailureKind.TOKEN
                    else -> ClientFailureKind.MEDIA_FAILURE
                }
                clientHealthTracker.recordFailure(
                    manifestId,
                    kind,
                    ClientHealthScope.from(ContentHints(wantVideo = true), innerTube.hasSapCookieAuth())
                )
            }
        }
        Log.w(TAG, "Recorded failure videoId=$videoId client=$clientName profile=$profileId http=$httpStatus excluded=$failureKeys")
    }

    fun reportPlaybackSuccess(profileId: String?) {
        PlaybackClientCatalog.manifestIdFromProfileId(profileId)?.let { manifestId ->
            clientHealthTracker.recordSuccess(
                manifestId,
                ClientHealthScope.from(ContentHints(wantVideo = true), innerTube.hasSapCookieAuth())
            )
        }
    }

    suspend fun clearAll() {
        stateMutex.withLock {
            synchronized(resourceCache) {
                resourceCache.clear()
            }
        }
        failedProfiles.clear()
        WebPoTokenHealth.reset()
        runCatching { tokenProvider?.invalidateAttestation() }
    }

    private fun buildCacheKey(videoId: String, sessionGen: Long, requestedHeight: Int): String {
        val normHeight = when {
            requestedHeight == QualityOption.AUDIO_ONLY_HEIGHT -> -1
            requestedHeight <= 0 -> 1080 // Auto defaults to crisp 1080p adaptive/SABR stream
            else -> requestedHeight
        }
        return "$videoId:$sessionGen:$normHeight"
    }

    private suspend fun resolveUncached(
        videoId: String,
        requestedHeight: Int,
        isLiveHint: Boolean,
    ): ResolvedVideoStream {
        val nowMs = System.currentTimeMillis()
        val wantAudioOnly = requestedHeight == QualityOption.AUDIO_ONLY_HEIGHT
        val targetMaxHeight = when {
            wantAudioOnly -> null
            requestedHeight <= 0 -> 1080
            else -> requestedHeight
        }

        val hints = ContentHints(
            wantVideo = !wantAudioOnly,
            maxVideoHeight = targetMaxHeight,
            isLive = if (isLiveHint) true else null
        ).withStreamCapabilities(
            allowHls = true,
            allowSabr = true,
            allowBoundedRange = true,
            allowProgressive = false,
            allowWebmVideo = true
        )

        val excludedClients = failedProfiles[videoId]
            ?.filterValues { it > nowMs }
            ?.keys
            .orEmpty()

        val scope = ClientHealthScope.from(hints, innerTube.hasSapCookieAuth())
        val coolingClients = clientHealthTracker.clientsInCooldown(scope) - excludedClients
        val deferredProfiles = CUTOFF_PROFILES

        var lastFailure: StreamResolveException? = null

        suspend fun extract(exclusions: Set<String>, retryHints: ContentHints = hints): ExtractedStream? =
            try {
                extractor.extract(videoId, retryHints, exclusions, AudioQuality.AUTO)
            } catch (error: StreamResolveException) {
                if (error.reason == StreamResolveException.Reason.NETWORK) throw error
                lastFailure = error
                null
            }

        suspend fun extractPreferred(retryHints: ContentHints = hints): ExtractedStream? =
            extract(excludedClients + coolingClients + deferredProfiles, retryHints)
                ?: if (coolingClients.isNotEmpty()) {
                    extract(
                        excludedClients + deferredProfiles +
                            PlaybackClientCatalog.manifests
                                .filterNot { it.id in coolingClients || it.client.clientName in coolingClients }
                                .flatMap { listOf("${it.id}__po", "${it.id}__nopo") },
                        retryHints
                    )
                } else {
                    null
                }

        suspend fun extractAutomatic(): ExtractedStream? = coroutineScope {
            suspend fun attempt(retryHints: ContentHints): Result<ExtractedStream?> =
                try {
                    Result.success(extractPreferred(retryHints))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                }

            val direct = async { attempt(hints) }
            var sabr: Deferred<Result<ExtractedStream?>>? = null
            try {
                withTimeoutOrNull(DIRECT_FAST_TIMEOUT_MS) { direct.await() }
                    ?.let { res ->
                        res.getOrNull()?.let { return@coroutineScope it }
                    }
                sabr = async { attempt(hints.copy(sabrFirst = true)) }
                val pending = mutableListOf(direct, sabr)
                var failure: Throwable? = null
                while (pending.isNotEmpty()) {
                    val (completed, result) = select {
                        pending.forEach { candidate -> candidate.onAwait { candidate to it } }
                    }
                    pending.remove(completed)
                    result.getOrNull()?.let { return@coroutineScope it }
                    result.exceptionOrNull()?.let { failure = it }
                }
                failure?.let { Log.w(TAG, "Automatic race exception: ${it.message}") }
                null
            } finally {
                direct.cancel()
                sabr?.cancel()
            }
        }

        // 1. Primary Engine: InnerTubeX (Direct + BotGuard PoToken + JS Cipher + SABR Video/Audio + HLS)
        val innerTubeStream = withTimeoutOrNull(PREFERRED_CLIENT_TIMEOUT_MS) {
            extractAutomatic()
        } ?: runCatching {
            extract(
                excludedClients +
                    PlaybackClientCatalog.manifests
                        .flatMap { listOf("${it.id}__po", "${it.id}__nopo") }
                        .filterNot { it in deferredProfiles }
            )
        }.getOrNull()

        if (innerTubeStream != null) {
            Log.i(
                TAG,
                "Resolved $videoId via InnerTubeX client=${innerTubeStream.clientName} " +
                    "profile=${innerTubeStream.profileId} videoH=${innerTubeStream.videoHeight} " +
                    "sabr=${innerTubeStream.sabrBootstrap != null} sabrVideo=${innerTubeStream.sabrVideoBootstrap != null}"
            )
            return innerTubeStream.toResolvedVideoStream(videoId, requestedHeight)
        }

        // 2. Secondary Engine: NewPipeExtractor v0.27.2 (with BotGuard PoToken bridge + Rhino JS Cipher)
        resolveWithNewPipeExtractor(videoId, requestedHeight, targetMaxHeight ?: 1080, wantAudioOnly)?.let { np ->
            Log.i(TAG, "Resolved $videoId via NewPipeExtractor v0.27.2 height=${np.actualHeight} hls=${np.isHls}")
            return np
        }

        // 3. Tertiary Fallback: Android HLS manifest
        resolveAndroidHlsFallback(videoId, requestedHeight)?.let { hls ->
            Log.i(TAG, "Resolved $videoId via Android HLS fallback")
            return hls
        }

        lastFailure?.let { failure ->
            if (failure.reason == StreamResolveException.Reason.UNAVAILABLE) {
                clientHealthTracker.forgivePlayabilityFailuresSince(nowMs)
            }
            throw failure
        }

        throw StreamResolveException(
            reason = StreamResolveException.Reason.NO_PLAYABLE_STREAM,
            message = "No playable stream found for this video"
        )
    }

    private fun resolveWithNewPipeExtractor(
        videoId: String,
        requestedHeight: Int,
        targetMaxHeight: Int,
        wantAudioOnly: Boolean,
    ): ResolvedVideoStream? {
        return try {
            NetworkClient.initNewPipeIfNeeded()
            val url = "https://www.youtube.com/watch?v=$videoId"
            val info = StreamInfo.getInfo(ServiceList.YouTube, url)

            val captions = info.subtitles.orEmpty().mapNotNull { sub ->
                val content = sub.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val lang = sub.languageTag.ifBlank { sub.locale.language }.ifBlank { "en" }
                CaptionTrack(
                    baseUrl = content,
                    languageCode = lang,
                    name = sub.displayLanguageName.ifBlank { lang },
                    isAutoGenerated = sub.isAutoGenerated
                )
            }

            val videoOnly = info.videoOnlyStreams.orEmpty().filter { it.content.isNotBlank() }
            val muxed = info.videoStreams.orEmpty().filter { it.content.isNotBlank() }
            val audios = info.audioStreams.orEmpty().filter { it.content.isNotBlank() }

            val heights = (videoOnly.map { it.height } + muxed.map { it.height })
                .filter { it > 0 }
                .distinct()
                .sortedDescending()

            val ua = "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; en_US)"
            val headers = mapOf("User-Agent" to ua)

            // Live stream or HLS-first fallback
            if (info.hlsUrl.isNotBlank() && (audios.isEmpty() || info.streamType.name.contains("LIVE", ignoreCase = true))) {
                return ResolvedVideoStream(
                    videoId = videoId,
                    requestedHeight = requestedHeight,
                    actualHeight = heights.firstOrNull { it <= targetMaxHeight } ?: 720,
                    audioUrl = info.hlsUrl,
                    videoUrl = if (wantAudioOnly) null else info.hlsUrl,
                    headers = headers,
                    audioMimeType = "application/x-mpegURL",
                    videoMimeType = if (wantAudioOnly) null else "application/x-mpegURL",
                    durationSeconds = info.duration.takeIf { it > 0L },
                    availableVideoHeights = heights.ifEmpty { listOf(1080, 720, 480, 360, 240, 144) },
                    captions = captions,
                    title = info.name.orEmpty(),
                    author = info.uploaderName.orEmpty(),
                    thumbnailUrl = info.thumbnails.lastOrNull()?.url.orEmpty(),
                    isLive = info.streamType.name.contains("LIVE", ignoreCase = true),
                    clientName = "NEWPIPE_HLS",
                    profileId = "NEWPIPE_HLS",
                    requireBoundedRange = false,
                    expiresAtMs = System.currentTimeMillis() + FALLBACK_RESOURCE_TTL_MS
                )
            }

            val bestAudio = audios.maxByOrNull { it.averageBitrate }
            if (wantAudioOnly && bestAudio != null) {
                return ResolvedVideoStream(
                    videoId = videoId,
                    requestedHeight = requestedHeight,
                    actualHeight = 0,
                    audioUrl = bestAudio.content,
                    videoUrl = null,
                    headers = headers,
                    audioItag = bestAudio.itagItem?.id,
                    audioMimeType = bestAudio.format?.mimeType,
                    audioBitrate = bestAudio.averageBitrate.takeIf { it > 0 },
                    durationSeconds = info.duration.takeIf { it > 0L },
                    availableVideoHeights = heights,
                    captions = captions,
                    title = info.name.orEmpty(),
                    author = info.uploaderName.orEmpty(),
                    thumbnailUrl = info.thumbnails.lastOrNull()?.url.orEmpty(),
                    clientName = "NEWPIPE_AUDIO",
                    profileId = "NEWPIPE_AUDIO",
                    requireBoundedRange = false,
                    expiresAtMs = System.currentTimeMillis() + FALLBACK_RESOURCE_TTL_MS
                )
            }

            val chosenVideoOnly = videoOnly
                .filter { it.height in 1..targetMaxHeight }
                .maxWithOrNull(compareBy<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }.thenBy { it.bitrate })
                ?: videoOnly.minByOrNull { kotlin.math.abs(it.height - targetMaxHeight) }

            if (chosenVideoOnly != null && bestAudio != null) {
                return ResolvedVideoStream(
                    videoId = videoId,
                    requestedHeight = requestedHeight,
                    actualHeight = chosenVideoOnly.height,
                    audioUrl = bestAudio.content,
                    videoUrl = chosenVideoOnly.content,
                    headers = headers,
                    audioItag = bestAudio.itagItem?.id,
                    videoItag = chosenVideoOnly.itagItem?.id,
                    audioMimeType = bestAudio.format?.mimeType,
                    videoMimeType = chosenVideoOnly.format?.mimeType,
                    audioBitrate = bestAudio.averageBitrate.takeIf { it > 0 },
                    videoBitrate = chosenVideoOnly.bitrate.takeIf { it > 0 },
                    durationSeconds = info.duration.takeIf { it > 0L },
                    availableVideoHeights = heights,
                    captions = captions,
                    title = info.name.orEmpty(),
                    author = info.uploaderName.orEmpty(),
                    thumbnailUrl = info.thumbnails.lastOrNull()?.url.orEmpty(),
                    clientName = "NEWPIPE_ADAPTIVE",
                    profileId = "NEWPIPE_ADAPTIVE",
                    requireBoundedRange = false,
                    expiresAtMs = System.currentTimeMillis() + FALLBACK_RESOURCE_TTL_MS
                )
            }

            val chosenMuxed = muxed
                .filter { it.height in 1..targetMaxHeight }
                .maxByOrNull { it.height }
                ?: muxed.firstOrNull()
            if (chosenMuxed != null) {
                return ResolvedVideoStream(
                    videoId = videoId,
                    requestedHeight = requestedHeight,
                    actualHeight = chosenMuxed.height,
                    audioUrl = chosenMuxed.content,
                    videoUrl = chosenMuxed.content,
                    headers = headers,
                    videoMimeType = chosenMuxed.format?.mimeType,
                    durationSeconds = info.duration.takeIf { it > 0L },
                    availableVideoHeights = heights,
                    captions = captions,
                    title = info.name.orEmpty(),
                    author = info.uploaderName.orEmpty(),
                    thumbnailUrl = info.thumbnails.lastOrNull()?.url.orEmpty(),
                    isMuxedSingleStream = true,
                    clientName = "NEWPIPE_MUXED",
                    profileId = "NEWPIPE_MUXED",
                    requireBoundedRange = false,
                    expiresAtMs = System.currentTimeMillis() + FALLBACK_RESOURCE_TTL_MS
                )
            }

            if (info.hlsUrl.isNotBlank()) {
                return ResolvedVideoStream(
                    videoId = videoId,
                    requestedHeight = requestedHeight,
                    actualHeight = 720,
                    audioUrl = info.hlsUrl,
                    videoUrl = if (wantAudioOnly) null else info.hlsUrl,
                    headers = headers,
                    audioMimeType = "application/x-mpegURL",
                    videoMimeType = if (wantAudioOnly) null else "application/x-mpegURL",
                    durationSeconds = info.duration.takeIf { it > 0L },
                    availableVideoHeights = listOf(1080, 720, 480, 360, 240, 144),
                    captions = captions,
                    title = info.name.orEmpty(),
                    author = info.uploaderName.orEmpty(),
                    thumbnailUrl = info.thumbnails.lastOrNull()?.url.orEmpty(),
                    clientName = "NEWPIPE_HLS",
                    profileId = "NEWPIPE_HLS",
                    requireBoundedRange = false,
                    expiresAtMs = System.currentTimeMillis() + FALLBACK_RESOURCE_TTL_MS
                )
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "NewPipeExtractor fallback failed for $videoId: ${e.message}")
            null
        }
    }

    private suspend fun resolveAndroidHlsFallback(
        videoId: String,
        requestedHeight: Int,
    ): ResolvedVideoStream? =
        try {
            val responseText = innerTube.player(YouTubeClient.ANDROID, videoId)
                .bodyAsTextLimited(4 * 1024 * 1024)
            val root = NetworkClient.sharedJson.parseToJsonElement(responseText).jsonObject
            val hlsUrl = (root["streamingData"] as? JsonObject)
                ?.get("hlsManifestUrl")
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
                ?.takeIf { it.isNotBlank() }
                ?: return null
            val durationSec = (root["videoDetails"] as? JsonObject)
                ?.get("lengthSeconds")
                ?.let { (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull() }
            ResolvedVideoStream(
                videoId = videoId,
                requestedHeight = requestedHeight,
                actualHeight = if (requestedHeight > 0) requestedHeight else 720,
                audioUrl = hlsUrl,
                videoUrl = if (requestedHeight == QualityOption.AUDIO_ONLY_HEIGHT) null else hlsUrl,
                headers = mapOf("User-Agent" to YouTubeClient.ANDROID.userAgent),
                audioMimeType = "application/x-mpegURL",
                videoMimeType = "application/x-mpegURL",
                durationSeconds = durationSec,
                availableVideoHeights = listOf(1080, 720, 480, 360, 240, 144),
                clientName = YouTubeClient.ANDROID.clientName,
                profileId = "ANDROID_HLS",
                requireBoundedRange = false,
                expiresAtMs = System.currentTimeMillis() + FALLBACK_RESOURCE_TTL_MS,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Android HLS fallback failed: ${e::class.simpleName}")
            null
        }

    private fun ExtractedStream.toResolvedVideoStream(
        videoId: String,
        requestedHeight: Int,
    ): ResolvedVideoStream {
        val audioBootstrap = sabrBootstrap
        val videoBootstrap = sabrVideoBootstrap
        val tokenSupplier = (audioBootstrap ?: videoBootstrap)
            ?.takeIf { it.poToken == null }
            ?.let { buildSabrTokenSupplier(it, profileId) }
        val attestationReported = AtomicBoolean(false)
        val expiryMs = expiresAt?.toEpochMilliseconds()
            ?: (System.currentTimeMillis() + FALLBACK_RESOURCE_TTL_MS)

        val sortedHeights = availableVideoHeights
            .filter { it > 0 }
            .distinct()
            .sortedDescending()
            .ifEmpty {
                videoHeight?.takeIf { it > 0 }?.let { listOf(it) }
                    ?: listOf(1080, 720, 480, 360, 240, 144)
            }

        return ResolvedVideoStream(
            videoId = videoId,
            requestedHeight = requestedHeight,
            actualHeight = videoHeight ?: (if (requestedHeight > 0) requestedHeight else 720),
            audioUrl = audioUrl,
            videoUrl = if (requestedHeight == QualityOption.AUDIO_ONLY_HEIGHT) null else videoUrl,
            headers = headers,
            audioContentLength = contentLengthBytes ?: audioBootstrap?.contentLengthBytes,
            videoContentLength = videoContentLengthBytes ?: videoBootstrap?.selectedVideoContentLengthBytes,
            audioItag = itag,
            videoItag = videoItag,
            audioMimeType = mimeType ?: audioBootstrap?.mimeType,
            videoMimeType = videoMimeType,
            audioBitrate = bitrate,
            videoBitrate = videoBitrate,
            durationSeconds = mediaMetadata?.durationSeconds ?: audioBootstrap?.durationMs?.div(1000L),
            availableVideoHeights = sortedHeights,
            title = mediaMetadata?.title.orEmpty(),
            author = mediaMetadata?.author.orEmpty(),
            channelId = mediaMetadata?.channelId.orEmpty(),
            thumbnailUrl = mediaMetadata?.thumbnails?.lastOrNull()?.url.orEmpty(),
            clientName = clientName,
            profileId = profileId,
            requireBoundedRange = requireBoundedRange,
            useRangeChunks = useRangeChunks,
            rangeChunkSizeBytes = rangeChunkSizeBytes,
            expiresAtMs = expiryMs,
            playbackTracking = playbackTracking,
            sabrAudioBootstrap = audioBootstrap,
            sabrVideoBootstrap = if (requestedHeight == QualityOption.AUDIO_ONLY_HEIGHT) null else videoBootstrap,
            sabrTokenSupplier = tokenSupplier,
            onSabrAttestationPending = if (audioBootstrap != null || videoBootstrap != null) {
                {
                    if (attestationReported.compareAndSet(false, true)) {
                        WebPoTokenHealth.recordRejection()
                    }
                }
            } else {
                null
            },
        )
    }

    private fun buildSabrTokenSupplier(
        bootstrap: SabrBootstrap,
        profileId: String,
    ): (suspend () -> ByteArray?)? {
        if (bootstrap.poToken != null || tokenProvider == null) return null
        val manifest = PlaybackClientCatalog.findManifest(profileId.substringBefore("__")) ?: return null
        val kinds = manifest.poTokens.gvs.providers.ifEmpty { setOf(PoTokenProviderKind.WEBPAGE_ATTESTATION) }
        if (kinds.none { it in tokenProvider.capabilities.providers }) return null
        val session = innerTube.sessionSnapshot()
        val mintMutex = Mutex()
        return supplier@{
            mintMutex.withLock {
                if (innerTube.sessionSnapshot().generation != session.generation) return@supplier null
                val visitor = bootstrap.tokenVisitorData?.takeIf(String::isNotBlank)
                    ?: session.visitorData?.takeIf(String::isNotBlank)
                    ?: innerTube.fetchFreshVisitorData(session)
                    ?: return@supplier null
                val cookie = session.cookie.takeIf { manifest.request.cookies }
                val result = tokenProvider.peekCachedPoToken(bootstrap.videoId, visitor, cookie)
                    ?: tokenProvider.getPoToken(bootstrap.videoId, visitor, cookie)
                if (result?.visitorData != visitor) return@supplier null
                val token = result.streamingDataToken
                if (token.isBlank() || token.length > 21848) return@supplier null
                val standard = token.replace('-', '+').replace('_', '/')
                val padded = standard.padEnd(standard.length + (4 - standard.length % 4) % 4, '=')
                Base64.decode(padded).takeIf { it.isNotEmpty() && it.size <= 16 * 1024 }
            }
        }
    }

    companion object {
        private const val TAG = "VideoStreamResolver"
        private const val RESOLVE_TIMEOUT_MS = 38_000L
        private const val DIRECT_FAST_TIMEOUT_MS = 4_500L
        private const val PREFERRED_CLIENT_TIMEOUT_MS = 22_000L
        private const val FAILED_PROFILE_TTL_MS = 120_000L
        private const val FALLBACK_RESOURCE_TTL_MS = 5 * 60_000L
        private const val CACHE_EXPIRY_SAFETY_WINDOW_MS = 15_000L
        private const val MAX_CACHE_ENTRIES = 36
        private val CUTOFF_PROFILES = setOf("VISIONOS_0_1__nopo", "VISIONOS_SABR__nopo")
    }
}
