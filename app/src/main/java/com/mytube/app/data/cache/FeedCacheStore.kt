package com.mytube.app.data.cache

import android.content.Context
import com.mytube.app.data.NetworkClient
import com.mytube.app.data.innertube.FeedPage
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.data.innertube.WatchPageData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Instant 0ms cold-start disk + RAM cache for Home feed, Shorts feed, Subscriptions, and Watch pages.
 * Renders cached feeds immediately on startup while fresh network updates arrive in the background.
 */
object FeedCacheStore {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val watchMemoryCache = ConcurrentHashMap<String, WatchPageData>()
    private val chipFeedMemoryCache = ConcurrentHashMap<String, FeedPage>()

    @Volatile
    private var cacheDir: File? = null

    @Volatile
    var preloadedHomePage: FeedPage? = null
        private set

    @Volatile
    var preloadedShorts: List<VideoItem> = emptyList()
        private set

    @Volatile
    var preloadedSubsPage: FeedPage? = null
        private set

    fun init(context: Context) {
        val dir = File(context.applicationContext.filesDir, "mytube_feed_cache").apply { mkdirs() }
        cacheDir = dir
        ioScope.launch {
            preloadedHomePage = readJson<FeedPage>(File(dir, "home_feed.json"))
            preloadedShorts = readJson<List<VideoItem>>(File(dir, "shorts_feed.json")).orEmpty()
            preloadedSubsPage = readJson<FeedPage>(File(dir, "subs_feed.json"))
        }
    }

    fun getHomeSnapshot(): FeedPage? {
        preloadedHomePage?.let { return it }
        val dir = cacheDir ?: return null
        return readJson<FeedPage>(File(dir, "home_feed.json"))?.also { preloadedHomePage = it }
    }

    fun saveHomeSnapshot(page: FeedPage) {
        if (page.videos.isEmpty() && page.shorts.isEmpty()) return
        val compact = page.copy(
            videos = page.videos.take(30),
            shorts = page.shorts.take(20)
        )
        preloadedHomePage = compact
        val dir = cacheDir ?: return
        ioScope.launch {
            writeJson(File(dir, "home_feed.json"), compact)
        }
    }

    fun getShortsSnapshot(): List<VideoItem> {
        if (preloadedShorts.isNotEmpty()) return preloadedShorts
        val dir = cacheDir ?: return emptyList()
        return readJson<List<VideoItem>>(File(dir, "shorts_feed.json")).orEmpty().also {
            preloadedShorts = it
        }
    }

    fun saveShortsSnapshot(shorts: List<VideoItem>) {
        if (shorts.isEmpty()) return
        val compact = shorts.take(30)
        preloadedShorts = compact
        val dir = cacheDir ?: return
        ioScope.launch {
            writeJson(File(dir, "shorts_feed.json"), compact)
        }
    }

    fun getSubsSnapshot(): FeedPage? {
        preloadedSubsPage?.let { return it }
        val dir = cacheDir ?: return null
        return readJson<FeedPage>(File(dir, "subs_feed.json"))?.also { preloadedSubsPage = it }
    }

    fun saveSubsSnapshot(page: FeedPage) {
        if (page.videos.isEmpty() && page.channels.isEmpty()) return
        val compact = page.copy(
            videos = page.videos.take(30),
            channels = page.channels.take(40)
        )
        preloadedSubsPage = compact
        val dir = cacheDir ?: return
        ioScope.launch {
            writeJson(File(dir, "subs_feed.json"), compact)
        }
    }

    fun getChipFeed(chipTitle: String): FeedPage? = chipFeedMemoryCache[chipTitle]

    fun putChipFeed(chipTitle: String, page: FeedPage) {
        if (page.videos.isNotEmpty()) {
            chipFeedMemoryCache[chipTitle] = page
        }
    }

    fun getWatchPage(videoId: String): WatchPageData? = watchMemoryCache[videoId]

    fun putWatchPage(videoId: String, data: WatchPageData) {
        if (watchMemoryCache.size >= 40) {
            watchMemoryCache.keys.firstOrNull()?.let { watchMemoryCache.remove(it) }
        }
        watchMemoryCache[videoId] = data
    }

    fun clearAccountCaches() {
        preloadedSubsPage = null
        chipFeedMemoryCache.clear()
        val dir = cacheDir ?: return
        ioScope.launch {
            runCatching { File(dir, "subs_feed.json").delete() }
        }
    }

    private inline fun <reified T> readJson(file: File): T? {
        if (!file.exists()) return null
        return runCatching {
            NetworkClient.sharedJson.decodeFromString<T>(file.readText())
        }.getOrNull()
    }

    private inline fun <reified T> writeJson(file: File, value: T) {
        runCatching {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(NetworkClient.sharedJson.encodeToString(value))
            tmp.renameTo(file)
        }
    }
}
