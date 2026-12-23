package com.mytube.app.data.innertube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

object InnerTubeClient {

    private const val BASE_URL = "https://www.youtube.com/youtubei/v1"
    private const val CLIENT_NAME = "WEB"
    private const val CLIENT_VERSION = "2.20261118.01.00"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun buildContext(): JSONObject {
        val rawCountry = Locale.getDefault().country.uppercase(Locale.US)
        val country = if (rawCountry.length == 2) rawCountry else "US"
        return JSONObject().put(
            "client",
            JSONObject()
                .put("clientName", CLIENT_NAME)
                .put("clientVersion", CLIENT_VERSION)
                .put("hl", "en")
                .put("gl", country)
        )
    }

    suspend fun getHomeFeed(): List<VideoItem> = withContext(Dispatchers.IO) {
        // 1. සාමාන්‍ය Home feed එක try කිරීම
        val homeVideos = runCatching { browse("FEwhat_to_watch") }.getOrDefault(emptyList())
        if (homeVideos.isNotEmpty()) return@withContext homeVideos

        // 2. Logged-out නිසා Home හිස් නම් YouTube Music/Popular feed හෝ Search හරහා load කිරීම
        val searchFallback = search("trending videos")
        if (searchFallback.isNotEmpty()) return@withContext searchFallback

        search("music")
    }

    suspend fun browse(browseId: String): List<VideoItem> = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("context", buildContext())
            .put("browseId", browseId)
        val root = postJson("$BASE_URL/browse?prettyPrint=false", payload)
        extractVideos(root)
    }

    suspend fun search(query: String): List<VideoItem> = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("context", buildContext())
            .put("query", query)
        val root = postJson("$BASE_URL/search?prettyPrint=false", payload)
        extractVideos(root)
    }

    private fun postJson(url: String, payload: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/json")
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", CLIENT_VERSION)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val apiMsg = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("")
                val detail = if (apiMsg.isNotBlank()) " ($apiMsg)" else ""
                throw IOException("InnerTube HTTP ${response.code}$detail")
            }
            if (body.isBlank()) throw IOException("Empty response")
            return JSONObject(body)
        }
    }

    private fun extractVideos(root: JSONObject): List<VideoItem> {
        val results = ArrayList<VideoItem>(32)
        val seenIds = HashSet<String>(32)
        walkJson(root, results, seenIds)
        return results
    }

    private fun walkJson(
        node: Any?,
        results: MutableList<VideoItem>,
        seenIds: MutableSet<String>
    ) {
        when (node) {
            is JSONObject -> {
                val renderer = node.optJSONObject("videoRenderer")
                    ?: node.optJSONObject("gridVideoRenderer")
                    ?: node.optJSONObject("compactVideoRenderer")

                if (renderer != null) {
                    parseStandardRenderer(renderer)?.let { item ->
                        if (seenIds.add(item.videoId)) results.add(item)
                    }
                    return
                }

                val lockup = node.optJSONObject("lockupViewModel")
                if (lockup != null) {
                    parseLockupViewModel(lockup)?.let { item ->
                        if (seenIds.add(item.videoId)) results.add(item)
                    }
                    return
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    walkJson(node.opt(keys.next()), results, seenIds)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    walkJson(node.opt(i), results, seenIds)
                }
            }
        }
    }

    private fun parseStandardRenderer(obj: JSONObject): VideoItem? {
        val videoId = obj.optString("videoId")
        if (videoId.length != 11) return null

        val title = readText(obj.optJSONObject("title"))
        if (title.isBlank()) return null

        val channel = readText(obj.optJSONObject("ownerText"))
            .ifBlank { readText(obj.optJSONObject("longBylineText")) }
            .ifBlank { readText(obj.optJSONObject("shortBylineText")) }

        val views = readText(obj.optJSONObject("shortViewCountText"))
            .ifBlank { readText(obj.optJSONObject("viewCountText")) }

        val published = readText(obj.optJSONObject("publishedTimeText"))
        val duration = readText(obj.optJSONObject("lengthText"))

        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = channel,
            viewCount = views,
            publishedTime = published,
            duration = duration,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        )
    }

    private fun parseLockupViewModel(obj: JSONObject): VideoItem? {
        val videoId = obj.optString("contentId")
        if (videoId.length != 11) return null

        val meta = obj.optJSONObject("metadata")
            ?.optJSONObject("lockupMetadataViewModel") ?: return null

        val title = meta.optJSONObject("title")?.optString("content").orEmpty()
        if (title.isBlank()) return null

        val metaParts = ArrayList<String>(4)
        val rows = meta.optJSONObject("metadata")
            ?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")

        if (rows != null) {
            for (i in 0 until rows.length()) {
                val parts = rows.optJSONObject(i)?.optJSONArray("metadataParts") ?: continue
                for (j in 0 until parts.length()) {
                    val text = parts.optJSONObject(j)
                        ?.optJSONObject("text")
                        ?.optString("content")
                        .orEmpty()
                    if (text.isNotBlank()) metaParts.add(text)
                }
            }
        }

        val duration = findBadgeText(obj.optJSONObject("contentImage"))

        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = metaParts.getOrElse(0) { "" },
            viewCount = metaParts.getOrElse(1) { "" },
            publishedTime = metaParts.getOrElse(2) { "" },
            duration = duration,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        )
    }

    private fun findBadgeText(contentImage: JSONObject?): String {
        val overlays = contentImage?.optJSONObject("thumbnailViewModel")
            ?.optJSONArray("overlays") ?: return ""
        for (i in 0 until overlays.length()) {
            val badges = overlays.optJSONObject(i)
                ?.optJSONObject("thumbnailOverlayBadgeViewModel")
                ?.optJSONArray("thumbnailBadges") ?: continue
            for (j in 0 until badges.length()) {
                val text = badges.optJSONObject(j)
                    ?.optJSONObject("thumbnailBadgeViewModel")
                    ?.optString("text")
                    .orEmpty()
                if (text.contains(":")) return text
            }
        }
        return ""
    }

    private fun readText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText")
        if (simple.isNotEmpty()) return simple

        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString()
    }
}
