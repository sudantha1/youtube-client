package io.github.aedev.flow.ui.screens.home

import android.content.Context
import android.util.Log
import io.github.aedev.flow.R
import io.github.aedev.flow.data.local.HomeFeedCacheRepository
import io.github.aedev.flow.data.local.PlayerPreferences
import io.github.aedev.flow.data.local.SubscriptionRepository
import io.github.aedev.flow.data.model.Video
import io.github.aedev.flow.data.recommendation.ChannelMemoryRepository
import io.github.aedev.flow.data.recommendation.FlowNeuroEngine
import io.github.aedev.flow.data.recommendation.LiveTitlePlay
import io.github.aedev.flow.data.recommendation.NeighbourChannelsRepository
import io.github.aedev.flow.data.recommendation.NeuroScoring
import io.github.aedev.flow.data.recommendation.RankTrace
import io.github.aedev.flow.data.repository.YouTubeRepository
import io.github.aedev.flow.data.subscriptions.SubscriptionFeedRepository
import io.github.aedev.flow.ui.screens.home.chips.HomeChipFeeds
import io.github.aedev.flow.utils.NetworkState
import io.github.aedev.flow.utils.PerformanceDispatcher
import io.github.aedev.flow.utils.ThumbnailUrlResolver
import io.github.aedev.flow.utils.traced
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull

private data class Wave1FeedResults(
    val discovery: List<Pair<String, List<Video>>>,
    val related: RelatedGraphFetchResult,
)

internal class HomeFeedLoader(
    private val scope: CoroutineScope,
    private val session: HomeFeedSession,
    private val appContext: Context,
    private val repository: YouTubeRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val subscriptionFeedRepository: SubscriptionFeedRepository,
    private val playerPreferences: PlayerPreferences,
    private val feedSources: HomeFeedSources,
    private val persistentHomeFeedCache: HomeFeedCacheRepository,
    private val channelMemory: ChannelMemoryRepository,
    private val neighbourChannels: NeighbourChannelsRepository,
    private val laneYield: HomeLaneYieldRecorder,
    private val recentPlays: suspend () -> List<LiveTitlePlay>,
    private val chipFeeds: HomeChipFeeds,
    private val snapshotRecorder: HomeSnapshotRecorder,
    private val enricher: HomeChannelEnricher,
    private val wave2: HomeWave2Discovery,
    private val lateMerges: HomeLateMerges,
    private val firstRound: HomeFirstRound,
    private val onRefreshFailed: () -> Unit,
) {
    private companion object {
        const val SNAPSHOT_FEED_DEBOUNCE_MS = 2_000L

        // Trace section the Home refresh benchmark reads (#1301).
        const val TRACE_WAVE1 = "home.wave1"
    }

    private val uiState = session.uiState
    private var feedJob: Job? = null
    private var visibleMetadataJob: Job? = null
    private var snapshotFeedJob: Job? = null

    val isLoadRunning: Boolean get() = feedJob?.isActive == true

    fun hydratePersistentHomeFeed() {
        scope.launch(PerformanceDispatcher.networkIO) {
            val cachedCards =
                runCatching {
                    persistentHomeFeedCache.loadLastFeedCards(session.cacheFilters())
                }.getOrElse { emptyList() }
            if (cachedCards.isEmpty()) return@launch
            val cached = cachedCards.map { it.video }
            // Cards the viewer already had on screen are old news; only the rest come back (#1447), unless offline.
            val feedHistory = runCatching { FlowNeuroEngine.getBrainSnapshot().feedHistory }.getOrDefault(emptyMap())
            val launchCards =
                cachedCardsAtLaunch(
                    cached = cached.filterWatched(session.watchedVideoIds.value),
                    isOnline = NetworkState.isOnline(appContext),
                ) { (feedHistory[it]?.showCount ?: 0) > 0 }
            if (launchCards.isEmpty()) return@launch

            // Shown before any network call: the collaboration avatars fill in after (#1301).
            var shownIds = emptyList<String>()
            uiState.update { state ->
                if (state.videos.isNotEmpty()) return@update state
                val videos = launchCards
                shownIds = videos.map { it.id }
                session.cachedOnScreenIds = shownIds.toSet()
                HomeFeedCache.update(videos, state.shorts)
                state.copy(
                    videos = videos,
                    origins = state.origins + originsOfSaved(cachedCards),
                    isFlowFeed = true,
                    error = null,
                    lastRefreshTime = System.currentTimeMillis(),
                )
            }
            if (shownIds.isEmpty()) return@launch
            val hydratedCached = repository.enrichLikelyCollabAvatarStacks(cached, limit = 8)
            if (hydratedCached != cached) {
                val hydratedById = hydratedCached.associateBy { it.id }
                uiState.update { state ->
                    if (state.videos.map { it.id } != shownIds) return@update state
                    state.copy(videos = state.videos.map { hydratedById[it.id] ?: it })
                }
            }
            enricher.enrichVisibleChannelMetadata(hydratedCached)?.let {
                persistentHomeFeedCache.saveLastFeed(it, uiState.value.origins)
            }
        }
    }

    fun loadFlowFeed(forceRefresh: Boolean = false) {
        if (uiState.value.isLoading && !forceRefresh) return

        wave2.cancel()
        feedJob?.cancel()
        lateMerges.cancelStoreRefreshes()
        visibleMetadataJob?.cancel()
        session.feedGeneration++
        uiState.update { it.copy(isLoading = true, error = null) }

        feedJob =
            scope.launch(PerformanceDispatcher.networkIO) {
                try {
                    val page = io.github.aedev.flow.data.auth.GoogleAccountYouTubeClient.getHomeFeedPage()
                    val videos = page.videos.distinctBy { it.id }
                    val shorts = page.shorts.map { s ->
                        Video(
                            id = s.id,
                            title = s.title,
                            channelName = s.channelName,
                            channelId = s.channelId,
                            thumbnailUrl = s.thumbnailUrl,
                            duration = (s.durationMs / 1_000L).toInt(),
                            viewCount = s.viewCount,
                            uploadDate = s.uploadDate,
                            channelThumbnailUrl = s.channelThumbnailUrl,
                            isShort = true,
                        )
                    }
                    session.googleContinuationToken = page.continuationToken
                    session.googleChips = page.chips
                    chipFeeds.publishGoogleChips(page.chips)

                    val now = System.currentTimeMillis()
                    if (videos.isNotEmpty() || shorts.isNotEmpty()) {
                        HomeFeedCache.update(videos, shorts)
                        uiState.update {
                            it.copy(
                                videos = videos,
                                shorts = shorts,
                                isLoading = false,
                                isFlowFeed = true,
                                hasMorePages = !page.continuationToken.isNullOrBlank(),
                                error = null,
                                lastRefreshTime = now,
                            )
                        }
                    } else {
                        val hasExisting = uiState.value.videos.isNotEmpty()
                        if (hasExisting) {
                            onRefreshFailed()
                            uiState.update { it.copy(isLoading = false) }
                        } else {
                            uiState.update {
                                it.copy(
                                    isLoading = false,
                                    error = "Could not load your Google Account home feed. Pull to refresh.",
                                )
                            }
                        }
                    }
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(HOME_LOG_TAG, "Google Account home feed failed", e)
                    if (uiState.value.videos.isNotEmpty()) {
                        onRefreshFailed()
                        uiState.update { it.copy(isLoading = false) }
                    } else {
                        uiState.update {
                            it.copy(
                                isLoading = false,
                                error = e.message ?: "Failed to load home feed",
                            )
                        }
                    }
                    return@launch
                }
            }
    }

    /** Keeps the recorded snapshot's shown feed current as wave 2, late uploads and load-more add to it. */
    @OptIn(FlowPreview::class)
    private fun recordShownFeed(trace: RankTrace) {
        snapshotFeedJob?.cancel()
        snapshotFeedJob =
            scope.launch(PerformanceDispatcher.diskIO) {
                uiState
                    .map { it.videos }
                    .distinctUntilChanged()
                    .debounce(SNAPSHOT_FEED_DEBOUNCE_MS)
                    .collect { videos -> snapshotRecorder.recordShown(videos, uiState.value.origins, trace) }
            }
    }

    /**
     * Nothing to fall back to: the trending kiosk this used to load is retired, and the charts
     * that replaced it belong on Explore, not mixed into the feed. The screen settles empty and
     * offers a refresh instead of filling itself with unrelated content. A feed already on
     * screen stays, still loading more, and the viewer is told the refresh failed (#1317).
     */
    private fun settleWithoutFeed(error: String?) {
        session.cachedOnScreenIds = null
        var keptFeed = false
        uiState.update {
            keptFeed = it.isFlowFeed && it.videos.isNotEmpty()
            if (keptFeed) {
                it.copy(isLoading = false, isRefreshing = false)
            } else {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    hasMorePages = false,
                    isFlowFeed = false,
                    error = error,
                )
            }
        }
        if (keptFeed) onRefreshFailed()
    }
}
