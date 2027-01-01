package com.cyndyr.crossworlds.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.audio.PhoneMediaRemoteController
import com.cyndyr.crossworlds.audio.PhoneMediaTrackInfo

/**
 * Console-grade Aeternum Media Player card embedded directly on the main GUI.
 * Displays live track details, duration progress, phone audio controls (prev, play/pause, skip, volume),
 * and status indicators with visual parity to Aeternum Portal.
 */
internal class AeternumMediaPlayerCard(
    private val context: Context,
    private val fonts: CwFonts,
    private val accentColor: Int
) : LinearLayout(context) {

    private val albumArtFrame: FrameLayout
    private val albumArtView: ImageView
    private val titleView: TextView
    private val artistView: TextView
    private val currentTimeView: TextView
    private val durationView: TextView
    private val progressBar: ProgressBar
    private val playPauseBtn: TextView
    private val statusDot: TextView
    private val permNotice: View

    private var lastArtworkKey: String? = null
    private var lastRenderedBitmap: android.graphics.Bitmap? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val cardBg = SurfaceStyle.gradientCard(
            context = context,
            startColor = Color.argb(230, 17, 17, 26),
            endColor = Color.argb(250, 10, 10, 16),
            strokeColor = Color.argb(65, 212, 175, 55),
            radiusDp = 18f
        )
        background = cardBg
        setPadding(16.dp(context), 14.dp(context), 16.dp(context), 14.dp(context))

        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)

        // 1. Top Header Row: Title & Active Status Dot
        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 10.dp(context))
        }

        val headerTitle = TextView(context).apply {
            text = "◈ AETERNUM MEDIA PLAYER"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(accentColor)
            letterSpacing = 0.10f
        }
        headerRow.addView(headerTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        statusDot = TextView(context).apply {
            text = "● STANDBY"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(inkMuted)
            letterSpacing = 0.08f
            background = SurfaceStyle.rounded(context, Color.argb(40, 26, 26, 36), strokeColor = Color.argb(50, 212, 175, 55), radiusDp = 6f)
            setPadding(8.dp(context), 3.dp(context), 8.dp(context), 3.dp(context))
        }
        headerRow.addView(statusDot)
        addView(headerRow)

        // 2. Track & Album Art Display Box
        val trackRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SurfaceStyle.gradientCard(
                context = context,
                startColor = Color.argb(160, 26, 26, 36),
                endColor = Color.argb(160, 17, 17, 26),
                strokeColor = Color.argb(45, 255, 255, 255),
                radiusDp = 14f
            )
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
        }

        // Album Art Cover (64dp rounded square, clickable to open active/last player)
        albumArtFrame = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, Color.rgb(22, 22, 34), Color.TRANSPARENT, 0f, radiusDp = 12f)
            clipToOutline = true
            isClickable = true
            isFocusable = true
            contentDescription = "Album artwork. Tap to open audio player."
            foreground = SurfaceStyle.ripple(context, Color.TRANSPARENT, pressed, Color.argb(110, 212, 175, 55), radiusDp = 12f)
            setOnClickListener {
                PhoneMediaRemoteController.openLastPlayer(context)
            }
        }
        albumArtView = ImageView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setImageResource(R.drawable.ic_music_note)
            setColorFilter(accentColor)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = 16.dp(context)
            setPadding(pad, pad, pad, pad)
        }
        albumArtFrame.addView(
            albumArtView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        trackRow.addView(albumArtFrame, LayoutParams(64.dp(context), 64.dp(context)))

        val textCol = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(12.dp(context), 0, 4.dp(context), 0)
        }

        titleView = TextView(context).apply {
            text = "Ready to Play"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(ink)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(titleView)

        artistView = TextView(context).apply {
            text = "Connect phone player · Hit Play or Skip"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 2.dp(context), 0, 0)
        }
        textCol.addView(artistView)

        trackRow.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(trackRow)

        // 3. Progress Scrubber Bar & Timestamps
        progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            progressTintList = ColorStateList.valueOf(accentColor)
        }
        val progressParams = LayoutParams(LayoutParams.MATCH_PARENT, 6.dp(context)).apply {
            topMargin = 10.dp(context)
        }
        addView(progressBar, progressParams)

        val timeRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dp(context), 4.dp(context), 2.dp(context), 6.dp(context))
        }
        currentTimeView = TextView(context).apply {
            text = "0:00"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(inkMuted)
        }
        durationView = TextView(context).apply {
            text = "0:00"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(inkMuted)
            gravity = Gravity.END
        }
        timeRow.addView(currentTimeView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(durationView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(timeRow)

        // 4. Playback Controls Row: [⏮ Prev] [⏯ Play/Pause] [⏭ Skip] + Volume [🔉 -] [🔊 +]
        val controlsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 6.dp(context), 0, 2.dp(context))
        }

        fun makeControlBtn(
            label: String,
            isPrimary: Boolean,
            contentDesc: String,
            onClick: () -> Unit
        ): TextView = TextView(context).apply {
            text = label
            contentDescription = contentDesc
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPrimary) 13.5f else 12.5f)
            setTextColor(if (isPrimary) CrossworldsComponents.contrastTextOn(accentColor) else ink)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            minWidth = 48.dp(context)
            setPadding(10.dp(context), 0, 10.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(
                context = context,
                fillColor = if (isPrimary) accentColor else surfaceRaised,
                rippleColor = pressed,
                strokeColor = if (isPrimary) Color.TRANSPARENT else Color.argb(45, 255, 255, 255),
                radiusDp = 12f
            )
            setOnClickListener { onClick() }
        }

        val prevBtn = makeControlBtn("⏮ Prev", false, "Previous track") {
            PhoneMediaRemoteController.skipPrevious(context)
            refreshImmediate()
        }
        controlsRow.addView(prevBtn, LayoutParams(0, 48.dp(context), 1.1f))

        playPauseBtn = makeControlBtn("▶ Play", true, "Play or Pause") {
            PhoneMediaRemoteController.playPause(context) {
                if (isAttachedToWindow) refreshImmediate()
            }
            refreshImmediate()
        }
        controlsRow.addView(playPauseBtn, LayoutParams(0, 48.dp(context), 1.4f).apply {
            marginStart = 6.dp(context)
            marginEnd = 6.dp(context)
        })

        val skipBtn = makeControlBtn("⏭ Skip", false, "Skip track on source player") {
            PhoneMediaRemoteController.skipNext(context)
            refreshImmediate()
        }
        controlsRow.addView(skipBtn, LayoutParams(0, 48.dp(context), 1.1f))

        // Separator
        controlsRow.addView(View(context).apply {
            background = SurfaceStyle.rounded(context, Color.argb(50, 255, 255, 255), radiusDp = 1f)
        }, LayoutParams(1.dp(context), 24.dp(context)).apply {
            marginStart = 8.dp(context)
            marginEnd = 8.dp(context)
        })

        val volDownBtn = makeControlBtn("🔉 -", false, "Volume down") {
            PhoneMediaRemoteController.volumeDown(context)
        }
        controlsRow.addView(volDownBtn, LayoutParams(LayoutParams.WRAP_CONTENT, 48.dp(context)))

        val volUpBtn = makeControlBtn("🔊 +", false, "Volume up") {
            PhoneMediaRemoteController.volumeUp(context)
        }
        controlsRow.addView(volUpBtn, LayoutParams(LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
            marginStart = 6.dp(context)
        })

        addView(controlsRow)

        // 5. Notification Access Banner (shown if not yet authorized)
        permNotice = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SurfaceStyle.gradientCard(
                context = context,
                startColor = Color.argb(190, 40, 34, 14),
                endColor = Color.argb(210, 24, 20, 8),
                strokeColor = ContextCompat.getColor(context, R.color.cw_amber),
                radiusDp = 10f
            )
            setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
            addView(TextView(context).apply {
                text = "Authorize Notification Access to read live song titles, album art & artists from any audio player on your device."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(ink)
                setLineSpacing(1.5f.dpF(context), 1.15f)
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val enableBtn = TextView(context).apply {
                text = "Enable"
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(CrossworldsComponents.contrastTextOn(accentColor))
                gravity = Gravity.CENTER
                minHeight = 48.dp(context)
                setPadding(12.dp(context), 0, 12.dp(context), 0)
                isClickable = true
                isFocusable = true
                background = SurfaceStyle.ripple(context, accentColor, pressed, Color.TRANSPARENT, radiusDp = 8f)
                setOnClickListener {
                    PhoneMediaRemoteController.openNotificationListenerSettings(context)
                }
            }
            addView(enableBtn, LayoutParams(LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginStart = 8.dp(context)
            })
        }
        addView(permNotice, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = 10.dp(context)
        })

        updateNotificationPermissionState()
    }

    fun update(info: PhoneMediaTrackInfo) {
        titleView.text = info.title
        val artistText = buildString {
            append(info.artist)
            if (info.album.isNotBlank()) {
                append(" · ")
                append(info.album)
            } else if (!info.sourceLabel.isNullOrBlank() && info.artist != info.sourceLabel) {
                append(" · ")
                append(info.sourceLabel)
            }
        }
        artistView.text = artistText
        currentTimeView.text = formatTime(info.positionMs)
        durationView.text = formatTime(info.durationMs)

        val prog = if (info.durationMs > 0L) {
            ((info.positionMs.toDouble() / info.durationMs.toDouble()) * 1000.0).toInt().coerceIn(0, 1000)
        } else {
            0
        }
        progressBar.progress = prog

        updateAlbumArtwork(info)

        val playerLabel = info.sourceLabel ?: info.lastPlayerLabel
        albumArtFrame.contentDescription = if (!playerLabel.isNullOrBlank()) {
            "Album artwork for ${info.title}. Tap to open $playerLabel."
        } else {
            "Album artwork for ${info.title}. Tap to open audio player."
        }

        if (info.isPlaying) {
            statusDot.text = "● PLAYING"
            statusDot.setTextColor(ContextCompat.getColor(context, R.color.cw_emerald))
            playPauseBtn.text = "⏸ Pause"
        } else if (!info.sourcePackage.isNullOrBlank()) {
            statusDot.text = "● PAUSED"
            statusDot.setTextColor(ContextCompat.getColor(context, R.color.cw_amber))
            playPauseBtn.text = "▶ Play"
        } else {
            statusDot.text = "● STANDBY"
            statusDot.setTextColor(ContextCompat.getColor(context, R.color.cw_ink_muted))
            playPauseBtn.text = "▶ Play"
        }

        updateNotificationPermissionState()
    }

    private fun updateAlbumArtwork(info: PhoneMediaTrackInfo) {
        val artKey = info.artworkKey
        val keyChanged = artKey != lastArtworkKey
        lastArtworkKey = artKey

        val bitmap = info.albumArt
        if (bitmap != null) {
            if (keyChanged || lastRenderedBitmap !== bitmap) {
                applyAlbumBitmap(bitmap)
            }
            return
        }

        val uri = info.albumArtUri
        if (!uri.isNullOrBlank()) {
            val cached = PhoneMediaRemoteController.getCachedAlbumArt(uri)
            if (cached != null) {
                if (keyChanged || lastRenderedBitmap !== cached) {
                    applyAlbumBitmap(cached)
                }
                return
            }
            if (keyChanged) {
                showAlbumPlaceholder()
            }
            val expectedKey = artKey
            PhoneMediaRemoteController.loadAlbumArtAsync(context, uri) { loaded ->
                if (loaded != null && lastArtworkKey == expectedKey && isAttachedToWindow) {
                    applyAlbumBitmap(loaded)
                }
            }
            return
        }

        if (keyChanged || lastRenderedBitmap != null) {
            showAlbumPlaceholder()
        }
    }

    private fun applyAlbumBitmap(bitmap: android.graphics.Bitmap) {
        lastRenderedBitmap = bitmap
        albumArtView.clearColorFilter()
        albumArtView.setPadding(0, 0, 0, 0)
        albumArtView.scaleType = ImageView.ScaleType.CENTER_CROP
        albumArtView.setImageBitmap(bitmap)
    }

    private fun showAlbumPlaceholder() {
        lastRenderedBitmap = null
        val pad = 16.dp(context)
        albumArtView.setPadding(pad, pad, pad, pad)
        albumArtView.scaleType = ImageView.ScaleType.CENTER_INSIDE
        albumArtView.setImageResource(R.drawable.ic_music_note)
        albumArtView.setColorFilter(accentColor)
    }

    private fun updateNotificationPermissionState() {
        val hasPerm = PhoneMediaRemoteController.hasNotificationListenerPermission(context)
        permNotice.visibility = if (hasPerm) View.GONE else View.VISIBLE
    }

    private fun refreshImmediate() {
        val info = PhoneMediaRemoteController.getActiveTrackInfo(context)
        update(info)
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return "%d:%02d".format(min, sec)
    }
}
