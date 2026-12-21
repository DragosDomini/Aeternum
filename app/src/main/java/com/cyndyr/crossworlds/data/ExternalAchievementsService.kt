package com.cyndyr.crossworlds.data

import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal data class ExternalAchievementsCheckResult(
    val status: IntegrationStatus,
    val elapsedMs: Long,
    val summary: String,
    val details: String
)

/**
 * Connectivity checker for a user-configured external achievements service API.
 * Crossworlds does not bundle a proprietary achievements backend or use Google's
 * GitHub importer as a substitute; when no endpoint URL is configured, this reports
 * NOT_CONFIGURED honestly while offline manual achievements remain fully usable.
 */
internal object ExternalAchievementsService {

    private const val TIMEOUT_MS = 10_000

    fun checkConnectivity(endpointUrl: String, apiKey: String = ""): ExternalAchievementsCheckResult {
        val cleanUrl = endpointUrl.trim()
        val cleanKey = apiKey.trim()
        if (cleanUrl.isEmpty()) {
            return ExternalAchievementsCheckResult(
                status = IntegrationStatus.NOT_CONFIGURED,
                elapsedMs = 0L,
                summary = IntegrationStatus.NOT_CONFIGURED.label,
                details = "No external achievements service URL is configured. Manual achievements continue to work offline in Local Backup mode."
            )
        }

        val parsed = try {
            URI(cleanUrl)
        } catch (_: Exception) {
            return ExternalAchievementsCheckResult(
                status = IntegrationStatus.NOT_CONFIGURED,
                elapsedMs = 0L,
                summary = "Invalid URL",
                details = "Enter a valid https:// endpoint URL for the external achievements service."
            )
        }
        val scheme = parsed.scheme?.lowercase().orEmpty()
        val host = parsed.host.orEmpty()
        if (scheme != "https" || host.isBlank()) {
            return ExternalAchievementsCheckResult(
                status = IntegrationStatus.NOT_CONFIGURED,
                elapsedMs = 0L,
                summary = "HTTPS required",
                details = "External achievements service URL must use https:// and include a valid hostname."
            )
        }

        val startMs = System.currentTimeMillis()
        var conn: HttpsURLConnection? = null
        return try {
            conn = (URL(cleanUrl).openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Crossworlds-Android")
                if (cleanKey.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $cleanKey")
                }
            }
            val code = conn.responseCode
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            when (code) {
                in 200..299 -> ExternalAchievementsCheckResult(
                    status = IntegrationStatus.CONNECTED,
                    elapsedMs = elapsed,
                    summary = "Connected (${elapsed} ms)",
                    details = "HTTP $code · Endpoint reachable at $host"
                )
                401, 403 -> ExternalAchievementsCheckResult(
                    status = IntegrationStatus.AUTH_FAILED,
                    elapsedMs = elapsed,
                    summary = "Authentication failed (HTTP $code)",
                    details = "HTTP $code · Check the API key configured for $host"
                )
                404 -> ExternalAchievementsCheckResult(
                    status = IntegrationStatus.UNAVAILABLE,
                    elapsedMs = elapsed,
                    summary = "Unavailable (HTTP 404)",
                    details = "Endpoint path was not found on $host"
                )
                else -> ExternalAchievementsCheckResult(
                    status = IntegrationStatus.UNAVAILABLE,
                    elapsedMs = elapsed,
                    summary = "Unavailable (HTTP $code)",
                    details = "Unexpected HTTP $code from $host"
                )
            }
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            ExternalAchievementsCheckResult(
                status = IntegrationStatus.UNAVAILABLE,
                elapsedMs = elapsed,
                summary = IntegrationStatus.UNAVAILABLE.label,
                details = "Connection failed (${elapsed} ms): ${e.message ?: "unable to reach $host"}"
            )
        } finally {
            conn?.disconnect()
        }
    }
}
