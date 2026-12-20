package com.cyndyr.crossworlds.ui

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal sealed class GitHubCheckResult {
    data class Success(
        val httpCode: Int,
        val elapsedMs: Long,
        val rateRemaining: Int,
        val rateLimit: Int,
        val repoReachable: Boolean,
        val repoFullName: String,
        val defaultBranch: String?,
        val openIssuesCount: Int?,
        val authenticatedUser: String?,
        val projectsV2Ready: Boolean,
        val scopesHeader: String?
    ) : GitHubCheckResult()

    data class HttpError(
        val code: Int,
        val elapsedMs: Long,
        val message: String
    ) : GitHubCheckResult()

    data class NetworkError(
        val elapsedMs: Long,
        val message: String
    ) : GitHubCheckResult()
}

/**
 * Live diagnostic checker for GitHub REST & Projects v2 (GraphQL) APIs.
 * Supports unauthenticated rate-limit/repository checks as well as optional
 * Personal Access Token verification for GitHub Projects v2 access.
 */
internal object GitHubApiClient {
    private const val API_BASE = "https://api.github.com"
    private const val DEFAULT_REPO = "DragosDomini/Crossworlds"
    private const val USER_AGENT = "Crossworlds-Android"
    private const val TIMEOUT_MS = 10_000

    fun checkProjectsApi(token: String = "", repo: String = DEFAULT_REPO): GitHubCheckResult {
        val cleanToken = token.trim()
        val startMs = System.currentTimeMillis()
        return try {
            // 1. Check /rate_limit (works with or without token; verifies token validity if supplied)
            val rateResp = getJson("$API_BASE/rate_limit", cleanToken)
            val elapsedAfterRate = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            if (rateResp.code !in 200..299) {
                return GitHubCheckResult.HttpError(
                    code = rateResp.code,
                    elapsedMs = elapsedAfterRate,
                    message = httpHint(rateResp.code)
                )
            }
            val rateJson = JSONObject(rateResp.body)
            val core = rateJson.optJSONObject("resources")?.optJSONObject("core")
            val remaining = core?.optInt("remaining", -1) ?: -1
            val limit = core?.optInt("limit", -1) ?: -1
            val scopesHeader = rateResp.scopes

            // 2. Check repository endpoint
            val repoResp = getJson("$API_BASE/repos/$repo", cleanToken)
            val repoOk = repoResp.code in 200..299
            var defaultBranch: String? = null
            var openIssues: Int? = null
            if (repoOk) {
                val rJson = JSONObject(repoResp.body)
                defaultBranch = rJson.optString("default_branch").takeIf { it.isNotBlank() }
                openIssues = if (rJson.has("open_issues_count")) rJson.optInt("open_issues_count") else null
            }

            // 3. If a token is provided, verify GraphQL / Projects v2 readiness (read-only query)
            var viewerLogin: String? = null
            var projectsV2Ready = false
            if (cleanToken.isNotEmpty()) {
                val gqlPayload = JSONObject().put(
                    "query",
                    "query { viewer { login projectsV2(first: 1) { totalCount } } }"
                ).toString()
                val gqlResp = postJson("$API_BASE/graphql", cleanToken, gqlPayload)
                if (gqlResp.code in 200..299) {
                    val gqlJson = JSONObject(gqlResp.body)
                    val viewer = gqlJson.optJSONObject("data")?.optJSONObject("viewer")
                    viewerLogin = viewer?.optString("login")?.takeIf { it.isNotBlank() }
                    val hasErrors = gqlJson.optJSONArray("errors")?.let { it.length() > 0 } ?: false
                    projectsV2Ready = viewerLogin != null && (!hasErrors || viewer?.optJSONObject("projectsV2") != null)
                }
            }

            val totalElapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            GitHubCheckResult.Success(
                httpCode = rateResp.code,
                elapsedMs = totalElapsed,
                rateRemaining = remaining,
                rateLimit = limit,
                repoReachable = repoOk,
                repoFullName = repo,
                defaultBranch = defaultBranch,
                openIssuesCount = openIssues,
                authenticatedUser = viewerLogin,
                projectsV2Ready = projectsV2Ready,
                scopesHeader = scopesHeader
            )
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            GitHubCheckResult.NetworkError(
                elapsedMs = elapsed,
                message = e.message ?: "Unable to reach api.github.com"
            )
        }
    }

    private data class HttpReply(val code: Int, val body: String, val scopes: String?)

    private fun getJson(urlStr: String, token: String): HttpReply {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", USER_AGENT)
            if (token.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val scopes = conn.getHeaderField("X-OAuth-Scopes")?.takeIf { it.isNotBlank() }
            HttpReply(code, body, scopes)
        } finally {
            conn.disconnect()
        }
    }

    private fun postJson(urlStr: String, token: String, payload: String): HttpReply {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", USER_AGENT)
            if (token.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        return try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val scopes = conn.getHeaderField("X-OAuth-Scopes")?.takeIf { it.isNotBlank() }
            HttpReply(code, body, scopes)
        } finally {
            conn.disconnect()
        }
    }

    private fun httpHint(code: Int): String = when (code) {
        401 -> "Invalid or expired GitHub token"
        403 -> "Forbidden or rate limit exceeded"
        404 -> "Endpoint or repository not found"
        429 -> "Too many requests — retry shortly"
        in 500..599 -> "GitHub server error"
        else -> "Unexpected HTTP response"
    }
}
