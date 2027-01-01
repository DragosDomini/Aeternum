package com.cyndyr.crossworlds.audio

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.cyndyr.crossworlds.ui.BackdropImageView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhoneMediaAndCardBackdropTest {

    @Test
    fun saveAndReadLastPlayer_persistsAndIgnoresSelfPackage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PhoneMediaRemoteController.saveLastPlayer(context, context.packageName, "Aeternum")
        assertNull(PhoneMediaRemoteController.getLastPlayerPackage(context))

        PhoneMediaRemoteController.saveLastPlayer(context, "com.example.musicplayer", "Example Music")
        assertEquals("com.example.musicplayer", PhoneMediaRemoteController.getLastPlayerPackage(context))
        assertEquals("Example Music", PhoneMediaRemoteController.getLastPlayerLabel(context))

        val info = PhoneMediaRemoteController.getActiveTrackInfo(context)
        assertEquals("com.example.musicplayer", info.lastPlayerPackage)
        assertEquals("Example Music", info.lastPlayerLabel)
        assertTrue(info.artist.contains("Example Music"))
    }

    @Test
    fun pickBestAlbumArtUri_respectsMetadataPriority() {
        val artOnly = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_ART_URI, "https://cdn.example/art.jpg")
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, "https://cdn.example/icon.jpg")
            .build()
        assertEquals("https://cdn.example/art.jpg", PhoneMediaRemoteController.pickBestAlbumArtUri(artOnly))

        val albumArtWins = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, "https://cdn.example/album.jpg")
            .putString(MediaMetadata.METADATA_KEY_ART_URI, "https://cdn.example/art.jpg")
            .build()
        assertEquals("https://cdn.example/album.jpg", PhoneMediaRemoteController.pickBestAlbumArtUri(albumArtWins))
    }

    @Test
    fun pickBestAlbumArtBitmap_respectsMetadataPriority() {
        val bmpDisplay = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val bmpArt = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        val bmpAlbum = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)

        val meta = MediaMetadata.Builder()
            .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, bmpDisplay)
            .putBitmap(MediaMetadata.METADATA_KEY_ART, bmpArt)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, bmpAlbum)
            .build()
        assertSame(bmpAlbum, PhoneMediaRemoteController.pickBestAlbumArtBitmap(meta))

        val fallbackMeta = MediaMetadata.Builder()
            .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, bmpDisplay)
            .build()
        assertSame(bmpDisplay, PhoneMediaRemoteController.pickBestAlbumArtBitmap(fallbackMeta))
    }

    @Test
    fun backdropImageView_doesNotInflateFrameLayoutBeyondForegroundContent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hugeBitmap = Bitmap.createBitmap(1200, 1800, Bitmap.Config.ARGB_8888)

        val frame = FrameLayout(context)
        val backdrop = BackdropImageView(context).apply {
            setImageBitmap(hugeBitmap)
        }
        frame.addView(
            backdrop,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        frame.addView(
            View(context),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "Game Info" }, LinearLayout.LayoutParams(300, 80))
        }
        frame.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        frame.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        frame.layout(0, 0, frame.measuredWidth, frame.measuredHeight)

        assertEquals(80, frame.measuredHeight)
        assertEquals(400, backdrop.measuredWidth)
        assertEquals(80, backdrop.measuredHeight)
    }
}
