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

    private fun currentVisitorData(): String =
        runtimeVisitorData.ifBlank { authSession.visitorData }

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
        if (homePage != null && (homePage.videos.isNotEmpty() || homePage.shorts.isNotEmpty())) {
            return@withContext homePage
        }

        if (authSession.isLoggedIn) {
            val subPage = runCatching { browsePage("FEsubscriptions") }.getOrNull()
            if (subPage != null && subPage.videos.isNotEmpty()) {
                return@withContext subPage
            }
        }

        searchPage("trending videos")
    }

    suspend fun getShortsPage(): FeedPage = withContext(Dispatchers.IO) {
        val homeShorts = runCatching { browsePage("FEwhat_to_watch") }
            .getOrNull()
            ?.takeIf { it.shorts.isNotEmpty() }

        if (homeShorts != null) {
            return@withContext FeedPage(
                videos = emptyList(),
                shorts = homeShorts.shorts,
                continuationToken = homeShorts.continuationToken
            )
        }

        val feShorts = runCatching { browsePage("FEshorts") }.getOrNull()
        if (feShorts != null && feShorts.shorts.isNotEmpty()) {
            return@withContext feShorts
        }

        val searchShorts = searchPage("shorts #shorts")
        val merged = (searchShorts.shorts + searchShorts.videos.map {
            it.copy(
                isShort = true,
                thumbnailUrl = if (it.thumbnailUrl.isNotBlank()) it.thumbnailUrl
                else "https://i.ytimg.com/vi/${it.videoId}/oar2.jpg"
            )
        }).distinctBy { it.videoId }

        FeedPage(
            videos = emptyList(),
            shorts = merged,
            continuationToken = searchShorts.continuationToken
        )
    }

    suspend fun getPostsPage(): FeedPage = withContext(Dispatchers.IO) {
        val subPage = runCatching { browsePage("FEsubscriptions") }.getOrNull()
        val homePage = runCatching { browsePage("FEwhat_to_watch") }.getOrNull()
        val combined = ((subPage?.posts.orEmpty()) + (homePage?.posts.orEmpty()))
            .distinctBy { it.postId }

        FeedPage(
            videos = emptyList(),
            posts = combined,
            continuationToken = subPage?.continuationToken ?: homePage?.continuationToken
        )
    }

    suspend fun getSubscriptionsPage(): FeedPage = withContext(Dispatchers.IO) {
        browsePage("FEsubscriptions")
    }

    suspend fun getSubscribedChannels(): List<SubscribedChannel> = withContext(Dispatchers.IO) {
        val fromChannels = runCatching { browsePage("FEchannels").channels }
            .getOrDefault(emptyList())
        if (fromChannels.isNotEmpty()) return@withContext fromChannels

        runCatching { browsePage("FEsubscriptions").channels }.getOrDefault(emptyList())
    }

    suspend fun getLivePage(): FeedPage = withContext(Dispatchers.IO) {
        // Search Live filter param ("EgJAAQ==" = Features: Live)
        val liveSearch = runCatching { searchPage("live", params = "EgJAAQ==") }.getOrNull()
        val subLive = runCatching { browsePage("FEsubscriptions").videos }
            .getOrDefault(emptyList())
            .filter { it.isLive }

        val combined = (subLive + liveSearch?.videos.orEmpty())
            .map { it.copy(isLive = true) }
            .distinctBy { it.videoId }

        if (combined.isNotEmpty()) {
            return@withContext FeedPage(
                videos = combined,
                continuationToken = liveSearch?.continuationToken
            )
        }

        val fallback = searchPage("live stream")
        FeedPage(
            videos = fallback.videos.map { it.copy(isLive = true) },
            continuationToken = fallback.continuationToken
        )
    }

    suspend fun getMusicPage(homeChips: List<FeedChip>): FeedPage = withContext(Dispatchers.IO) {
        val musicChip = homeChips.firstOrNull {
            it.title.equals("Music", ignoreCase = true)
        }
        if (musicChip != null) {
            val chipPage = runCatching { getHomeFeedPage(musicChip) }.getOrNull()
            if (chipPage != null && chipPage.videos.isNotEmpty()) {
                return@withContext chipPage
            }
        }
        searchPage("official music video")
    }

    suspend fun getLibraryPlaylists(): List<PlaylistItem> = withContext(Dispatchers.IO) {
        val fromLibrary = runCatching { browsePage("FElibrary").playlists }
            .getOrDefault(emptyList())
        val fromAgg = runCatching { browsePage("FEplaylist_aggregation").playlists }
            .getOrDefault(emptyList())

        val combined = (fromLibrary + fromAgg).distinctBy { it.playlistId }
        if (combined.isNotEmpty()) return@withContext combined

        if (authSession.isLoggedIn) {
            return@withContext listOf(
                PlaylistItem(
                    playlistId = "LL",
                    title = "Liked videos",
                    subtitle = "Private",
                    thumbnailUrl = "",
                    badgeType = PlaylistBadgeType.LIKE
                ),
                PlaylistItem(
                    playlistId = "WL",
                    title = "Watch later",
                    subtitle = "Private",
                    thumbnailUrl = "",
                    badgeType = PlaylistBadgeType.CLOCK
                )
            )
        }
        emptyList()
    }

    suspend fun getPlaylistPage(playlistId: String): FeedPage = withContext(Dispatchers.IO) {
        val browseId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
        browsePage(browseId)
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

    suspend fun searchPage(query: String, params: String? = null): FeedPage =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext())
                .put("query", query)
            if (!params.isNullOrBlank()) {
                payload.put("params", params)
            }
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

        val videos = ArrayList<VideoItem>(32)
        val shorts = ArrayList<VideoItem>(24)
        val posts = ArrayList<CommunityPost>(16)
        val channels = ArrayList<SubscribedChannel>(32)
        val playlists = ArrayList<PlaylistItem>(24)

        val seenVideos = HashSet<String>(32)
        val seenShorts = HashSet<String>(24)
        val seenPosts = HashSet<String>(16)
        val seenChannels = HashSet<String>(32)
        val seenPlaylists = HashSet<String>(24)

        walkAll(
            node = root,
            videos = videos,
            shorts = shorts,
            posts = posts,
            channels = channels,
            playlists = playlists,
            seenVideos = seenVideos,
            seenShorts = seenShorts,
            seenPosts = seenPosts,
            seenChannels = seenChannels,
            seenPlaylists = seenPlaylists
        )

        return FeedPage(
            videos = videos,
            shorts = shorts,
            posts = posts,
            channels = channels,
            playlists = playlists,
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

    private fun walkAll(
        node: Any?,
        videos: MutableList<VideoItem>,
        shorts: MutableList<VideoItem>,
        posts: MutableList<CommunityPost>,
        channels: MutableList<SubscribedChannel>,
        playlists: MutableList<PlaylistItem>,
        seenVideos: MutableSet<String>,
        seenShorts: MutableSet<String>,
        seenPosts: MutableSet<String>,
        seenChannels: MutableSet<String>,
        seenPlaylists: MutableSet<String>
    ) {
        when (node) {
            is JSONObject -> {
                if (node.has("adSlotRenderer") || node.has("promotedSparklesWebRenderer")) {
                    return
                }

                // 1. Shorts (Modern lockup & older reel item)
                node.optJSONObject("shortsLockupViewModel")?.let { obj ->
                    parseShortsLockup(obj)?.let { item ->
                        if (seenShorts.add(item.videoId)) shorts.add(item)
                    }
                    return
                }
                node.optJSONObject("reelItemRenderer")?.let { obj ->
                    parseReelItem(obj)?.let { item ->
                        if (seenShorts.add(item.videoId)) shorts.add(item)
                    }
                    return
                }

                // 2. Community Posts
                val postObj = node.optJSONObject("backstagePostRenderer")
                    ?: node.optJSONObject("sharedPostRenderer")
                if (postObj != null) {
                    parseBackstagePost(postObj)?.let { post ->
                        if (seenPosts.add(post.postId)) posts.add(post)
                    }
                    return
                }

                // 3. Channels (Subs row & All Subscriptions)
                val channelObj = node.optJSONObject("channelListItemRenderer")
                    ?: node.optJSONObject("channelRenderer")
                    ?: node.optJSONObject("gridChannelRenderer")
                if (channelObj != null) {
                    parseChannel(channelObj)?.let { ch ->
                        if (seenChannels.add(ch.channelId)) channels.add(ch)
                    }
                    return
                }

                // 4. Playlists (Legacy renderers)
                val playlistObj = node.optJSONObject("gridPlaylistRenderer")
                    ?: node.optJSONObject("compactPlaylistRenderer")
                    ?: node.optJSONObject("playlistRenderer")
                if (playlistObj != null) {
                    parseLegacyPlaylist(playlistObj)?.let { pl ->
                        if (seenPlaylists.add(pl.playlistId)) playlists.add(pl)
                    }
                    return
                }

                // 5. Modern lockupViewModel (Video / Short / Playlist)
                node.optJSONObject("lockupViewModel")?.let { lockup ->
                    when (lockup.optString("contentType")) {
                        "LOCKUP_CONTENT_TYPE_PLAYLIST" -> {
                            parsePlaylistLockup(lockup)?.let { pl ->
                                if (seenPlaylists.add(pl.playlistId)) playlists.add(pl)
                            }
                        }
                        "LOCKUP_CONTENT_TYPE_SHORT" -> {
                            parseVideoLockup(lockup, forceShort = true)?.let { item ->
                                if (seenShorts.add(item.videoId)) shorts.add(item)
                            }
                        }
                        else -> {
                            parseVideoLockup(lockup, forceShort = false)?.let { item ->
                                if (seenVideos.add(item.videoId)) videos.add(item)
                            }
                        }
                    }
                    return
                }

                // 6. Standard Video Renderers
                val videoRenderer = node.optJSONObject("videoRenderer")
                    ?: node.optJSONObject("gridVideoRenderer")
                    ?: node.optJSONObject("compactVideoRenderer")
                    ?: node.optJSONObject("playlistVideoRenderer")
                if (videoRenderer != null) {
                    parseStandardVideo(videoRenderer)?.let { item ->
                        if (item.isShort) {
                            if (seenShorts.add(item.videoId)) shorts.add(item)
                        } else if (seenVideos.add(item.videoId)) {
                            videos.add(item)
                        }
                    }
                    return
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    walkAll(
                        node.opt(keys.next()),
                        videos, shorts, posts, channels, playlists,
                        seenVideos, seenShorts, seenPosts, seenChannels, seenPlaylists
                    )
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    walkAll(
                        node.opt(i),
                        videos, shorts, posts, channels, playlists,
                        seenVideos, seenShorts, seenPosts, seenChannels, seenPlaylists
                    )
                }
            }
        }
    }

    private fun parseStandardVideo(obj: JSONObject): VideoItem? {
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

        val avatarUrl = readLastThumbnail(
            obj.optJSONObject("channelThumbnailSupportedRenderers")
                ?.optJSONObject("channelThumbnailWithLinkRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        ).ifBlank {
            readLastThumbnail(obj.optJSONObject("channelThumbnail")?.optJSONArray("thumbnails"))
        }

        val isLive = views.contains("watching", ignoreCase = true) ||
            hasLiveBadge(obj.optJSONArray("badges")) ||
            obj.optJSONObject("navigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("params")
                .orEmpty()
                .contains("live", ignoreCase = true)

        val isShort = obj.optJSONObject("navigationEndpoint")?.has("reelWatchEndpoint") == true ||
            duration.equals("SHORTS", ignoreCase = true)

        val handle = if (channel.isNotBlank() && !channel.startsWith("@")) {
            "@" + channel.replace(" ", "")
        } else {
            channel
        }

        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = channel,
            channelHandle = handle,
            channelAvatarUrl = avatarUrl,
            viewCount = views,
            publishedTime = published,
            duration = if (isLive) "LIVE" else duration,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            isLive = isLive,
            isShort = isShort
        )
    }

    private fun parseVideoLockup(obj: JSONObject, forceShort: Boolean): VideoItem? {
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

        val avatarUrl = readLastThumbnail(
            meta.optJSONObject("image")
                ?.optJSONObject("decoratedAvatarViewModel")
                ?.optJSONObject("avatar")
                ?.optJSONObject("avatarViewModel")
                ?.optJSONObject("image")
                ?.optJSONArray("sources")
        )

        val badgeText = findBadgeText(obj.optJSONObject("contentImage"))
        val channel = metaParts.getOrElse(0) { "" }
        val views = metaParts.getOrElse(1) { "" }
        val published = metaParts.getOrElse(2) { "" }
        val isLive = badgeText.equals("LIVE", ignoreCase = true) ||
            views.contains("watching", ignoreCase = true)

        val thumbSources = obj.optJSONObject("contentImage")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
        val thumbUrl = readLastThumbnail(thumbSources)
            .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }

        val handle = if (channel.isNotBlank() && !channel.startsWith("@")) {
            "@" + channel.replace(" ", "")
        } else {
            channel
        }

        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = channel,
            channelHandle = handle,
            channelAvatarUrl = avatarUrl,
            viewCount = views,
            publishedTime = published,
            duration = if (isLive) "LIVE" else badgeText,
            thumbnailUrl = thumbUrl,
            isLive = isLive,
            isShort = forceShort
        )
    }

    private fun parseShortsLockup(obj: JSONObject): VideoItem? {
        val reelEndpoint = obj.optJSONObject("onTap")
            ?.optJSONObject("innertubeCommand")
            ?.optJSONObject("reelWatchEndpoint")

        var videoId = reelEndpoint?.optString("videoId").orEmpty()
        if (videoId.length != 11) {
            val entityId = obj.optString("entityId")
            val candidate = entityId.takeLast(11)
            if (candidate.length == 11) videoId = candidate
        }
        if (videoId.length != 11) return null

        val overlay = obj.optJSONObject("overlayMetadata")
        val title = overlay?.optJSONObject("primaryText")?.optString("content").orEmpty()
            .ifBlank { obj.optString("accessibilityText").substringBefore(",").trim() }
            .ifBlank { "Short" }
        val views = overlay?.optJSONObject("secondaryText")?.optString("content").orEmpty()

        val thumbSources = obj.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
            ?: obj.optJSONObject("thumbnail")?.optJSONArray("sources")
            ?: reelEndpoint?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")

        val thumbUrl = readLastThumbnail(thumbSources)
            .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }

        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = "",
            channelHandle = "@shorts",
            viewCount = views,
            publishedTime = "",
            duration = "",
            thumbnailUrl = thumbUrl,
            isShort = true,
            likeCount = views.ifBlank { "Like" }
        )
    }

    private fun parseReelItem(obj: JSONObject): VideoItem? {
        val videoId = obj.optString("videoId")
        if (videoId.length != 11) return null
        val title = readText(obj.optJSONObject("headline")).ifBlank { "Short" }
        val views = readText(obj.optJSONObject("viewCountText"))
        val thumbUrl = readLastThumbnail(obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }

        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = "",
            channelHandle = "@shorts",
            viewCount = views,
            publishedTime = "",
            duration = "",
            thumbnailUrl = thumbUrl,
            isShort = true,
            likeCount = views.ifBlank { "Like" }
        )
    }

    private fun parseBackstagePost(obj: JSONObject): CommunityPost? {
        val postId = obj.optString("postId")
        if (postId.isBlank()) return null

        val authorName = readText(obj.optJSONObject("authorText"))
        val handle = if (authorName.isNotBlank() && !authorName.startsWith("@")) {
            "@" + authorName.replace(" ", "")
        } else {
            authorName
        }
        val avatarUrl = readLastThumbnail(
            obj.optJSONObject("authorThumbnail")?.optJSONArray("thumbnails")
        )
        val contentText = readText(obj.optJSONObject("contentText"))
        val published = readText(obj.optJSONObject("publishedTimeText"))
        val likes = readText(obj.optJSONObject("voteCount"))

        val attachment = obj.optJSONObject("backstageAttachment")
        val imageUrl = readLastThumbnail(
            attachment?.optJSONObject("backstageImageRenderer")
                ?.optJSONObject("image")
                ?.optJSONArray("thumbnails")
        ).ifBlank {
            readLastThumbnail(
                attachment?.optJSONObject("postMultiImageRenderer")
                    ?.optJSONArray("images")
                    ?.optJSONObject(0)
                    ?.optJSONObject("backstageImageRenderer")
                    ?.optJSONObject("image")
                    ?.optJSONArray("thumbnails")
            )
        }

        if (contentText.isBlank() && imageUrl.isBlank()) return null

        return CommunityPost(
            postId = postId,
            authorName = authorName,
            authorHandle = handle,
            authorAvatarUrl = avatarUrl,
            contentText = contentText,
            imageUrl = imageUrl,
            publishedTime = published,
            likeCount = likes,
            commentCount = ""
        )
    }

    private fun parseChannel(obj: JSONObject): SubscribedChannel? {
        val channelId = obj.optString("channelId").ifBlank {
            obj.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                .orEmpty()
        }
        if (channelId.isBlank()) return null

        val name = readText(obj.optJSONObject("title")).ifBlank { return null }
        val rawHandle = readText(obj.optJSONObject("subscriberCountText"))
            .ifBlank { readText(obj.optJSONObject("shortBylineText")) }
        val handle = when {
            rawHandle.startsWith("@") -> rawHandle
            else -> "@" + name.replace(" ", "")
        }
        val avatarUrl = readLastThumbnail(
            obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        )
        val style = obj.optString("presentationStyle")
        val hasNew = style.contains("NEW_CONTENT", ignoreCase = true) ||
            obj.optString("activityDot").isNotBlank()
        val isVerified = obj.optJSONArray("ownerBadges")?.toString()
            ?.contains("VERIFIED", ignoreCase = true) == true

        return SubscribedChannel(
            channelId = channelId,
            name = name,
            handle = handle,
            avatarUrl = avatarUrl,
            isVerified = isVerified,
            hasNewActivity = hasNew
        )
    }

    private fun parsePlaylistLockup(obj: JSONObject): PlaylistItem? {
        val playlistId = obj.optString("contentId")
        if (playlistId.isBlank()) return null

        val meta = obj.optJSONObject("metadata")
            ?.optJSONObject("lockupMetadataViewModel") ?: return null
        val title = meta.optJSONObject("title")?.optString("content").orEmpty()
        if (title.isBlank()) return null

        val metaParts = ArrayList<String>(3)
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

        val thumbSources = obj.optJSONObject("contentImage")
            ?.optJSONObject("collectionThumbnailViewModel")
            ?.optJSONObject("primaryThumbnail")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")

        val thumbUrl = readLastThumbnail(thumbSources)
        val badgeType = resolvePlaylistBadge(playlistId, title)

        return PlaylistItem(
            playlistId = playlistId,
            title = title,
            subtitle = metaParts.joinToString(" • ").ifBlank { "Playlist" },
            thumbnailUrl = thumbUrl,
            badgeType = badgeType
        )
    }

    private fun parseLegacyPlaylist(obj: JSONObject): PlaylistItem? {
        val playlistId = obj.optString("playlistId")
        if (playlistId.isBlank()) return null

        val title = readText(obj.optJSONObject("title"))
        if (title.isBlank()) return null

        val subtitle = readText(obj.optJSONObject("videoCountText"))
            .ifBlank { readText(obj.optJSONObject("shortBylineText")) }
            .ifBlank { "Playlist" }

        val thumbUrl = readLastThumbnail(
            obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        ).ifBlank {
            readLastThumbnail(
                obj.optJSONArray("thumbnails")
                    ?.optJSONObject(0)
                    ?.optJSONArray("thumbnails")
            )
        }

        return PlaylistItem(
            playlistId = playlistId,
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbUrl,
            badgeType = resolvePlaylistBadge(playlistId, title)
        )
    }

    private fun resolvePlaylistBadge(playlistId: String, title: String): PlaylistBadgeType {
        return when {
            playlistId == "LL" || title.equals("Liked videos", ignoreCase = true) ->
                PlaylistBadgeType.LIKE
            playlistId == "WL" || title.equals("Watch later", ignoreCase = true) ->
                PlaylistBadgeType.CLOCK
            title.contains("Short", ignoreCase = true) ->
                PlaylistBadgeType.SHORTS
            else -> PlaylistBadgeType.PLAYLIST
        }
    }

    private fun hasLiveBadge(badges: JSONArray?): Boolean {
        if (badges == null) return false
        for (i in 0 until badges.length()) {
            val renderer = badges.optJSONObject(i)?.optJSONObject("metadataBadgeRenderer") ?: continue
            val style = renderer.optString("style")
            val label = renderer.optString("label")
            if (style.contains("LIVE", ignoreCase = true) || label.equals("LIVE", ignoreCase = true)) {
                return true
            }
        }
        return false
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

        findObjectByKey(root, "richGridRenderer")?.optJSONArray("contents")?.let { items ->
            findTokenInArray(items)?.let { return it }
        }

        findObjectByKey(root, "sectionListRenderer")?.optJSONArray("contents")?.let { items ->
            findTokenInArray(items)?.let { return it }
        }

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
                    val avatarUrl = readLastThumbnail(
                        header.optJSONObject("accountPhoto")?.optJSONArray("thumbnails")
                    )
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
                if (text.contains(":") || text.equals("LIVE", ignoreCase = true)) return text
            }
        }
        return ""
    }

    private fun readLastThumbnail(array: JSONArray?): String {
        if (array == null || array.length() == 0) return ""
        val raw = array.optJSONObject(array.length() - 1)?.optString("url").orEmpty()
        return normalizeUrl(raw)
    }

    private fun normalizeUrl(url: String): String = when {
        url.startsWith("//") -> "https:$url"
        else -> url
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
