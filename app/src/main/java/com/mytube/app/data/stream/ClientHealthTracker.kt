package com.mytube.app.data.stream

import android.content.Context
import android.content.SharedPreferences
import com.metrolist.innertubex.extraction.strategy.ClientFailureKind
import com.metrolist.innertubex.extraction.strategy.ClientHealthMonitor
import com.metrolist.innertubex.extraction.strategy.ClientHealthScope
import com.metrolist.innertubex.utils.sha1
import com.mytube.app.data.NetworkClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlin.math.min

@Serializable
data class ClientHealth(
    val successes: Int = 0,
    val failures: Int = 0,
    val consecutiveFailures: Int = 0,
    val lastFailure: ClientFailureKind? = null,
    val lastFailureAtMs: Long? = null,
    val cooldownUntilMs: Long? = null,
)

class ClientHealthTracker(context: Context) : ClientHealthMonitor {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("mytube_stream_engine", Context.MODE_PRIVATE)

    private data class HealthKey(
        val clientId: String,
        val scope: ClientHealthScope?,
        val account: String,
    )

    @Serializable
    private data class HealthSnapshot(
        val schema: Int = SCHEMA_VERSION,
        val entries: List<PersistedHealth> = emptyList(),
    )

    @Serializable
    private data class PersistedHealth(
        val clientId: String,
        val scope: ClientHealthScope?,
        val account: String,
        val health: ClientHealth,
    )

    private val lock = Any()
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var accountIdentity: String = "anon"

    private var state: Map<HealthKey, ClientHealth> = load()

    fun setAccountIdentity(id: String) {
        accountIdentity = sha1(id.ifBlank { "anon" }).take(24)
    }

    private fun key(clientId: String, scope: ClientHealthScope?): HealthKey =
        HealthKey(clientId, scope, accountIdentity)

    private fun health(clientId: String, scope: ClientHealthScope? = null): ClientHealth =
        synchronized(lock) { state[key(clientId, scope)] ?: ClientHealth() }

    override fun scoreAdjustment(clientId: String, scope: ClientHealthScope?): Int =
        healthAdjustment(health(clientId)) + (scope?.let { healthAdjustment(health(clientId, it)) } ?: 0)

    private fun healthAdjustment(health: ClientHealth): Int {
        val now = System.currentTimeMillis()
        val successBonus = min(health.successes, MAX_SUCCESS_BONUS_COUNT) * SUCCESS_BONUS
        val failurePenalty = min(health.consecutiveFailures, MAX_CONSECUTIVE_FAILURES) * FAILURE_PENALTY
        val cooldownPenalty = if ((health.cooldownUntilMs ?: 0L) > now) COOLDOWN_PENALTY else 0
        return successBonus - failurePenalty - cooldownPenalty
    }

    fun clientsInCooldown(scope: ClientHealthScope): Set<String> {
        val acct = accountIdentity
        val now = System.currentTimeMillis()
        return synchronized(lock) {
            state.entries
                .filter { (key, h) ->
                    key.account == acct &&
                        (key.scope == null || key.scope == scope) &&
                        (h.cooldownUntilMs ?: 0L) > now &&
                        (h.lastFailure == ClientFailureKind.PLAYABILITY || h.lastFailure == ClientFailureKind.PLAYER_REQUEST)
                }
                .mapTo(mutableSetOf()) { it.key.clientId }
        }
    }

    override fun recordSuccess(clientId: String, scope: ClientHealthScope?) {
        synchronized(lock) {
            val k = key(clientId, scope)
            val current = state[k] ?: ClientHealth()
            state = (state - k) + (k to current.copy(
                successes = current.successes + 1,
                consecutiveFailures = 0,
                cooldownUntilMs = null,
            ))
            persistAsync(state)
        }
    }

    override fun recordFailure(clientId: String, kind: ClientFailureKind, scope: ClientHealthScope?) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val k = key(clientId, scope)
            val current = state[k] ?: ClientHealth()
            val consecutive = current.consecutiveFailures + 1
            val cooldownMs = when {
                kind == ClientFailureKind.MEDIA_FORBIDDEN -> FORBIDDEN_COOLDOWN_MS
                consecutive >= FAILURES_BEFORE_COOLDOWN -> DEFAULT_COOLDOWN_MS
                else -> 0L
            }
            state = (state - k) + (k to current.copy(
                failures = current.failures + 1,
                consecutiveFailures = consecutive,
                lastFailure = kind,
                lastFailureAtMs = now,
                cooldownUntilMs = (now + cooldownMs).takeIf { cooldownMs > 0L },
            ))
            persistAsync(state)
        }
    }

    fun forgivePlayabilityFailuresSince(sinceMs: Long) {
        val acct = accountIdentity
        synchronized(lock) {
            state = state.mapValues { (key, health) ->
                if (key.account == acct &&
                    health.lastFailure == ClientFailureKind.PLAYABILITY &&
                    (health.lastFailureAtMs ?: 0L) >= sinceMs
                ) {
                    health.copy(consecutiveFailures = 0, cooldownUntilMs = null)
                } else {
                    health
                }
            }
            persistAsync(state)
        }
    }

    fun resetAll() {
        synchronized(lock) {
            state = emptyMap()
            persistAsync(state)
        }
    }

    private fun load(): Map<HealthKey, ClientHealth> {
        val raw = prefs.getString("client_health_json", "").orEmpty()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val snapshot = NetworkClient.sharedJson.decodeFromString<HealthSnapshot>(raw)
            if (snapshot.schema != SCHEMA_VERSION) return emptyMap()
            snapshot.entries.takeLast(MAX_PERSISTED_ENTRIES).associate {
                HealthKey(it.clientId, it.scope, it.account) to it.health
            }
        }.getOrDefault(emptyMap())
    }

    private fun persistAsync(snapshotMap: Map<HealthKey, ClientHealth>) {
        val entries = snapshotMap.entries.toList().takeLast(MAX_PERSISTED_ENTRIES).map { (k, v) ->
            PersistedHealth(k.clientId, k.scope, k.account, v)
        }
        persistScope.launch {
            runCatching {
                prefs.edit()
                    .putString("client_health_json", NetworkClient.sharedJson.encodeToString(HealthSnapshot(entries = entries)))
                    .apply()
            }
        }
    }

    companion object {
        private const val SCHEMA_VERSION = 2
        private const val MAX_SUCCESS_BONUS_COUNT = 5
        private const val SUCCESS_BONUS = 2
        private const val MAX_CONSECUTIVE_FAILURES = 5
        private const val FAILURE_PENALTY = 18
        private const val COOLDOWN_PENALTY = 1_000
        private const val FAILURES_BEFORE_COOLDOWN = 2
        private const val DEFAULT_COOLDOWN_MS = 2 * 60 * 1000L
        private const val FORBIDDEN_COOLDOWN_MS = 10 * 60 * 1000L
        private const val MAX_PERSISTED_ENTRIES = 64
    }
}
