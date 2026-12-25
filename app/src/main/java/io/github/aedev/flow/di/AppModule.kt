package io.github.aedev.flow.di

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.util.DebugLogger
import coil3.video.VideoFrameDecoder
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.aedev.flow.BuildConfig
import io.github.aedev.flow.data.images.DrawnSizeImageInterceptor
import io.github.aedev.flow.data.localmedia.MediaRetrieverDecoderFactory
import io.github.aedev.flow.data.localmedia.MediaStoreThumbnailFetcher
import io.github.aedev.flow.data.recommendation.FlowNeuroEngine
import io.github.aedev.flow.innertube.YouTube
import io.github.aedev.flow.player.cache.PlayerCacheManager
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import javax.inject.Singleton

/** The image cache folder under the app's cache directory. */
const val IMAGE_CACHE_DIR = "image_cache"

private const val AUTOMATIC_DISK_SHARE = 0.02

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun provideYouTube(): YouTube = YouTube

    /** Delegates to the legacy singleton so injected consumers share the one engine the app already runs. */
    @Provides
    @Singleton
    fun provideFlowNeuroEngine(
        @ApplicationContext context: Context,
    ): FlowNeuroEngine = FlowNeuroEngine.getInstance(context)

    @Provides
    @Singleton
    fun provideImageLoader(
        @ApplicationContext context: Context,
        @ImageClient imageClient: OkHttpClient,
    ): ImageLoader =
        ImageLoader
            .Builder(context)
            .components {
                add(DrawnSizeImageInterceptor())
                add(OkHttpNetworkFetcherFactory(callFactory = { imageClient }))
                add(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) AnimatedImageDecoder.Factory() else GifDecoder.Factory())
                add(MediaRetrieverDecoderFactory(VideoFrameDecoder.Factory()))
                add(MediaStoreThumbnailFetcher.Factory(context))
            }.memoryCache {
                MemoryCache
                    .Builder()
                    .maxSizePercent(context, 0.15)
                    .build()
            }.diskCache {
                val limit = (PlayerCacheManager.configuredLimits(context).artworkBytes ?: (32L * 1024L * 1024L))
                    .coerceAtMost(32L * 1024L * 1024L)
                DiskCache
                    .Builder()
                    .directory(context.cacheDir.resolve(IMAGE_CACHE_DIR).toOkioPath())
                    .maxSizeBytes(limit)
                    .build()
            }.crossfade(120)
            // Decode opaque thumbnails in RGB_565 for 50% lower RAM usage and jank-free 120fps scrolling.
            .allowRgb565(true)
            .apply { if (BuildConfig.DEBUG) logger(DebugLogger()) }
            .build()
}
