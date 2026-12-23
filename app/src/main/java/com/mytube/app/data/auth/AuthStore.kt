package com.mytube.app.data.auth

import android.content.Context

class AuthStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("mytube_auth_prefs", Context.MODE_PRIVATE)

    fun load(): AuthSession = AuthSession(
        cookies = prefs.getString(KEY_COOKIES, "").orEmpty(),
        visitorData = prefs.getString(KEY_VISITOR_DATA, "").orEmpty(),
        authUser = prefs.getString(KEY_AUTH_USER, "0").orEmpty().ifBlank { "0" },
        pageId = prefs.getString(KEY_PAGE_ID, "").orEmpty(),
        accountName = prefs.getString(KEY_ACCOUNT_NAME, "").orEmpty(),
        accountHandle = prefs.getString(KEY_ACCOUNT_HANDLE, "").orEmpty(),
        avatarUrl = prefs.getString(KEY_AVATAR_URL, "").orEmpty()
    )

    fun save(session: AuthSession) {
        prefs.edit()
            .putString(KEY_COOKIES, session.cookies)
            .putString(KEY_VISITOR_DATA, session.visitorData)
            .putString(KEY_AUTH_USER, session.authUser)
            .putString(KEY_PAGE_ID, session.pageId)
            .putString(KEY_ACCOUNT_NAME, session.accountName)
            .putString(KEY_ACCOUNT_HANDLE, session.accountHandle)
            .putString(KEY_AVATAR_URL, session.avatarUrl)
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_COOKIES = "cookies"
        private const val KEY_VISITOR_DATA = "visitor_data"
        private const val KEY_AUTH_USER = "auth_user"
        private const val KEY_PAGE_ID = "page_id"
        private const val KEY_ACCOUNT_NAME = "account_name"
        private const val KEY_ACCOUNT_HANDLE = "account_handle"
        private const val KEY_AVATAR_URL = "avatar_url"
    }
}
