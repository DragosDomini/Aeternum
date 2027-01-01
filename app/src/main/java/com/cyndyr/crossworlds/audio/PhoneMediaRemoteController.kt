package com.cyndyr.crossworlds.audio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.LruCache
import android.view.KeyEvent
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.max

data class PhoneMediaTrackInfo(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val positionMs: Long,
    val isPlaying: Boolean,
    val hasNotificationPermission: Boolean,
    val albumArt: Bitmap? = null,
    val albumArtUri: String? = null,
    val artworkKey: String = "",
    val sourcePackage: String? = null,
    val sourceLabel: String? = null,
    val lastPlayerPackage: String? = null,
    val lastPlayerLabel: String? = null
)

internal object PhoneMediaRemoteController {

    private const val PREFS_NAME = "aeternum_media_prefs"
    private const val KEY_LAST_PLAYER_PACKAGE = "last_player_package"
    private const val KEY_LAST_PLAYER_LABEL = "last_player_label"
    private const val MAX_ART_DIM_PX = 512
    private const val MAX_REMOTE_ART_BYTES = 4 * 1024 * 1024 // 4 MB safety limit
    private const val FAILED_URI_RETRY_MS = 30_000L
    private const val WAKE_CHECK_DELAY_MS = 950L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val artExecutor = Executors.newSingleThreadExecutor()
    private val artCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val inFlightUris = ConcurrentHashMap.newKeySet<String>()
    private val failedUriTimestamps = ConcurrentHashMap<String, Long>()
    private var pendingWakeRunnable: Runnable? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    internal fun saveLastPlayer(context: Context, packageName: String, label: String? = null) {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || pkg == context.packageName) return
        val resolvedLabel = label?.takeIf { it.isNotBlank() } ?: resolveAppLabel(context, pkg)
        val p = prefs(context)
        val prevPkg = p.getString(KEY_LAST_PLAYER_PACKAGE, null)
        val prevLabel = p.getString(KEY_LAST_PLAYER_LABEL, null)
        if (prevPkg != pkg || (resolvedLabel != null && resolvedLabel != prevLabel)) {
            p.edit().apply {
                putString(KEY_LAST_PLAYER_PACKAGE, pkg)
                if (!resolvedLabel.isNullOrBlank()) {
                    putString(KEY_LAST_PLAYER_LABEL, resolvedLabel)
                }
            }.apply()
        }
    }

    internal fun getLastPlayerPackage(context: Context): String? =
        prefs(context).getString(KEY_LAST_PLAYER_PACKAGE, null)?.takeIf { it.isNotBlank() }

    internal fun getLastPlayerLabel(context: Context): String? {
        val stored = prefs(context).getString(KEY_LAST_PLAYER_LABEL, null)?.takeIf { it.isNotBlank() }
        if (stored != null) return stored
        val pkg = getLastPlayerPackage(context) ?: return null
        return resolveAppLabel(context, pkg)
    }

    internal fun resolveAppLabel(context: Context, packageName: String): String? {
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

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
            val playing = controllers?.firstOrNull { c ->
                val state = c.playbackState?.state
                state == PlaybackState.STATE_PLAYING ||
                    state == PlaybackState.STATE_BUFFERING ||
                    state == PlaybackState.STATE_CONNECTING
            }
            if (playing != null) return playing
            val lastPkg = getLastPlayerPackage(context)
            if (!lastPkg.isNullOrBlank()) {
                controllers?.firstOrNull { it.packageName == lastPkg }
                    ?: controllers?.firstOrNull()
            } else {
                controllers?.firstOrNull()
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun pickBestAlbumArtBitmap(metadata: MediaMetadata?): Bitmap? {
        if (metadata == null) return null
        return metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
    }

    internal fun pickBestAlbumArtUri(metadata: MediaMetadata?): String? {
        if (metadata == null) return null
        val candidates = listOf(
            metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI),
            metadata.getString(MediaMetadata.METADATA_KEY_ART_URI),
            metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
        )
        return candidates.firstOrNull { !it.isNullOrBlank() }?.trim()
    }

    private fun downscaleIfNeeded(bitmap: Bitmap): Bitmap {
        val maxDim = max(bitmap.width, bitmap.height)
        if (maxDim <= MAX_ART_DIM_PX || maxDim <= 0) return bitmap
        val scale = MAX_ART_DIM_PX.toFloat() / maxDim.toFloat()
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return try {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        } catch (_: OutOfMemoryError) {
            bitmap
        }
    }

    fun getCachedAlbumArt(artUri: String?): Bitmap? {
        if (artUri.isNullOrBlank()) return null
        return artCache.get(artUri)
    }

    fun loadAlbumArtAsync(
        context: Context,
        artUri: String,
        onLoaded: (Bitmap?) -> Unit
    ) {
        val trimmed = artUri.trim()
        if (trimmed.isEmpty()) return
        artCache.get(trimmed)?.let { cached ->
            onLoaded(cached)
            return
        }
        val lastFail = failedUriTimestamps[trimmed]
        if (lastFail != null && SystemClock.elapsedRealtime() - lastFail < FAILED_URI_RETRY_MS) {
            return
        }
        if (!inFlightUris.add(trimmed)) return

        val appContext = context.applicationContext
        artExecutor.execute {
            val loaded = try {
                decodeAlbumArtFromUri(appContext, trimmed)
            } catch (_: Exception) {
                null
            } finally {
                inFlightUris.remove(trimmed)
            }

            if (loaded != null) {
                failedUriTimestamps.remove(trimmed)
                artCache.put(trimmed, loaded)
                mainHandler.post { onLoaded(loaded) }
            } else {
                failedUriTimestamps[trimmed] = SystemClock.elapsedRealtime()
            }
        }
    }

    private fun decodeAlbumArtFromUri(context: Context, artUri: String): Bitmap? {
        val uri = Uri.parse(artUri)
        val scheme = uri.scheme?.lowercase().orEmpty()
        val bytes = when (scheme) {
            "content", "file", "android.resource" -> {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }
            "https" -> {
                val conn = (URL(artUri).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = true
                    doInput = true
                }
                try {
                    if (conn.responseCode !in 200..299) return null
                    conn.inputStream.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_REMOTE_ART_BYTES) return null
                            out.write(buf, 0, read)
                        }
                        out.toByteArray()
                    }
                } finally {
                    conn.disconnect()
                }
            }
            else -> null
        } ?: return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (max(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > MAX_ART_DIM_PX * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        return downscaleIfNeeded(decoded)
    }

    fun getActiveTrackInfo(context: Context): PhoneMediaTrackInfo {
        val hasPerm = hasNotificationListenerPermission(context)
        val active = getActiveController(context)
        val savedLastPkg = getLastPlayerPackage(context)
        val savedLastLabel = getLastPlayerLabel(context)

        if (active != null) {
            val sourcePkg = active.packageName
            val sourceLabel = sourcePkg?.let { resolveAppLabel(context, it) }
            if (!sourcePkg.isNullOrBlank()) {
                saveLastPlayer(context, sourcePkg, sourceLabel)
            }

            val metadata = active.metadata
            val playbackState = active.playbackState
            val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                ?: sourceLabel
                ?: "Playing Media"
            val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: sourceLabel
                ?: "Audio Player"
            val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
            val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

            var pos = playbackState?.position ?: 0L
            val isPlaying = playbackState?.state == PlaybackState.STATE_PLAYING
            if (isPlaying && playbackState.lastPositionUpdateTime > 0L) {
                val elapsed = SystemClock.elapsedRealtime() - playbackState.lastPositionUpdateTime
                val speed = playbackState.playbackSpeed
                pos = (pos + (elapsed * speed).toLong()).coerceIn(
                    0L,
                    if (duration > 0L) duration else Long.MAX_VALUE
                )
            }

            val artUri = pickBestAlbumArtUri(metadata)
            val artKey = "$sourcePkg|$title|$artist|$album|${artUri.orEmpty()}"
            val cachedArt = artCache.get(artKey) ?: artUri?.let { artCache.get(it) }
            val resolvedBitmap = if (cachedArt != null) {
                cachedArt
            } else {
                val inlineArt = pickBestAlbumArtBitmap(metadata)?.let { downscaleIfNeeded(it) }
                if (inlineArt != null) {
                    artCache.put(artKey, inlineArt)
                }
                inlineArt
            }

            return PhoneMediaTrackInfo(
                title = title,
                artist = artist,
                album = album,
                durationMs = if (duration > 0L) duration else 0L,
                positionMs = pos.coerceAtLeast(0L),
                isPlaying = isPlaying,
                hasNotificationPermission = true,
                albumArt = resolvedBitmap,
                albumArtUri = artUri,
                artworkKey = artKey,
                sourcePackage = sourcePkg,
                sourceLabel = sourceLabel,
                lastPlayerPackage = sourcePkg ?: savedLastPkg,
                lastPlayerLabel = sourceLabel ?: savedLastLabel
            )
        }

        if (!hasPerm) {
            return PhoneMediaTrackInfo(
                title = "Phone Music Player",
                artist = if (!savedLastLabel.isNullOrBlank()) {
                    "Tap Play to resume $savedLastLabel"
                } else {
                    "Enable Notification Access for live art & titles"
                },
                album = "",
                durationMs = 0L,
                positionMs = 0L,
                isPlaying = false,
                hasNotificationPermission = false,
                artworkKey = "no_perm",
                lastPlayerPackage = savedLastPkg,
                lastPlayerLabel = savedLastLabel
            )
        }

        return PhoneMediaTrackInfo(
            title = if (!savedLastLabel.isNullOrBlank()) "Ready · $savedLastLabel" else "No Active Audio Source",
            artist = if (!savedLastLabel.isNullOrBlank()) {
                "Press Play to start $savedLastLabel"
            } else {
                "Start music in any audio player app"
            },
            album = "",
            durationMs = 0L,
            positionMs = 0L,
            isPlaying = false,
            hasNotificationPermission = true,
            artworkKey = "idle|$savedLastPkg",
            lastPlayerPackage = savedLastPkg,
            lastPlayerLabel = savedLastLabel
        )
    }

    private fun dispatchMediaKey(context: Context, keyCode: Int): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun sendMediaButton(context: Context, keyCode: Int, targetPackage: String? = null): Boolean {
        return try {
            val downEvent = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
            val upEvent = KeyEvent(KeyEvent.ACTION_UP, keyCode)
            val component = if (!targetPackage.isNullOrBlank()) {
                resolveMediaButtonReceiver(context, targetPackage)
            } else {
                null
            }
            fun buildIntent(event: KeyEvent): Intent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                putExtra(Intent.EXTRA_KEY_EVENT, event)
                if (component != null) {
                    this.component = component
                } else if (!targetPackage.isNullOrBlank()) {
                    setPackage(targetPackage)
                }
            }
            context.sendOrderedBroadcast(buildIntent(downEvent), null)
            context.sendOrderedBroadcast(buildIntent(upEvent), null)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveMediaButtonReceiver(context: Context, packageName: String): ComponentName? {
        return try {
            val intent = Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(packageName)
            val matches = context.packageManager.queryBroadcastReceivers(intent, PackageManager.MATCH_ALL)
            val info = matches.firstOrNull()?.activityInfo ?: return null
            ComponentName(info.packageName, info.name)
        } catch (_: Exception) {
            null
        }
    }

    fun openLastPlayer(context: Context): Boolean {
        val activePkg = getActiveController(context)?.packageName
        val pkg = activePkg ?: getLastPlayerPackage(context)
        if (!pkg.isNullOrBlank()) {
            return launchPackage(context, pkg, resolveAppLabel(context, pkg) ?: getLastPlayerLabel(context))
        }
        return try {
            val musicIntent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(musicIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun launchPackage(context: Context, packageName: String, label: String?): Boolean {
        return try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
                ?: return false
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            val display = label?.takeIf { it.isNotBlank() } ?: "last audio player"
            Toast.makeText(context, "Starting $display…", Toast.LENGTH_SHORT).show()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun playPause(context: Context, onDelayedRefresh: (() -> Unit)? = null): Boolean {
        val ctrl = getActiveController(context)
        if (ctrl != null) {
            ctrl.packageName?.let { saveLastPlayer(context, it) }
            val state = ctrl.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING) {
                ctrl.transportControls.pause()
            } else {
                ctrl.transportControls.play()
            }
            onDelayedRefresh?.let { cb ->
                mainHandler.postDelayed(cb, 250L)
            }
            return true
        }

        // No active session: try to wake and start the last audio player cleanly.
        val appContext = context.applicationContext
        val lastPkg = getLastPlayerPackage(appContext)
        val lastLabel = getLastPlayerLabel(appContext)

        pendingWakeRunnable?.let { mainHandler.removeCallbacks(it) }

        val dispatched = dispatchMediaKey(appContext, KeyEvent.KEYCODE_MEDIA_PLAY)
        val targeted = if (!lastPkg.isNullOrBlank()) {
            sendMediaButton(appContext, KeyEvent.KEYCODE_MEDIA_PLAY, lastPkg)
        } else {
            sendMediaButton(appContext, KeyEvent.KEYCODE_MEDIA_PLAY)
        }

        if (!lastLabel.isNullOrBlank()) {
            Toast.makeText(context, "Resuming $lastLabel…", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Starting last audio player…", Toast.LENGTH_SHORT).show()
        }

        val wakeCheck = Runnable {
            pendingWakeRunnable = null
            val nowCtrl = getActiveController(appContext)
            val state = nowCtrl?.playbackState?.state
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val started = state == PlaybackState.STATE_PLAYING ||
                state == PlaybackState.STATE_BUFFERING ||
                state == PlaybackState.STATE_CONNECTING ||
                am?.isMusicActive == true

            if (!started) {
                if (!lastPkg.isNullOrBlank()) {
                    launchPackage(appContext, lastPkg, lastLabel)
                } else if (hasNotificationListenerPermission(appContext)) {
                    openLastPlayer(appContext)
                }
            }
            onDelayedRefresh?.invoke()
        }
        pendingWakeRunnable = wakeCheck
        mainHandler.postDelayed(wakeCheck, WAKE_CHECK_DELAY_MS)
        return dispatched || targeted
    }

    fun skipNext(context: Context): Boolean {
        val ctrl = getActiveController(context)
        if (ctrl != null) {
            ctrl.packageName?.let { saveLastPlayer(context, it) }
            ctrl.transportControls.skipToNext()
            Toast.makeText(context, "Aeternum Media Player: Skipped to next track", Toast.LENGTH_SHORT).show()
            return true
        }
        val ok = dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT) ||
            sendMediaButton(context, KeyEvent.KEYCODE_MEDIA_NEXT, getLastPlayerPackage(context))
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
            ctrl.packageName?.let { saveLastPlayer(context, it) }
            ctrl.transportControls.skipToPrevious()
            Toast.makeText(context, "Aeternum Media Player: Skipped to previous track", Toast.LENGTH_SHORT).show()
            return true
        }
        val ok = dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS) ||
            sendMediaButton(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS, getLastPlayerPackage(context))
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
