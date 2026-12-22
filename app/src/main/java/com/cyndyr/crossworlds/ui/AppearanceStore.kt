package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

internal enum class BackgroundMode {
    COLOR,
    MEDIA
}

internal enum class ArtworkSize(val label: String, val iconDp: Int, val heroHeightDp: Int) {
    COMPACT("Compact", 44, 96),
    STANDARD("Standard", 54, 128),
    LARGE("Large", 66, 160);

    companion object {
        fun fromName(name: String?): ArtworkSize = entries.firstOrNull { it.name == name } ?: STANDARD
    }
}

internal enum class InterfaceDensity(val label: String, val sectionGapDp: Int, val cardGapDp: Int) {
    COMPACT("Compact", 18, 8),
    STANDARD("Standard", 26, 10),
    SPACIOUS("Spacious", 34, 14);

    companion object {
        fun fromName(name: String?): InterfaceDensity = entries.firstOrNull { it.name == name } ?: STANDARD
    }
}

internal data class ThemePreset(
    val id: String,
    val label: String,
    val bgColor: Int,
    val accentColor: Int
)

internal object ThemePresets {
    val all: List<ThemePreset> = listOf(
        ThemePreset("obsidian", "Aeternum Gold", Color.argb(255, 6, 7, 10), Color.argb(255, 230, 184, 77)),
        ThemePreset("midnight", "Midnight", Color.argb(255, 10, 18, 32), Color.argb(255, 34, 211, 238)),
        ThemePreset("forest", "Forest", Color.argb(255, 12, 24, 20), Color.argb(255, 52, 211, 153)),
        ThemePreset("crimson", "Ember", Color.argb(255, 24, 14, 18), Color.argb(255, 251, 113, 133)),
        ThemePreset("silver", "Brushed Silver", Color.argb(255, 14, 17, 23), Color.argb(255, 168, 179, 199))
    )
}

internal data class AppearanceSettings(
    val bgMode: BackgroundMode = BackgroundMode.COLOR,
    val bgColor: Int = DEFAULT_BG_COLOR,
    val bgMediaPath: String? = null,
    val bgMediaIsGif: Boolean = false,
    val bgDimAlpha: Int = 110,
    val accentColor: Int = DEFAULT_ACCENT_COLOR,
    val artworkSize: ArtworkSize = ArtworkSize.STANDARD,
    val density: InterfaceDensity = InterfaceDensity.STANDARD,
    val showAddGameSection: Boolean = true,
    val showPlaytimeOnCards: Boolean = true
) {
    companion object {
        val DEFAULT_BG_COLOR: Int = Color.argb(255, 6, 7, 10)     // #06070A
        val DEFAULT_ACCENT_COLOR: Int = Color.argb(255, 230, 184, 77) // #E6B84D
    }
}

/**
 * Persists user-customized appearance settings (RGBA background color,
 * background image/GIF, overlay dim, and RGBA accent text color).
 */
internal class AppearanceStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("crossworlds_appearance", Context.MODE_PRIVATE)
    private val mediaDir: File
        get() = File(context.filesDir, "backgrounds").apply { mkdirs() }

    companion object {
        private const val KEY_JSON = "appearance_v1"
        private const val MAX_GIF_BYTES = 15 * 1024 * 1024
        private const val MAX_IMAGE_DIM = 1600
    }

    fun load(): AppearanceSettings {
        val raw = prefs.getString(KEY_JSON, null) ?: return AppearanceSettings()
        return try {
            val json = JSONObject(raw)
            val modeName = json.optString("bgMode", BackgroundMode.COLOR.name)
            val mode = if (modeName == BackgroundMode.MEDIA.name) BackgroundMode.MEDIA else BackgroundMode.COLOR
            val path = json.optString("bgMediaPath").takeIf { it.isNotBlank() && isInsideMediaDir(it) }
            AppearanceSettings(
                bgMode = mode,
                bgColor = json.optInt("bgColor", AppearanceSettings.DEFAULT_BG_COLOR),
                bgMediaPath = path,
                bgMediaIsGif = json.optBoolean("bgMediaIsGif", false) && path != null,
                bgDimAlpha = json.optInt("bgDimAlpha", 110).coerceIn(0, 230),
                accentColor = json.optInt("accentColor", AppearanceSettings.DEFAULT_ACCENT_COLOR),
                artworkSize = ArtworkSize.fromName(json.optString("artworkSize", ArtworkSize.STANDARD.name)),
                density = InterfaceDensity.fromName(json.optString("density", InterfaceDensity.STANDARD.name)),
                showAddGameSection = json.optBoolean("showAddGameSection", true),
                showPlaytimeOnCards = json.optBoolean("showPlaytimeOnCards", true)
            )
        } catch (_: Exception) {
            AppearanceSettings()
        }
    }

    fun save(settings: AppearanceSettings) {
        val old = load()
        val json = JSONObject().apply {
            put("bgMode", settings.bgMode.name)
            put("bgColor", settings.bgColor)
            if (!settings.bgMediaPath.isNullOrBlank()) {
                put("bgMediaPath", settings.bgMediaPath)
            }
            put("bgMediaIsGif", settings.bgMediaIsGif)
            put("bgDimAlpha", settings.bgDimAlpha.coerceIn(0, 230))
            put("accentColor", settings.accentColor)
            put("artworkSize", settings.artworkSize.name)
            put("density", settings.density.name)
            put("showAddGameSection", settings.showAddGameSection)
            put("showPlaytimeOnCards", settings.showPlaytimeOnCards)
        }
        prefs.edit().putString(KEY_JSON, json.toString()).apply()
        if (old.bgMediaPath != null && old.bgMediaPath != settings.bgMediaPath) {
            deleteQuietly(old.bgMediaPath)
        }
    }

    fun reset() {
        val old = load()
        prefs.edit().remove(KEY_JSON).apply()
        deleteQuietly(old.bgMediaPath)
    }

    /**
     * Imports a static image or animated GIF from the zero-permission Photo Picker
     * into app-private storage, preserving GIF animation frames.
     * Returns Pair(absolutePath, isGif) or null on failure.
     */
    fun importBackgroundMedia(uri: Uri): Pair<String, Boolean>? {
        return try {
            val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = stream.read(buf)
                    if (read == -1) break
                    total += read
                    if (total > MAX_GIF_BYTES) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: return null

            val isGif = mime.contains("gif") ||
                (bytes.size >= 4 &&
                    bytes[0] == 'G'.code.toByte() &&
                    bytes[1] == 'I'.code.toByte() &&
                    bytes[2] == 'F'.code.toByte() &&
                    bytes[3] == '8'.code.toByte())

            val isAnimatedWebp = mime.contains("webp") && hasWebpAnimationChunk(bytes)

            if (isGif || isAnimatedWebp) {
                val ext = if (isGif) "gif" else "webp"
                val outFile = File(mediaDir, "bg_${System.currentTimeMillis()}.$ext")
                FileOutputStream(outFile).use { it.write(bytes) }
                return outFile.absolutePath to true
            }

            // Static image: downsample cleanly to keep memory fast and smooth
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (
                bounds.outWidth / sample > MAX_IMAGE_DIM * 2 ||
                bounds.outHeight / sample > MAX_IMAGE_DIM * 2
            ) {
                sample *= 2
            }
            val decoded = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return null

            val scaled = if (decoded.width > MAX_IMAGE_DIM || decoded.height > MAX_IMAGE_DIM) {
                val ratio = minOf(
                    MAX_IMAGE_DIM.toFloat() / decoded.width,
                    MAX_IMAGE_DIM.toFloat() / decoded.height
                )
                val tw = (decoded.width * ratio).toInt().coerceAtLeast(1)
                val th = (decoded.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, tw, th, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val outFile = File(mediaDir, "bg_${System.currentTimeMillis()}.png")
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.PNG, 90, fos)
            }
            scaled.recycle()
            outFile.absolutePath to false
        } catch (_: Exception) {
            null
        }
    }

    fun deleteUnusedTemp(path: String?, savedSettings: AppearanceSettings) {
        if (path != null && path != savedSettings.bgMediaPath) {
            deleteQuietly(path)
        }
    }

    fun copyMediaFileIntoStore(sourceFile: File, extension: String): String? {
        return try {
            if (!sourceFile.exists() || sourceFile.length() > MAX_GIF_BYTES) return null
            val safeExt = when (extension.lowercase()) {
                "gif" -> "gif"
                "webp" -> "webp"
                "jpg", "jpeg" -> "jpg"
                else -> "png"
            }
            val dest = File(mediaDir, "bg_${System.currentTimeMillis()}_${System.nanoTime() % 10000}.$safeExt")
            sourceFile.inputStream().use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
            dest.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private fun hasWebpAnimationChunk(bytes: ByteArray): Boolean {
        val marker = byteArrayOf('A'.code.toByte(), 'N'.code.toByte(), 'I'.code.toByte(), 'M'.code.toByte())
        outer@ for (i in 0..(bytes.size - marker.size).coerceAtMost(256)) {
            for (j in marker.indices) {
                if (bytes[i + j] != marker[j]) continue@outer
            }
            return true
        }
        return false
    }

    private fun isInsideMediaDir(path: String): Boolean {
        val file = File(path)
        return file.exists() && file.parentFile?.absolutePath == mediaDir.absolutePath
    }

    private fun deleteQuietly(path: String?) {
        if (path.isNullOrBlank()) return
        try {
            val file = File(path)
            if (file.exists() && file.parentFile?.absolutePath == mediaDir.absolutePath) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }

}

internal object AppearanceMedia {
    /**
     * Renders a saved background image or animated GIF into an ImageView.
     * Uses ImageDecoder + AnimatedImageDrawable on API 28+ for native GIF playback.
     */
    fun renderBackgroundMedia(imageView: ImageView, path: String, isGif: Boolean): Boolean {
        val file = File(path)
        if (!file.exists()) return false
        return try {
            if (isGif && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(file)
                val drawable = ImageDecoder.decodeDrawable(source)
                imageView.setImageDrawable(drawable)
                if (drawable is AnimatedImageDrawable) {
                    drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    drawable.start()
                }
                true
            } else {
                val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return false
                imageView.setImageBitmap(bitmap)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun formatRgba(color: Int): String =
        "rgba(${Color.red(color)}, ${Color.green(color)}, ${Color.blue(color)}, ${Color.alpha(color)})"

    fun formatHexRgba(color: Int): String =
        "#%02X%02X%02X%02X".format(
            Color.red(color),
            Color.green(color),
            Color.blue(color),
            Color.alpha(color)
        )
}
