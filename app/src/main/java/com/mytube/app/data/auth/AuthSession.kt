package com.mytube.app.data.auth

import androidx.compose.runtime.Immutable
import java.security.MessageDigest

@Immutable
data class AuthSession(
    val cookies: String = "",
    val visitorData: String = "",
    val authUser: String = "0",
    val pageId: String = "",
    val accountName: String = "",
    val accountHandle: String = "",
    val avatarUrl: String = ""
) {
    val isLoggedIn: Boolean
        get() {
            if (cookies.isBlank()) return false
            val map = parseCookies(cookies)
            return !map["SAPISID"].isNullOrBlank() || !map["__Secure-3PAPISID"].isNullOrBlank()
        }

    fun buildAuthorizationHeader(origin: String = "https://www.youtube.com"): String? {
        val map = parseCookies(cookies)
        val sapisid = map["SAPISID"] ?: map["__Secure-3PAPISID"] ?: return null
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

        private fun sha1(input: String): String {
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
