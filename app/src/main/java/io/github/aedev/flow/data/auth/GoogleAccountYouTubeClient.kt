package io.github.aedev.flow.data.auth

import io.github.aedev.flow.data.model.Channel
import io.github.aedev.flow.data.model.Playlist
import io.github.aedev.flow.data.model.ShortVideo
import io.github.aedev.flow.data.model.Video
import io.github.aedev.flow.innertube.pages.parseYouTubeViewCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
import java.util.Locale
import java.util.concurrent.TimeUnit

data class GoogleAccountProfile(
    val name: String,
    val email: String = "",
    val handle: String = "",
    val avatarUrl: String = "",
)

data class AccountFeedChip(
    val title: String,
    val token: String? = null,
    val params: String? = null,
    val isSelected: Boolean = false,
)

data class AccountFeedPage(
    val videos: List<Video> = emptyList(),
    val shorts: List<ShortVideo> = emptyList(),
    val channels: List<Channel> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val continuationToken: String? = null,
    val chips: List<AccountFeedChip> = emptyList(),
)

data class AccountNotification(
    val id: String,
    val message: String,
    val timeText: String,
    val avatarUrl: String,
    val thumbnailUrl: String,
    val videoId: String,
)

data class AccountGuideData(
    val channels: List<Channel>,
    val playlists: List<Playlist>,
)

/**
 * Authenticated YouTube main-site InnerTube client backed by the signed-in Google Account.
 *
 * Powers YouTube Home (`FEwhat_to_watch`), Subscriptions (`FEsubscriptions`, `FEchannels`, `/guide`),
 * Watch History (`FEhistory`), Library & Playlists (`FEyou`, `FElibrary`, `FEplaylist_aggregation`,
 * `VLLL`, `VLWL`, `VL...`), Shorts (`reel/reel_item_watch`, `reel/reel_watch_sequence`),
 * Notifications (`notification/get_notification_menu`), and Account Mutations (like, subscribe,
 * playlist CRUD).
 */
object GoogleAccountYouTubeClient {

    private const val ORIGIN = "https://www.youtube.com"
    private const val BASE_URL = "$ORIGIN/youtubei/v1"
    private const val CLIENT_NAME = "WEB"
    private const val CLIENT_VERSION = "2.20261123.08.00"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    @Volatile
    private var authSession: GoogleAuthSession = GoogleAuthSession()

    @Volatile
    private var runtimeVisitorData: String = ""

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 16
            },
        )
        .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun setAuthSession(session: GoogleAuthSession) {
        authSession = session
        if (session.visitorData.isNotBlank()) {
            runtimeVisitorData = session.visitorData
        }
    }

    private fun currentVisitorData(session: GoogleAuthSession): String =
        session.visitorData.ifBlank { runtimeVisitorData }

    private fun buildContext(session: GoogleAuthSession): JSONObject {
        val rawCountry = Locale.getDefault().country.uppercase(Locale.US)
        val country = if (rawCountry.length == 2) rawCountry else "US"
        val lang = Locale.getDefault().language.ifBlank { "en" }
        val visitor = currentVisitorData(session)

        val clientObj = JSONObject()
            .put("clientName", CLIENT_NAME)
            .put("clientVersion", CLIENT_VERSION)
            .put("hl", lang)
            .put("gl", country)

        if (visitor.isNotBlank()) {
            clientObj.put("visitorData", visitor)
        }

        val userObj = JSONObject().put("lockedSafetyMode", false)
        val pageId = session.effectivePageId
        if (pageId.isNotBlank()) {
            userObj.put("onBehalfOfUser", pageId)
        }

        return JSONObject()
            .put("client", clientObj)
            .put("user", userObj)
    }

    // =========================================================================
    // Account & Identity
    // =========================================================================

    suspend fun getAccountProfile(session: GoogleAuthSession = authSession): GoogleAccountProfile? =
        withContext(Dispatchers.IO) {
            if (!session.isLoggedIn) return@withContext null
            val payload = JSONObject().put("context", buildContext(session))
            val root = postJson("$BASE_URL/account/account_menu?prettyPrint=false", payload, session)
            findAccountProfile(root)
        }

    suspend fun getAccountsList(session: GoogleAuthSession = authSession): List<GoogleAccountOption> =
        withContext(Dispatchers.IO) {
            if (!session.isLoggedIn) return@withContext emptyList()
            val payload = JSONObject()
                .put("context", buildContext(session))
                .put("callCircumstance", 1)
            val root = postJson("$BASE_URL/account/accounts_list?prettyPrint=false", payload, session)
            val out = ArrayList<GoogleAccountOption>()
            collectAccountItems(root, out)
            out.distinctBy { acc ->
                acc.pageId?.takeIf { it.isNotBlank() }
                    ?: acc.dataSyncId?.let(GoogleAuthSession::sanitizeDataSyncId)?.takeIf { it.isNotBlank() }
                    ?: acc.channelHandle?.takeIf { it.isNotBlank() }
                    ?: acc.name
            }
        }

    // =========================================================================
    // Home, Subscriptions, History, Library & Playlists
    // =========================================================================

    suspend fun getHomeFeedPage(chip: AccountFeedChip? = null): AccountFeedPage =
        withContext(Dispatchers.IO) {
            if (chip != null) {
                if (!chip.token.isNullOrBlank()) {
                    return@withContext continueBrowse(chip.token)
                }
                if (!chip.params.isNullOrBlank()) {
                    return@withContext browsePage("FEwhat_to_watch", chip.params)
                }
            }
            val home = runCatching { browsePage("FEwhat_to_watch") }.getOrNull()
            if (home != null && (home.videos.isNotEmpty() || home.shorts.isNotEmpty())) {
                return@withContext home
            }
            if (authSession.isLoggedIn) {
                val subs = runCatching { browsePage("FEsubscriptions") }.getOrNull()
                if (subs != null && subs.videos.isNotEmpty()) {
                    return@withContext subs
                }
            }
            home ?: AccountFeedPage()
        }

    suspend fun getSubscriptionsFeedPage(continuation: String? = null): AccountFeedPage =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) return@withContext AccountFeedPage()
            if (!continuation.isNullOrBlank()) {
                continueBrowse(continuation)
            } else {
                browsePage("FEsubscriptions")
            }
        }

    suspend fun getGuideData(): AccountGuideData =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) return@withContext AccountGuideData(emptyList(), emptyList())
            val payload = JSONObject().put("context", buildContext(authSession))
            val root = postJson("$BASE_URL/guide?prettyPrint=false", payload, authSession)
            val channels = ArrayList<Channel>(64)
            val playlists = ArrayList<Playlist>(32)
            val seenCh = HashSet<String>(64)
            val seenPl = HashSet<String>(32)
            extractGuideData(root, channels, playlists, seenCh, seenPl)
            AccountGuideData(channels = channels, playlists = playlists)
        }

    suspend fun getSubscribedChannels(): List<Channel> =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) return@withContext emptyList()
            coroutineScope {
                val guideDeferred = async { runCatching { getGuideData().channels }.getOrDefault(emptyList()) }
                val feDeferred = async { runCatching { browsePage("FEchannels").channels }.getOrDefault(emptyList()) }

                val guideChannels = guideDeferred.await()
                val feChannels = feDeferred.await()

                val guideById = guideChannels.associateBy { it.id }
                val merged = LinkedHashMap<String, Channel>(feChannels.size + guideChannels.size)
                for (ch in feChannels) {
                    val g = guideById[ch.id]
                    merged[ch.id] = ch.copy(
                        thumbnailUrl = ch.thumbnailUrl.ifBlank { g?.thumbnailUrl.orEmpty() },
                        isSubscribed = true,
                    )
                }
                for (g in guideChannels) {
                    if (!merged.containsKey(g.id)) {
                        merged[g.id] = g.copy(isSubscribed = true)
                    }
                }
                merged.values.toList()
            }
        }

    suspend fun getWatchHistoryPage(continuation: String? = null): AccountFeedPage =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) return@withContext AccountFeedPage()
            if (!continuation.isNullOrBlank()) {
                continueBrowse(continuation)
            } else {
                browsePage("FEhistory")
            }
        }

    suspend fun getLibraryPlaylists(): List<Playlist> =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) return@withContext emptyList()
            coroutineScope {
                val d1 = async { runCatching { browsePage("FEyou").playlists }.getOrDefault(emptyList()) }
                val d2 = async { runCatching { browsePage("FElibrary").playlists }.getOrDefault(emptyList()) }
                val d3 = async { runCatching { browsePage("FEplaylist_aggregation").playlists }.getOrDefault(emptyList()) }
                val d4 = async { runCatching { getGuideData().playlists }.getOrDefault(emptyList()) }

                val merged = LinkedHashMap<String, Playlist>()
                fun addNormalized(items: List<Playlist>) {
                    for (item in items) {
                        val normId = item.id.removePrefix("VL")
                        if (normId.isBlank()) continue
                        val existing = merged[normId]
                        if (existing == null || (existing.thumbnailUrl.isBlank() && item.thumbnailUrl.isNotBlank())) {
                            merged[normId] = item.copy(id = normId, isLocal = false)
                        }
                    }
                }

                listOf(d1.await(), d2.await(), d3.await(), d4.await()).forEach(::addNormalized)
                merged.values.toList()
            }
        }

    suspend fun getPlaylistPage(playlistId: String, continuation: String? = null): AccountFeedPage =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) return@withContext AccountFeedPage()
            if (!continuation.isNullOrBlank()) {
                return@withContext continueBrowse(continuation)
            }
            val browseId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
            browsePage(browseId)
        }

    // =========================================================================
    // Notifications
    // =========================================================================

    suspend fun getUnseenNotificationCount(): Int =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) return@withContext 0
            val payload = JSONObject().put("context", buildContext(authSession))
            val root = postJson("$BASE_URL/notification/get_unseen_count?prettyPrint=false", payload, authSession)
            findIntByKey(root, "unseenCount") ?: 0
        }

    suspend fun getNotifications(): List<AccountNotification> =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) return@withContext emptyList()
            val payload = JSONObject()
                .put("context", buildContext(authSession))
                .put("notificationsMenuRequestType", "NOTIFICATIONS_MENU_REQUEST_TYPE_INBOX")
            val root = postJson("$BASE_URL/notification/get_notification_menu?prettyPrint=false", payload, authSession)
            val list = ArrayList<AccountNotification>(32)
            val seen = HashSet<String>(32)
            extractNotifications(root, list, seen)
            list
        }

    // =========================================================================
    // Shorts (Authenticated)
    // =========================================================================

    suspend fun getFreshShortsFeed(seenIds: Set<String> = emptySet()): Pair<List<ShortVideo>, String?> =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn) return@withContext emptyList<ShortVideo>() to null
            coroutineScope {
                val homeDeferred = async { runCatching { browsePage("FEwhat_to_watch").shorts }.getOrDefault(emptyList()) }
                val subDeferred = async { runCatching { browsePage("FEsubscriptions").shorts }.getOrDefault(emptyList()) }

                val pool = ArrayList<ShortVideo>(32)
                val added = HashSet<String>(32)
                fun collect(items: List<ShortVideo>) {
                    for (item in items) {
                        if (added.add(item.id)) pool.add(item)
                    }
                }

                collect(homeDeferred.await())
                collect(subDeferred.await())

                var nextSeqToken: String? = null
                val seed = pool.firstOrNull { it.id !in seenIds } ?: pool.firstOrNull()
                if (seed != null) {
                    val seqToken = runCatching { getShortSequenceContinuation(seed.id, seed.playerParams) }.getOrNull()
                    if (!seqToken.isNullOrBlank()) {
                        val seqRes = runCatching { getShortsSequence(seqToken) }.getOrNull()
                        if (seqRes != null) {
                            collect(seqRes.first)
                            nextSeqToken = seqRes.second
                        }
                    }
                }

                val unseen = pool.filter { it.id !in seenIds }
                (if (unseen.isNotEmpty()) unseen else pool) to nextSeqToken
            }
        }

    suspend fun getShortsSequence(continuation: String): Pair<List<ShortVideo>, String?> =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext(authSession))
                .put("sequenceParams", continuation)
            val root = postJson("$BASE_URL/reel/reel_watch_sequence?prettyPrint=false", payload, authSession)
            val shorts = ArrayList<ShortVideo>(20)
            val seen = HashSet<String>(20)
            extractSequenceShorts(root, shorts, seen)
            val nextCont = root.optString("continuation").takeIf { it.isNotBlank() }
                ?: extractContinuationToken(root)
            shorts to nextCont
        }

    private fun getShortSequenceContinuation(videoId: String, playerParams: String?): String? {
        val payload = JSONObject()
            .put("context", buildContext(authSession))
            .put("playerRequest", JSONObject().put("videoId", videoId))
            .put("disablePlayerResponse", false)
        if (!playerParams.isNullOrBlank()) {
            payload.put("params", playerParams)
        }
        val root = postJson("$BASE_URL/reel/reel_item_watch?prettyPrint=false", payload, authSession)
        return root.optString("sequenceContinuation").takeIf { it.isNotBlank() }
    }

    // =========================================================================
    // Account Mutations (Sync to Google Account)
    // =========================================================================

    suspend fun likeVideo(videoId: String): Boolean = mutateLike("like/like", videoId)
    suspend fun dislikeVideo(videoId: String): Boolean = mutateLike("like/dislike", videoId)
    suspend fun removeLike(videoId: String): Boolean = mutateLike("like/removelike", videoId)

    private suspend fun mutateLike(endpoint: String, videoId: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn || videoId.isBlank()) return@withContext false
            runCatching {
                val payload = JSONObject()
                    .put("context", buildContext(authSession))
                    .put("target", JSONObject().put("videoId", videoId))
                postJson("$BASE_URL/$endpoint?prettyPrint=false", payload, authSession)
                true
            }.getOrDefault(false)
        }

    suspend fun subscribeChannel(channelId: String): Boolean = mutateSubscription("subscription/subscribe", channelId)
    suspend fun unsubscribeChannel(channelId: String): Boolean = mutateSubscription("subscription/unsubscribe", channelId)

    private suspend fun mutateSubscription(endpoint: String, channelId: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn || channelId.isBlank()) return@withContext false
            runCatching {
                val payload = JSONObject()
                    .put("context", buildContext(authSession))
                    .put("channelIds", JSONArray().put(channelId))
                postJson("$BASE_URL/$endpoint?prettyPrint=false", payload, authSession)
                true
            }.getOrDefault(false)
        }

    suspend fun createPlaylist(title: String, videoIds: List<String> = emptyList(), privacyStatus: String = "PRIVATE"): String? =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn || title.isBlank()) return@withContext null
            runCatching {
                val payload = JSONObject()
                    .put("context", buildContext(authSession))
                    .put("title", title)
                    .put("privacyStatus", privacyStatus)
                if (videoIds.isNotEmpty()) {
                    payload.put("videoIds", JSONArray(videoIds))
                }
                val root = postJson("$BASE_URL/playlist/create?prettyPrint=false", payload, authSession)
                root.optString("playlistId").takeIf { it.isNotBlank() }
            }.getOrNull()
        }

    suspend fun addToPlaylist(playlistId: String, videoId: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn || playlistId.isBlank() || videoId.isBlank()) return@withContext false
            val cleanId = playlistId.removePrefix("VL")
            runCatching {
                val action = JSONObject()
                    .put("action", "ACTION_ADD_VIDEO")
                    .put("addedVideoId", videoId)
                val payload = JSONObject()
                    .put("context", buildContext(authSession))
                    .put("playlistId", cleanId)
                    .put("actions", JSONArray().put(action))
                postJson("$BASE_URL/browse/edit_playlist?prettyPrint=false", payload, authSession)
                true
            }.getOrDefault(false)
        }

    suspend fun removeFromPlaylist(playlistId: String, videoId: String, setVideoId: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn || playlistId.isBlank() || videoId.isBlank()) return@withContext false
            val cleanId = playlistId.removePrefix("VL")
            runCatching {
                val action = JSONObject()
                    .put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID")
                    .put("removedVideoId", videoId)
                if (!setVideoId.isNullOrBlank()) {
                    action.put("action", "ACTION_REMOVE_VIDEO")
                    action.put("setVideoId", setVideoId)
                }
                val payload = JSONObject()
                    .put("context", buildContext(authSession))
                    .put("playlistId", cleanId)
                    .put("actions", JSONArray().put(action))
                postJson("$BASE_URL/browse/edit_playlist?prettyPrint=false", payload, authSession)
                true
            }.getOrDefault(false)
        }

    suspend fun deletePlaylist(playlistId: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!authSession.isLoggedIn || playlistId.isBlank()) return@withContext false
            val cleanId = playlistId.removePrefix("VL")
            runCatching {
                val payload = JSONObject()
                    .put("context", buildContext(authSession))
                    .put("playlistId", cleanId)
                postJson("$BASE_URL/playlist/delete?prettyPrint=false", payload, authSession)
                true
            }.getOrDefault(false)
        }

    // =========================================================================
    // Core Browse & HTTP
    // =========================================================================

    suspend fun browsePage(browseId: String, params: String? = null): AccountFeedPage =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext(authSession))
                .put("browseId", browseId)
            if (!params.isNullOrBlank()) {
                payload.put("params", params)
            }
            val root = postJson("$BASE_URL/browse?prettyPrint=false", payload, authSession)
            parseFeedPage(root)
        }

    suspend fun continueBrowse(continuationToken: String): AccountFeedPage =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("context", buildContext(authSession))
                .put("continuation", continuationToken)
            val root = postJson("$BASE_URL/browse?prettyPrint=false", payload, authSession)
            parseFeedPage(root)
        }

    private fun postJson(url: String, payload: JSONObject, session: GoogleAuthSession): JSONObject {
        val visitor = currentVisitorData(session)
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
            val pageId = session.effectivePageId
            if (pageId.isNotBlank()) {
                builder.header("X-Goog-PageId", pageId)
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

    // =========================================================================
    // Response Parsing
    // =========================================================================

    private fun parseFeedPage(root: JSONObject): AccountFeedPage {
        val newVisitor = root.optJSONObject("responseContext")?.optString("visitorData").orEmpty()
        if (newVisitor.isNotBlank()) {
            runtimeVisitorData = newVisitor
        }

        val videos = ArrayList<Video>(32)
        val shorts = ArrayList<ShortVideo>(24)
        val channels = ArrayList<Channel>(32)
        val playlists = ArrayList<Playlist>(24)

        val seenVideos = HashSet<String>(32)
        val seenShorts = HashSet<String>(24)
        val seenChannels = HashSet<String>(32)
        val seenPlaylists = HashSet<String>(24)

        walkAll(root, videos, shorts, channels, playlists, seenVideos, seenShorts, seenChannels, seenPlaylists)

        return AccountFeedPage(
            videos = videos,
            shorts = shorts,
            channels = channels,
            playlists = playlists,
            continuationToken = extractContinuationToken(root),
            chips = extractChips(root),
        )
    }

    private fun walkAll(
        node: Any?,
        videos: MutableList<Video>,
        shorts: MutableList<ShortVideo>,
        channels: MutableList<Channel>,
        playlists: MutableList<Playlist>,
        seenVideos: MutableSet<String>,
        seenShorts: MutableSet<String>,
        seenChannels: MutableSet<String>,
        seenPlaylists: MutableSet<String>,
    ) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("videoRenderer")?.let {
                    parseVideoRenderer(it)?.let { v -> if (seenVideos.add(v.id)) videos.add(v) }
                    return
                }
                node.optJSONObject("gridVideoRenderer")?.let {
                    parseVideoRenderer(it)?.let { v -> if (seenVideos.add(v.id)) videos.add(v) }
                    return
                }
                node.optJSONObject("compactVideoRenderer")?.let {
                    parseVideoRenderer(it)?.let { v -> if (seenVideos.add(v.id)) videos.add(v) }
                    return
                }
                node.optJSONObject("playlistVideoRenderer")?.let {
                    parsePlaylistVideoRenderer(it)?.let { v -> if (seenVideos.add(v.id)) videos.add(v) }
                    return
                }
                node.optJSONObject("lockupViewModel")?.let {
                    val parsedPl = parseLockupPlaylist(it)
                    if (parsedPl != null) {
                        if (seenPlaylists.add(parsedPl.id)) playlists.add(parsedPl)
                        return
                    }
                    parseLockupVideo(it)?.let { v -> if (seenVideos.add(v.id)) videos.add(v) }
                    return
                }
                node.optJSONObject("shortsLockupViewModel")?.let {
                    parseShortsLockup(it)?.let { s -> if (seenShorts.add(s.id)) shorts.add(s) }
                    return
                }
                node.optJSONObject("reelItemRenderer")?.let {
                    parseReelItemRenderer(it)?.let { s -> if (seenShorts.add(s.id)) shorts.add(s) }
                    return
                }
                node.optJSONObject("channelRenderer")?.let {
                    parseChannelRenderer(it)?.let { ch -> if (seenChannels.add(ch.id)) channels.add(ch) }
                    return
                }
                node.optJSONObject("gridChannelRenderer")?.let {
                    parseChannelRenderer(it)?.let { ch -> if (seenChannels.add(ch.id)) channels.add(ch) }
                    return
                }
                node.optJSONObject("playlistRenderer")?.let {
                    parsePlaylistRenderer(it)?.let { pl -> if (seenPlaylists.add(pl.id)) playlists.add(pl) }
                    return
                }
                node.optJSONObject("gridPlaylistRenderer")?.let {
                    parsePlaylistRenderer(it)?.let { pl -> if (seenPlaylists.add(pl.id)) playlists.add(pl) }
                    return
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    walkAll(
                        node.opt(keys.next()),
                        videos,
                        shorts,
                        channels,
                        playlists,
                        seenVideos,
                        seenShorts,
                        seenChannels,
                        seenPlaylists,
                    )
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    walkAll(
                        node.opt(i),
                        videos,
                        shorts,
                        channels,
                        playlists,
                        seenVideos,
                        seenShorts,
                        seenChannels,
                        seenPlaylists,
                    )
                }
            }
        }
    }

    private fun parseVideoRenderer(obj: JSONObject): Video? {
        val videoId = obj.optString("videoId").trim()
        if (videoId.isBlank()) return null
        val title = readText(obj.optJSONObject("title"))
        if (title.isBlank()) return null

        val channelObj = obj.optJSONObject("ownerText")
            ?: obj.optJSONObject("longBylineText")
            ?: obj.optJSONObject("shortBylineText")
        val channelName = readText(channelObj)
        val channelId = extractChannelIdFromRuns(channelObj)
        val channelAvatar = readLastThumbnail(
            obj.optJSONObject("channelThumbnailSupportedRenderers")
                ?.optJSONObject("channelThumbnailWithLinkRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
                ?: obj.optJSONObject("channelThumbnail")?.optJSONArray("thumbnails"),
        )

        val thumb = readLastThumbnail(obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
        val durationText = readText(obj.optJSONObject("lengthText"))
        val viewsText = readText(obj.optJSONObject("viewCountText"))
            .ifBlank { readText(obj.optJSONObject("shortViewCountText")) }
        val publishedText = readText(obj.optJSONObject("publishedTimeText"))

        val isLive = durationText.isBlank() &&
            (viewsText.contains("watching", ignoreCase = true) || hasLiveBadge(obj))

        return Video(
            id = videoId,
            title = title,
            channelName = channelName,
            channelId = channelId,
            thumbnailUrl = thumb,
            duration = parseDurationSeconds(durationText),
            viewCount = parseYouTubeViewCount(viewsText),
            uploadDate = publishedText,
            channelThumbnailUrl = channelAvatar,
            isLive = isLive,
            isShort = false,
        )
    }

    private fun parsePlaylistVideoRenderer(obj: JSONObject): Video? {
        val videoId = obj.optString("videoId").trim()
        if (videoId.isBlank()) return null
        val title = readText(obj.optJSONObject("title"))
        if (title.isBlank()) return null
        val channelObj = obj.optJSONObject("shortBylineText") ?: obj.optJSONObject("longBylineText")
        val channelName = readText(channelObj)
        val channelId = extractChannelIdFromRuns(channelObj)
        val thumb = readLastThumbnail(obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
        val durationText = readText(obj.optJSONObject("lengthText"))
        val durationSec = obj.optString("lengthSeconds").toIntOrNull() ?: parseDurationSeconds(durationText)
        val videoInfo = readText(obj.optJSONObject("videoInfo"))
        val parts = videoInfo.split("•").map { it.trim() }
        val views = parts.firstOrNull()?.let(::parseYouTubeViewCount) ?: 0L
        val uploadDate = parts.getOrNull(1).orEmpty()

        return Video(
            id = videoId,
            title = title,
            channelName = channelName,
            channelId = channelId,
            thumbnailUrl = thumb,
            duration = durationSec,
            viewCount = views,
            uploadDate = uploadDate,
            isShort = false,
        )
    }

    private fun parseLockupVideo(obj: JSONObject): Video? {
        val contentType = obj.optString("contentType")
        if (contentType.contains("PLAYLIST", ignoreCase = true)) return null
        val videoId = obj.optString("contentId").trim()
        if (videoId.length != 11) return null

        val meta = obj.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel") ?: return null
        val title = meta.optJSONObject("title")?.optString("content").orEmpty().trim()
        if (title.isBlank()) return null

        val rows = meta.optJSONObject("metadata")
            ?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
        val rowTexts = ArrayList<String>()
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val parts = rows.optJSONObject(i)?.optJSONArray("metadataParts") ?: continue
                for (j in 0 until parts.length()) {
                    val txt = parts.optJSONObject(j)?.optJSONObject("text")?.optString("content").orEmpty().trim()
                    if (txt.isNotBlank()) rowTexts.add(txt)
                }
            }
        }
        val channelName = rowTexts.firstOrNull().orEmpty()
        val viewsText = rowTexts.firstOrNull { it.contains("view", ignoreCase = true) || it.contains("watching", ignoreCase = true) }.orEmpty()
        val uploadDate = rowTexts.lastOrNull { it != channelName && it != viewsText }.orEmpty()

        val thumb = extractLockupThumbnail(obj).ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
        val durationText = extractLockupDuration(obj)
        val avatar = meta.optJSONObject("image")
            ?.optJSONObject("decoratedAvatarViewModel")
            ?.optJSONObject("avatar")
            ?.optJSONObject("avatarViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
            ?.let(::readLastSourceUrl)
            .orEmpty()

        val channelId = findChannelId(meta)

        return Video(
            id = videoId,
            title = title,
            channelName = channelName,
            channelId = channelId,
            thumbnailUrl = thumb,
            duration = parseDurationSeconds(durationText),
            viewCount = parseYouTubeViewCount(viewsText),
            uploadDate = uploadDate,
            channelThumbnailUrl = avatar,
            isLive = viewsText.contains("watching", ignoreCase = true),
        )
    }

    private fun parseLockupPlaylist(obj: JSONObject): Playlist? {
        val contentType = obj.optString("contentType")
        val isPl = contentType.contains("PLAYLIST", ignoreCase = true) ||
            obj.optJSONObject("contentImage")?.has("collectionThumbnailViewModel") == true
        if (!isPl) return null

        val playlistId = obj.optString("contentId").removePrefix("VL").trim()
        if (playlistId.isBlank()) return null

        val meta = obj.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel") ?: return null
        val title = meta.optJSONObject("title")?.optString("content").orEmpty().trim()
        if (title.isBlank()) return null

        val thumb = extractLockupThumbnail(obj)
        val countText = extractLockupDuration(obj)
        val count = Regex("\\d+").find(countText.replace(",", ""))?.value?.toIntOrNull() ?: 0

        return Playlist(
            id = playlistId,
            name = title,
            thumbnailUrl = thumb,
            videoCount = count,
            isLocal = false,
        )
    }

    private fun parseShortsLockup(obj: JSONObject): ShortVideo? {
        val onTap = obj.optJSONObject("onTap")?.optJSONObject("innertubeCommand")
        val reelEp = onTap?.optJSONObject("reelWatchEndpoint")
        val videoId = reelEp?.optString("videoId").orEmpty().trim()
        if (videoId.isBlank()) return null

        val title = obj.optJSONObject("overlayMetadata")
            ?.optJSONObject("primaryText")
            ?.optString("content")
            .orEmpty()
            .trim()
        val viewsText = obj.optJSONObject("overlayMetadata")
            ?.optJSONObject("secondaryText")
            ?.optString("content")
            .orEmpty()
        val thumb = obj.optJSONObject("thumbnail")?.optJSONArray("sources")?.let(::readLastSourceUrl)
            .orEmpty()
            .ifBlank { "https://i.ytimg.com/vi/$videoId/oar2.jpg" }

        return ShortVideo(
            id = videoId,
            thumbnailUrl = thumb,
            title = title,
            viewCount = parseYouTubeViewCount(viewsText),
            playerParams = reelEp?.optString("params")?.takeIf { it.isNotBlank() },
        )
    }

    private fun parseReelItemRenderer(obj: JSONObject): ShortVideo? {
        val videoId = obj.optString("videoId").trim()
        if (videoId.isBlank()) return null
        val title = readText(obj.optJSONObject("headline"))
        val viewsText = readText(obj.optJSONObject("viewCountText"))
        val thumb = readLastThumbnail(obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            .ifBlank { "https://i.ytimg.com/vi/$videoId/oar2.jpg" }
        val params = obj.optJSONObject("navigationEndpoint")
            ?.optJSONObject("reelWatchEndpoint")
            ?.optString("params")
            ?.takeIf { it.isNotBlank() }

        return ShortVideo(
            id = videoId,
            thumbnailUrl = thumb,
            title = title,
            viewCount = parseYouTubeViewCount(viewsText),
            playerParams = params,
        )
    }

    private fun parseChannelRenderer(obj: JSONObject): Channel? {
        val channelId = obj.optString("channelId").trim()
        if (channelId.isBlank()) return null
        val name = readText(obj.optJSONObject("title"))
        if (name.isBlank()) return null
        val thumb = readLastThumbnail(obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
        val subText = readText(obj.optJSONObject("subscriberCountText"))
        val desc = readText(obj.optJSONObject("descriptionSnippet"))
        return Channel(
            id = channelId,
            name = name,
            thumbnailUrl = thumb,
            subscriberCount = parseYouTubeViewCount(subText),
            description = desc,
            isSubscribed = true,
            url = "https://www.youtube.com/channel/$channelId",
        )
    }

    private fun parsePlaylistRenderer(obj: JSONObject): Playlist? {
        val id = obj.optString("playlistId").removePrefix("VL").trim()
        if (id.isBlank()) return null
        val title = readText(obj.optJSONObject("title"))
        if (title.isBlank()) return null
        val thumb = readLastThumbnail(obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            .ifBlank {
                obj.optJSONArray("thumbnails")?.optJSONObject(0)
                    ?.optJSONArray("thumbnails")?.let(::readLastThumbnail).orEmpty()
            }
        val countText = readText(obj.optJSONObject("videoCountText"))
            .ifBlank { obj.optString("videoCount") }
        val count = Regex("\\d+").find(countText.replace(",", ""))?.value?.toIntOrNull() ?: 0
        return Playlist(
            id = id,
            name = title,
            thumbnailUrl = thumb,
            videoCount = count,
            isLocal = false,
        )
    }

    private fun extractGuideData(
        node: Any?,
        channels: MutableList<Channel>,
        playlists: MutableList<Playlist>,
        seenCh: MutableSet<String>,
        seenPl: MutableSet<String>,
    ) {
        when (node) {
            is JSONObject -> {
                val entry = node.optJSONObject("guideEntryRenderer")
                if (entry != null) {
                    val title = readText(entry.optJSONObject("formattedTitle"))
                    val browseEp = entry.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                    val browseId = browseEp?.optString("browseId").orEmpty()
                    val thumb = readLastThumbnail(entry.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                    if (browseId.startsWith("UC") && title.isNotBlank() && seenCh.add(browseId)) {
                        channels.add(
                            Channel(
                                id = browseId,
                                name = title,
                                thumbnailUrl = thumb,
                                subscriberCount = 0L,
                                isSubscribed = true,
                                url = "https://www.youtube.com/channel/$browseId",
                            ),
                        )
                    } else if (browseId.startsWith("VL") && title.isNotBlank()) {
                        val plId = browseId.removePrefix("VL")
                        if (plId.isNotBlank() && seenPl.add(plId)) {
                            playlists.add(
                                Playlist(
                                    id = plId,
                                    name = title,
                                    thumbnailUrl = thumb,
                                    videoCount = 0,
                                    isLocal = false,
                                ),
                            )
                        }
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractGuideData(node.opt(keys.next()), channels, playlists, seenCh, seenPl)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractGuideData(node.opt(i), channels, playlists, seenCh, seenPl)
                }
            }
        }
    }

    private fun extractNotifications(
        node: Any?,
        out: MutableList<AccountNotification>,
        seen: MutableSet<String>,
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
                            AccountNotification(
                                id = id,
                                message = msg,
                                timeText = time,
                                avatarUrl = avatar,
                                thumbnailUrl = thumb,
                                videoId = videoId,
                            ),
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

    private fun extractSequenceShorts(
        node: Any?,
        out: MutableList<ShortVideo>,
        seen: MutableSet<String>,
    ) {
        when (node) {
            is JSONObject -> {
                val ep = node.optJSONObject("reelWatchEndpoint")
                if (ep != null) {
                    val videoId = ep.optString("videoId").trim()
                    if (videoId.isNotBlank() && seen.add(videoId)) {
                        val thumb = readLastThumbnail(ep.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                            .ifBlank { "https://i.ytimg.com/vi/$videoId/oar2.jpg" }
                        out.add(
                            ShortVideo(
                                id = videoId,
                                thumbnailUrl = thumb,
                                playerParams = ep.optString("params").takeIf { it.isNotBlank() },
                            ),
                        )
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractSequenceShorts(node.opt(keys.next()), out, seen)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractSequenceShorts(node.opt(i), out, seen)
                }
            }
        }
    }

    private fun findAccountProfile(node: Any?): GoogleAccountProfile? {
        when (node) {
            is JSONObject -> {
                val hdr = node.optJSONObject("activeAccountHeaderRenderer")
                if (hdr != null) {
                    val name = readText(hdr.optJSONObject("accountName"))
                    val email = readText(hdr.optJSONObject("email"))
                    val handle = readText(hdr.optJSONObject("channelHandle"))
                    val avatar = readLastThumbnail(hdr.optJSONObject("accountPhoto")?.optJSONArray("thumbnails"))
                    if (name.isNotBlank()) {
                        return GoogleAccountProfile(name = name, email = email, handle = handle, avatarUrl = avatar)
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    findAccountProfile(node.opt(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findAccountProfile(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    private fun collectAccountItems(node: Any?, out: MutableList<GoogleAccountOption>) {
        when (node) {
            is JSONObject -> {
                val item = node.optJSONObject("accountItem") ?: node.optJSONObject("accountItemRenderer")
                if (item != null) {
                    val name = readText(item.optJSONObject("accountName"))
                        .ifBlank { readText(item.optJSONObject("channelHandle")) }
                        .ifBlank { readText(item.optJSONObject("accountByline")) }
                    if (name.isNotBlank()) {
                        val endpoint = findObjectByKey(item, "selectActiveIdentityEndpoint")
                        out.add(
                            GoogleAccountOption(
                                name = name,
                                byline = readText(item.optJSONObject("accountByline")).takeIf { it.isNotBlank() },
                                channelHandle = readText(item.optJSONObject("channelHandle")).takeIf { it.isNotBlank() },
                                thumbnailUrl = readLastThumbnail(item.optJSONObject("accountPhoto")?.optJSONArray("thumbnails")).takeIf { it.isNotBlank() },
                                isSelected = item.optBoolean("isSelected", false),
                                signinUrl = findTokenValue(endpoint, "accountSigninToken", "signinUrl"),
                                pageId = findTokenValue(endpoint, "pageIdToken", "pageId"),
                                dataSyncId = findTokenValue(endpoint, "datasyncIdToken", "datasyncIdToken"),
                            ),
                        )
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectAccountItems(node.opt(keys.next()), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectAccountItems(node.opt(i), out)
                }
            }
        }
    }

    private fun findTokenValue(endpoint: JSONObject?, tokenKey: String, valueKey: String): String? {
        val tokens = endpoint?.optJSONArray("supportedTokens") ?: return null
        for (i in 0 until tokens.length()) {
            val v = tokens.optJSONObject(i)?.optJSONObject(tokenKey)?.optString(valueKey)
            if (!v.isNullOrBlank()) return v
        }
        return null
    }

    private fun findObjectByKey(node: Any?, targetKey: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject(targetKey)?.let { return it }
                val keys = node.keys()
                while (keys.hasNext()) {
                    findObjectByKey(node.opt(keys.next()), targetKey)?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findObjectByKey(node.opt(i), targetKey)?.let { return it }
                }
            }
        }
        return null
    }

    private fun findIntByKey(node: Any?, targetKey: String): Int? {
        when (node) {
            is JSONObject -> {
                if (node.has(targetKey)) return node.optInt(targetKey)
                val keys = node.keys()
                while (keys.hasNext()) {
                    findIntByKey(node.opt(keys.next()), targetKey)?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findIntByKey(node.opt(i), targetKey)?.let { return it }
                }
            }
        }
        return null
    }

    private fun extractChips(root: JSONObject): List<AccountFeedChip> {
        val chips = ArrayList<AccountFeedChip>()
        val seen = HashSet<String>()
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    val chip = node.optJSONObject("chipCloudChipRenderer")
                    if (chip != null) {
                        val title = readText(chip.optJSONObject("text"))
                        if (title.isNotBlank() && seen.add(title)) {
                            val nav = chip.optJSONObject("navigationEndpoint")
                            val token = nav?.optJSONObject("continuationCommand")?.optString("token")?.takeIf { it.isNotBlank() }
                            val params = nav?.optJSONObject("browseEndpoint")?.optString("params")?.takeIf { it.isNotBlank() }
                            val selected = chip.optBoolean("isSelected", false)
                            chips.add(AccountFeedChip(title = title, token = token, params = params, isSelected = selected))
                        }
                        return
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) walk(node.opt(keys.next()))
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i))
                }
            }
        }
        walk(root)
        return chips
    }

    private fun extractContinuationToken(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("continuationItemRenderer")
                    ?.optJSONObject("continuationEndpoint")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }
                node.optJSONObject("nextContinuationData")
                    ?.optString("continuation")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractContinuationToken(node.opt(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractContinuationToken(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    private fun extractLockupThumbnail(obj: JSONObject): String {
        val img = obj.optJSONObject("contentImage") ?: return ""
        val sources = img.optJSONObject("thumbnailViewModel")?.optJSONObject("image")?.optJSONArray("sources")
            ?: img.optJSONObject("collectionThumbnailViewModel")
                ?.optJSONObject("primaryThumbnail")
                ?.optJSONObject("thumbnailViewModel")
                ?.optJSONObject("image")
                ?.optJSONArray("sources")
        return sources?.let(::readLastSourceUrl).orEmpty()
    }

    private fun extractLockupDuration(obj: JSONObject): String {
        val overlays = obj.optJSONObject("contentImage")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONArray("overlays")
            ?: obj.optJSONObject("contentImage")
                ?.optJSONObject("collectionThumbnailViewModel")
                ?.optJSONObject("primaryThumbnail")
                ?.optJSONObject("thumbnailViewModel")
                ?.optJSONArray("overlays")
            ?: return ""
        for (i in 0 until overlays.length()) {
            val badges = overlays.optJSONObject(i)
                ?.optJSONObject("thumbnailOverlayBadgeViewModel")
                ?.optJSONArray("thumbnailBadges") ?: continue
            for (j in 0 until badges.length()) {
                val txt = badges.optJSONObject(j)
                    ?.optJSONObject("thumbnailBadgeViewModel")
                    ?.optString("text")
                    .orEmpty()
                    .trim()
                if (txt.isNotBlank()) return txt
            }
        }
        return ""
    }

    private fun findChannelId(node: Any?): String {
        when (node) {
            is JSONObject -> {
                val bid = node.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
                if (bid.startsWith("UC")) return bid
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findChannelId(node.opt(keys.next()))
                    if (found.isNotBlank()) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findChannelId(node.opt(i))
                    if (found.isNotBlank()) return found
                }
            }
        }
        return ""
    }

    private fun extractChannelIdFromRuns(obj: JSONObject?): String {
        val runs = obj?.optJSONArray("runs") ?: return ""
        for (i in 0 until runs.length()) {
            val bid = runs.optJSONObject(i)
                ?.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                .orEmpty()
            if (bid.startsWith("UC")) return bid
        }
        return ""
    }

    private fun hasLiveBadge(obj: JSONObject): Boolean {
        val badges = obj.optJSONArray("badges") ?: return false
        for (i in 0 until badges.length()) {
            val style = badges.optJSONObject(i)?.optJSONObject("metadataBadgeRenderer")?.optString("style").orEmpty()
            if (style.contains("LIVE", ignoreCase = true)) return true
        }
        return false
    }

    private fun readText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple.trim()
        val content = obj.optString("content")
        if (content.isNotBlank()) return content.trim()
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString().trim()
    }

    private fun readLastThumbnail(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        for (i in arr.length() - 1 downTo 0) {
            val url = arr.optJSONObject(i)?.optString("url").orEmpty().trim()
            if (url.isNotBlank()) return normalizeUrl(url)
        }
        return ""
    }

    private fun readLastSourceUrl(arr: JSONArray?): String = readLastThumbnail(arr)

    private fun normalizeUrl(url: String): String =
        when {
            url.startsWith("//") -> "https:$url"
            else -> url
        }

    private fun parseDurationSeconds(text: String): Int {
        val clean = text.trim()
        if (clean.isBlank() || !clean.contains(':')) return 0
        val parts = clean.split(':').mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }
}
