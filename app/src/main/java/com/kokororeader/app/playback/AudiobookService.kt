package com.kokororeader.app.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.kokororeader.app.KokoroReaderApp
import com.kokororeader.app.MainActivity
import com.kokororeader.app.R
import com.kokororeader.app.tts.KokoroVoices

class AudiobookService : Service() {

    private lateinit var controller: AudiobookController
    private lateinit var mediaSession: MediaSessionCompat
    private var isForegroundStarted = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                controller.pause()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        controller = (application as KokoroReaderApp).playbackController
        createNotificationChannel()

        mediaSession = MediaSessionCompat(this, "KokoroReaderSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = this@AudiobookService.controller.play()
                override fun onPause() = this@AudiobookService.controller.pause()
                override fun onSkipToNext() = this@AudiobookService.controller.nextSentence()
                override fun onSkipToPrevious() = this@AudiobookService.controller.previousSentence()
                override fun onStop() = this@AudiobookService.controller.stopAndDismissService()
            })
            isActive = true
        }

        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(noisyReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(noisyReceiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> controller.togglePlayPause()
            ACTION_NEXT -> controller.nextSentence()
            ACTION_PREV -> controller.previousSentence()
            ACTION_STOP -> {
                controller.pause()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START_OR_UPDATE, ACTION_UPDATE, null -> Unit
        }

        val state = controller.state.value
        if (state.book == null) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        updateMediaSession(state)
        val notification = buildNotification(state)

        if (!isForegroundStarted || state.isPlaying) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundStarted = true
        } else {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, notification)
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        controller.persistCurrentSpot()
        if (!controller.state.value.isPlaying) {
            stopForegroundCompat()
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        controller.persistCurrentSpot()
        try {
            unregisterReceiver(noisyReceiver)
        } catch (_: Exception) {
        }
        mediaSession.isActive = false
        mediaSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun stopForegroundCompat() {
        if (isForegroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundStarted = false
        }
    }

    private fun updateMediaSession(state: PlaybackState) {
        val book = state.book ?: return
        val voice = KokoroVoices.findById(state.voiceId)
        val playbackState = if (state.isPlaying) {
            PlaybackStateCompat.STATE_PLAYING
        } else {
            PlaybackStateCompat.STATE_PAUSED
        }

        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackStateCompat.ACTION_STOP
                )
                .setState(playbackState, state.currentSegmentIndex.toLong(), state.speed)
                .build()
        )

        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, book.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "${voice.displayName} • ${String.format("%.2gx", state.speed)}")
                .build()
        )
    }

    private fun buildNotification(state: PlaybackState): Notification {
        val book = state.book
        val title = book?.title ?: "SpeakerBook"
        val pct = (state.progressFraction * 100f).toInt()
        val voice = KokoroVoices.findById(state.voiceId)
        // The book's own words stay off the lock screen
        val snippet = state.currentChapter?.title ?: voice.displayName

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevIntent = serviceActionIntent(ACTION_PREV, 1)
        val playPauseIntent = serviceActionIntent(ACTION_PLAY_PAUSE, 2)
        val nextIntent = serviceActionIntent(ACTION_NEXT, 3)
        val stopIntent = serviceActionIntent(ACTION_STOP, 4)

        val playPauseIcon = if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseLabel = if (state.isPlaying) "Pause" else "Play"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_book)
            .setContentTitle(title)
            .setContentText(snippet)
            .setSubText("${voice.displayName} • $pct%")
            .setContentIntent(openAppIntent)
            .setOngoing(state.isPlaying)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "Previous", prevIntent)
            .addAction(playPauseIcon, playPauseLabel, playPauseIntent)
            .addAction(android.R.drawable.ic_media_next, "Next", nextIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun serviceActionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, AudiobookService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Audiobook Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Play, pause and skip"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "kokoro_playback_channel"
        const val NOTIFICATION_ID = 1042

        const val ACTION_START_OR_UPDATE = "com.kokororeader.app.START_OR_UPDATE"
        const val ACTION_UPDATE = "com.kokororeader.app.UPDATE"
        const val ACTION_PLAY_PAUSE = "com.kokororeader.app.PLAY_PAUSE"
        const val ACTION_NEXT = "com.kokororeader.app.NEXT"
        const val ACTION_PREV = "com.kokororeader.app.PREV"
        const val ACTION_STOP = "com.kokororeader.app.STOP"
    }
}
