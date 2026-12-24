package com.mytube.app.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.mytube.app.MainActivity
import com.mytube.app.R
import com.mytube.app.data.cache.LocalLibraryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground Media3 MediaSessionService keeping audio/video playing seamlessly in the background
 * (when screen is locked or user switches apps) and rendering Android's rich MediaStyle Notification
 * with video artwork, title, channel, seekbar, Previous, Play/Pause, Next, Like, and Repeat controls.
 */
@OptIn(UnstableApi::class)
class MyTubePlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        PlaybackController.init(applicationContext)

        val notificationProvider = DefaultMediaNotificationProvider.Builder(applicationContext)
            .setChannelId(NOTIFICATION_CHANNEL_ID)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_launcher_foreground)
            }
        setMediaNotificationProvider(notificationProvider)

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_FROM_NOTIFICATION, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            1001,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val callback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult {
                val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon()
                    .add(CMD_TOGGLE_LIKE)
                    .add(CMD_TOGGLE_LOOP)
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(commands)
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle
            ): ListenableFuture<SessionResult> {
                when (customCommand.customAction) {
                    ACTION_TOGGLE_LIKE -> {
                        PlaybackController.snapshot.value.activeVideo?.let { video ->
                            LocalLibraryStore.toggleLike(video)
                            refreshCustomButtons()
                        }
                    }
                    ACTION_TOGGLE_LOOP -> {
                        PlaybackController.toggleLoop()
                        refreshCustomButtons()
                    }
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }

        mediaSession = MediaSession.Builder(this, PlaybackController.sessionPlayer)
            .setId("mytube_main_media_session")
            .setSessionActivity(pendingIntent)
            .setCallback(callback)
            .build()

        serviceScope.launch {
            PlaybackController.snapshot.collectLatest { snap ->
                refreshCustomButtons()
                if (snap.activeVideo == null) {
                    stopSelf()
                }
            }
        }
    }

    private fun refreshCustomButtons() {
        val session = mediaSession ?: return
        val active = PlaybackController.snapshot.value.activeVideo
        val isLiked = active != null && LocalLibraryStore.isLiked(active.videoId)
        val isLooping = PlaybackController.snapshot.value.loopVideo

        val likeBtn = CommandButton.Builder(
            if (isLiked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
        )
            .setDisplayName(if (isLiked) "Liked" else "Like")
            .setSessionCommand(CMD_TOGGLE_LIKE)
            .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()

        val loopBtn = CommandButton.Builder(
            if (isLooping) CommandButton.ICON_REPEAT_ONE else CommandButton.ICON_REPEAT_OFF
        )
            .setDisplayName(if (isLooping) "Loop On" else "Loop Off")
            .setSessionCommand(CMD_TOGGLE_LOOP)
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()

        session.setMediaButtonPreferences(ImmutableList.of(likeBtn, loopBtn))
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = mediaSession?.player
        if (p == null || !p.playWhenReady || p.playbackState == Player.STATE_IDLE ||
            !PlaybackController.snapshot.value.backgroundPlayEnabled
        ) {
            PlaybackController.stopAndDismiss()
            stopSelf()
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "mytube_media_playback"
        const val EXTRA_FROM_NOTIFICATION = "from_mytube_notification"

        private const val ACTION_TOGGLE_LIKE = "com.mytube.app.ACTION_TOGGLE_LIKE"
        private const val ACTION_TOGGLE_LOOP = "com.mytube.app.ACTION_TOGGLE_LOOP"

        val CMD_TOGGLE_LIKE = SessionCommand(ACTION_TOGGLE_LIKE, Bundle.EMPTY)
        val CMD_TOGGLE_LOOP = SessionCommand(ACTION_TOGGLE_LOOP, Bundle.EMPTY)
    }
}
