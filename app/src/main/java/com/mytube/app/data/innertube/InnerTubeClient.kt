package com.mytube.app.data.innertube

import com.mytube.app.data.auth.AuthSession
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

data class AccountProfile(
    val name: String,
    val handle: String,
    val avatarUrl: String
)

object InnerTubeClient {

    private const val ORIGIN = "https://www.youtube.com"
    private const val BASE_URL = "$ORIGIN/youtubei/v1"
    private const val CLIENT_NAME = "WEB"
    private const val CLIENT_VERSION = "2.20261118.01.00"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    @Volatile
    private var authSession: AuthSession = AuthSession()

    @Volatile
    private var runtimeVisitorData: String = ""

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun setAuthSession(session: AuthSession) {
        authSession = session
        if (session.visitorData.isNotBlank()) {
            runtimeVisitorData = session.visitorData
        }
    }

    private fun currentVisitorData(): String {
        return runtimeVisitorData.ifBlank { authSession.visitorData }
    }

    private fun buildContext(): JSONObject {
        val rawCountry = Locale.getDefault().country.uppercase(Locale.US)
        val country = if (rawCountry.length == 2) rawCountry else "US"
        val session = authSession
        val visitor = currentVisitorData()

        val clientObj = JSONObject()
            .put("clientName", CLIENT_NAME)
            .put("clientVersion", CLIENT_VERSION)
            .put("hl", "en")
            .put("gl", country)

        if (visitor.isNotBlank()) {
            clientObj.put("visitorData", visitor)
        }

        val userObj = JSONObject().put("lockedSafetyMode", false)
        if (session.pageId.isNotBlank()) {
            userObj.put("onBehalfOfUser", session.pageId)
        }

        return JSONObject()
            .put("client", clientObj)
            .put("user", userObj)
    }

    suspend fun getHomeFeedPage(chip: FeedChip? = null): FeedPage = withContext(Dispatchers.IO) {
        if (chip != null) {
            if (!chip.token.isNullOrBlank()) {
                return@withContext continueBrowse(chip.token)
            }
            if (!chip.params.isNullOrBlank()) {
                return@withContext browsePage("FEwhat_to_watch", chip.params)
            }
        }

        val homePage = runCatching { browsePage("FEwhat_to_watch") }.getOrNull()
        if (homePage != null && homePage.videos.isNotEmpty()) {
            return@withContext homePage
        }

        if (authSession.isLoggedIn) {
            val subPage = runCatching { browsePage("FEsubscriptions") }.getOrNull()
            if (subPage != null && subPage.videos.isNotEmpty()) {
                return@withContext subPage
            }
        }

        val searchFallback = searchPage("trending videos")
        if (searchFallback.videos.isNotEmpty()) return@withContext searchFallback

        searchPage("videos")
    }

    suspend fun getSubscriptionsPage(): FeedPage = withContext(Dispatchers.IO) {
        browsePage("FEsubscriptions")
    }

    suspend fun getHistoryPage(): FeedPage = withContext(Dispatchers.IO) {
        browsePage("FEhistory")
    }

    suspend fun getAccountProfile(): AccountProfile? = withContext(Dispatchers.IO) {
        if (!authSession.isLoggedIn) return@withContext null
        val payload = JSONObject().put("context", buildContext())
        val root = postJson("$BASE_URL/account/account_menu?prettyPrint=false", payload)
        findAccountProfile(root)
    }

    suspend fun browsePage(browseId: String, params: String? = null): FeedPage =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext())
                .put("browseId", browseId)
            if (!params.isNullOrBlank()) {
                payload.put("params", params)
            }
            val root = postJson("$BASE_URL/browse?prettyPrint=false", payload)
            parseFeedPage(root)
        }

    suspend fun continueBrowse(continuationToken: String): FeedPage = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("context", buildContext())
            .put("continuation", continuationToken)
        val root = postJson("$BASE_URL/browse?prettyPrint=false", payload)
        parseFeedPage(root)
    }

    suspend fun searchPage(query: String): FeedPage = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("context", buildContext())
            .put("query", query)
        val root = postJson("$BASE_URL/search?prettyPrint=false", payload)
        parseFeedPage(root)
    }

    suspend fun continueSearch(continuationToken: String): FeedPage = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("context", buildContext())
            .put("continuation", continuationToken)
        val root = postJson("$BASE_URL/search?prettyPrint=false", payload)
        parseFeedPage(root)
    }

    private fun parseFeedPage(root: JSONObject): FeedPage {
        val newVisitor = root.optJSONObject("responseContext")?.optString("visitorData").orEmpty()
        if (newVisitor.isNotBlank()) {
            runtimeVisitorData = newVisitor
        }
        return FeedPage(
            videos = extractVideos(root),
            continuationToken = extractContinuationToken(root),
            chips = extractChips(root)
        )
    }

    private fun postJson(url: String, payload: JSONObject): JSONObject {
        val session = authSession
        val visitor = currentVisitorData()

        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/json")
            .header("Origin", ORIGIN)
            .header("X-Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", CLIENT_VERSION)

        if (visitor.isNotBlank()) {
            builder.header("X-Goog-Visitor-Id", visitor)
        }

        if (session.isLoggedIn) {
            builder.header("Cookie", session.cookies)
            session.buildAuthorizationHeader(ORIGIN)?.let { authHeader ->
                builder.header("Authorization", authHeader)
            }
            builder.header("X-Goog-AuthUser", session.authUser.ifBlank { "0" })
            builder.header("X-Youtube-Bootstrap-Logged-In", "true")
            if (session.pageId.isNotBlank()) {
                builder.header("X-Goog-PageId", session.pageId)
            }
        }

        val request = builder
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

    private fun extractChips(root: JSONObject): List<FeedChip> {
        val chipBar = findObjectByKey(root, "feedFilterChipBarRenderer") ?: return emptyList()
        val contents = chipBar.optJSONArray("contents") ?: return emptyList()
        val chips = ArrayList<FeedChip>(contents.length())

        for (i in 0 until contents.length()) {
            val chipObj = contents.optJSONObject(i)?.optJSONObject("chipCloudChipRenderer")
                ?: continue
            val title = readText(chipObj.optJSONObject("text")).trim()
            if (title.isBlank()) continue

            val isSelected = chipObj.optBoolean("isSelected", false)
            val nav = chipObj.optJSONObject("navigationEndpoint")
            val token = extractTokenFromEndpoint(nav)
            val params = nav?.optJSONObject("browseEndpoint")
                ?.optString("params")
                ?.takeIf { it.isNotBlank() }

            if (token != null || params != null || isSelected) {
                chips.add(
                    FeedChip(
                        title = title,
                        token = token,
                        params = params,
                        isSelected = isSelected
                    )
                )
            }
        }
        return chips
    }

    private fun extractContinuationToken(root: JSONObject): String? {
        // 1. Continuation / Chip reload response තුළින් ගැනීම
        for (arrayKey in listOf("onResponseReceivedActions", "onResponseReceivedCommands")) {
            val actions = root.optJSONArray(arrayKey) ?: continue
            for (i in 0 until actions.length()) {
                val action = actions.optJSONObject(i) ?: continue
                val items = action.optJSONObject("appendContinuationItemsAction")
                    ?.optJSONArray("continuationItems")
                    ?: action.optJSONObject("reloadContinuationItemsCommand")
                        ?.optJSONArray("continuationItems")
                    ?: continue
                findTokenInArray(items)?.let { return it }
            }
        }

        // 2. Main Home / Subscriptions grid එකේ continuation එක
        findObjectByKey(root, "richGridRenderer")?.optJSONArray("contents")?.let { items ->
            findTokenInArray(items)?.let { return it }
        }

        // 3. History / Search section list එකේ continuation එක
        findObjectByKey(root, "sectionListRenderer")?.optJSONArray("contents")?.let { items ->
            findTokenInArray(items)?.let { return it }
        }

        // 4. Fallback recursive search (shelves skip කරමින්)
        return findContinuationRecursive(root)
    }

    private fun findTokenInArray(items: JSONArray): String? {
        for (i in items.length() - 1 downTo 0) {
            val obj = items.optJSONObject(i) ?: continue
            extractTokenFromContinuationItem(obj)?.let { return it }
        }
        return null
    }

    private fun findContinuationRecursive(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                if (node.has("reelShelfRenderer") ||
                    node.has("richShelfRenderer") ||
                    node.has("horizontalCardListRenderer") ||
                    node.has("adSlotRenderer")
                ) {
                    return null
                }
                extractTokenFromContinuationItem(node)?.let { return it }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findContinuationRecursive(node.opt(keys.next()))
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in node.length() - 1 downTo 0) {
                    val found = findContinuationRecursive(node.opt(i))
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun extractTokenFromContinuationItem(obj: JSONObject): String? {
        val renderer = obj.optJSONObject("continuationItemRenderer") ?: return null
        return extractTokenFromEndpoint(renderer.optJSONObject("continuationEndpoint"))
    }

    private fun extractTokenFromEndpoint(endpoint: JSONObject?): String? {
        if (endpoint == null) return null
        val direct = endpoint.optJSONObject("continuationCommand")?.optString("token").orEmpty()
        if (direct.isNotBlank()) return direct

        val commands = endpoint.optJSONObject("commandExecutorCommand")?.optJSONArray("commands")
        if (commands != null) {
            for (i in 0 until commands.length()) {
                val token = commands.optJSONObject(i)
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token")
                    .orEmpty()
                if (token.isNotBlank()) return token
            }
        }
        return null
    }

    private fun findObjectByKey(node: Any?, targetKey: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject(targetKey)?.let { return it }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findObjectByKey(node.opt(keys.next()), targetKey)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findObjectByKey(node.opt(i), targetKey)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun findAccountProfile(node: Any?): AccountProfile? {
        when (node) {
            is JSONObject -> {
                val header = node.optJSONObject("activeAccountHeaderRenderer")
                if (header != null) {
                    val name = readText(header.optJSONObject("accountName"))
                    val handle = readText(header.optJSONObject("channelHandle"))
                        .ifBlank { readText(header.optJSONObject("email")) }
                    val thumbs = header.optJSONObject("accountPhoto")?.optJSONArray("thumbnails")
                    val avatarUrl = if (thumbs != null && thumbs.length() > 0) {
                        thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                    } else {
                        ""
                    }
                    if (name.isNotBlank() || handle.isNotBlank()) {
                        return AccountProfile(name = name, handle = handle, avatarUrl = avatarUrl)
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findAccountProfile(node.opt(keys.next()))
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findAccountProfile(node.opt(i))
                    if (found != null) return found
                }
            }
        }
        return null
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
                // Ads සහ Shorts shelves skip කිරීම
                if (node.has("adSlotRenderer") ||
                    node.has("promotedSparklesWebRenderer") ||
                    node.has("reelShelfRenderer") ||
                    node.has("shortsLockupViewModel")
                ) {
                    return
                }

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
        val contentType = obj.optString("contentType")
        if (contentType.isNotEmpty() && contentType != "LOCKUP_CONTENT_TYPE_VIDEO") {
            return null
        }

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
