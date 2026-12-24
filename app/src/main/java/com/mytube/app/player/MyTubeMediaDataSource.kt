package com.mytube.app.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.mytube.app.data.NetworkClient
import com.mytube.app.data.stream.MyTubeStreamEngine
import com.mytube.app.data.stream.ResolvedVideoStream
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Pools SeekableMediaSource instances (for both Video and Audio tracks across MergingMediaSource)
 * so ExoPlayer container probing and seeking never tear down active SABR or HTTP Range streams.
 */
class ActiveStreamPool(private val maxEntries: Int = 6) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, SeekableMediaSource>(8, 0.75f, true)

    fun getOrCreate(poolKey: String, factory: () -> SeekableMediaSource): SeekableMediaSource {
        synchronized(lock) {
            entries[poolKey]?.let { existing ->
                if (existing.streamFailure == null) return existing
                entries.remove(poolKey)
                runCatching { existing.close() }
            }
            val created = factory()
            entries[poolKey] = created
            while (entries.size > maxEntries) {
                val oldestKey = entries.keys.first()
                if (oldestKey == poolKey) break
                val oldest = entries.remove(oldestKey)
                runCatching { oldest?.close() }
            }
            return created
        }
    }

    fun evictVideo(videoId: String) {
        synchronized(lock) {
            val matching = entries.keys.filter { it.contains(":$videoId:") }
            matching.forEach { k ->
                entries.remove(k)?.let { runCatching { it.close() } }
            }
        }
    }

    fun closeAll() {
        synchronized(lock) {
            entries.values.forEach { runCatching { it.close() } }
            entries.clear()
        }
    }
}

@OptIn(UnstableApi::class)
class MyTubeMediaDataSource(
    private val context: Context,
    private val activeStreams: ConcurrentHashMap<String, ResolvedVideoStream>,
    private val streamPool: ActiveStreamPool,
    private val playbackClockMs: () -> Long,
) : BaseDataSource(/* isNetwork = */ true) {

    private var delegateDataSource: DataSource? = null
    private var currentUri: Uri = Uri.EMPTY

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        val scheme = dataSpec.uri.scheme.orEmpty()

        if (scheme != SCHEME_VIDEO && scheme != SCHEME_AUDIO) {
            val okSource = OkHttpDataSource.Factory(NetworkClient.hlsHttpClient)
                .setDefaultRequestProperties(dataSpec.httpRequestHeaders)
                .createDataSource()
            delegateDataSource = okSource
            return okSource.open(dataSpec)
        }

        val isVideoTrack = scheme == SCHEME_VIDEO
        val videoId = dataSpec.uri.host.orEmpty()
        val reqHeight = dataSpec.uri.getQueryParameter("h")?.toIntOrNull() ?: 0
        val streamKey = "$videoId:$reqHeight"

        val resolved = activeStreams[streamKey] ?: try {
            runBlocking {
                MyTubeStreamEngine.streamResolver.resolve(
                    videoId = videoId,
                    requestedHeight = reqHeight
                )
            }.also { activeStreams[streamKey] = it }
        } catch (e: Exception) {
            throw IOException(e.message ?: "Failed to resolve media stream", e)
        }

        val poolKey = "${if (isVideoTrack) "V" else "A"}:$videoId:${resolved.actualHeight}:${resolved.profileId}"

        // 1. SABR Video or SABR Audio
        if (isVideoTrack && resolved.isSabrVideo) {
            val bootstrap = resolved.sabrVideoBootstrap ?: throw IOException("Missing SABR video bootstrap")
            val sabrSource = streamPool.getOrCreate(poolKey) {
                SabrInputStream(
                    mediaSize = bootstrap.selectedVideoContentLengthBytes ?: resolved.videoContentLength,
                    expectedDurationMs = bootstrap.durationMs,
                    externalClockMs = playbackClockMs,
                    streamFactory = { initial, pos ->
                        sabrVideoPlaybackChunks(
                            httpClient = MyTubeStreamEngine.httpClient,
                            bootstrap = bootstrap,
                            playbackPositionMs = pos,
                            initialPlayerTimeMs = initial,
                            tokenSupplier = resolved.sabrTokenSupplier,
                            onAttestationPending = resolved.onSabrAttestationPending,
                        )
                    },
                    tempDirectory = context.cacheDir,
                )
            }
            val wrapped = BufferedMediaDataSource(SeekableMediaDataSource(sabrSource, isNetwork = true))
            delegateDataSource = wrapped
            return wrapped.open(dataSpec)
        }

        if (!isVideoTrack && resolved.isSabrAudio) {
            val bootstrap = resolved.sabrAudioBootstrap ?: throw IOException("Missing SABR audio bootstrap")
            val sabrSource = streamPool.getOrCreate(poolKey) {
                SabrInputStream(
                    mediaSize = bootstrap.contentLengthBytes ?: resolved.audioContentLength,
                    expectedDurationMs = bootstrap.durationMs,
                    externalClockMs = playbackClockMs,
                    streamFactory = { initial, pos ->
                        sabrAudioPlaybackChunks(
                            httpClient = MyTubeStreamEngine.httpClient,
                            bootstrap = bootstrap,
                            playbackPositionMs = pos,
                            initialPlayerTimeMs = initial,
                            tokenSupplier = resolved.sabrTokenSupplier,
                            onAttestationPending = resolved.onSabrAttestationPending,
                        )
                    },
                    tempDirectory = context.cacheDir,
                )
            }
            val wrapped = BufferedMediaDataSource(SeekableMediaDataSource(sabrSource, isNetwork = true))
            delegateDataSource = wrapped
            return wrapped.open(dataSpec)
        }

        // 2. Direct HTTPS Video or Audio stream (bounded HTTP range chunks with automatic 403 URL renewal)
        val targetUrl = (if (isVideoTrack) resolved.videoUrl else resolved.audioUrl)
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("Missing ${if (isVideoTrack) "video" else "audio"} URL")
        val contentLength = (if (isVideoTrack) resolved.videoContentLength else resolved.audioContentLength) ?: 0L
        val bitrate = if (isVideoTrack) resolved.videoBitrate else resolved.audioBitrate

        if (targetUrl.startsWith("https://") && contentLength > 0L) {
            val chunkBytes = computeChunkSize(resolved, bitrate, contentLength, isVideoTrack)
            val rangeSource = streamPool.getOrCreate(poolKey) {
                HttpRangeInputStream(
                    httpClient = NetworkClient.directMediaHttpClient,
                    url = targetUrl,
                    requestHeaders = resolved.headers,
                    mediaSize = contentLength,
                    chunkSize = chunkBytes,
                    prefetchAhead = true,
                    targetRequestDurationMs = if (isVideoTrack) 8_000L else 10_000L,
                    renewUrl = {
                        val fresh = runCatching {
                            MyTubeStreamEngine.streamResolver.reportPlaybackFailure(
                                videoId = videoId,
                                clientName = resolved.clientName,
                                profileId = resolved.profileId,
                                httpStatus = 403
                            )
                            MyTubeStreamEngine.streamResolver.resolve(
                                videoId = videoId,
                                requestedHeight = reqHeight,
                                forceRefresh = true
                            )
                        }.getOrNull()
                        val renewedUrl = if (isVideoTrack) fresh?.videoUrl else fresh?.audioUrl
                        if (fresh != null && !fresh.isHls && !fresh.isSabrAudio && !renewedUrl.isNullOrBlank()) {
                            activeStreams[streamKey] = fresh
                            renewedUrl to fresh.headers
                        } else {
                            null
                        }
                    }
                )
            }
            val wrapped = BufferedMediaDataSource(SeekableMediaDataSource(rangeSource, isNetwork = true))
            delegateDataSource = wrapped
            return wrapped.open(dataSpec)
        }

        // 3. Direct OkHttpDataSource fallback when content-length is unspecified
        val okSource = OkHttpDataSource.Factory(NetworkClient.hlsHttpClient)
            .setDefaultRequestProperties(resolved.headers)
            .createDataSource()
        delegateDataSource = okSource
        val updatedSpec = dataSpec.buildUpon()
            .setUri(Uri.parse(targetUrl))
            .setHttpRequestHeaders(resolved.headers)
            .build()
        return okSource.open(updatedSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegateDataSource?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri = currentUri

    override fun close() {
        runCatching { delegateDataSource?.close() }
        delegateDataSource = null
    }

    private fun computeChunkSize(
        resolved: ResolvedVideoStream,
        bitrate: Int?,
        contentLength: Long,
        isVideo: Boolean,
    ): Int {
        val maxCap = if (isVideo) 2_097_152L else resolved.rangeChunkSizeBytes.coerceIn(131_072L, 1_048_576L)
        val minCap = if (isVideo) 262_144L else 131_072L
        val duration = resolved.durationSeconds?.takeIf { it > 0L }
        val bytesPerSec = bitrate?.takeIf { it > 0 }?.let { it.toLong() / 8L }
            ?: if (duration != null) contentLength / duration else null
        val targetSec = if (isVideo) 8L else 30L
        val computed = bytesPerSec?.times(targetSec)?.coerceIn(minCap, maxCap) ?: maxCap
        return computed.toInt()
    }

    class Factory(
        private val context: Context,
        private val activeStreams: ConcurrentHashMap<String, ResolvedVideoStream>,
        private val streamPool: ActiveStreamPool,
        private val playbackClockMs: () -> Long,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            MyTubeMediaDataSource(context.applicationContext, activeStreams, streamPool, playbackClockMs)
    }

    companion object {
        const val SCHEME_VIDEO = "mytube-video"
        const val SCHEME_AUDIO = "mytube-audio"

        fun videoUri(videoId: String, requestedHeight: Int): Uri =
            Uri.parse("$SCHEME_VIDEO://$videoId?h=$requestedHeight")

        fun audioUri(videoId: String, requestedHeight: Int): Uri =
            Uri.parse("$SCHEME_AUDIO://$videoId?h=$requestedHeight")
    }
}

@OptIn(UnstableApi::class)
private class SeekableMediaDataSource(
    private val source: SeekableMediaSource,
    isNetwork: Boolean,
) : BaseDataSource(isNetwork) {
    private var opened = false
    private var uri = Uri.EMPTY
    private var readPosition = 0L
    private var bytesRemaining = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        source.seekToMediaPosition(dataSpec.position)
        readPosition = dataSpec.position
        val available = source.mediaSize?.minus(dataSpec.position)?.coerceAtLeast(0L)
        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> available?.let { minOf(it, dataSpec.length) } ?: dataSpec.length
            available != null -> available
            else -> C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val requested = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesRemaining).toInt()
        }
        val count = source.readAtMediaPosition(readPosition, buffer, offset, requested)
        if (count <= 0) return C.RESULT_END_OF_INPUT
        readPosition += count
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= count
        bytesTransferred(count)
        return count
    }

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    override fun getUri(): Uri = uri
}

@OptIn(UnstableApi::class)
private class BufferedMediaDataSource(
    private val upstream: DataSource,
) : DataSource by upstream {
    private val bytes = ByteArray(16 * 1024)
    private var position = 0
    private var limit = 0

    override fun open(dataSpec: DataSpec): Long {
        position = 0
        limit = 0
        return upstream.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position == limit) {
            if (length >= bytes.size) return upstream.read(buffer, offset, length)
            val count = upstream.read(bytes, 0, bytes.size)
            if (count == C.RESULT_END_OF_INPUT) return count
            position = 0
            limit = count
        }
        val count = minOf(length, limit - position)
        bytes.copyInto(buffer, offset, position, position + count)
        position += count
        return count
    }
}
