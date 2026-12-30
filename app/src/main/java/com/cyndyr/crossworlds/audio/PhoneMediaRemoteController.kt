package com.cyndyr.crossworlds.audio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat

data class PhoneMediaTrackInfo(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val positionMs: Long,
    val isPlaying: Boolean,
    val hasNotificationPermission: Boolean
)

internal object PhoneMediaRemoteController {

    private fun getSessionManager(context: Context): MediaSessionManager? {
        return try {
            context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        } catch (_: Exception) {
            null
        }
    }

    fun hasNotificationListenerPermission(context: Context): Boolean {
        return try {
            val enabledPackages = NotificationManagerCompat.getEnabledListenerPackages(context)
            enabledPackages.contains(context.packageName)
        } catch (_: Exception) {
            false
        }
    }

    fun openNotificationListenerSettings(context: Context) {
        try {
            val intent = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                val intent = Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(context, "Could not open notification settings", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun getActiveController(context: Context): MediaController? {
        if (!hasNotificationListenerPermission(context)) return null
        val sm = getSessionManager(context) ?: return null
        return try {
            val comp = ComponentName(context, AeternumMediaNotificationListener::class.java)
            val controllers = sm.getActiveSessions(comp)
            controllers?.firstOrNull { c ->
                val state = c.playbackState?.state
                state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
            } ?: controllers?.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    fun getActiveTrackInfo(context: Context): PhoneMediaTrackInfo {
        val hasPerm = hasNotificationListenerPermission(context)
        val active = getActiveController(context)

        if (active != null) {
            val metadata = active.metadata
            val playbackState = active.playbackState
            val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                ?: "Playing Media"
            val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: "Audio Player"
            val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "Active Session"
            val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

            var pos = playbackState?.position ?: 0L
            val isPlaying = playbackState?.state == PlaybackState.STATE_PLAYING
            if (isPlaying && playbackState != null && playbackState.lastPositionUpdateTime > 0L) {
                val elapsed = SystemClock.elapsedRealtime() - playbackState.lastPositionUpdateTime
                val speed = playbackState.playbackSpeed
                pos = (pos + (elapsed * speed).toLong()).coerceIn(0L, if (duration > 0L) duration else Long.MAX_VALUE)
            }

            return PhoneMediaTrackInfo(
                title = title,
                artist = artist,
                album = album,
                durationMs = if (duration > 0L) duration else 240_000L,
                positionMs = pos.coerceAtLeast(0L),
                isPlaying = isPlaying,
                hasNotificationPermission = true
            )
        }

        if (!hasPerm) {
            return PhoneMediaTrackInfo(
                title = "Phone Music Player",
                artist = "Notification Access Optional (For Live Titles)",
                album = "Aeternum Media Remote",
                durationMs = 210_000L,
                positionMs = 0L,
                isPlaying = false,
                hasNotificationPermission = false
            )
        }

        return PhoneMediaTrackInfo(
            title = "No Active Audio Source",
            artist = "Start music in Spotify, YouTube Music, etc.",
            album = "Aeternum Media Player",
            durationMs = 180_000L,
            positionMs = 0L,
            isPlaying = false,
            hasNotificationPermission = true
        )
    }

    private fun sendMediaButton(context: Context, keyCode: Int): Boolean {
        return try {
            val downEvent = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
            val upEvent = KeyEvent(KeyEvent.ACTION_UP, keyCode)
            val downIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                putExtra(Intent.EXTRA_KEY_EVENT, downEvent)
            }
            val upIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                putExtra(Intent.EXTRA_KEY_EVENT, upEvent)
            }
            context.sendOrderedBroadcast(downIntent, null)
            context.sendOrderedBroadcast(upIntent, null)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun playPause(context: Context): Boolean {
        val ctrl = getActiveController(context)
        if (ctrl != null) {
            val state = ctrl.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING) {
                ctrl.transportControls.pause()
            } else {
                ctrl.transportControls.play()
            }
            Toast.makeText(context, "Aeternum Media Player: Play / Pause", Toast.LENGTH_SHORT).show()
            return true
        }
        val ok = sendMediaButton(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        if (ok) {
            Toast.makeText(context, "Aeternum Media Player: Play / Pause", Toast.LENGTH_SHORT).show()
        }
        return ok
    }

    fun skipNext(context: Context): Boolean {
        val ctrl = getActiveController(context)
        if (ctrl != null) {
            ctrl.transportControls.skipToNext()
            Toast.makeText(context, "Aeternum Media Player: Skipped to next track", Toast.LENGTH_SHORT).show()
            return true
        }
        val ok = sendMediaButton(context, KeyEvent.KEYCODE_MEDIA_NEXT)
        if (ok) {
            Toast.makeText(context, "Aeternum Media Player: Skipped to next track", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Could not reach phone media player", Toast.LENGTH_SHORT).show()
        }
        return ok
    }

    fun skipPrevious(context: Context): Boolean {
        val ctrl = getActiveController(context)
        if (ctrl != null) {
            ctrl.transportControls.skipToPrevious()
            Toast.makeText(context, "Aeternum Media Player: Skipped to previous track", Toast.LENGTH_SHORT).show()
            return true
        }
        val ok = sendMediaButton(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        if (ok) {
            Toast.makeText(context, "Aeternum Media Player: Skipped to previous track", Toast.LENGTH_SHORT).show()
        }
        return ok
    }

    fun seekTo(context: Context, positionMs: Long) {
        val ctrl = getActiveController(context)
        ctrl?.transportControls?.seekTo(positionMs)
    }

    fun volumeUp(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        am?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
    }

    fun volumeDown(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        am?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
    }
}
