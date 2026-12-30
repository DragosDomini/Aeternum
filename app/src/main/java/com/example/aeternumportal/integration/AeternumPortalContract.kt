package com.example.aeternumportal.integration

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.example.aeternumportal.data.SteamGame
import com.example.aeternumportal.data.SteamPortalRepository
import com.example.aeternumportal.data.SteamProfile
import com.example.aeternumportal.ui.ConsoleTab

/**
 * Integration contract for embedding Aeternum Portal directly inside DragosDomini/Aeternum
 * or launching it natively via Intent / deep link (`aeternum://portal`) using Aeternum's
 * existing Steam integration.
 */
object AeternumPortalContract {
    const val ACTION_OPEN_PORTAL = "com.aeternum.portal.ACTION_OPEN"
    const val SCHEME_AETERNUM = "aeternum"
    const val HOST_PORTAL = "portal"
    const val HOST_HOME = "home"

    const val EXTRA_INITIAL_TAB = "com.aeternum.portal.EXTRA_INITIAL_TAB"
    const val EXTRA_RETURN_URI = "com.aeternum.portal.EXTRA_RETURN_URI"
    const val EXTRA_RETURN_PACKAGE = "com.aeternum.portal.EXTRA_RETURN_PACKAGE"
    const val EXTRA_HOST_LABEL = "com.aeternum.portal.EXTRA_HOST_LABEL"

    // Steam session data passed directly from Aeternum's existing Steam integration
    const val EXTRA_STEAM_ID64 = "com.aeternum.portal.EXTRA_STEAM_ID64"
    const val EXTRA_PERSONA_NAME = "com.aeternum.portal.EXTRA_PERSONA_NAME"
    const val EXTRA_AVATAR_URL = "com.aeternum.portal.EXTRA_AVATAR_URL"
    const val EXTRA_STEAM_GAMES_JSON = "com.aeternum.portal.EXTRA_STEAM_GAMES_JSON"

    data class LaunchArgs(
        val initialTab: String = ConsoleTab.HOME.id,
        val returnUri: String? = null,
        val returnPackage: String? = null,
        val hostLabel: String = "Aeternum",
        val launchedFromHost: Boolean = false,
        val steamProfile: SteamProfile? = null,
        val hostSteamGames: List<SteamGame> = emptyList()
    )

    fun parseIntent(intent: Intent?, hasCallingActivity: Boolean): LaunchArgs {
        if (intent == null) {
            return LaunchArgs(launchedFromHost = hasCallingActivity)
        }
        val uri = intent.data
        val uriTab = uri?.getQueryParameter("tab")
        val uriReturn = uri?.getQueryParameter("return_uri")
        val uriPkg = uri?.getQueryParameter("return_package")
        val uriHost = uri?.getQueryParameter("host_label")

        val rawTab = intent.getStringExtra(EXTRA_INITIAL_TAB) ?: uriTab
        val validTab = ConsoleTab.entries.find { it.id.equals(rawTab, ignoreCase = true) }?.id
            ?: ConsoleTab.HOME.id

        val safeReturnUri = sanitizeReturnUri(intent.getStringExtra(EXTRA_RETURN_URI) ?: uriReturn)
        val returnPkg = (intent.getStringExtra(EXTRA_RETURN_PACKAGE) ?: uriPkg)?.takeIf { it.isNotBlank() }
        val hostLabel = (intent.getStringExtra(EXTRA_HOST_LABEL) ?: uriHost)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "Aeternum"

        val steamId = (intent.getStringExtra(EXTRA_STEAM_ID64) ?: uri?.getQueryParameter("steam_id64")).orEmpty().trim()
        val persona = (intent.getStringExtra(EXTRA_PERSONA_NAME) ?: uri?.getQueryParameter("persona_name")).orEmpty().trim()
        val avatarUrl = intent.getStringExtra(EXTRA_AVATAR_URL).orEmpty().trim()
        val steamProfile = if (steamId.isNotBlank() || persona.isNotBlank()) {
            SteamProfile(
                steamId64 = steamId,
                personaName = persona.ifBlank { steamId },
                avatarUrl = avatarUrl
            )
        } else {
            null
        }

        val hostGames = SteamPortalRepository.parseHostGamesJson(intent.getStringExtra(EXTRA_STEAM_GAMES_JSON))

        val isHostLaunch = hasCallingActivity ||
            intent.action == ACTION_OPEN_PORTAL ||
            (uri?.scheme == SCHEME_AETERNUM && uri.host == HOST_PORTAL) ||
            safeReturnUri != null ||
            returnPkg != null ||
            steamProfile != null ||
            hostGames.isNotEmpty()

        return LaunchArgs(
            initialTab = validTab,
            returnUri = safeReturnUri,
            returnPackage = returnPkg,
            hostLabel = hostLabel,
            launchedFromHost = isHostLaunch,
            steamProfile = steamProfile,
            hostSteamGames = hostGames
        )
    }

    fun sanitizeReturnUri(rawUri: String?): String? {
        if (rawUri.isNullOrBlank()) return null
        val parsed = runCatching { rawUri.toUri() }.getOrNull() ?: return null
        return if (parsed.scheme.equals(SCHEME_AETERNUM, ignoreCase = true)) {
            parsed.toString()
        } else {
            null
        }
    }

    fun createPortalIntent(
        initialTab: String = ConsoleTab.HOME.id,
        returnUri: String = "$SCHEME_AETERNUM://$HOST_HOME",
        returnPackage: String? = null,
        hostLabel: String = "Aeternum",
        steamId64: String? = null,
        personaName: String? = null,
        steamGamesJson: String? = null
    ): Intent {
        return Intent(ACTION_OPEN_PORTAL).apply {
            putExtra(EXTRA_INITIAL_TAB, initialTab)
            putExtra(EXTRA_RETURN_URI, returnUri)
            if (!returnPackage.isNullOrBlank()) putExtra(EXTRA_RETURN_PACKAGE, returnPackage)
            putExtra(EXTRA_HOST_LABEL, hostLabel)
            if (!steamId64.isNullOrBlank()) putExtra(EXTRA_STEAM_ID64, steamId64)
            if (!personaName.isNullOrBlank()) putExtra(EXTRA_PERSONA_NAME, personaName)
            if (!steamGamesJson.isNullOrBlank()) putExtra(EXTRA_STEAM_GAMES_JSON, steamGamesJson)
        }
    }

    fun canResolveAeternumHome(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, "$SCHEME_AETERNUM://$HOST_HOME".toUri())
        return intent.resolveActivity(context.packageManager) != null
    }
}
