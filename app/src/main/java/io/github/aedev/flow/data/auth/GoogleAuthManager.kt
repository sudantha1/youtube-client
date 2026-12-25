package io.github.aedev.flow.data.auth

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.webkit.CookieManager
import io.github.aedev.flow.innertube.YouTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Central manager for the user's Google / YouTube account session.
 *
 * Persists credentials in [SharedPreferences], keeps [YouTube] (InnerTube for YouTube Music
 * and main-site YouTube) and [GoogleAccountYouTubeClient] synchronized, and exposes reactive
 * [session] state so the UI can gate on sign-in and reload feeds on account changes.
 */
object GoogleAuthManager {

    private const val TAG = "GoogleAuthManager"
    private const val PREF_NAME = "flow_google_auth_prefs"

    private const val KEY_COOKIES = "cookies"
    private const val KEY_VISITOR_DATA = "visitor_data"
    private const val KEY_DATA_SYNC_ID = "data_sync_id"
    private const val KEY_DELEGATED_SESSION_ID = "delegated_session_id"
    private const val KEY_AUTH_USER = "auth_user"
    private const val KEY_ACCOUNT_NAME = "account_name"
    private const val KEY_ACCOUNT_EMAIL = "account_email"
    private const val KEY_ACCOUNT_HANDLE = "account_handle"
    private const val KEY_AVATAR_URL = "avatar_url"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _session = MutableStateFlow(GoogleAuthSession())
    val session: StateFlow<GoogleAuthSession> = _session.asStateFlow()

    /** Increments whenever the active Google account changes (login, switch, or logout). */
    private val _sessionVersion = MutableStateFlow(0L)
    val sessionVersion: StateFlow<Long> = _sessionVersion.asStateFlow()

    val isLoggedIn: Boolean
        get() = _session.value.isLoggedIn

    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    prefs = context.applicationContext.getSharedPreferences(
                        PREF_NAME,
                        Context.MODE_PRIVATE,
                    )
                    val loaded = loadFromPrefs()
                    _session.value = loaded
                    applyToClients(loaded)
                }
            }
        }
    }

    private fun loadFromPrefs(): GoogleAuthSession {
        val p = prefs ?: return GoogleAuthSession()
        return GoogleAuthSession(
            cookies = p.getString(KEY_COOKIES, "").orEmpty(),
            visitorData = p.getString(KEY_VISITOR_DATA, "").orEmpty(),
            dataSyncId = p.getString(KEY_DATA_SYNC_ID, "").orEmpty(),
            delegatedSessionId = p.getString(KEY_DELEGATED_SESSION_ID, "").orEmpty(),
            authUser = GoogleAuthSession.sanitizeAuthUser(p.getString(KEY_AUTH_USER, "0").orEmpty()),
            accountName = p.getString(KEY_ACCOUNT_NAME, "").orEmpty(),
            accountEmail = p.getString(KEY_ACCOUNT_EMAIL, "").orEmpty(),
            accountHandle = p.getString(KEY_ACCOUNT_HANDLE, "").orEmpty(),
            avatarUrl = p.getString(KEY_AVATAR_URL, "").orEmpty(),
        )
    }

    private fun saveToPrefs(session: GoogleAuthSession) {
        prefs?.edit()?.apply {
            putString(KEY_COOKIES, session.cookies)
            putString(KEY_VISITOR_DATA, session.visitorData)
            putString(KEY_DATA_SYNC_ID, session.dataSyncId)
            putString(KEY_DELEGATED_SESSION_ID, session.delegatedSessionId)
            putString(KEY_AUTH_USER, GoogleAuthSession.sanitizeAuthUser(session.authUser))
            putString(KEY_ACCOUNT_NAME, session.accountName)
            putString(KEY_ACCOUNT_EMAIL, session.accountEmail)
            putString(KEY_ACCOUNT_HANDLE, session.accountHandle)
            putString(KEY_AVATAR_URL, session.avatarUrl)
        }?.apply()
    }

    fun applyToClients(session: GoogleAuthSession = _session.value) {
        val loggedIn = session.isLoggedIn
        YouTube.cookie = session.cookies.takeIf { loggedIn && it.isNotBlank() }
        YouTube.visitorData = session.visitorData.takeIf { it.isNotBlank() }
        YouTube.dataSyncId = session.dataSyncId.takeIf { loggedIn && it.isNotBlank() }
        YouTube.delegatedSessionId = session.effectivePageId.takeIf { loggedIn && it.isNotBlank() }
        YouTube.authUser = GoogleAuthSession.sanitizeAuthUser(session.authUser)
        YouTube.useLoginForBrowse = loggedIn
        GoogleAccountYouTubeClient.setAuthSession(session)
    }

    suspend fun fetchAccounts(candidate: GoogleAuthSession): List<GoogleAccountOption> =
        withContext(Dispatchers.IO) {
            runCatching {
                GoogleAccountYouTubeClient.getAccountsList(candidate)
            }.getOrElse { e ->
                Log.w(TAG, "fetchAccounts failed: ${e.message}")
                emptyList()
            }
        }

    suspend fun validateAndSave(
        rawSession: GoogleAuthSession,
        knownAccounts: List<GoogleAccountOption>? = null,
    ): GoogleAuthSession? =
        withContext(Dispatchers.IO) {
            if (!rawSession.isLoggedIn) return@withContext null

            val accounts = knownAccounts ?: fetchAccounts(rawSession)
            val resolvedDataSyncId =
                if (GoogleAuthSession.sanitizeDataSyncId(rawSession.dataSyncId).isBlank()) {
                    accounts.firstOrNull { it.isSelected }?.dataSyncId
                        ?: accounts.singleOrNull()?.dataSyncId
                        ?: rawSession.dataSyncId
                } else {
                    rawSession.dataSyncId
                }

            val resolvedDelegated =
                rawSession.delegatedSessionId.ifBlank {
                    val matched = accounts.firstOrNull {
                        it.isSelected ||
                            (!it.dataSyncId.isNullOrBlank() &&
                                GoogleAuthSession.sanitizeDataSyncId(it.dataSyncId) ==
                                GoogleAuthSession.sanitizeDataSyncId(resolvedDataSyncId))
                    }
                    matched?.pageId?.takeIf { it.isNotBlank() }
                        ?: GoogleAuthSession.delegatedSessionIdFromDataSyncId(resolvedDataSyncId).orEmpty()
                }

            val candidate = rawSession.copy(
                visitorData = GoogleAuthSession.sanitizeVisitorData(rawSession.visitorData),
                dataSyncId = resolvedDataSyncId,
                delegatedSessionId = resolvedDelegated,
                authUser = GoogleAuthSession.sanitizeAuthUser(rawSession.authUser),
            )

            val profile = runCatching {
                GoogleAccountYouTubeClient.getAccountProfile(candidate)
            }.getOrNull()

            val finalSession = candidate.copy(
                accountName = profile?.name?.ifBlank { candidate.accountName } ?: candidate.accountName.ifBlank { "Google Account" },
                accountEmail = profile?.email?.ifBlank { candidate.accountEmail } ?: candidate.accountEmail,
                accountHandle = profile?.handle?.ifBlank { candidate.accountHandle } ?: candidate.accountHandle,
                avatarUrl = profile?.avatarUrl?.ifBlank { candidate.avatarUrl } ?: candidate.avatarUrl,
            )

            saveToPrefs(finalSession)
            _session.value = finalSession
            applyToClients(finalSession)
            _sessionVersion.value = _sessionVersion.value + 1L
            finalSession
        }

    suspend fun refreshProfile(): GoogleAuthSession? =
        withContext(Dispatchers.IO) {
            val current = _session.value
            if (!current.isLoggedIn) return@withContext null
            val profile = runCatching {
                GoogleAccountYouTubeClient.getAccountProfile(current)
            }.getOrNull() ?: return@withContext current

            val updated = current.copy(
                accountName = profile.name.ifBlank { current.accountName },
                accountEmail = profile.email.ifBlank { current.accountEmail },
                accountHandle = profile.handle.ifBlank { current.accountHandle },
                avatarUrl = profile.avatarUrl.ifBlank { current.avatarUrl },
            )
            if (updated != current) {
                saveToPrefs(updated)
                _session.value = updated
                applyToClients(updated)
            }
            updated
        }

    suspend fun signOut() {
        prefs?.edit()?.clear()?.apply()
        val empty = GoogleAuthSession()
        _session.value = empty
        applyToClients(empty)
        _sessionVersion.value = _sessionVersion.value + 1L
        withContext(Dispatchers.Main) {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
        }
    }
}
