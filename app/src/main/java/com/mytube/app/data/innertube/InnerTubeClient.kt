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

    private val httpClient: OkHttpClient
        get() = com.mytube.app.data.NetworkClient.sharedOkHttpClient

    fun setAuthSession(session: AuthSession) {
        authSession = session
        if (session.visitorData.isNotBlank()) {
            runtimeVisitorData = session.visitorData
        }
        com.mytube.app.data.stream.MyTubeStreamEngine.syncAuthSession(session)
    }

    private fun currentVisitorData(): String =
        runtimeVisitorData.ifBlank { authSession.visitorData }

    private val defaultCategoryChips = listOf(
        FeedChip(title = "All", isSelected = true),
        FeedChip(title = "Music", params = "SEARCH:official music video hits"),
        FeedChip(title = "Sri Lanka", params = "SEARCH:Sri Lanka trending music videos"),
        FeedChip(title = "Gaming", params = "SEARCH:gaming highlights 4k"),
        FeedChip(title = "Live", params = "SEARCH:live stream now"),
        FeedChip(title = "Tech", params = "SEARCH:tech review 2026"),
        FeedChip(title = "Podcasts", params = "SEARCH:full podcast episode"),
        FeedChip(title = "Movies", params = "SEARCH:official movie trailer 4k"),
        FeedChip(title = "News", params = "SEARCH:world news today"),
        FeedChip(title = "Sports", params = "SEARCH:sports highlights")
    )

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

    suspend fun getCaptionTracks(videoId: String): List<CaptionTrack> = withContext(Dispatchers.IO) {
        runCatching {
            val ua = "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; en_US)"
            val visionClient = JSONObject()
                .put("clientName", "VISIONOS")
                .put("clientVersion", "1.04")
                .put("deviceMake", "Apple")
                .put("deviceModel", "RealityDevice17,1")
                .put("osName", "visionOS")
                .put("osVersion", "26.6.0.23O770")
                .put("hl", "en")
                .put("gl", countryOrUs())
            currentVisitorData().takeIf { it.isNotBlank() }?.let { visionClient.put("visitorData", it) }

            val payload = JSONObject()
                .put("context", JSONObject().put("client", visionClient))
                .put("videoId", videoId)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true)

            val req = Request.Builder()
                .url("https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false")
                .header("User-Agent", ua)
                .header("Content-Type", "application/json")
                .header("X-Goog-Api-Format-Version", "2")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val root = JSONObject(resp.body?.string().orEmpty())
                val captions = ArrayList<CaptionTrack>(4)
                val capArr = root.optJSONObject("captions")
                    ?.optJSONObject("playerCaptionsTracklistRenderer")
                    ?.optJSONArray("captionTracks")
                if (capArr != null) {
                    for (i in 0 until capArr.length()) {
                        val c = capArr.optJSONObject(i) ?: continue
                        val baseUrl = c.optString("baseUrl")
                        val code = c.optString("languageCode")
                        if (baseUrl.isBlank() || code.isBlank()) continue
                        captions.add(
                            CaptionTrack(
                                baseUrl = baseUrl,
                                languageCode = code,
                                name = readText(c.optJSONObject("name")).ifBlank { code },
                                isAutoGenerated = c.optString("kind") == "asr"
                            )
                        )
                    }
                }
                captions
            }
        }.getOrDefault(emptyList())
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
                val res = continueBrowse(chip.token)
                return@withContext res.copy(chips = res.chips.ifEmpty { defaultCategoryChips })
            }
            val p = chip.params
            if (!p.isNullOrBlank()) {
                if (p.startsWith("SEARCH:")) {
                    val query = p.removePrefix("SEARCH:").trim()
                    val res = searchPage(query)
                    return@withContext res.copy(chips = defaultCategoryChips)
                }
                val res = browsePage("FEwhat_to_watch", p)
                return@withContext res.copy(chips = res.chips.ifEmpty { defaultCategoryChips })
            }
        }

        val homePage = runCatching { browsePage("FEwhat_to_watch") }.getOrNull()
        if (homePage != null && (homePage.videos.size >= 4 || homePage.shorts.isNotEmpty())) {
            return@withContext homePage.copy(
                chips = homePage.chips.ifEmpty { defaultCategoryChips }
            )
        }

        if (authSession.isLoggedIn) {
            val subPage = runCatching { browsePage("FEsubscriptions") }.getOrNull()
            if (subPage != null && subPage.videos.isNotEmpty()) {
                return@withContext subPage.copy(
                    chips = subPage.chips.ifEmpty { defaultCategoryChips }
                )
            }
        }

        // Rich parallel cold-start Home feed when signed-out FEwhat_to_watch is empty
        coroutineScope {
            val trendingDeferred = async { runCatching { browsePage("FEtrending") }.getOrNull() }
            val musicDeferred = async { runCatching { browsePage(YT_MUSIC_HUB_ID) }.getOrNull() }
            val popularDeferred = async { runCatching { searchPage("trending videos 2026") }.getOrNull() }
            val shortsDeferred = async { runCatching { searchPage("#shorts trending") }.getOrNull() }

            val videos = ArrayList<VideoItem>(36)
            val shorts = ArrayList<VideoItem>(20)
            val seenV = HashSet<String>(36)
            val seenS = HashSet<String>(20)

            fun mergeFrom(page: FeedPage?) {
                if (page == null) return
                for (v in page.videos) {
                    if (!v.isShort && seenV.add(v.videoId)) videos.add(v)
                }
                for (s in page.shorts) {
                    if (seenS.add(s.videoId)) shorts.add(s.copy(isShort = true))
                }
            }

            val trending = trendingDeferred.await()
            val popular = popularDeferred.await()
            val music = musicDeferred.await()
            val shortsSearch = shortsDeferred.await()

            mergeFrom(trending)
            mergeFrom(popular)
            mergeFrom(music)
            shortsSearch?.shorts?.forEach { if (seenS.add(it.videoId)) shorts.add(it.copy(isShort = true)) }
            shortsSearch?.videos?.filter { it.isShort || it.duration.length <= 4 && it.duration.startsWith("0:") }
                ?.forEach { if (seenS.add(it.videoId)) shorts.add(it.copy(isShort = true)) }

            FeedPage(
                videos = videos,
                shorts = shorts,
                continuationToken = popular?.continuationToken ?: music?.continuationToken,
                chips = trending?.chips?.takeIf { it.isNotEmpty() } ?: defaultCategoryChips
            )
        }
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
                val searchShortsDeferred = async {
                    runCatching { searchPage("#shorts viral trending") }.getOrNull()
                }

                val pool = ArrayList<VideoItem>(40)
                val added = HashSet<String>(40)
                fun collect(items: List<VideoItem>) {
                    for (item in items) {
                        if (added.add(item.videoId)) pool.add(item.copy(isShort = true))
                    }
                }

                val homePage = homeDeferred.await()
                homePage?.shorts?.let(::collect)
                collect(subDeferred.await())

                val searchShorts = searchShortsDeferred.await()
                searchShorts?.shorts?.let(::collect)
                if (pool.size < 8) {
                    searchShorts?.videos
                        ?.filter { it.isShort || (it.duration.startsWith("0:") && it.duration.length <= 4) }
                        ?.let(::collect)
                }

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
                val result = if (unseen.isNotEmpty()) unseen else pool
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
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val session = authSession
        val url = if (session.isLoggedIn) {
            "https://clients1.google.com/complete/search?client=youtube&gs_ri=youtube&ds=yt&hl=en&q=$encoded"
        } else {
            if (clean.isEmpty()) return@withContext emptyList()
            "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=$encoded"
        }
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .get()
        if (session.isLoggedIn && session.cookies.isNotBlank()) {
            reqBuilder.header("Cookie", session.cookies)
        }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) return@withContext emptyList()
            val body = response.body?.string().orEmpty().trim()
            if (body.isBlank()) return@withContext emptyList()
            // clients1.google.com may wrap JSONP: window.google.ac.h([...])
            val jsonStr = if (body.startsWith("[")) {
                body
            } else {
                val start = body.indexOf('[')
                val end = body.lastIndexOf(']')
                if (start >= 0 && end > start) body.substring(start, end + 1) else return@withContext emptyList()
            }
            val root = runCatching { JSONArray(jsonStr) }.getOrNull() ?: return@withContext emptyList()
            val arr = root.optJSONArray(1) ?: return@withContext emptyList()
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val elem = arr.opt(i)
                val item = when (elem) {
                    is JSONArray -> elem.optString(0).trim()
                    is String -> elem.trim()
                    else -> ""
                }
                if (item.isNotEmpty() && !list.contains(item)) list.add(item)
            }
            list
        }
    }

    suspend fun getAccountSearchHistory(): List<String> = withContext(Dispatchers.IO) {
        if (!authSession.isLoggedIn) return@withContext emptyList()
        runCatching { getSearchSuggestions("") }.getOrDefault(emptyList())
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

            // Shorts responses can expose the like total in several different
            // renderer/view-model shapes. Search the overlay recursively first,
            // then retain the legacy direct paths as a compatibility fallback.
            likeCount = findLikeCount(overlay).orEmpty()

            if (likeCount.isBlank()) {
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
        }.ifBlank {
            readLastThumbnail(
                obj.optJSONObject("avatar")
                    ?.optJSONObject("decoratedAvatarViewModel")
                    ?.optJSONObject("avatar")
                    ?.optJSONObject("avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
            )
        }.ifBlank {
            readLastThumbnail(
                findObjectByKey(obj, "avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
            )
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

        val imageObj = meta.optJSONObject("image")
        val avatarVm = imageObj?.optJSONObject("decoratedAvatarViewModel")
        val avatarUrl = readLastThumbnail(
            avatarVm?.optJSONObject("avatar")
                ?.optJSONObject("avatarViewModel")
                ?.optJSONObject("image")
                ?.optJSONArray("sources")
        ).ifBlank {
            readLastThumbnail(
                imageObj?.optJSONObject("avatarStackViewModel")
                    ?.optJSONArray("avatars")
                    ?.optJSONObject(0)
                    ?.optJSONObject("avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
            )
        }.ifBlank {
            readLastThumbnail(
                findObjectByKey(imageObj, "avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
            )
        }.ifBlank {
            readLastThumbnail(
                findObjectByKey(meta, "avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
            )
        }
        val avatarBrowse = avatarVm?.optJSONObject("rendererContext")
            ?.optJSONObject("commandContext")
            ?.optJSONObject("onTap")
            ?.optJSONObject("innertubeCommand")
            ?.optJSONObject("browseEndpoint")
            ?: findObjectByKey(meta, "browseEndpoint")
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

    // -----------------------------------------------------------------------
    // Watch page (player + next) support for the video player screen
    // -----------------------------------------------------------------------

    private data class PlayerClientSpec(
        val name: String,
        val version: String,
        val userAgent: String,
        val embed: Boolean = false
    )

    private var cachedSignatureTimestamp: Int? = null

    private fun countryOrUs(): String {
        val raw = Locale.getDefault().country.uppercase(Locale.US)
        return if (raw.length == 2) raw else "US"
    }

    private fun postPlayer(payload: JSONObject, userAgent: String): JSONObject {
        val session = authSession
        val visitor = currentVisitorData()

        val builder = Request.Builder()
            .url("$BASE_URL/player?prettyPrint=false")
            .header("User-Agent", userAgent)
            .header("Content-Type", "application/json")
            .header("Origin", ORIGIN)
            .header("X-Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")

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
            if (!response.isSuccessful) throw IOException("Player HTTP ${response.code}")
            if (body.isBlank()) throw IOException("Empty player response")
            return JSONObject(body)
        }
    }

    private fun buildPlayerPayload(spec: PlayerClientSpec, videoId: String, sts: Int?): JSONObject {
        val client = JSONObject()
            .put("clientName", spec.name)
            .put("clientVersion", spec.version)
            .put("hl", "en")
            .put("gl", countryOrUs())
        val visitor = currentVisitorData()
        if (visitor.isNotBlank()) client.put("visitorData", visitor)
        if (spec.name == "TVHTML5_SIMPLY_EMBEDDED_PLAYER") {
            client.put("clientScreen", "EMBED")
        }

        val context = JSONObject().put("client", client)
        if (spec.embed) {
            context.put("thirdParty", JSONObject().put("embedUrl", "$ORIGIN/"))
        }

        val payload = JSONObject()
            .put("context", context)
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)

        if (sts != null) {
            payload.put(
                "playbackContext",
                JSONObject().put(
                    "contentPlaybackContext",
                    JSONObject().put("signatureTimestamp", sts)
                )
            )
        }
        return payload
    }

    private fun fetchSignatureTimestamp(root: JSONObject): Int? {
        cachedSignatureTimestamp?.let { return it }
        val jsPath = root.optJSONObject("assets")?.optString("js").orEmpty()
        if (jsPath.isBlank()) return null
        val url = if (jsPath.startsWith("http")) jsPath else "$ORIGIN$jsPath"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty()
            val match = Regex("""signatureTimestamp[:(\s]+(\d+)""").find(body) ?: return null
            val sts = match.groupValues[1].toIntOrNull() ?: return null
            cachedSignatureTimestamp = sts
            return sts
        }
    }

    private fun hasPlayableStreams(root: JSONObject): Boolean {
        val sd = root.optJSONObject("streamingData") ?: return false
        if (sd.optString("hlsManifestUrl").isNotBlank()) return true
        if (sd.optString("dashManifestUrl").isNotBlank()) return true
        for (key in listOf("formats", "adaptiveFormats")) {
            val arr = sd.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                if (arr.optJSONObject(i)?.optString("url")?.isNotBlank() == true) return true
            }
        }
        return false
    }

    private fun parseStreamManifest(root: JSONObject): StreamManifest? {
        val sd = root.optJSONObject("streamingData") ?: return null
        val hls = sd.optString("hlsManifestUrl").trim().ifBlank { null }
        val dash = sd.optString("dashManifestUrl").trim().ifBlank { null }
        val formats = ArrayList<StreamFormat>(24)

        for (key in listOf("formats", "adaptiveFormats")) {
            val arr = sd.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val url = f.optString("url").trim()
                if (url.isBlank()) continue // signatureCipher not supported
                val mime = f.optString("mimeType")
                if (!mime.startsWith("video/")) continue
                val hasAudio = f.has("audioQuality") || mime.startsWith("audio/")
                formats.add(
                    StreamFormat(
                        itag = f.optInt("itag"),
                        url = url,
                        mimeType = mime,
                        qualityLabel = f.optString("qualityLabel")
                            .ifBlank { f.optString("quality") },
                        width = f.optInt("width"),
                        height = f.optInt("height"),
                        bitrate = f.optInt("averageBitrate").takeIf { it > 0 }
                            ?: f.optInt("bitrate"),
                        hasAudio = hasAudio,
                        hasVideo = true
                    )
                )
            }
        }
        return StreamManifest(hlsUrl = hls, dashUrl = dash, formats = formats)
    }

    private fun parseStreamPayload(
        root: JSONObject,
        manifest: StreamManifest,
        userAgent: String
    ): StreamPayload {
        val vd = root.optJSONObject("videoDetails")
        val micro = root.optJSONObject("microformat")
            ?.optJSONObject("playerMicroformatRenderer")

        val captions = ArrayList<CaptionTrack>(4)
        val capArr = root.optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")
            ?.optJSONArray("captionTracks")
        if (capArr != null) {
            for (i in 0 until capArr.length()) {
                val c = capArr.optJSONObject(i) ?: continue
                val baseUrl = c.optString("baseUrl")
                val code = c.optString("languageCode")
                if (baseUrl.isBlank() || code.isBlank()) continue
                captions.add(
                    CaptionTrack(
                        baseUrl = baseUrl,
                        languageCode = code,
                        name = readText(c.optJSONObject("name")).ifBlank { code },
                        isAutoGenerated = c.optString("kind") == "asr"
                    )
                )
            }
        }

        val keywords = ArrayList<String>(8)
        val kwArr = vd?.optJSONArray("keywords")
        if (kwArr != null) {
            for (i in 0 until kwArr.length()) {
                val kw = kwArr.optString(i).trim()
                if (kw.isNotBlank()) keywords.add(kw)
            }
        }

        val videoId = vd?.optString("videoId").orEmpty()
        val thumb = readLastThumbnail(vd?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            .ifBlank { if (videoId.isNotBlank()) "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" else "" }

        return StreamPayload(
            manifest = manifest,
            captions = captions,
            durationSeconds = vd?.optString("lengthSeconds")?.toLongOrNull() ?: 0L,
            title = vd?.optString("title").orEmpty(),
            author = vd?.optString("author").orEmpty(),
            channelId = vd?.optString("channelId").orEmpty(),
            description = vd?.optString("shortDescription").orEmpty(),
            keywords = keywords,
            thumbnailUrl = thumb,
            publishDateIso = micro?.optString("publishDate").orEmpty(),
            isLive = vd?.optBoolean("isLiveContent", false) == true ||
                micro?.has("liveBroadcastDetails") == true,
            userAgent = userAgent
        )
    }

    /**
     * Probe a stream URL the same way the player will request it (matching
     * User-Agent + a 1-byte range GET). Returns the HTTP status, or -1 when the
     * request failed for a non-HTTP reason (treated as inconclusive).
     */
    private fun probeStreamUrl(url: String, userAgent: String): Int {
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-0")
                .get()
            if (userAgent.isNotBlank()) {
                builder.header("User-Agent", userAgent)
            }
            httpClient.newCall(builder.build()).execute().use { response ->
                response.code
            }
        } catch (ignored: Exception) {
            -1
        }
    }

    /**
     * A payload is accepted only if at least one URL in it survives a probe
     * with the issuing client's User-Agent. Hard-rejects 401/403/404/410 so the
     * client loop can move on to the next player client; any other status
     * (2xx, 405, 429, 5xx, network errors) is considered inconclusive.
     */
    private fun validateStreamPayload(payload: StreamPayload): Boolean {
        val manifest = payload.manifest
        val candidates = ArrayList<String>(4)
        manifest.hlsUrl?.let { candidates.add(it) }
        manifest.dashUrl?.let { candidates.add(it) }
        manifest.progressive.take(2).forEach { candidates.add(it.url) }
        if (candidates.isEmpty()) return false
        for (url in candidates) {
            val code = probeStreamUrl(url, payload.userAgent)
            if (code != 401 && code != 403 && code != 404 && code != 410) {
                return true
            }
        }
        return false
    }

    /**
     * Fetch a playable stream manifest by trying several InnerTube player clients
     * until one returns direct URLs, an HLS manifest, or a DASH manifest.
     */
    suspend fun getStreamPayload(videoId: String): StreamPayload =
        withContext(Dispatchers.IO) {
            val specs = listOf(
                PlayerClientSpec(
                    "ANDROID", "19.09.37",
                    "com.google.android.youtube/19.09.37 (Linux; U; Android 14; en_US) gzip"
                ),
                PlayerClientSpec(
                    "IOS", "20.10.4",
                    "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU OS 18_3 like Mac OS X;)"
                ),
                PlayerClientSpec("WEB", CLIENT_VERSION, USER_AGENT),
                PlayerClientSpec(
                    "TVHTML5_SIMPLY_EMBEDDED_PLAYER", "2.0", USER_AGENT, embed = true
                ),
                PlayerClientSpec(
                    "MWEB", CLIENT_VERSION,
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                )
            )

            var lastReason = ""
            for (spec in specs) {
                var root: JSONObject? = try {
                    postPlayer(buildPlayerPayload(spec, videoId, null), spec.userAgent)
                } catch (ignored: Exception) {
                    null
                }

                // WEB sometimes needs the signature timestamp from the player JS
                if (root != null && spec.name == "WEB" && !hasPlayableStreams(root)) {
                    val sts = runCatching { fetchSignatureTimestamp(root) }.getOrNull()
                    if (sts != null) {
                        root = try {
                            postPlayer(buildPlayerPayload(spec, videoId, sts), spec.userAgent)
                        } catch (ignored: Exception) {
                            root
                        }
                    }
                }

                val current = root ?: continue
                val status = current.optJSONObject("playabilityStatus")
                val statusCode = status?.optString("status").orEmpty()
                if (statusCode.isNotBlank() && statusCode != "OK") {
                    lastReason = status?.optString("reason").orEmpty().ifBlank {
                        status?.optJSONObject("errorScreen")
                            ?.optJSONObject("playerErrorMessageRenderer")
                            ?.let { readText(it.optJSONObject("reason")) }
                            .orEmpty()
                    }
                    continue
                }

                val manifest = parseStreamManifest(current) ?: continue
                if (!manifest.playable) {
                    lastReason = lastReason.ifBlank { "No playable streams" }
                    continue
                }
                val payload = parseStreamPayload(current, manifest, spec.userAgent)
                if (validateStreamPayload(payload)) {
                    return@withContext payload
                }
                lastReason = "Stream URLs rejected by YouTube (HTTP 403)"
                continue
            }

            throw IOException(
                if (lastReason.isNotBlank()) lastReason else "Could not load video stream"
            )
        }

    private fun findParamsByKey(node: Any?, targetKey: String): String? {
        val obj = findObjectByKey(node, targetKey) ?: return null
        return obj.optString("params").takeIf { it.isNotBlank() }
    }

    private fun findLikeCount(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("segmentedLikeDislikeButtonViewModel")?.let { vm ->
                    val title = vm.optJSONObject("likeButtonViewModel")
                        ?.optJSONObject("likeButtonViewModel")
                        ?.optJSONObject("toggleButtonViewModel")
                        ?.optJSONObject("toggleButtonViewModel")
                        ?.optJSONObject("defaultButtonViewModel")
                        ?.optJSONObject("buttonViewModel")
                        ?.optString("title")
                        .orEmpty()
                    if (title.isNotBlank() && !title.equals("Like", ignoreCase = true)) {
                        return title
                    }
                }
                node.optJSONObject("factoidRenderer")?.let { f ->
                    val label = readText(f.optJSONObject("label"))
                    if (label.equals("Likes", ignoreCase = true)) {
                        val v = readText(f.optJSONObject("value"))
                        if (v.isNotBlank()) return v
                    }
                }
                node.optJSONObject("segmentedLikeCountRenderer")?.let { seg ->
                    val text = seg.optJSONArray("segments")?.optJSONObject(0)
                        ?.optJSONObject("segment")?.optString("text").orEmpty()
                    if (text.isNotBlank()) return text
                }
                node.optJSONObject("likeCountText")?.let { obj ->
                    readText(obj).takeIf { it.isNotBlank() }?.let { return it }
                }
                node.optJSONObject("likeCountWithLikeText")?.let { obj ->
                    readText(obj).takeIf { it.isNotBlank() }?.let { return it }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    findLikeCount(node.opt(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findLikeCount(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    private fun parseTimeToMs(text: String): Long {
        val parts = text.trim().split(":")
            .map { part -> part.filter { it.isDigit() } }
            .filter { it.isNotEmpty() }
        if (parts.isEmpty()) return 0L
        return when (parts.size) {
            1 -> (parts[0].toLongOrNull() ?: 0L) * 1000L
            2 -> ((parts[0].toLongOrNull() ?: 0L) * 60L +
                (parts[1].toLongOrNull() ?: 0L)) * 1000L
            else -> {
                val h = parts[parts.size - 3].toLongOrNull() ?: 0L
                val m = parts[parts.size - 2].toLongOrNull() ?: 0L
                val s = parts[parts.size - 1].toLongOrNull() ?: 0L
                (h * 3600L + m * 60L + s) * 1000L
            }
        }
    }

    private fun chaptersFromDescription(desc: String, thumbUrl: String): List<Chapter> {
        if (desc.isBlank()) return emptyList()
        val out = ArrayList<Chapter>(8)
        val regex = Regex("""(?m)^(?:(\d{1,2}):)?(\d{1,2}):(\d{2})\s+(.+)$""")
        for (match in regex.findAll(desc)) {
            val (h, m, s, title) = match.destructured
            val startMs = (h.ifBlank { "0" }.toLongOrNull() ?: 0L) * 3_600_000L +
                (m.toLongOrNull() ?: 0L) * 60_000L +
                (s.toLongOrNull() ?: 0L) * 1000L
            val cleanTitle = title.trim()
            if (cleanTitle.isNotEmpty()) {
                out.add(Chapter(cleanTitle, startMs, thumbUrl))
            }
        }
        return if (out.size >= 2) out else emptyList()
    }

    private fun collectContinuationTokens(node: Any?, out: MutableList<String>, limit: Int) {
        if (out.size >= limit) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("continuationCommand")
                    ?.optString("token")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { if (!out.contains(it)) out.add(it) }
                node.optJSONObject("continuationEndpoint")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { if (!out.contains(it)) out.add(it) }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    collectContinuationTokens(node.opt(keys.next()), out, limit)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) break
                    collectContinuationTokens(node.opt(i), out, limit)
                }
            }
        }
    }

    /** Watch page data: title, description, stats, related videos, chapters, comments. */
    suspend fun getWatchPage(videoId: String): WatchPageData =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext())
                .put("videoId", videoId)
            val root = postJson("$BASE_URL/next?prettyPrint=false", payload)

            // --- related videos (reuse the generic walker) ---
            val related = ArrayList<VideoItem>(32)
            walkAll(
                node = root,
                videos = related,
                shorts = ArrayList(8),
                posts = ArrayList(4),
                channels = ArrayList(4),
                playlists = ArrayList(4),
                seenVideos = HashSet(32),
                seenShorts = HashSet(8),
                seenPosts = HashSet(4),
                seenChannels = HashSet(4),
                seenPlaylists = HashSet(4)
            )
            val relatedClean = related.filter { it.videoId != videoId }

            val pri = findObjectByKey(root, "videoPrimaryInfoRenderer")
            val sec = findObjectByKey(root, "videoSecondaryInfoRenderer")
            val descHeader = findObjectByKey(root, "videoDescriptionHeaderRenderer")

            val viewCountText = pri?.optJSONObject("viewCount")
                ?.optJSONObject("videoViewCountRenderer")
                ?.let { readText(it.optJSONObject("viewCount")).ifBlank { readText(it.optJSONObject("shortViewCount")) } }
                .orEmpty()
                .ifBlank { readText(descHeader?.optJSONObject("views")) }

            val exactDateText = readText(pri?.optJSONObject("dateText"))
                .ifBlank { readText(descHeader?.optJSONObject("publishDate")) }
                .ifBlank { findDateFactoid(root) }
            val relativeDateText = readText(pri?.optJSONObject("relativeDateText"))
            val publishedText = relativeDateText.ifBlank { exactDateText }
            val publishDateText = exactDateText.ifBlank { relativeDateText }

            val title = readText(pri?.optJSONObject("title"))
                .ifBlank { readText(descHeader?.optJSONObject("title")) }
            val likeCountText = findLikeCount(pri) ?: findLikeCount(root).orEmpty()

            var description = readText(sec?.optJSONObject("description"))
            if (description.isBlank()) {
                description = findObjectByKey(sec, "attributedDescription")
                    ?.optString("content").orEmpty()
            }
            if (description.isBlank()) {
                description = findObjectByKey(root, "attributedDescriptionBodyText")
                    ?.optString("content").orEmpty()
            }

            // --- channel / subscribe state ---
            val owner = sec?.optJSONObject("owner")
                ?.optJSONObject("videoChannelRenderer")
                ?: sec?.optJSONObject("owner")?.optJSONObject("videoOwnerRenderer")
            var channelId = owner?.optString("channelId").orEmpty()
            var channelName = readText(owner?.optJSONObject("title"))
                .ifBlank { readText(descHeader?.optJSONObject("channel")) }
            var channelAvatar = readLastThumbnail(
                owner?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ).ifBlank {
                readLastThumbnail(
                    findObjectByKey(owner, "avatarViewModel")
                        ?.optJSONObject("image")
                        ?.optJSONArray("sources")
                )
            }.ifBlank {
                readLastThumbnail(
                    descHeader?.optJSONObject("channelThumbnail")?.optJSONArray("thumbnails")
                )
            }.ifBlank {
                readLastThumbnail(
                    findObjectByKey(sec, "avatarViewModel")
                        ?.optJSONObject("image")
                        ?.optJSONArray("sources")
                )
            }
            var subscriberText = readText(owner?.optJSONObject("subscriberCountText"))
            val ownerNav = owner?.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
            if (channelId.isBlank()) channelId = ownerNav?.optString("browseId").orEmpty()
            var channelHandle = ""
            val canonical = ownerNav?.optString("canonicalBaseUrl").orEmpty()
            if (canonical.startsWith("/@")) channelHandle = canonical.substring(1)
            if (channelHandle.isBlank() && subscriberText.startsWith("@")) {
                channelHandle = subscriberText
                subscriberText = ""
            }

            var isSubscribed = false
            var subscribeParams: String? = null
            var unsubscribeParams: String? = null
            findObjectByKey(root, "subscribeButtonRenderer")?.let { btn ->
                isSubscribed = btn.optBoolean("subscribed", false)
                subscribeParams = findParamsByKey(btn, "subscribeEndpoint")
                unsubscribeParams = findParamsByKey(btn, "unsubscribeEndpoint")
            }
            findObjectByKey(root, "subscribeButtonViewModel")?.let { vm ->
                if (vm.has("isSubscribed")) {
                    isSubscribed = vm.optBoolean("isSubscribed", isSubscribed)
                }
            }
            val likeParams = findParamsByKey(root, "likeEndpoint")
            val dislikeParams = findParamsByKey(root, "dislikeEndpoint")
                ?: findParamsByKey(root, "removeLikeEndpoint")

            // --- comments ---
            var commentCountText = ""
            findObjectByKey(root, "commentsEntryPointHeaderRenderer")?.let { header ->
                commentCountText = readText(header.optJSONObject("commentCount"))
                    .ifBlank { header.optString("commentCount") }
                    .ifBlank { readText(header.optJSONObject("countText")) }
                    .ifBlank { readText(header.optJSONObject("headerText")) }
            }
            if (commentCountText.isBlank()) {
                findObjectByKey(root, "commentsEntryPointHeaderViewModel")?.let { vm ->
                    commentCountText = readText(vm.optJSONObject("commentCount"))
                        .ifBlank { vm.optJSONObject("title")?.optString("content").orEmpty() }
                }
            }

            var commentPreview: CommentPreview? = null
            findObjectByKey(root, "commentEntityPayload")?.let { cp ->
                val props = cp.optJSONObject("properties")
                val text = props?.optJSONObject("content")?.optString("content").orEmpty().trim()
                    .ifBlank { cp.optString("content").trim() }
                    .ifBlank { readText(cp.optJSONObject("content")).trim() }
                    .ifBlank { readText(cp.optJSONObject("text")).trim() }
                val authorObj = cp.optJSONObject("author") ?: props?.optJSONObject("author")
                val author = authorObj?.optString("displayName").orEmpty()
                    .ifBlank { authorObj?.optJSONObject("displayName")?.optString("content").orEmpty() }
                    .ifBlank { readText(authorObj?.optJSONObject("name")) }
                val rawAvatar = authorObj?.optString("avatarThumbnailUrl").orEmpty()
                    .ifBlank {
                        readLastThumbnail(
                            cp.optJSONObject("avatar")
                                ?.optJSONObject("image")?.optJSONArray("sources")
                                ?: authorObj?.optJSONObject("avatar")?.optJSONArray("thumbnails")
                                ?: cp.optJSONObject("avatar")?.optJSONArray("thumbnails")
                        )
                    }
                val avatar = if (rawAvatar.startsWith("//")) "https:$rawAvatar" else rawAvatar
                if (text.isNotBlank()) {
                    commentPreview = CommentPreview(
                        author = author.ifBlank { "Someone" },
                        text = text,
                        avatarUrl = avatar
                    )
                }
            }
            if (commentPreview == null) {
                findObjectByKey(root, "commentRenderer")?.let { cr ->
                    val text = readText(cr.optJSONObject("textDisplay"))
                        .ifBlank { readText(cr.optJSONObject("text")) }
                    if (text.isNotBlank()) {
                        commentPreview = CommentPreview(
                            author = readText(cr.optJSONObject("authorText")),
                            text = text,
                            avatarUrl = readLastThumbnail(
                                cr.optJSONObject("authorThumbnail")?.optJSONArray("thumbnails")
                            )
                        )
                    }
                }
            }

            // Locate dedicated comments engagement panel for accurate continuation & Top/Newest sort tokens
            val commentTokens = ArrayList<String>(6)
            var commentTopToken: String? = null
            var commentNewestToken: String? = null
            var createCommentParams: String? = findObjectByKey(root, "createCommentEndpoint")
                ?.optString("createCommentParams")
                ?.takeIf { it.isNotBlank() }

            val commentPanels = ArrayList<JSONObject>(2)
            collectObjectsByKey(root, "engagementPanelSectionListRenderer", commentPanels)
            for (panel in commentPanels) {
                val id = panel.optString("panelIdentifier").ifBlank { panel.optString("targetId") }
                if (id.contains("comment", ignoreCase = true)) {
                    if (commentCountText.isBlank()) {
                        val ctxCount = findObjectByKey(panel, "engagementPanelTitleHeaderRenderer")
                            ?.optJSONObject("contextualInfo")
                        commentCountText = readText(ctxCount)
                    }
                    findObjectByKey(panel, "sortFilterSubMenuRenderer")?.let { sortMenu ->
                        val items = sortMenu.optJSONArray("subMenuItems")
                        if (items != null) {
                            for (i in 0 until items.length()) {
                                val item = items.optJSONObject(i) ?: continue
                                val label = item.optString("title")
                                val tok = item.optJSONObject("serviceEndpoint")
                                    ?.optJSONObject("continuationCommand")
                                    ?.optString("token")
                                    ?.takeIf { it.isNotBlank() }
                                    ?: continue
                                when {
                                    label.contains("Top", ignoreCase = true) -> commentTopToken = tok
                                    label.contains("Newest", ignoreCase = true) -> commentNewestToken = tok
                                }
                                if (!commentTokens.contains(tok)) commentTokens.add(tok)
                            }
                        }
                    }
                    collectContinuationTokens(panel, commentTokens, 6)
                    if (createCommentParams.isNullOrBlank()) {
                        createCommentParams = findObjectByKey(panel, "createCommentEndpoint")
                            ?.optString("createCommentParams")
                            ?.takeIf { it.isNotBlank() }
                    }
                }
            }
            if (commentTokens.isEmpty()) {
                collectContinuationTokens(root, commentTokens, 4)
            }

            // --- chapters ---
            val chapters = ArrayList<Chapter>(12)
            findObjectByKey(root, "macroMarkersListRenderer")?.let { mmr ->
                val contents = mmr.optJSONArray("contents") ?: return@let
                for (i in 0 until contents.length()) {
                    val item = contents.optJSONObject(i)
                        ?.optJSONObject("macroMarkersListItemRenderer")
                        ?: contents.optJSONObject(i)
                    ?: continue
                    val chTitle = readText(item.optJSONObject("title"))
                    if (chTitle.isBlank()) continue
                    val time = readText(item.optJSONObject("timeDescription"))
                    val thumb = readLastThumbnail(
                        item.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                    )
                    chapters.add(Chapter(chTitle, parseTimeToMs(time), thumb))
                }
            }
            if (chapters.isEmpty()) {
                findObjectByKey(root, "macroMarkersListViewModel")?.let { mmv ->
                    val items = mmv.optJSONArray("items") ?: return@let
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        val chTitle = item.optJSONObject("title")?.optString("content")
                            ?: readText(item.optJSONObject("title"))
                        if (chTitle.isBlank()) continue
                        val time = item.optJSONObject("timeDescription")?.optString("content")
                            ?: readText(item.optJSONObject("timeDescription"))
                        chapters.add(Chapter(chTitle, parseTimeToMs(time), ""))
                    }
                }
            }

            val transcriptParams = findObjectByKey(root, "getTranscriptEndpoint")
                ?.optString("params")
                ?.takeIf { it.isNotBlank() }

            val details = WatchDetails(
                videoId = videoId,
                title = title,
                channelId = channelId,
                channelName = channelName,
                channelHandle = channelHandle,
                channelAvatarUrl = channelAvatar,
                subscriberText = subscriberText,
                description = description,
                viewCountText = viewCountText,
                likeCountText = likeCountText,
                publishedText = publishedText,
                publishDateText = publishDateText,
                durationSeconds = 0L,
                commentCountText = commentCountText,
                keywords = emptyList(),
                thumbnailUrl = "",
                isSubscribed = isSubscribed,
                subscribeParams = subscribeParams,
                unsubscribeParams = unsubscribeParams,
                likeParams = likeParams,
                dislikeParams = dislikeParams
            )

            WatchPageData(
                details = details,
                related = relatedClean,
                chapters = chapters,
                commentPreview = commentPreview,
                commentCountText = commentCountText,
                commentTokens = commentTokens,
                commentTopToken = commentTopToken,
                commentNewestToken = commentNewestToken,
                createCommentParams = createCommentParams,
                transcriptParams = transcriptParams
            )
        }

    private fun findDateFactoid(root: JSONObject): String {
        val factoids = ArrayList<JSONObject>(6)
        collectObjectsByKey(root, "factoidRenderer", factoids)
        for (f in factoids) {
            val label = readText(f.optJSONObject("label"))
            val value = readText(f.optJSONObject("value"))
            // Date factoid usually has year like "2025" as label and "Dec 12" as value, or vice versa
            if (label.matches(Regex("""^\d{4}$""")) && value.isNotBlank()) {
                return "$value, $label"
            }
        }
        return ""
    }

    private fun collectObjectsByKey(node: Any?, key: String, out: MutableList<JSONObject>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject(key)?.let { out.add(it) }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectObjectsByKey(node.opt(keys.next()), key, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectObjectsByKey(node.opt(i), key, out)
                }
            }
        }
    }

    data class CommentsPageResult(
        val comments: List<CommentItem>,
        val nextToken: String? = null,
        val createCommentParams: String? = null
    )

    private fun parseCommentsResponse(root: JSONObject): CommentsPageResult {
        val out = ArrayList<CommentItem>(24)
        val seen = HashSet<String>(24)

        // Map commentKey/commentId -> (replyCount, replyToken, replyParams) from commentThreadRenderer
        val replyCountById = HashMap<String, String>()
        val replyTokenById = HashMap<String, String>()
        val replyParamsById = HashMap<String, String>()
        val threads = ArrayList<JSONObject>(24)
        collectObjectsByKey(root, "commentThreadRenderer", threads)
        for (thread in threads) {
            val vm = thread.optJSONObject("commentViewModel")?.optJSONObject("commentViewModel")
            val cid = vm?.optString("commentId").orEmpty()
                .ifBlank { thread.optJSONObject("comment")?.optJSONObject("commentRenderer")?.optString("commentId").orEmpty() }
            if (cid.isNotBlank()) {
                val repliesRenderer = thread.optJSONObject("replies")?.optJSONObject("commentRepliesRenderer")
                val viewRepliesText = readText(
                    repliesRenderer?.optJSONObject("viewReplies")
                        ?.optJSONObject("buttonRenderer")
                        ?.optJSONObject("text")
                )
                if (viewRepliesText.isNotBlank()) replyCountById[cid] = viewRepliesText
                val rTokens = ArrayList<String>(2)
                collectContinuationTokens(repliesRenderer, rTokens, 2)
                rTokens.firstOrNull()?.let { replyTokenById[cid] = it }
            }
        }

        // Map commentSurfaceEntityPayload / createCommentReplyEndpoint params by key
        val surfacePayloads = ArrayList<JSONObject>(24)
        collectObjectsByKey(root, "commentSurfaceEntityPayload", surfacePayloads)
        for (sp in surfacePayloads) {
            val replyParams = findObjectByKey(sp, "createCommentReplyEndpoint")
                ?.optString("createReplyParams")
                ?.takeIf { it.isNotBlank() }
                ?: findObjectByKey(sp, "createCommentReplyDialogEndpoint")
                    ?.let { dlg ->
                        findObjectByKey(dlg, "createCommentReplyEndpoint")
                            ?.optString("createReplyParams")
                    }
                    ?.takeIf { it.isNotBlank() }
            val key = sp.optString("key")
            if (replyParams != null && key.isNotBlank()) {
                replyParamsById[key] = replyParams
            }
        }

        // Map commentKey -> replySurfaceKey from commentViewModel
        val vmList = ArrayList<JSONObject>(24)
        collectObjectsByKey(root, "commentViewModel", vmList)
        val cidToSurfaceKey = HashMap<String, String>()
        for (vm in vmList) {
            val cid = vm.optString("commentId")
            val sk = vm.optString("commentSurfaceKey")
            if (cid.isNotBlank() && sk.isNotBlank()) {
                cidToSurfaceKey[cid] = sk
            }
        }

        // 1) Modern YouTube commentEntityPayload (2025/2026 primary format)
        val payloads = ArrayList<JSONObject>(24)
        collectObjectsByKey(root, "commentEntityPayload", payloads)
        for (cp in payloads) {
            val props = cp.optJSONObject("properties")
            val cid = props?.optString("commentId").orEmpty().ifBlank { cp.optString("key") }
            val text = props?.optJSONObject("content")?.optString("content").orEmpty().trim()
                .ifBlank { readText(cp.optJSONObject("content")).trim() }
            if (text.isBlank() || !seen.add(cid.ifBlank { text.take(40) })) continue

            val authorObj = cp.optJSONObject("author") ?: props?.optJSONObject("author")
            val authorName = authorObj?.optString("displayName").orEmpty()
                .ifBlank { authorObj?.optJSONObject("displayName")?.optString("content").orEmpty() }
                .ifBlank { "YouTube User" }
            val rawAvatar = authorObj?.optString("avatarThumbnailUrl").orEmpty()
                .ifBlank {
                    readLastThumbnail(
                        cp.optJSONObject("avatar")
                            ?.optJSONObject("image")
                            ?.optJSONArray("sources")
                    )
                }
            val avatar = if (rawAvatar.startsWith("//")) "https:$rawAvatar" else rawAvatar
            val toolbar = cp.optJSONObject("toolbar")
            val likes = toolbar?.optString("likeCountNotliked").orEmpty()
                .ifBlank { toolbar?.optString("likeCountLiked").orEmpty() }
            val replyCount = replyCountById[cid].orEmpty()
                .ifBlank {
                    val rc = toolbar?.optString("replyCount").orEmpty()
                    if (rc.isNotBlank() && rc != "0") "$rc replies" else ""
                }
            val published = props?.optString("publishedTime").orEmpty()
            val surfaceKey = cidToSurfaceKey[cid].orEmpty()
            val rParams = replyParamsById[surfaceKey] ?: replyParamsById[cid]

            out.add(
                CommentItem(
                    author = authorName,
                    text = text,
                    avatarUrl = avatar,
                    likes = likes,
                    publishedTime = published,
                    commentId = cid,
                    replyCount = replyCount,
                    replyToken = replyTokenById[cid],
                    replyParams = rParams,
                    isCreator = authorObj?.optBoolean("isCreator", false) == true,
                    isVerified = authorObj?.optBoolean("isVerified", false) == true
                )
            )
        }

        // 2) Legacy commentRenderer fallback
        if (out.isEmpty()) {
            collectLegacyComments(root, out, seen)
        }

        val createParams = findObjectByKey(root, "createCommentEndpoint")
            ?.optString("createCommentParams")
            ?.takeIf { it.isNotBlank() }

        // Next page continuation token (from the last continuationItemRenderer at top level)
        var nextToken: String? = null
        val contItems = ArrayList<JSONObject>(8)
        collectObjectsByKey(root, "continuationItemRenderer", contItems)
        for (ci in contItems) {
            val trigger = ci.optString("trigger")
            val tok = ci.optJSONObject("continuationEndpoint")
                ?.optJSONObject("continuationCommand")
                ?.optString("token")
                ?.takeIf { it.isNotBlank() }
            if (tok != null && (trigger == "CONTINUATION_TRIGGER_ON_ITEM_SHOWN" || nextToken == null)) {
                if (!replyTokenById.values.contains(tok)) {
                    nextToken = tok
                }
            }
        }

        return CommentsPageResult(
            comments = out,
            nextToken = nextToken,
            createCommentParams = createParams
        )
    }

    private fun collectLegacyComments(node: Any?, out: MutableList<CommentItem>, seen: MutableSet<String>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("commentRenderer")?.let { cr ->
                    val text = readText(cr.optJSONObject("textDisplay"))
                        .ifBlank { readText(cr.optJSONObject("text")) }
                    val id = cr.optString("commentId").ifBlank { text.take(40) }
                    if (text.isNotBlank() && seen.add(id)) {
                        out.add(
                            CommentItem(
                                author = readText(cr.optJSONObject("authorText")),
                                text = text,
                                avatarUrl = readLastThumbnail(
                                    cr.optJSONObject("authorThumbnail")
                                        ?.optJSONArray("thumbnails")
                                ),
                                likes = readText(cr.optJSONObject("voteCount")),
                                publishedTime = readText(cr.optJSONObject("publishedTimeText")),
                                commentId = id
                            )
                        )
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectLegacyComments(node.opt(keys.next()), out, seen)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectLegacyComments(node.opt(i), out, seen)
                }
            }
        }
    }

    suspend fun getCommentsPage(tokens: List<String>): CommentsPageResult =
        withContext(Dispatchers.IO) {
            if (tokens.isEmpty()) return@withContext CommentsPageResult(emptyList())
            for (token in tokens) {
                val payload = JSONObject()
                    .put("context", buildContext())
                    .put("continuation", token)
                val root = runCatching {
                    postJson("$BASE_URL/next?prettyPrint=false", payload)
                }.getOrNull() ?: continue
                val res = parseCommentsResponse(root)
                if (res.comments.isNotEmpty() || !res.createCommentParams.isNullOrBlank()) {
                    return@withContext res
                }
            }
            CommentsPageResult(emptyList())
        }

    suspend fun getComments(tokens: List<String>): List<CommentItem> =
        getCommentsPage(tokens).comments

    suspend fun getCommentReplies(replyToken: String): List<CommentItem> =
        withContext(Dispatchers.IO) {
            if (replyToken.isBlank()) return@withContext emptyList()
            val payload = JSONObject()
                .put("context", buildContext())
                .put("continuation", replyToken)
            val root = runCatching {
                postJson("$BASE_URL/next?prettyPrint=false", payload)
            }.getOrNull() ?: return@withContext emptyList()
            parseCommentsResponse(root).comments
        }

    suspend fun createComment(createCommentParams: String, commentText: String): CommentItem =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) throw IOException("Sign in to post comments")
            val clean = commentText.trim()
            if (clean.isEmpty()) throw IOException("Comment cannot be empty")
            val payload = JSONObject()
                .put("context", buildContext())
                .put("createCommentParams", createCommentParams)
                .put("commentText", clean)
            val root = postJson("$BASE_URL/comment/create_comment?prettyPrint=false", payload)
            val parsed = parseCommentsResponse(root).comments.firstOrNull()
            parsed ?: CommentItem(
                author = authSession.accountName.ifBlank { "You" },
                text = clean,
                avatarUrl = authSession.avatarUrl,
                likes = "",
                publishedTime = "Just now",
                commentId = "local_${System.currentTimeMillis()}"
            )
        }

    suspend fun createCommentReply(createReplyParams: String, replyText: String): CommentItem =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) throw IOException("Sign in to reply to comments")
            val clean = replyText.trim()
            if (clean.isEmpty()) throw IOException("Reply cannot be empty")
            val payload = JSONObject()
                .put("context", buildContext())
                .put("createReplyParams", createReplyParams)
                .put("commentText", clean)
            val root = postJson("$BASE_URL/comment/create_comment_reply?prettyPrint=false", payload)
            val parsed = parseCommentsResponse(root).comments.firstOrNull()
            parsed ?: CommentItem(
                author = authSession.accountName.ifBlank { "You" },
                text = clean,
                avatarUrl = authSession.avatarUrl,
                likes = "",
                publishedTime = "Just now",
                commentId = "local_reply_${System.currentTimeMillis()}"
            )
        }

    private fun collectTranscriptSegments(node: Any?, out: MutableList<TranscriptSegment>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("transcriptSegmentRenderer")?.let { seg ->
                    val text = readText(seg.optJSONObject("snippet"))
                        .ifBlank { seg.optString("snippet") }
                    val startMs = seg.optString("startMs").toLongOrNull()
                        ?: parseTimeToMs(readText(seg.optJSONObject("timeDescription")))
                    if (text.isNotBlank()) {
                        out.add(TranscriptSegment(text.trim(), startMs))
                    }
                    return
                }
                node.optJSONObject("transcriptSegmentViewModel")?.let { seg ->
                    val text = seg.optJSONObject("snippet")?.optString("content").orEmpty()
                    val startMs = seg.optString("startMs").toLongOrNull() ?: 0L
                    if (text.isNotBlank()) {
                        out.add(TranscriptSegment(text.trim(), startMs))
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectTranscriptSegments(node.opt(keys.next()), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectTranscriptSegments(node.opt(i), out)
                }
            }
        }
    }

    suspend fun getTranscript(params: String): List<TranscriptSegment> =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext())
                .put("params", params)
            val root = postJson("$BASE_URL/get_transcript?prettyPrint=false", payload)
            val out = ArrayList<TranscriptSegment>(128)
            collectTranscriptSegments(root, out)
            out
        }

    private fun browseRoot(browseId: String, params: String?): JSONObject {
        val payload = JSONObject()
            .put("context", buildContext())
            .put("browseId", browseId)
        if (!params.isNullOrBlank()) payload.put("params", params)
        return postJson("$BASE_URL/browse?prettyPrint=false", payload)
    }

    private fun findAboutTabParams(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                val tab = node.optJSONObject("tabRenderer")
                if (tab != null && readText(tab.optJSONObject("title")).equals("About", true)) {
                    val params = tab.optJSONObject("endpoint")
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("params")
                    if (!params.isNullOrBlank()) return params
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    findAboutTabParams(node.opt(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findAboutTabParams(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    suspend fun getChannelAbout(channelId: String): ChannelAbout? =
        withContext(Dispatchers.IO) {
            val first = browseRoot(channelId, null)
            var description = ""
            var handle = ""
            var website = ""
            findObjectByKey(first, "channelMetadataRenderer")?.let { md ->
                description = md.optString("description")
                website = md.optString("vanityChannelUrl")
                handle = website.substringAfterLast("/")
            }

            var joined = ""
            var views = ""
            val aboutParams = findAboutTabParams(first)
            if (!aboutParams.isNullOrBlank()) {
                val aboutRoot = runCatching { browseRoot(channelId, aboutParams) }.getOrNull()
                if (aboutRoot != null) {
                    findObjectByKey(aboutRoot, "channelAboutFullMetadataRenderer")?.let { about ->
                        val d = readText(about.optJSONObject("description"))
                        if (d.isNotBlank()) description = d
                        joined = readText(about.optJSONObject("joinedDateText"))
                        views = readText(about.optJSONObject("viewCountText"))
                        if (handle.isBlank()) {
                            handle = readText(about.optJSONObject("channelHandleText"))
                        }
                    }
                }
            }

            if (description.isBlank() && joined.isBlank() && views.isBlank()) {
                return@withContext null
            }
            ChannelAbout(
                description = description,
                joinedText = joined,
                viewCountText = views,
                websiteUrl = website,
                handle = handle
            )
        }

    suspend fun setSubscription(
        channelId: String,
        subscribe: Boolean,
        params: String?
    ): Boolean = withContext(Dispatchers.IO) {
        if (!authSession.isLoggedIn) throw IOException("Sign in to manage subscriptions")
        val endpoint = if (subscribe) "subscription/subscribe" else "subscription/unsubscribe"
        val payload = JSONObject()
            .put("context", buildContext())
            .put("channelIds", JSONArray().put(channelId))
        if (!params.isNullOrBlank()) payload.put("params", params)
        postJson("$BASE_URL/$endpoint?prettyPrint=false", payload)
        true
    }

    suspend fun setVideoRating(
        videoId: String,
        params: String?,
        action: String
    ): Boolean = withContext(Dispatchers.IO) {
        if (!authSession.isLoggedIn) throw IOException("Sign in to like videos")
        val endpoint = when (action) {
            "like" -> "like/like"
            "dislike" -> "like/dislike"
            "removeLike" -> "like/removelike"
            else -> "like/removedislike"
        }
        val payload = JSONObject()
            .put("context", buildContext())
            .put("target", JSONObject().put("videoId", videoId))
        if (!params.isNullOrBlank()) payload.put("params", params)
        postJson("$BASE_URL/$endpoint?prettyPrint=false", payload)
        true
    }

    suspend fun editPlaylist(
        playlistId: String,
        videoId: String,
        add: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        if (!authSession.isLoggedIn) return@withContext false
        val cleanPid = playlistId.removePrefix("VL")
        val actionObj = JSONObject().apply {
            if (add) {
                put("action", "ACTION_ADD_VIDEO")
                put("addedVideoId", videoId)
            } else {
                put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID")
                put("removedVideoId", videoId)
            }
        }
        val payload = JSONObject()
            .put("context", buildContext())
            .put("playlistId", cleanPid)
            .put("actions", JSONArray().put(actionObj))
        postJson("$BASE_URL/browse/edit_playlist?prettyPrint=false", payload)
        true
    }

    suspend fun reportWatchHistory(videoId: String): Boolean = withContext(Dispatchers.IO) {
        val session = authSession
        if (!session.isLoggedIn || videoId.length != 11) return@withContext false
        runCatching {
            val payload = JSONObject()
                .put("context", buildContext())
                .put("videoId", videoId)
            val root = postJson("$BASE_URL/player?prettyPrint=false", payload)
            val playbackUrl = root.optJSONObject("playbackTracking")
                ?.optJSONObject("videostatsPlaybackUrl")
                ?.optString("baseUrl")
                ?.takeIf { it.isNotBlank() }
                ?: return@runCatching false

            val cpn = buildString(16) {
                val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
                repeat(16) { append(chars.random()) }
            }
            val sep = if (playbackUrl.contains("?")) "&" else "?"
            val finalUrl = "${playbackUrl}${sep}cpn=$cpn&ver=2&c=WEB&cver=$CLIENT_VERSION"
            val req = Request.Builder()
                .url(finalUrl)
                .header("User-Agent", USER_AGENT)
                .header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/watch?v=$videoId")
                .apply {
                    if (session.cookies.isNotBlank()) header("Cookie", session.cookies)
                }
                .get()
                .build()
            httpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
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
