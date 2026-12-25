package io.github.aedev.flow.data.local

/** How much each on-disk cache may hold, as read from the size settings. */
data class MediaCacheLimits(
    /** The video and Shorts cache; 0 means unlimited. */
    val videoBytes: Long,
    /** The song and animated artwork cache; 0 means unlimited. */
    val musicBytes: Long,
    /** The image cache; null leaves the size to Coil. */
    val artworkBytes: Long?,
) {
    companion object {
        val DEFAULT =
            MediaCacheLimits(
                videoBytes = MediaCacheSizes.mediaBytes(MediaCacheSizes.DEFAULT_MEDIA_MB),
                musicBytes = MediaCacheSizes.mediaBytes(MediaCacheSizes.DEFAULT_MEDIA_MB),
                artworkBytes = MediaCacheSizes.artworkBytes(MediaCacheSizes.ARTWORK_AUTOMATIC_MB),
            )
    }
}

/** The size settings of the media and image caches, in megabytes as stored. */
object MediaCacheSizes {
    const val UNLIMITED_MB = 0
    const val ARTWORK_AUTOMATIC_MB = 0
    const val DEFAULT_MEDIA_MB = 48
    const val MAX_MEDIA_CAP_MB = 64
    const val MAX_ARTWORK_CAP_MB = 32

    val MEDIA_OPTIONS_MB = listOf(16, 32, 48, 64)

    /** The range a typed-in size may take (#1660). */
    const val CUSTOM_MIN_MB = 16
    const val CUSTOM_MAX_MB = 64
    val ARTWORK_OPTIONS_MB = listOf(ARTWORK_AUTOMATIC_MB, 16, 24, 32)

    private const val BYTES_PER_MB = 1024L * 1024L

    /** Strictly capped at [MAX_MEDIA_CAP_MB] so disk cache never bloats. */
    fun mediaBytes(megabytes: Int): Long {
        val clamped = if (megabytes <= UNLIMITED_MB) DEFAULT_MEDIA_MB else megabytes.coerceIn(CUSTOM_MIN_MB, MAX_MEDIA_CAP_MB)
        return clamped * BYTES_PER_MB
    }

    fun artworkBytes(megabytes: Int): Long {
        val clamped = if (megabytes <= ARTWORK_AUTOMATIC_MB) MAX_ARTWORK_CAP_MB else megabytes.coerceIn(16, MAX_ARTWORK_CAP_MB)
        return clamped * BYTES_PER_MB
    }
}
