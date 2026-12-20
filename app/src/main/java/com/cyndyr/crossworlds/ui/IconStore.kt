package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PorterDuff
import android.net.Uri
import android.widget.ImageView
import com.cyndyr.crossworlds.R
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

internal data class IconPreset(
    val id: String,
    val label: String,
    val drawableRes: Int,
    val tintable: Boolean
)

internal data class IconTint(
    val hex: String,
    val label: String
)

internal data class IconSpec(
    val presetId: String,
    val tintHex: String,
    val customImagePath: String? = null
)

internal object IconCatalog {
    const val PRESET_PORTAL = "portal"
    const val PRESET_DIAMOND = "diamond"
    const val PRESET_SPADE = "spade"
    const val PRESET_CUBE = "cube"
    const val PRESET_HEX = "hex"
    const val PRESET_SHIELD = "shield"
    const val PRESET_BOLT = "bolt"
    const val PRESET_NOVA = "nova"
    const val PRESET_PIXEL = "pixel"

    const val DEFAULT_TINT_HEX = "#9D8AFF"

    val presets: List<IconPreset> = listOf(
        IconPreset(PRESET_PORTAL, "PORTAL", R.drawable.crossworlds_app_icon_1797690968771, tintable = false),
        IconPreset(PRESET_DIAMOND, "DIAMOND", R.drawable.ic_icon_diamond, tintable = true),
        IconPreset(PRESET_SPADE, "CREST", R.drawable.ic_icon_spade, tintable = true),
        IconPreset(PRESET_CUBE, "CUBE", R.drawable.ic_icon_cube, tintable = true),
        IconPreset(PRESET_HEX, "HEX", R.drawable.ic_icon_hex, tintable = true),
        IconPreset(PRESET_SHIELD, "SHIELD", R.drawable.ic_icon_shield, tintable = true),
        IconPreset(PRESET_BOLT, "BOLT", R.drawable.ic_icon_bolt, tintable = true),
        IconPreset(PRESET_NOVA, "NOVA", R.drawable.ic_icon_nova, tintable = true),
        IconPreset(PRESET_PIXEL, "MATRIX", R.drawable.ic_icon_pixel, tintable = true)
    )

    val tints: List<IconTint> = listOf(
        IconTint("#9D8AFF", "Violet"),
        IconTint("#F1F5F9", "Ice"),
        IconTint("#22D3EE", "Cyan"),
        IconTint("#34D399", "Emerald"),
        IconTint("#F59E0B", "Amber"),
        IconTint("#FB7185", "Rose")
    )

    fun presetById(id: String): IconPreset =
        presets.firstOrNull { it.id == id } ?: presets.first()

    fun defaultForGame(title: String): IconSpec = when {
        title.contains("undertale", ignoreCase = true) -> IconSpec(PRESET_DIAMOND, "#9D8AFF")
        title.contains("deltarune", ignoreCase = true) -> IconSpec(PRESET_SPADE, "#F1F5F9")
        else -> IconSpec(PRESET_CUBE, "#22D3EE")
    }

    fun defaultHero(): IconSpec = IconSpec(PRESET_PORTAL, DEFAULT_TINT_HEX)

    fun parseColorSafe(hex: String): Int = try {
        Color.parseColor(hex)
    } catch (_: IllegalArgumentException) {
        Color.parseColor(DEFAULT_TINT_HEX)
    }
}

internal class IconStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("crossworlds_icons", Context.MODE_PRIVATE)
    private val iconsDir: File
        get() = File(context.filesDir, "icons").apply { mkdirs() }
    private val heroesDir: File
        get() = File(context.filesDir, "heroes").apply { mkdirs() }
    private val gridsDir: File
        get() = File(context.filesDir, "grids").apply { mkdirs() }

    companion object {
        const val KEY_HERO = "hero_emblem"
        private const val KEY_APP_HERO_BANNER = "app_hero_banner"
    }

    fun getHeroIcon(): IconSpec =
        load(KEY_HERO) ?: IconCatalog.defaultHero()

    fun getGameIcon(gameUri: String, gameTitle: String): IconSpec =
        load("game_${safeKey(gameUri)}") ?: IconCatalog.defaultForGame(gameTitle)

    fun saveHeroIcon(spec: IconSpec) {
        val old = getHeroIcon()
        save(KEY_HERO, spec)
        cleanupReplacedFile(old.customImagePath, spec.customImagePath)
    }

    fun saveGameIcon(gameUri: String, spec: IconSpec) {
        val key = "game_${safeKey(gameUri)}"
        val old = load(key)
        save(key, spec)
        cleanupReplacedFile(old?.customImagePath, spec.customImagePath)
    }

    fun resetHeroIcon() {
        val old = load(KEY_HERO)
        prefs.edit().remove(KEY_HERO).apply()
        deleteFileQuietly(old?.customImagePath, iconsDir)
    }

    fun resetGameIcon(gameUri: String) {
        val key = "game_${safeKey(gameUri)}"
        val old = load(key)
        prefs.edit().remove(key).apply()
        deleteFileQuietly(old?.customImagePath, iconsDir)
    }

    fun removeGameIcon(gameUri: String) {
        resetGameIcon(gameUri)
        resetGameHeroBanner(gameUri)
        resetGameGrid(gameUri)
    }

    fun getAppHeroBanner(): String? = loadHeroPath(KEY_APP_HERO_BANNER)

    fun getGameHeroBanner(gameUri: String): String? =
        loadHeroPath("game_hero_${safeKey(gameUri)}")

    fun saveAppHeroBanner(path: String) {
        val old = loadHeroPath(KEY_APP_HERO_BANNER)
        prefs.edit().putString(KEY_APP_HERO_BANNER, path).apply()
        if (old != null && old != path) deleteFileQuietly(old, heroesDir)
    }

    fun saveGameHeroBanner(gameUri: String, path: String) {
        val key = "game_hero_${safeKey(gameUri)}"
        val old = loadHeroPath(key)
        prefs.edit().putString(key, path).apply()
        if (old != null && old != path) deleteFileQuietly(old, heroesDir)
    }

    fun resetAppHeroBanner() {
        val old = loadHeroPath(KEY_APP_HERO_BANNER)
        prefs.edit().remove(KEY_APP_HERO_BANNER).apply()
        deleteFileQuietly(old, heroesDir)
    }

    fun resetGameHeroBanner(gameUri: String) {
        val key = "game_hero_${safeKey(gameUri)}"
        val old = loadHeroPath(key)
        prefs.edit().remove(key).apply()
        deleteFileQuietly(old, heroesDir)
    }

    fun getGameGrid(gameUri: String): String? =
        loadPathInDir("game_grid_${safeKey(gameUri)}", gridsDir)

    fun saveGameGrid(gameUri: String, path: String) {
        val key = "game_grid_${safeKey(gameUri)}"
        val old = loadPathInDir(key, gridsDir)
        prefs.edit().putString(key, path).apply()
        if (old != null && old != path) deleteFileQuietly(old, gridsDir)
    }

    fun resetGameGrid(gameUri: String) {
        val key = "game_grid_${safeKey(gameUri)}"
        val old = loadPathInDir(key, gridsDir)
        prefs.edit().remove(key).apply()
        deleteFileQuietly(old, gridsDir)
    }

    /**
     * Copies a Photo Picker image into app-private storage as a square 256px PNG.
     * Uses zero storage permissions and survives original file moves/deletions.
     */
    fun importCustomImage(uri: Uri, targetTag: String): String? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            val targetMax = 512
            while (bounds.outWidth / sampleSize > targetMax || bounds.outHeight / sampleSize > targetMax) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            saveSquareIconBitmap(decoded, targetTag)
        } catch (_: Exception) {
            null
        }
    }

    fun saveSquareIconBitmap(decoded: Bitmap, targetTag: String): String? {
        return try {
            val side = minOf(decoded.width, decoded.height)
            val offsetX = (decoded.width - side) / 2
            val offsetY = (decoded.height - side) / 2
            val square = Bitmap.createBitmap(decoded, offsetX, offsetY, side, side)
            if (square !== decoded) decoded.recycle()

            val scaled = Bitmap.createScaledBitmap(square, 256, 256, true)
            if (scaled !== square) square.recycle()

            val outFile = File(iconsDir, "custom_${safeKey(targetTag)}_${System.currentTimeMillis()}.png")
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.PNG, 92, fos)
            }
            scaled.recycle()
            outFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun saveHeroBitmap(decoded: Bitmap, targetTag: String): String? {
        return try {
            val maxW = 1024
            val scaled = if (decoded.width > maxW) {
                val targetH = ((decoded.height.toFloat() / decoded.width) * maxW).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, maxW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val outFile = File(heroesDir, "hero_${safeKey(targetTag)}_${System.currentTimeMillis()}.png")
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.PNG, 90, fos)
            }
            scaled.recycle()
            outFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun saveGridBitmap(decoded: Bitmap, targetTag: String): String? {
        return try {
            val maxDim = 1024
            val longest = maxOf(decoded.width, decoded.height)
            val scaled = if (longest > maxDim) {
                val ratio = maxDim.toFloat() / longest
                val tw = (decoded.width * ratio).toInt().coerceAtLeast(1)
                val th = (decoded.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, tw, th, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val outFile = File(gridsDir, "grid_${safeKey(targetTag)}_${System.currentTimeMillis()}.png")
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.PNG, 90, fos)
            }
            scaled.recycle()
            outFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun deleteTempImageIfUnused(path: String?, currentSpec: IconSpec?) {
        if (path != null && path != currentSpec?.customImagePath) {
            deleteFileQuietly(path, iconsDir)
        }
    }

    fun copyIconFileIntoStore(sourceFile: File, targetTag: String): String? {
        return try {
            if (!sourceFile.exists() || sourceFile.length() <= 0L) return null
            val dest = File(iconsDir, "custom_${safeKey(targetTag)}_${System.currentTimeMillis()}_${System.nanoTime() % 10000}.png")
            sourceFile.inputStream().use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
            dest.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun copyHeroFileIntoStore(sourceFile: File, targetTag: String): String? {
        return try {
            if (!sourceFile.exists() || sourceFile.length() <= 0L) return null
            val dest = File(heroesDir, "hero_${safeKey(targetTag)}_${System.currentTimeMillis()}_${System.nanoTime() % 10000}.png")
            sourceFile.inputStream().use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
            dest.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun copyGridFileIntoStore(sourceFile: File, targetTag: String): String? {
        return try {
            if (!sourceFile.exists() || sourceFile.length() <= 0L) return null
            val dest = File(gridsDir, "grid_${safeKey(targetTag)}_${System.currentTimeMillis()}_${System.nanoTime() % 10000}.png")
            sourceFile.inputStream().use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
            dest.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private fun loadHeroPath(key: String): String? = loadPathInDir(key, heroesDir)

    private fun loadPathInDir(key: String, dir: File): String? {
        val raw = prefs.getString(key, null) ?: return null
        val file = File(raw)
        return if (file.exists() && file.parentFile?.absolutePath == dir.absolutePath) {
            raw
        } else {
            null
        }
    }

    private fun save(key: String, spec: IconSpec) {
        val json = JSONObject().apply {
            put("preset", spec.presetId)
            put("tint", spec.tintHex)
            if (!spec.customImagePath.isNullOrBlank()) {
                put("image", spec.customImagePath)
            }
        }
        prefs.edit().putString(key, json.toString()).apply()
    }

    private fun load(key: String): IconSpec? {
        val raw = prefs.getString(key, null) ?: return null
        return try {
            val json = JSONObject(raw)
            val path = json.optString("image").takeIf { it.isNotBlank() && File(it).exists() }
            IconSpec(
                presetId = json.optString("preset", IconCatalog.PRESET_PORTAL),
                tintHex = json.optString("tint", IconCatalog.DEFAULT_TINT_HEX),
                customImagePath = path
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun cleanupReplacedFile(oldPath: String?, newPath: String?) {
        if (oldPath != null && oldPath != newPath) {
            deleteFileQuietly(oldPath, iconsDir)
        }
    }

    private fun deleteFileQuietly(path: String?, expectedDir: File) {
        if (path.isNullOrBlank()) return
        try {
            val file = File(path)
            if (file.exists() && file.parentFile?.absolutePath == expectedDir.absolutePath) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }

    private fun safeKey(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}

internal fun IconSpec.applyTo(
    imageView: ImageView,
    padPx: Int = 0,
    accentColor: Int? = null
) {
    val customPath = customImagePath
    if (!customPath.isNullOrBlank() && File(customPath).exists()) {
        val bitmap = BitmapFactory.decodeFile(customPath)
        if (bitmap != null) {
            imageView.clearColorFilter()
            imageView.setPadding(0, 0, 0, 0)
            imageView.scaleType = ImageView.ScaleType.CENTER_CROP
            imageView.setImageBitmap(bitmap)
            return
        }
    }

    val preset = IconCatalog.presetById(presetId)
    imageView.setImageResource(preset.drawableRes)
    if (preset.tintable) {
        imageView.setPadding(padPx, padPx, padPx, padPx)
        imageView.scaleType = ImageView.ScaleType.FIT_CENTER
        val effectiveColor = accentColor ?: IconCatalog.parseColorSafe(tintHex)
        imageView.setColorFilter(effectiveColor, PorterDuff.Mode.SRC_IN)
    } else {
        imageView.clearColorFilter()
        imageView.setPadding(0, 0, 0, 0)
        imageView.scaleType = ImageView.ScaleType.FIT_CENTER
    }
}
