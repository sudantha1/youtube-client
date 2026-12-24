package com.mytube.app.data.stream

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogEvent
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.StreamExtractor
import com.metrolist.innertubex.extraction.YtConfigParser
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.strategy.ContentAwareFallbackStrategy
import com.metrolist.innertubex.models.YouTubeLocale
import com.metrolist.innertubex.utils.sanitizeCookieString
import com.mytube.app.data.NetworkClient
import com.mytube.app.data.auth.AuthSession
import com.mytube.app.data.auth.AuthStore
import com.mytube.app.data.potoken.AndroidTokenProvider
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult as NpPoTokenResult
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import java.util.Locale

private object MyTubeInnerTubeLogger : InnerTubeLogger {
    private const val TAG = "MyTubeInnerTubeX"
    override fun log(event: InnerTubeLogEvent) {
        val msg = "${event.tag}: ${event.message}"
        when (event.level) {
            InnerTubeLogLevel.DEBUG -> Log.d(TAG, msg)
            InnerTubeLogLevel.INFO -> Log.i(TAG, msg)
            InnerTubeLogLevel.WARN -> Log.w(TAG, msg)
            InnerTubeLogLevel.ERROR -> Log.e(TAG, msg)
        }
    }
}

object MyTubeStreamEngine {

    private const val FARADAY_URL =
        "https://raw.githubusercontent.com/MetrolistGroup/faraday/master/registry/player_configs.json"

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var initialized = false

    lateinit var httpClient: HttpClient
        private set
    lateinit var innerTube: InnerTube
        private set
    lateinit var cipherService: YouTubeCipherService
        private set
    lateinit var clientHealthTracker: ClientHealthTracker
        private set
    lateinit var tokenProvider: AndroidTokenProvider
        private set
    lateinit var streamResolver: VideoStreamResolver
        private set

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            NetworkClient.init(appCtx)
            val prefs: SharedPreferences =
                appCtx.getSharedPreferences("mytube_player_config", Context.MODE_PRIVATE)

            val playerConfigRepository = object : PlayerConfigRepository {
                override val enabled: Boolean = true
                override val sourceUrl: String get() = FARADAY_URL
                override val defaultSourceUrl: String get() = FARADAY_URL
                override var cachedJson: String
                    get() = prefs.getString("remote_json", "").orEmpty()
                    set(value) { prefs.edit().putString("remote_json", value).apply() }
                override var cachedAtMs: Long
                    get() = prefs.getLong("remote_at", 0L)
                    set(value) { prefs.edit().putLong("remote_at", value).apply() }
                override var cachedSourceUrl: String
                    get() = prefs.getString("remote_url", "").orEmpty()
                    set(value) { prefs.edit().putString("remote_url", value).apply() }
                override var cachedEtag: String
                    get() = prefs.getString("remote_etag", "").orEmpty()
                    set(value) { prefs.edit().putString("remote_etag", value).apply() }
            }

            httpClient = NetworkClient.createKtorClient()
            innerTube = InnerTube(httpClient, logger = MyTubeInnerTubeLogger).apply {
                val loc = Locale.getDefault()
                locale = YouTubeLocale(
                    gl = loc.country.takeIf { it.length == 2 } ?: "US",
                    hl = loc.language.ifBlank { "en" }
                )
            }
            val playerConfigStore = RemotePlayerConfigStore(
                httpClient,
                playerConfigRepository,
                MyTubeInnerTubeLogger
            )
            cipherService = YouTubeCipherService(httpClient, playerConfigStore, MyTubeInnerTubeLogger)
            val configParser: YtConfigParser = YtConfigParserImpl(
                httpClient,
                innerTube,
                playerConfigStore,
                MyTubeInnerTubeLogger,
                cipherService = cipherService
            )
            clientHealthTracker = ClientHealthTracker(appCtx)
            val fallbackStrategy = ContentAwareFallbackStrategy(clientHealthTracker)
            tokenProvider = AndroidTokenProvider(appCtx)

            val extractor: StreamExtractor = InnerTubeExtractor(
                configParser = configParser,
                cipherService = cipherService,
                innerTube = innerTube,
                fallbackStrategy = fallbackStrategy,
                tokenProvider = tokenProvider,
                clientHealthMonitor = clientHealthTracker,
                logger = MyTubeInnerTubeLogger
            )

            // Wire NewPipeExtractor v0.27.2 to share the exact same BotGuard WebView PoToken minter!
            YoutubeStreamExtractor.setPoTokenProvider(
                PoTokenProvider { videoId ->
                    runCatching {
                        val snap = innerTube.sessionSnapshot()
                        val visitor = snap.visitorData?.takeIf { it.isNotBlank() }
                            ?: runBlocking(Dispatchers.IO) { innerTube.fetchFreshVisitorData() }
                            ?: return@PoTokenProvider null
                        val minted = tokenProvider.peekCachedPoToken(videoId, visitor, snap.cookie)
                            ?: runBlocking { tokenProvider.getPoToken(videoId, visitor, snap.cookie) }
                            ?: return@PoTokenProvider null
                        NpPoTokenResult(
                            minted.visitorData,
                            minted.playerRequestToken,
                            minted.streamingDataToken
                        )
                    }.getOrNull()
                }
            )

            streamResolver = VideoStreamResolver(
                extractor = extractor,
                innerTube = innerTube,
                tokenProvider = tokenProvider,
                clientHealthTracker = clientHealthTracker,
                cipherService = cipherService
            )
            initialized = true

            // Restore persisted AuthSession + prewarm BotGuard WebView & cipher config in background
            engineScope.launch {
                runCatching {
                    val savedSession = AuthStore(appCtx).load()
                    syncAuthSession(savedSession)
                }
                runCatching {
                    val snap = innerTube.sessionSnapshot()
                    if (snap.visitorData.isNullOrBlank()) {
                        val fresh = innerTube.fetchFreshVisitorData()
                        if (!fresh.isNullOrBlank()) {
                            innerTube.replaceSession(
                                cookie = snap.cookie,
                                visitorData = fresh,
                                dataSyncId = snap.dataSyncId,
                                authUser = snap.authUser,
                                useLoginForBrowse = !snap.cookie.isNullOrBlank(),
                                delegatedSessionId = snap.delegatedSessionId
                            )
                        }
                    }
                }
                runCatching { tokenProvider.prewarm() }
                runCatching { extractor.prewarm() }
            }
        }
    }

    fun syncAuthSession(session: AuthSession) {
        if (!initialized) return
        val cleanCookie = session.cookies.takeIf { it.isNotBlank() }?.let(::sanitizeCookieString)
        val visitor = session.visitorData.takeIf { it.isNotBlank() }
            ?: innerTube.sessionSnapshot().visitorData
        val pageId = session.pageId.takeIf { it.isNotBlank() }
        clientHealthTracker.setAccountIdentity("${session.accountHandle}|${session.accountName}|$pageId")
        innerTube.replaceSession(
            cookie = cleanCookie,
            visitorData = visitor,
            dataSyncId = pageId,
            authUser = session.authUser.ifBlank { "0" },
            useLoginForBrowse = !cleanCookie.isNullOrBlank(),
            delegatedSessionId = pageId
        )
        engineScope.launch {
            streamResolver.clearAll()
        }
    }
}
