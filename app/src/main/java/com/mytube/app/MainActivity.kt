package com.mytube.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.core.content.ContextCompat
import com.mytube.app.data.innertube.VideoItem
import com.mytube.app.player.MyTubePlaybackService
import com.mytube.app.player.PlaybackController
import com.mytube.app.ui.MainScreen

private val DarkColors = darkColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFFFF0033),
    background = androidx.compose.ui.graphics.Color(0xFF0F0F0F),
    surface = androidx.compose.ui.graphics.Color(0xFF0F0F0F),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFF212121),
    onBackground = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    onSurface = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFAAAAAA)
)

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* MediaSessionService works regardless; permission ensures lockscreen/shade visibility on Android 13+ */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        PlaybackController.init(applicationContext)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        requestHighestRefreshRate()
        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)

        setContent {
            MaterialTheme(colorScheme = DarkColors) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    MainScreen()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        PlaybackController.setAppInBackground(false)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !isInPictureInPictureMode) {
            PlaybackController.setAppInBackground(true)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(MyTubePlaybackService.EXTRA_FROM_NOTIFICATION, false)) {
            PlaybackController.expandPlayer()
            return
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            extractYouTubeVideoId(sharedText)?.let { vid ->
                PlaybackController.openAndPlay(
                    VideoItem(
                        videoId = vid,
                        title = "",
                        channelName = "",
                        viewCount = "",
                        publishedTime = "",
                        duration = "",
                        thumbnailUrl = "https://i.ytimg.com/vi/$vid/hq720.jpg"
                    ),
                    expandScreen = true
                )
            }
        }
    }

    private fun extractYouTubeVideoId(rawText: String): String? {
        val urlMatch = Regex("""https?://[^\s]+""").find(rawText)?.value ?: rawText.trim()
        val uri = runCatching { Uri.parse(urlMatch) }.getOrNull() ?: return null
        uri.getQueryParameter("v")?.takeIf { it.length == 11 }?.let { return it }
        val host = uri.host?.lowercase().orEmpty()
        if (host.contains("youtu.be")) {
            uri.lastPathSegment?.takeIf { it.length == 11 }?.let { return it }
        }
        val segments = uri.pathSegments
        val shortsIdx = segments.indexOf("shorts")
        if (shortsIdx >= 0 && shortsIdx + 1 < segments.size) {
            segments[shortsIdx + 1].takeIf { it.length == 11 }?.let { return it }
        }
        return null
    }

    private fun requestHighestRefreshRate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }
            val bestMode = currentDisplay?.supportedModes?.maxByOrNull { it.refreshRate }
            if (bestMode != null) {
                window.attributes = window.attributes.apply {
                    preferredDisplayModeId = bestMode.modeId
                }
            }
        }
    }
}
