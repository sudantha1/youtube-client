package com.mytube.app.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.mytube.app.data.auth.AuthSession
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

private const val YOUTUBE_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dmobile%26next%3Dhttps%253A%252F%252Fm.youtube.com%252F"

private const val MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36"

private const val EXTRACT_YTCFG_JS = """
(function() {
  try {
    if (typeof ytcfg === 'undefined' || !ytcfg.get) return null;
    return JSON.stringify({
      loggedIn: Boolean(ytcfg.get('LOGGED_IN')),
      visitorData: ytcfg.get('VISITOR_DATA') || '',
      sessionIndex: String(ytcfg.get('SESSION_INDEX') != null ? ytcfg.get('SESSION_INDEX') : '0'),
      pageId: ytcfg.get('DELEGATED_SESSION_ID') || ''
    });
  } catch (e) {
    return null;
  }
})();
"""

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(
    onLoginSuccess: (AuthSession) -> Unit,
    onClose: () -> Unit
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var hasCookiesReady by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }

    fun collectAndFinish(view: WebView?, force: Boolean) {
        if (completed) return
        val cm = CookieManager.getInstance()
        cm.flush()

        val rawCookies = cm.getCookie("https://www.youtube.com").orEmpty()
        val cookieMap = AuthSession.parseCookies(rawCookies)
        val hasAuthCookie = !cookieMap["SAPISID"].isNullOrBlank() ||
            !cookieMap["__Secure-3PAPISID"].isNullOrBlank()

        if (!hasAuthCookie) return
        hasCookiesReady = true

        if (view == null) {
            if (force) {
                completed = true
                onLoginSuccess(AuthSession(cookies = rawCookies))
            }
            return
        }

        view.evaluateJavascript(EXTRACT_YTCFG_JS) { rawResult ->
            if (completed) return@evaluateJavascript
            val parsed = runCatching {
                val jsonText = JSONTokener(rawResult ?: "null").nextValue() as? String
                if (!jsonText.isNullOrBlank()) JSONObject(jsonText) else null
            }.getOrNull()

            val isLoggedIn = parsed?.optBoolean("loggedIn", false) == true
            if (isLoggedIn || force) {
                completed = true
                val session = AuthSession(
                    cookies = rawCookies,
                    visitorData = parsed?.optString("visitorData").orEmpty(),
                    authUser = parsed?.optString("sessionIndex", "0").orEmpty().ifBlank { "0" },
                    pageId = parsed?.optString("pageId").orEmpty()
                )
                onLoginSuccess(session)
            }
        }
    }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onClose()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sign in to YouTube") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                },
                actions = {
                    if (hasCookiesReady) {
                        TextButton(onClick = { collectAndFinish(webViewRef, force = true) }) {
                            Text("Done")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        WebView(context).apply {
                            webViewRef = this
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)

                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                userAgentString = MOBILE_CHROME_UA
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase(Locale.US)
                                    return scheme != "http" && scheme != "https"
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val uri = url?.let { Uri.parse(it) } ?: return
                                    val host = uri.host?.lowercase(Locale.US).orEmpty()
                                    val path = uri.path.orEmpty()

                                    if ((host == "m.youtube.com" || host == "www.youtube.com") &&
                                        !path.startsWith("/signin")
                                    ) {
                                        collectAndFinish(view, force = false)
                                    }
                                }
                            }

                            loadUrl(YOUTUBE_LOGIN_URL)
                        }
                    }
                )
            }
        }
    }
}
