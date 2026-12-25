package io.github.aedev.flow.ui.screens.auth

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.compose.AsyncImage
import io.github.aedev.flow.data.auth.GoogleAccountOption
import io.github.aedev.flow.data.auth.GoogleAuthManager
import io.github.aedev.flow.data.auth.GoogleAuthSession
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

private const val GOOGLE_YOUTUBE_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true&continue=https%3A%2F%2Fmusic.youtube.com%2F"

private const val EXTRACT_YTCFG_JS = """
(function() {
  try {
    var getVal = function(k) {
      if (window.yt && window.yt.config_ && window.yt.config_[k] !== undefined && window.yt.config_[k] !== null) {
        return String(window.yt.config_[k]);
      }
      if (window.ytcfg && typeof window.ytcfg.get === 'function') {
        var v = window.ytcfg.get(k);
        if (v !== undefined && v !== null) return String(v);
      }
      return '';
    };
    var loggedIn = (window.ytcfg && typeof window.ytcfg.get === 'function')
      ? Boolean(window.ytcfg.get('LOGGED_IN'))
      : (getVal('LOGGED_IN') === 'true');
    return JSON.stringify({
      loggedIn: loggedIn,
      visitorData: getVal('VISITOR_DATA'),
      dataSyncId: getVal('DATASYNC_ID'),
      sessionIndex: getVal('SESSION_INDEX') || '0',
      pageId: getVal('DELEGATED_SESSION_ID')
    });
  } catch (e) {
    return null;
  }
})();
"""

/**
 * Full-screen Google Account sign-in gate & WebView login for Flow.
 *
 * When [startInWebView] is false (initial app launch when signed out), shows a clean
 * Google Account sign-in landing screen first. Once signed in, captures cookies across
 * both `music.youtube.com` and `www.youtube.com`, lets the user choose a channel if
 * multiple brand accounts exist, and syncs credentials into [GoogleAuthManager].
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoogleLoginScreen(
    startInWebView: Boolean = false,
    allowClose: Boolean = false,
    onLoginSuccess: (GoogleAuthSession) -> Unit,
    onClose: () -> Unit = {},
) {
    var showWebView by remember { mutableStateOf(startInWebView) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var hasCookiesReady by remember { mutableStateOf(false) }
    var isValidating by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var pendingSession by remember { mutableStateOf<GoogleAuthSession?>(null) }
    var channelOptions by remember { mutableStateOf<List<GoogleAccountOption>>(emptyList()) }
    var selectedChannelIndex by remember { mutableIntStateOf(0) }

    val scope = rememberCoroutineScope()

    fun finalizeSession(candidate: GoogleAuthSession, knownAccounts: List<GoogleAccountOption>?) {
        if (completed) return
        isValidating = true
        errorMessage = null
        scope.launch {
            val saved = GoogleAuthManager.validateAndSave(candidate, knownAccounts)
            if (saved != null) {
                completed = true
                isValidating = false
                onLoginSuccess(saved)
            } else {
                isValidating = false
                errorMessage = "Could not verify Google Account session. Please try again."
            }
        }
    }

    fun collectAndProceed(view: WebView?, force: Boolean) {
        if (completed || isValidating) return
        val cm = CookieManager.getInstance()
        cm.flush()

        val mergedCookies = GoogleAuthSession.mergeCookieStrings(
            cm.getCookie("https://www.youtube.com").orEmpty(),
            cm.getCookie("https://m.youtube.com").orEmpty(),
            cm.getCookie("https://music.youtube.com").orEmpty(),
        )
        if (!GoogleAuthSession.hasSupportedYouTubeAuthCookie(mergedCookies)) {
            if (force) {
                errorMessage = "Please complete signing into your Google Account first."
            }
            return
        }
        hasCookiesReady = true

        if (view == null) {
            if (force) {
                finalizeSession(GoogleAuthSession(cookies = mergedCookies), null)
            }
            return
        }

        view.evaluateJavascript(EXTRACT_YTCFG_JS) { rawResult ->
            if (completed || isValidating) return@evaluateJavascript
            val parsed = runCatching {
                val jsonText = JSONTokener(rawResult ?: "null").nextValue() as? String
                if (!jsonText.isNullOrBlank()) JSONObject(jsonText) else null
            }.getOrNull()

            val isLoggedIn = parsed?.optBoolean("loggedIn", false) == true
            if (!isLoggedIn && !force) return@evaluateJavascript

            val candidate = GoogleAuthSession(
                cookies = mergedCookies,
                visitorData = parsed?.optString("visitorData").orEmpty(),
                dataSyncId = parsed?.optString("dataSyncId").orEmpty(),
                delegatedSessionId = parsed?.optString("pageId").orEmpty(),
                authUser = parsed?.optString("sessionIndex", "0").orEmpty().ifBlank { "0" },
            )

            isValidating = true
            scope.launch {
                val accounts = GoogleAuthManager.fetchAccounts(candidate)
                if (accounts.size > 1) {
                    isValidating = false
                    pendingSession = candidate
                    channelOptions = accounts
                    selectedChannelIndex = accounts.indexOfFirst { it.isSelected }.coerceAtLeast(0)
                } else {
                    finalizeSession(candidate, accounts)
                }
            }
        }
    }

    if (!showWebView) {
        GoogleWelcomeLanding(
            allowClose = allowClose,
            onSignInClick = { showWebView = true },
            onClose = onClose,
        )
        return
    }

    BackHandler {
        val wv = webViewRef
        when {
            wv != null && wv.canGoBack() -> wv.goBack()
            !startInWebView -> showWebView = false
            allowClose -> onClose()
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

    if (channelOptions.isNotEmpty() && pendingSession != null) {
        AlertDialog(
            onDismissRequest = {
                channelOptions = emptyList()
                pendingSession = null
            },
            title = { Text("Choose YouTube Channel") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(channelOptions) { idx, acc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { selectedChannelIndex = idx }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selectedChannelIndex == idx,
                                onClick = { selectedChannelIndex = idx },
                            )
                            Spacer(Modifier.width(8.dp))
                            if (!acc.thumbnailUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = acc.thumbnailUrl,
                                    contentDescription = acc.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(36.dp).clip(CircleShape),
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = acc.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                val sub = acc.channelHandle ?: acc.byline
                                if (!sub.isNullOrBlank()) {
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val base = pendingSession ?: return@Button
                        val chosen = channelOptions.getOrNull(selectedChannelIndex)
                        val accountsSnapshot = channelOptions
                        channelOptions = emptyList()
                        pendingSession = null

                        val updated = if (chosen != null) {
                            base.copy(
                                dataSyncId = chosen.dataSyncId?.takeIf { it.isNotBlank() } ?: base.dataSyncId,
                                delegatedSessionId = chosen.pageId?.takeIf { it.isNotBlank() } ?: base.delegatedSessionId,
                                accountName = chosen.name,
                                accountHandle = chosen.channelHandle.orEmpty(),
                                avatarUrl = chosen.thumbnailUrl.orEmpty(),
                            )
                        } else {
                            base
                        }
                        finalizeSession(updated, accountsSnapshot)
                    },
                ) {
                    Text("Continue")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        channelOptions = emptyList()
                        pendingSession = null
                    },
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sign in with Google") },
                navigationIcon = {
                    if (!startInWebView || allowClose) {
                        IconButton(
                            onClick = {
                                if (!startInWebView) showWebView = false else onClose()
                            },
                        ) {
                            Icon(
                                imageVector = if (!startInWebView) Icons.AutoMirrored.Filled.ArrowBack else Icons.Default.Close,
                                contentDescription = "Back",
                            )
                        }
                    }
                },
                actions = {
                    if (hasCookiesReady && !isValidating) {
                        TextButton(onClick = { collectAndProceed(webViewRef, force = true) }) {
                            Text("Done")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            errorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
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
                                setSupportMultipleWindows(true)
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                userAgentString = WebSettings.getDefaultUserAgent(context)
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }

                                override fun onCreateWindow(
                                    view: WebView,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: Message,
                                ): Boolean {
                                    val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                                    val popup = WebView(view.context).apply {
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                popupView: WebView,
                                                request: WebResourceRequest,
                                            ): Boolean {
                                                val url = request.url?.toString().orEmpty()
                                                if (url.startsWith("https://")) {
                                                    view.loadUrl(url)
                                                }
                                                popupView.destroy()
                                                return true
                                            }
                                        }
                                    }
                                    transport.webView = popup
                                    resultMsg.sendToTarget()
                                    return true
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase(Locale.US)
                                    return scheme != "http" && scheme != "https"
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val uri = url?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return
                                    val host = uri.host?.lowercase(Locale.US).orEmpty()
                                    val path = uri.path.orEmpty()

                                    val onYouTubeHost =
                                        host == "music.youtube.com" ||
                                            host == "www.youtube.com" ||
                                            host == "m.youtube.com"

                                    if (onYouTubeHost && !path.startsWith("/signin")) {
                                        collectAndProceed(view, force = false)
                                    }
                                }
                            }

                            loadUrl(GOOGLE_YOUTUBE_LOGIN_URL)
                        }
                    },
                )

                if (isValidating) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            tonalElevation = 6.dp,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                                Text("Syncing your Google Account…")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GoogleWelcomeLanding(
    allowClose: Boolean,
    onSignInClick: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(84.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.AccountCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(48.dp),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            Text(
                text = "Welcome to MyTube",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(10.dp))

            Text(
                text = "Sign in with your Google Account to sync your YouTube & YouTube Music home recommendations, library, playlists, subscriptions, and search.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(28.dp))

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                FeatureBullet(Icons.Default.PlayCircle, "YouTube Home, Subscriptions, Shorts & History")
                FeatureBullet(Icons.Default.LibraryMusic, "YouTube Music Recommendations, Mixes & Library")
                FeatureBullet(Icons.Default.CheckCircle, "Likes, Playlists & Channels synced with Google")
            }

            Spacer(Modifier.height(36.dp))

            Button(
                onClick = onSignInClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(26.dp),
            ) {
                Text(
                    text = "Sign in with Google",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (allowClose) {
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onClose) {
                    Text("Cancel")
                }
            }
        }
    }
}

@Composable
private fun FeatureBullet(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
