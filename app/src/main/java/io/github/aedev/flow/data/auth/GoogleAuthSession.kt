package io.github.aedev.flow.data.auth

import androidx.compose.runtime.Immutable
import java.security.MessageDigest

/**
 * Immutable snapshot of the signed-in Google / YouTube account session.
 *
 * Carries the cookies and identity headers needed to authenticate both
 * main-site YouTube (`https://www.youtube.com`) and YouTube Music
 * (`https://music.youtube.com`) InnerTube requests.
 */
@Immutable
data class GoogleAuthSession(
    val cookies: String = "",
    val visitorData: String = "",
    val dataSyncId: String = "",
    val delegatedSessionId: String = "",
    val authUser: String = "0",
    val accountName: String = "",
    val accountEmail: String = "",
    val accountHandle: String = "",
    val avatarUrl: String = "",
) {
    val isLoggedIn: Boolean
        get() = hasSupportedYouTubeAuthCookie(cookies)

    /** Effective `onBehalfOfUser` / `X-Goog-PageId` value — only set for delegated brand accounts. */
    val effectivePageId: String
        get() {
            val direct = delegatedSessionId.trim()
            if (direct.isNotBlank() && !direct.contains("||")) return direct
            return delegatedSessionIdFromDataSyncId(dataSyncId).orEmpty()
        }

    /**
     * Builds the `SAPISIDHASH` (+ `SAPISID1PHASH` / `SAPISID3PHASH`) Authorization header
     * for the given origin (`https://www.youtube.com` or `https://music.youtube.com`).
     */
    fun buildAuthorizationHeader(origin: String): String? {
        val map = parseCookies(cookies)
        val sapisid = map["SAPISID"] ?: map["__Secure-3PAPISID"] ?: map["__Secure-1PAPISID"] ?: return null
        val sapisid1p = map["__Secure-1PAPISID"]
        val sapisid3p = map["__Secure-3PAPISID"]
        val timestamp = System.currentTimeMillis() / 1000L

        val parts = ArrayList<String>(3)
        parts.add("SAPISIDHASH ${timestamp}_${sha1("$timestamp $sapisid $origin")}")
        if (!sapisid1p.isNullOrBlank()) {
            parts.add("SAPISID1PHASH ${timestamp}_${sha1("$timestamp $sapisid1p $origin")}")
        }
        if (!sapisid3p.isNullOrBlank()) {
            parts.add("SAPISID3PHASH ${timestamp}_${sha1("$timestamp $sapisid3p $origin")}")
        }
        return parts.joinToString(" ")
    }

    companion object {
        private val SUPPORTED_AUTH_COOKIES = listOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")

        fun hasSupportedYouTubeAuthCookie(cookieHeader: String): Boolean {
            if (cookieHeader.isBlank()) return false
            val map = parseCookies(cookieHeader)
            return SUPPORTED_AUTH_COOKIES.any { key -> !map[key].isNullOrBlank() }
        }

        fun parseCookies(cookieHeader: String): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            cookieHeader.split(';').forEach { part ->
                val idx = part.indexOf('=')
                if (idx > 0) {
                    val key = part.substring(0, idx).trim()
                    val value = part.substring(idx + 1).trim()
                    if (key.isNotEmpty()) map[key] = value
                }
            }
            return map
        }

        fun mergeCookieStrings(vararg cookieStrings: String): String {
            val merged = LinkedHashMap<String, String>()
            for (raw in cookieStrings) {
                if (raw.isBlank()) continue
                parseCookies(raw).forEach { (k, v) ->
                    if (k.isNotBlank() && v.isNotBlank()) {
                        merged[k] = v
                    }
                }
            }
            return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }

        fun sanitizeDataSyncId(raw: String): String =
            raw.trim().substringBefore("||").ifBlank {
                raw.trim().substringAfter("||", "").trim()
            }

        fun sanitizeVisitorData(raw: String): String =
            raw.filterNot(Char::isWhitespace).removePrefix("=")

        fun sanitizeAuthUser(raw: String): String =
            raw.filter { it.isDigit() }.ifBlank { "0" }

        fun delegatedSessionIdFromDataSyncId(rawDataSyncId: String): String? {
            val raw = rawDataSyncId.trim()
            if ("||" !in raw) return null
            val page = raw.substringBefore("||").trim()
            return page.takeIf { it.isNotEmpty() && raw.substringAfter("||").isNotBlank() }
        }

        fun sha1(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-1")
                .digest(input.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                sb.append(String.format("%02x", b))
            }
            return sb.toString()
        }
    }
}

@Immutable
data class GoogleAccountOption(
    val name: String,
    val byline: String? = null,
    val channelHandle: String? = null,
    val thumbnailUrl: String? = null,
    val isSelected: Boolean = false,
    val signinUrl: String? = null,
    val pageId: String? = null,
    val dataSyncId: String? = null,
)
