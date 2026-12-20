package com.cyndyr.crossworlds.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

internal enum class SgdbAssetType(val pathSegment: String, val label: String) {
    ICON("icons", "icons"),
    GRID("grids", "grids"),
    HERO("heroes", "heroes")
}

internal data class SgdbGame(
    val id: Int,
    val name: String,
    val verified: Boolean
)

internal data class SgdbAsset(
    val id: Int,
    val url: String,
    val thumbUrl: String,
    val width: Int,
    val height: Int,
    val style: String,
    val score: Int
)

internal sealed class SgdbResult<out T> {
    data class Success<T>(val data: T) : SgdbResult<T>()
    data object MissingApiKey : SgdbResult<Nothing>()
    data class HttpError(val code: Int) : SgdbResult<Nothing>()
    data class NetworkError(val message: String) : SgdbResult<Nothing>()
}

/**
 * Lightweight HTTPS client for the SteamGridDB v2 API (heroes & icons).
 * Uses the user's own API key provided at runtime (never bundled in the APK).
 */
internal object SteamGridDbClient {

    private const val API_HOST = "www.steamgriddb.com"
    private const val API_BASE = "https://www.steamgriddb.com/api/v2"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val MAX_JSON_BYTES = 2 * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 12 * 1024 * 1024

    fun searchGames(apiKey: String, query: String): SgdbResult<List<SgdbGame>> {
        val key = apiKey.trim()
        if (key.isEmpty()) return SgdbResult.MissingApiKey
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return SgdbResult.Success(emptyList())

        val encoded = URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
        val endpoint = "$API_BASE/search/autocomplete/$encoded"

        return when (val resp = getJson(endpoint, key)) {
            is SgdbResult.Success -> {
                val arr = resp.data.optJSONArray("data") ?: return SgdbResult.Success(emptyList())
                val games = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optInt("id", -1)
                        val name = obj.optString("name").trim()
                        if (id > 0 && name.isNotEmpty()) {
                            add(SgdbGame(id, name, obj.optBoolean("verified", false)))
                        }
                    }
                }
                SgdbResult.Success(games)
            }
            is SgdbResult.MissingApiKey -> resp
            is SgdbResult.HttpError -> resp
            is SgdbResult.NetworkError -> resp
        }
    }

    fun getAssets(apiKey: String, gameId: Int, type: SgdbAssetType): SgdbResult<List<SgdbAsset>> {
        val key = apiKey.trim()
        if (key.isEmpty()) return SgdbResult.MissingApiKey
        if (gameId <= 0) return SgdbResult.Success(emptyList())

        val endpoint = "$API_BASE/${type.pathSegment}/game/$gameId?nsfw=false&humor=false"
        return when (val resp = getJson(endpoint, key)) {
            is SgdbResult.Success -> {
                val arr = resp.data.optJSONArray("data") ?: return SgdbResult.Success(emptyList())
                val assets = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optInt("id", -1)
                        val url = obj.optString("url")
                            .ifBlank { obj.optString("file_url") }
                            .trim()
                        val thumb = obj.optString("thumb").trim().ifBlank { url }
                        if (id > 0 && isAllowedAssetUrl(thumb) && isAllowedAssetUrl(url)) {
                            add(
                                SgdbAsset(
                                    id = id,
                                    url = url,
                                    thumbUrl = thumb,
                                    width = obj.optInt("width", 0),
                                    height = obj.optInt("height", 0),
                                    style = obj.optString("style", ""),
                                    score = obj.optInt("score", 0)
                                )
                            )
                        }
                    }
                }
                SgdbResult.Success(assets)
            }
            is SgdbResult.MissingApiKey -> resp
            is SgdbResult.HttpError -> resp
            is SgdbResult.NetworkError -> resp
        }
    }

    fun downloadBitmap(rawUrl: String, maxDimensionPx: Int): Bitmap? {
        if (!isAllowedAssetUrl(rawUrl)) return null
        var conn: HttpsURLConnection? = null
        return try {
            conn = (URL(rawUrl).openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Accept", "image/png,image/webp,image/jpeg,image/*")
            }
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { readBounded(it, MAX_IMAGE_BYTES) } ?: return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while (
                bounds.outWidth / sampleSize > maxDimensionPx * 2 ||
                bounds.outHeight / sampleSize > maxDimensionPx * 2
            ) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun getJson(endpoint: String, apiKey: String): SgdbResult<JSONObject> {
        if (!isAllowedApiUrl(endpoint)) {
            return SgdbResult.NetworkError("Blocked unexpected API URL")
        }
        var conn: HttpsURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return SgdbResult.HttpError(code)
            }
            val bytes = conn.inputStream.use { readBounded(it, MAX_JSON_BYTES) }
                ?: return SgdbResult.NetworkError("Response exceeded size limit")
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            if (!json.optBoolean("success", false)) {
                return SgdbResult.NetworkError("SteamGridDB reported an unsuccessful response")
            }
            SgdbResult.Success(json)
        } catch (e: Exception) {
            SgdbResult.NetworkError(e.message ?: "Connection failed")
        } finally {
            conn?.disconnect()
        }
    }

    private fun isAllowedApiUrl(rawUrl: String): Boolean {
        val uri = try {
            URI(rawUrl)
        } catch (_: Exception) {
            return false
        }
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(API_HOST, ignoreCase = true)
    }

    private fun isAllowedAssetUrl(rawUrl: String): Boolean {
        val uri = try {
            URI(rawUrl)
        } catch (_: Exception) {
            return false
        }
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            (host == "steamgriddb.com" || host.endsWith(".steamgriddb.com"))
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray? {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
