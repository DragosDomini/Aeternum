package com.example.aeternumportal.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class SteamArtwork(
    val bitmap: ImageBitmap,
    val accentColorHex: Long
)

object SteamImageCache {
    private val cache = LruCache<String, SteamArtwork>(48)

    fun get(url: String): SteamArtwork? = cache.get(url)

    suspend fun load(url: String, fallbackUrl: String? = null): SteamArtwork? {
        if (url.isBlank()) return null
        cache.get(url)?.let { return it }

        return withContext(Dispatchers.IO) {
            val loaded = fetchBitmap(url) ?: fallbackUrl?.let { fetchBitmap(it) }
            if (loaded != null) {
                val artwork = SteamArtwork(
                    bitmap = loaded.asImageBitmap(),
                    accentColorHex = extractAccentColor(loaded)
                )
                cache.put(url, artwork)
                artwork
            } else {
                null
            }
        }
    }

    private fun fetchBitmap(rawUrl: String): Bitmap? {
        if (!rawUrl.startsWith("https://")) return null
        return runCatching {
            val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "AeternumPortal/1.0")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                conn.inputStream.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun extractAccentColor(bitmap: Bitmap): Long {
        val stepX = (bitmap.width / 16).coerceAtLeast(1)
        val stepY = (bitmap.height / 16).coerceAtLeast(1)
        var bestColor = 0xFFD4AF37L
        var bestScore = 0f
        val hsv = FloatArray(3)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (AndroidColor.alpha(pixel) >= 180) {
                    AndroidColor.colorToHSV(pixel, hsv)
                    val sat = hsv[1]
                    val value = hsv[2]
                    if (sat > 0.28f && value > 0.25f) {
                        val score = sat * value
                        if (score > bestScore) {
                            bestScore = score
                            bestColor = (0xFF000000L or (pixel.toLong() and 0x00FFFFFFL))
                        }
                    }
                }
                x += stepX
            }
            y += stepY
        }
        return bestColor
    }
}

@Composable
fun rememberSteamArtwork(url: String, fallbackUrl: String? = null): SteamArtwork? {
    var artwork by remember(url) { mutableStateOf(SteamImageCache.get(url)) }
    LaunchedEffect(url, fallbackUrl) {
        if (artwork == null && url.isNotBlank()) {
            artwork = SteamImageCache.load(url, fallbackUrl)
        }
    }
    return artwork
}
