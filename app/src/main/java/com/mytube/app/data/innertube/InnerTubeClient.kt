package com.mytube.app.data.innertube

import com.mytube.app.data.auth.AuthSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

data class AccountProfile(
    val name: String,
    val handle: String,
    val avatarUrl: String
)

data class GuideData(
    val channels: List<SubscribedChannel>,
    val playlists: List<PlaylistItem>
)

object InnerTubeClient {

    private const val ORIGIN = "https://www.youtube.com"
    private const val BASE_URL = "$ORIGIN/youtubei/v1"
    private const val CLIENT_NAME = "WEB"
    private const val CLIENT_VERSION = "2.20261118.01.00"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private const val YT_LIVE_HUB_ID = "UC4R8DWoMoI7CAwX8_LjQHig"
    private const val YT_MUSIC_HUB_ID = "UC-9-kyTW8ZkZNDHQJ6FgpwQ"
    private const val CHANNEL_POSTS_PARAMS = "EgVwb3N0cw=="

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    @Volatile
    private var authSession: AuthSession = AuthSession()

    @Volatile
    private var runtimeVisitorData: String = ""

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 16
            }
        )
        .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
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

    suspend fun getUnseenNotificationCount(): Int = withContext(Dispatchers.IO) {
        if (!authSession.isLoggedIn) return@withContext 0
        val payload = JSONObject().put("context", buildContext())
        val root = postJson("$BASE_URL/notification/get_unseen_count?prettyPrint=false", payload)
        findIntByKey(root, "unseenCount") ?: 0
    }

    suspend fun getNotifications(): List<NotificationItem> = withContext(Dispatchers.IO) {
        if (!authSession.isLoggedIn) return@withContext emptyList()
        val payload = JSONObject()
            .put("context", buildContext())
            .put("notificationsMenuRequestType", "NOTIFICATIONS_MENU_REQUEST_TYPE_INBOX")
        val root = postJson("$BASE_URL/notification/get_notification_menu?prettyPrint=false", payload)
        val list = ArrayList<NotificationItem>(24)
        val seen = HashSet<String>(24)
        extractNotifications(root, list, seen)
        list
    }

    suspend fun getGuideData(): GuideData = withContext(Dispatchers.IO) {
        if (!authSession.isLoggedIn) return@withContext GuideData(emptyList(), emptyList())
        val payload = JSONObject().put("context", buildContext())
        val root = postJson("$BASE_URL/guide?prettyPrint=false", payload)

        val channels = ArrayList<SubscribedChannel>(64)
        val playlists = ArrayList<PlaylistItem>(32)
        val seenChannels = HashSet<String>(64)
        val seenPlaylists = HashSet<String>(32)

        extractGuideData(root, channels, playlists, seenChannels, seenPlaylists)
        GuideData(channels = channels, playlists = playlists)
    }

    suspend fun getSubscribedChannels(): List<SubscribedChannel> = withContext(Dispatchers.IO) {
        if (!authSession.isLoggedIn) return@withContext emptyList()
        coroutineScope {
            val guideDeferred = async { runCatching { getGuideData().channels }.getOrDefault(emptyList()) }
            val feDeferred = async { runCatching { browsePage("FEchannels").channels }.getOrDefault(emptyList()) }

            val guideChannels = guideDeferred.await()
            val feChannels = feDeferred.await()

            val guideById = guideChannels.associateBy { it.channelId }
            val merged = LinkedHashMap<String, SubscribedChannel>(feChannels.size + guideChannels.size)

            for (ch in feChannels) {
                val g = guideById[ch.channelId]
                merged[ch.channelId] = ch.copy(
                    avatarUrl = ch.avatarUrl.ifBlank { g?.avatarUrl.orEmpty() },
                    hasNewActivity = ch.hasNewActivity || (g?.hasNewActivity == true),
                    isLive = ch.isLive || (g?.isLive == true)
                )
            }
            for (g in guideChannels) {
                if (!merged.containsKey(g.channelId)) {
                    merged[g.channelId] = g
                }
            }
            merged.values.toList()
        }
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

        browsePage(YT_MUSIC_HUB_ID)
    }

    suspend fun getFreshShortsFeed(seenIds: Set<String>): Pair<List<VideoItem>, String?> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val homeDeferred = async { runCatching { browsePage("FEwhat_to_watch") }.getOrNull() }
                val subDeferred = async {
                    if (authSession.isLoggedIn) {
                        runCatching { browsePage("FEsubscriptions").shorts }.getOrDefault(emptyList())
                    } else emptyList()
                }

                val pool = ArrayList<VideoItem>(32)
                val added = HashSet<String>(32)
                fun collect(items: List<VideoItem>) {
                    for (item in items) {
                        if (added.add(item.videoId)) pool.add(item)
                    }
                }

                val homePage = homeDeferred.await()
                homePage?.shorts?.let(::collect)
                collect(subDeferred.await())

                var nextSeqToken: String? = null
                val unseenSeed = pool.firstOrNull { !seenIds.contains(it.videoId) } ?: pool.randomOrNull()
                if (unseenSeed != null) {
                    val details = runCatching {
                        getShortDetails(unseenSeed.videoId, unseenSeed.reelParams)
                    }.getOrNull()
                    val seq = details?.sequenceContinuation
                    if (!seq.isNullOrBlank()) {
                        val seqRes = runCatching { getShortsSequence(seq) }.getOrNull()
                        if (seqRes != null) {
                            collect(seqRes.first)
                            nextSeqToken = seqRes.second
                        }
                    }
                }

                val unseen = pool.filter { !seenIds.contains(it.videoId) }
                val result = if (unseen.isNotEmpty()) unseen.shuffled() else pool.shuffled()
                result to nextSeqToken
            }
        }

    suspend fun getShortDetails(videoId: String, reelParams: String = ""): ShortDetails? =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext())
                .put("playerRequest", JSONObject().put("videoId", videoId))
                .put("disablePlayerResponse", false)
            if (reelParams.isNotBlank()) {
                payload.put("params", reelParams)
            }

            val root = postJson("$BASE_URL/reel/reel_item_watch?prettyPrint=false", payload)
            parseShortDetails(videoId, root)
        }

    suspend fun getShortsSequence(continuation: String): Pair<List<VideoItem>, String?> =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext())
                .put("continuation", continuation)
            val root = postJson("$BASE_URL/reel/reel_watch_sequence?prettyPrint=false", payload)

            val entries = root.optJSONArray("entries")
            val shorts = ArrayList<VideoItem>()
            if (entries != null) {
                for (i in 0 until entries.length()) {
                    val endpoint = entries.optJSONObject(i)
                        ?.optJSONObject("command")
                        ?.optJSONObject("reelWatchEndpoint") ?: continue
                    val id = endpoint.optString("videoId")
                    if (id.length != 11) continue
                    val thumb = readLastThumbnail(
                        endpoint.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                    ).ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }
                    val params = endpoint.optString("params")
                    shorts.add(
                        VideoItem(
                            videoId = id,
                            title = "",
                            channelName = "",
                            viewCount = "",
                            publishedTime = "",
                            duration = "",
                            thumbnailUrl = thumb,
                            isShort = true,
                            reelParams = params
                        )
                    )
                }
            }
            val next = root.optString("continuation").takeIf { it.isNotBlank() }
            shorts to next
        }

    // Parallel Posts fetching (3x-5x faster than sequential)
    suspend fun getPostsPage(subscribedChannels: List<SubscribedChannel>): FeedPage =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val subDeferred = async {
                    if (authSession.isLoggedIn) runCatching { browsePage("FEsubscriptions") }.getOrNull()
                    else null
                }
                val homeDeferred = async { runCatching { browsePage("FEwhat_to_watch") }.getOrNull() }

                val candidates = subscribedChannels
                    .filter { it.channelId.startsWith("UC") }
                    .sortedByDescending { it.hasNewActivity }
                    .take(6)

                val channelPostJobs = candidates.map { ch ->
                    async {
                        runCatching { browsePage(ch.channelId, CHANNEL_POSTS_PARAMS).posts }
                            .getOrDefault(emptyList())
                    }
                }

                val collected = ArrayList<CommunityPost>(24)
                val seen = HashSet<String>(24)
                fun addAll(items: List<CommunityPost>) {
                    for (p in items) {
                        if (seen.add(p.postId)) collected.add(p)
                    }
                }

                val subPage = subDeferred.await()
                val homePage = homeDeferred.await()
                subPage?.posts?.let(::addAll)
                homePage?.posts?.let(::addAll)
                channelPostJobs.awaitAll().forEach(::addAll)

                FeedPage(
                    videos = emptyList(),
                    posts = collected,
                    continuationToken = subPage?.continuationToken ?: homePage?.continuationToken
                )
            }
        }

    suspend fun getSubscriptionsPage(): FeedPage = withContext(Dispatchers.IO) {
        coroutineScope {
            val subDeferred = async { browsePage("FEsubscriptions") }
            val guideDeferred = async { runCatching { getGuideData().channels }.getOrDefault(emptyList()) }
            val subPage = subDeferred.await()
            val guideChannels = guideDeferred.await()
            val channels = if (subPage.channels.isNotEmpty()) subPage.channels else guideChannels
            subPage.copy(channels = channels)
        }
    }

    suspend fun getChannelVideosPage(channelId: String): FeedPage = withContext(Dispatchers.IO) {
        browsePage(channelId)
    }

    // Parallel Live fetching
    suspend fun getLivePage(
        subscribedChannels: List<SubscribedChannel>,
        homeChips: List<FeedChip>
    ): FeedPage = withContext(Dispatchers.IO) {
        coroutineScope {
            val subDeferred = async {
                if (authSession.isLoggedIn) {
                    runCatching { browsePage("FEsubscriptions").videos }.getOrDefault(emptyList())
                } else emptyList()
            }
            val liveChip = homeChips.firstOrNull { it.title.equals("Live", ignoreCase = true) }
            val chipDeferred = async {
                if (liveChip != null) runCatching { getHomeFeedPage(liveChip) }.getOrNull()
                else null
            }
            val hubDeferred = async { runCatching { browsePage(YT_LIVE_HUB_ID) }.getOrNull() }

            val liveVideos = ArrayList<VideoItem>(24)
            val seenIds = HashSet<String>(24)
            fun addLive(items: List<VideoItem>, onlyLiveFlag: Boolean) {
                for (v in items) {
                    if ((!onlyLiveFlag || v.isLive) && seenIds.add(v.videoId)) {
                        liveVideos.add(v.copy(isLive = true))
                    }
                }
            }

            addLive(subDeferred.await(), onlyLiveFlag = true)
            val chipPage = chipDeferred.await()
            chipPage?.videos?.let { addLive(it, onlyLiveFlag = false) }
            val hubPage = hubDeferred.await()
            if (liveVideos.size < 12) {
                hubPage?.videos?.let { addLive(it, onlyLiveFlag = false) }
            }

            val liveChannels = LinkedHashMap<String, SubscribedChannel>()
            subscribedChannels.filter { it.isLive }.forEach { ch ->
                liveChannels[ch.channelId] = ch
            }
            liveVideos.forEach { v ->
                val cid = v.channelId.ifBlank { v.channelName }
                if (cid.isNotBlank() && !liveChannels.containsKey(cid) && v.channelName.isNotBlank()) {
                    liveChannels[cid] = SubscribedChannel(
                        channelId = v.channelId.ifBlank { cid },
                        name = v.channelName,
                        handle = v.channelHandle,
                        avatarUrl = v.channelAvatarUrl,
                        isLive = true
                    )
                }
            }

            FeedPage(
                videos = liveVideos,
                channels = liveChannels.values.toList(),
                continuationToken = chipPage?.continuationToken ?: hubPage?.continuationToken
            )
        }
    }

    suspend fun getMusicPage(homeChips: List<FeedChip>): FeedPage = withContext(Dispatchers.IO) {
        val musicChip = homeChips.firstOrNull { it.title.equals("Music", ignoreCase = true) }
        if (musicChip != null) {
            val chipPage = runCatching { getHomeFeedPage(musicChip) }.getOrNull()
            if (chipPage != null && chipPage.videos.isNotEmpty()) {
                return@withContext chipPage
            }
        }
        browsePage(YT_MUSIC_HUB_ID)
    }

    // Parallel Library Playlists fetching
    suspend fun getLibraryPlaylists(): List<PlaylistItem> = withContext(Dispatchers.IO) {
        if (!authSession.isLoggedIn) return@withContext emptyList()
        coroutineScope {
            val d1 = async { runCatching { browsePage("FEyou").playlists }.getOrDefault(emptyList()) }
            val d2 = async { runCatching { browsePage("FElibrary").playlists }.getOrDefault(emptyList()) }
            val d3 = async { runCatching { browsePage("FEplaylist_aggregation").playlists }.getOrDefault(emptyList()) }
            val d4 = async { runCatching { getGuideData().playlists }.getOrDefault(emptyList()) }

            val merged = LinkedHashMap<String, PlaylistItem>()
            fun addNormalized(items: List<PlaylistItem>) {
                for (item in items) {
                    val normId = item.playlistId.removePrefix("VL")
                    if (normId.isBlank()) continue
                    val existing = merged[normId]
                    if (existing == null || (existing.thumbnailUrl.isBlank() && item.thumbnailUrl.isNotBlank())) {
                        merged[normId] = item.copy(playlistId = normId)
                    }
                }
            }

            listOf(d1.await(), d2.await(), d3.await(), d4.await()).forEach(::addNormalized)
            merged.values.toList()
        }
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

    suspend fun getSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=$encoded"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext emptyList()
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@withContext emptyList()
            val root = JSONArray(body)
            val arr = root.optJSONArray(1) ?: return@withContext emptyList()
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty()) list.add(item)
            }
            list
        }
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

    private fun extractNotifications(
        node: Any?,
        out: MutableList<NotificationItem>,
        seen: MutableSet<String>
    ) {
        when (node) {
            is JSONObject -> {
                val nr = node.optJSONObject("notificationRenderer")
                if (nr != null) {
                    val id = nr.optString("notificationId").ifBlank { "${out.size}_${nr.hashCode()}" }
                    val msg = readText(nr.optJSONObject("shortMessage"))
                    if (msg.isNotBlank() && seen.add(id)) {
                        val time = readText(nr.optJSONObject("sentTimeText"))
                        val avatar = readLastThumbnail(nr.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                        val thumb = readLastThumbnail(nr.optJSONObject("videoThumbnail")?.optJSONArray("thumbnails"))
                        val videoId = nr.optJSONObject("navigationEndpoint")
                            ?.optJSONObject("watchEndpoint")
                            ?.optString("videoId")
                            .orEmpty()
                        out.add(
                            NotificationItem(
                                id = id,
                                message = msg,
                                timeText = time,
                                avatarUrl = avatar,
                                thumbnailUrl = thumb,
                                videoId = videoId
                            )
                        )
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractNotifications(node.opt(keys.next()), out, seen)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractNotifications(node.opt(i), out, seen)
                }
            }
        }
    }

    private fun extractGuideData(
        node: Any?,
        channels: MutableList<SubscribedChannel>,
        playlists: MutableList<PlaylistItem>,
        seenChannels: MutableSet<String>,
        seenPlaylists: MutableSet<String>
    ) {
        when (node) {
            is JSONObject -> {
                val subSection = node.optJSONObject("guideSubscriptionsSectionRenderer")
                if (subSection != null) {
                    collectGuideChannels(subSection, channels, seenChannels)
                    return
                }
                val entry = node.optJSONObject("guideEntryRenderer")
                if (entry != null) {
                    val browse = entry.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                    val browseId = browse?.optString("browseId").orEmpty()
                    val title = readText(entry.optJSONObject("formattedTitle"))
                    if (browseId.startsWith("VL") && title.isNotBlank()) {
                        val plId = browseId.removePrefix("VL")
                        if (seenPlaylists.add(plId)) {
                            playlists.add(
                                PlaylistItem(
                                    playlistId = plId,
                                    title = title,
                                    subtitle = "Playlist",
                                    thumbnailUrl = "",
                                    badgeType = resolvePlaylistBadge(plId, title)
                                )
                            )
                        }
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractGuideData(
                        node.opt(keys.next()),
                        channels, playlists, seenChannels, seenPlaylists
                    )
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractGuideData(
                        node.opt(i),
                        channels, playlists, seenChannels, seenPlaylists
                    )
                }
            }
        }
    }

    private fun collectGuideChannels(
        node: Any?,
        channels: MutableList<SubscribedChannel>,
        seenChannels: MutableSet<String>
    ) {
        when (node) {
            is JSONObject -> {
                val entry = node.optJSONObject("guideEntryRenderer")
                if (entry != null) {
                    val browse = entry.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                    val browseId = browse?.optString("browseId").orEmpty()
                    if (browseId.startsWith("UC") && seenChannels.add(browseId)) {
                        val name = readText(entry.optJSONObject("formattedTitle"))
                        val canonical = browse?.optString("canonicalBaseUrl").orEmpty()
                        val handle = if (canonical.startsWith("/@")) canonical.substring(1) else ""
                        val avatar = readLastThumbnail(
                            entry.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                        )
                        val isLive = entry.optJSONObject("badges")
                            ?.optBoolean("liveBroadcasting", false) == true
                        val hasNew = entry.optString("presentationStyle")
                            .contains("NEW_CONTENT", ignoreCase = true)
                        if (name.isNotBlank()) {
                            channels.add(
                                SubscribedChannel(
                                    channelId = browseId,
                                    name = name,
                                    handle = handle,
                                    avatarUrl = avatar,
                                    hasNewActivity = hasNew,
                                    isLive = isLive
                                )
                            )
                        }
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectGuideChannels(node.opt(keys.next()), channels, seenChannels)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectGuideChannels(node.opt(i), channels, seenChannels)
                }
            }
        }
    }

    private fun parseShortDetails(videoId: String, root: JSONObject): ShortDetails {
        val videoDetails = root.optJSONObject("playerResponse")?.optJSONObject("videoDetails")
        var title = videoDetails?.optString("title").orEmpty()
        var channelName = videoDetails?.optString("author").orEmpty()
        var channelHandle = ""
        var channelAvatarUrl = ""
        var likeCount = ""
        var commentCount = ""
        var isSubscribed = false

        val overlay = root.optJSONObject("overlay")
            ?.optJSONObject("reelPlayerOverlayRenderer")

        if (overlay != null) {
            val header = overlay.optJSONObject("reelPlayerHeaderSupportedRenderers")
                ?.optJSONObject("reelPlayerHeaderRenderer")
            if (header != null) {
                readText(header.optJSONObject("reelTitleText")).takeIf { it.isNotBlank() }?.let { title = it }
                readText(header.optJSONObject("channelTitleText")).takeIf { it.isNotBlank() }?.let { channelName = it }
                readLastThumbnail(header.optJSONObject("channelThumbnail")?.optJSONArray("thumbnails"))
                    .takeIf { it.isNotBlank() }?.let { channelAvatarUrl = it }
                val canon = header.optJSONObject("channelNavigationEndpoint")
                    ?.optJSONObject("browseEndpoint")
                    ?.optString("canonicalBaseUrl")
                    .orEmpty()
                if (canon.startsWith("/@")) channelHandle = canon.substring(1)
            }

            findObjectByKey(overlay, "reelChannelBarViewModel")?.let { bar ->
                bar.optJSONObject("channelName")?.optString("content")
                    ?.takeIf { it.isNotBlank() }?.let {
                        if (it.startsWith("@")) channelHandle = it else channelName = it
                    }
                findAvatarUrlRecursive(bar)?.let { channelAvatarUrl = it }
            }

            if (channelAvatarUrl.isBlank()) {
                findAvatarUrlRecursive(overlay)?.let { channelAvatarUrl = it }
            }

            findObjectByKey(overlay, "shortsVideoTitleViewModel")?.let { tv ->
                tv.optJSONObject("text")?.optString("content")
                    ?.takeIf { it.isNotBlank() }?.let { title = it }
            }

            val likeBtn = overlay.optJSONObject("likeButton")
            likeCount = readText(
                likeBtn?.optJSONObject("likeButtonRenderer")?.optJSONObject("likeCountWithLikeText")
            ).ifBlank {
                readText(
                    likeBtn?.optJSONObject("likeButtonRenderer")?.optJSONObject("likeCountText")
                )
            }.ifBlank {
                likeBtn?.optJSONObject("likeButtonViewModel")
                    ?.optJSONObject("toggleButtonViewModel")
                    ?.optJSONObject("toggleButtonViewModel")
                    ?.optJSONObject("defaultButtonViewModel")
                    ?.optJSONObject("buttonViewModel")
                    ?.optString("title")
                    .orEmpty()
            }

            val commentBtn = overlay.optJSONObject("viewCommentsButton")
            commentCount = readText(
                commentBtn?.optJSONObject("buttonRenderer")?.optJSONObject("text")
            ).ifBlank {
                commentBtn?.optJSONObject("buttonViewModel")?.optString("title").orEmpty()
            }

            findObjectByKey(overlay, "subscribeButtonRenderer")?.let { sb ->
                isSubscribed = sb.optBoolean("subscribed", false)
            }
            findObjectByKey(overlay, "subscribeButtonViewModel")?.let { sb ->
                if (sb.has("isSubscribed")) isSubscribed = sb.optBoolean("isSubscribed", false)
            }
        }

        val seqCont = root.optString("sequenceContinuation").takeIf { it.isNotBlank() }

        return ShortDetails(
            videoId = videoId,
            title = title,
            channelName = channelName,
            channelHandle = channelHandle,
            channelAvatarUrl = channelAvatarUrl,
            likeCount = likeCount,
            commentCount = commentCount,
            isSubscribed = isSubscribed,
            sequenceContinuation = seqCont
        )
    }

    private fun findAvatarUrlRecursive(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
                    ?.let { arr ->
                        val url = readLastThumbnail(arr)
                        if (url.isNotBlank()) return url
                    }
                node.optJSONObject("channelThumbnail")
                    ?.optJSONArray("thumbnails")
                    ?.let { arr ->
                        val url = readLastThumbnail(arr)
                        if (url.isNotBlank()) return url
                    }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findAvatarUrlRecursive(node.opt(keys.next()))
                    if (!found.isNullOrBlank()) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findAvatarUrlRecursive(node.opt(i))
                    if (!found.isNullOrBlank()) return found
                }
            }
        }
        return null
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

                val threadPost = node.optJSONObject("backstagePostThreadRenderer")
                    ?.optJSONObject("post")
                val postObj = threadPost?.optJSONObject("backstagePostRenderer")
                    ?: threadPost?.optJSONObject("sharedPostRenderer")
                    ?: node.optJSONObject("backstagePostRenderer")
                    ?: node.optJSONObject("sharedPostRenderer")
                    ?: node.optJSONObject("postRenderer")
                if (postObj != null) {
                    parseBackstagePost(postObj)?.let { post ->
                        if (seenPosts.add(post.postId)) posts.add(post)
                    }
                    return
                }

                val channelObj = node.optJSONObject("channelListItemRenderer")
                    ?: node.optJSONObject("channelRenderer")
                    ?: node.optJSONObject("gridChannelRenderer")
                if (channelObj != null) {
                    parseChannel(channelObj)?.let { ch ->
                        if (seenChannels.add(ch.channelId)) channels.add(ch)
                    }
                    return
                }

                val playlistObj = node.optJSONObject("gridPlaylistRenderer")
                    ?: node.optJSONObject("compactPlaylistRenderer")
                    ?: node.optJSONObject("playlistRenderer")
                if (playlistObj != null) {
                    parseLegacyPlaylist(playlistObj)?.let { pl ->
                        if (seenPlaylists.add(pl.playlistId)) playlists.add(pl)
                    }
                    return
                }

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

        val ownerObj = obj.optJSONObject("ownerText")
            ?: obj.optJSONObject("longBylineText")
            ?: obj.optJSONObject("shortBylineText")
        val channel = readText(ownerObj)

        val browseEndpoint = ownerObj?.optJSONArray("runs")
            ?.optJSONObject(0)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
        val channelId = browseEndpoint?.optString("browseId").orEmpty()
        val canonical = browseEndpoint?.optString("canonicalBaseUrl").orEmpty()
        val realHandle = if (canonical.startsWith("/@")) canonical.substring(1) else ""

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
            duration.equals("LIVE", ignoreCase = true)

        val isShort = obj.optJSONObject("navigationEndpoint")?.has("reelWatchEndpoint") == true ||
            duration.equals("SHORTS", ignoreCase = true)

        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = channel,
            channelId = channelId,
            channelHandle = realHandle,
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

        val avatarVm = meta.optJSONObject("image")?.optJSONObject("decoratedAvatarViewModel")
        val avatarUrl = readLastThumbnail(
            avatarVm?.optJSONObject("avatar")
                ?.optJSONObject("avatarViewModel")
                ?.optJSONObject("image")
                ?.optJSONArray("sources")
        )
        val avatarBrowse = avatarVm?.optJSONObject("rendererContext")
            ?.optJSONObject("commandContext")
            ?.optJSONObject("onTap")
            ?.optJSONObject("innertubeCommand")
            ?.optJSONObject("browseEndpoint")
        val channelId = avatarBrowse?.optString("browseId").orEmpty()
        val canonical = avatarBrowse?.optString("canonicalBaseUrl").orEmpty()
        val realHandle = if (canonical.startsWith("/@")) canonical.substring(1) else ""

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

        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = channel,
            channelId = channelId,
            channelHandle = realHandle,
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
        val views = overlay?.optJSONObject("secondaryText")?.optString("content").orEmpty()
        val reelParams = reelEndpoint?.optString("params").orEmpty()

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
            channelHandle = "",
            viewCount = views,
            publishedTime = "",
            duration = "",
            thumbnailUrl = thumbUrl,
            isShort = true,
            reelParams = reelParams
        )
    }

    private fun parseReelItem(obj: JSONObject): VideoItem? {
        val videoId = obj.optString("videoId")
        if (videoId.length != 11) return null
        val title = readText(obj.optJSONObject("headline"))
        val views = readText(obj.optJSONObject("viewCountText"))
        val thumbUrl = readLastThumbnail(obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
        val reelParams = obj.optJSONObject("navigationEndpoint")
            ?.optJSONObject("reelWatchEndpoint")
            ?.optString("params")
            .orEmpty()

        return VideoItem(
            videoId = videoId,
            title = title,
            channelName = "",
            channelHandle = "",
            viewCount = views,
            publishedTime = "",
            duration = "",
            thumbnailUrl = thumbUrl,
            isShort = true,
            reelParams = reelParams
        )
    }

    private fun parseBackstagePost(obj: JSONObject): CommunityPost? {
        val postId = obj.optString("postId")
        if (postId.isBlank()) return null

        val authorObj = obj.optJSONObject("authorText")
        val authorName = readText(authorObj)
        val canonical = authorObj?.optJSONArray("runs")
            ?.optJSONObject(0)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optString("canonicalBaseUrl")
            .orEmpty()
        val realHandle = if (canonical.startsWith("/@")) canonical.substring(1) else authorName

        val avatarUrl = readLastThumbnail(
            obj.optJSONObject("authorThumbnail")?.optJSONArray("thumbnails")
        )
        val contentText = readText(obj.optJSONObject("contentText"))
            .ifBlank { readText(obj.optJSONObject("content")) }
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
        }.ifBlank {
            readLastThumbnail(
                attachment?.optJSONObject("videoRenderer")
                    ?.optJSONObject("thumbnail")
                    ?.optJSONArray("thumbnails")
            )
        }

        if (contentText.isBlank() && imageUrl.isBlank()) return null

        return CommunityPost(
            postId = postId,
            authorName = authorName,
            authorHandle = realHandle,
            authorAvatarUrl = avatarUrl,
            contentText = contentText,
            imageUrl = imageUrl,
            publishedTime = published,
            likeCount = likes,
            commentCount = ""
        )
    }

    private fun parseChannel(obj: JSONObject): SubscribedChannel? {
        val browse = obj.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
        val channelId = obj.optString("channelId").ifBlank {
            browse?.optString("browseId").orEmpty()
        }
        if (channelId.isBlank()) return null

        val name = readText(obj.optJSONObject("title")).ifBlank { return null }
        val canonical = browse?.optString("canonicalBaseUrl").orEmpty()
        val subText = readText(obj.optJSONObject("subscriberCountText"))
        val handle = when {
            canonical.startsWith("/@") -> canonical.substring(1)
            subText.startsWith("@") -> subText
            else -> ""
        }
        val avatarUrl = readLastThumbnail(
            obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        )
        val hasNew = obj.optString("presentationStyle").contains("NEW_CONTENT", ignoreCase = true) ||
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
        val playlistId = obj.optString("contentId").removePrefix("VL")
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
        return PlaylistItem(
            playlistId = playlistId,
            title = title,
            subtitle = metaParts.joinToString(" • ").ifBlank { "Playlist" },
            thumbnailUrl = thumbUrl,
            badgeType = resolvePlaylistBadge(playlistId, title)
        )
    }

    private fun parseLegacyPlaylist(obj: JSONObject): PlaylistItem? {
        val playlistId = obj.optString("playlistId").removePrefix("VL")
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

    private fun findIntByKey(node: Any?, targetKey: String): Int? {
        when (node) {
            is JSONObject -> {
                if (node.has(targetKey)) {
                    val v = node.optInt(targetKey, -1)
                    if (v >= 0) return v
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findIntByKey(node.opt(keys.next()), targetKey)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findIntByKey(node.opt(i), targetKey)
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
        return if (raw.startsWith("//")) "https:$raw" else raw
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
