package com.cyndyr.crossworlds.portal3d

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import com.cyndyr.crossworlds.runtime.CrossworldsBackendManager
import com.cyndyr.crossworlds.runtime.DeviceGraphicsCapabilities
import com.cyndyr.crossworlds.ui.PortalSection
import org.json.JSONArray
import org.json.JSONObject

/**
 * Isolated Kotlin <-> WebGL 3D Portal bridge contract.
 *
 * Strictly allow-lists actions and omits filesystem paths, SAF tree URIs, and
 * credentials so the WebView layer can never access unrestricted native state.
 */
internal enum class Portal3dActionType {
    SELECT_SECTION,
    FOCUS_GAME,
    LAUNCH_GAME,
    INSPECT_GAME,
    TOGGLE_FAVORITE,
    OPEN_CONTROL_CENTER,
    EXIT_PORTAL
}

internal data class Portal3dCommand(
    val type: Portal3dActionType,
    val section: PortalSection? = null,
    val gameId: String? = null
)

internal data class Portal3dGameDto(
    val id: String,
    val title: String,
    val engineLabel: String,
    val statusLabel: String,
    val playtimeLabel: String,
    val isFavorite: Boolean,
    val accentHex: String
)

internal data class Portal3dStateSnapshot(
    val isDemoData: Boolean,
    val activeSection: PortalSection,
    val selectedGameId: String,
    val games: List<Portal3dGameDto>,
    val collectionsCount: Int,
    val favoritesCount: Int,
    val backendSummaries: List<Pair<String, String>>,
    val glesLabel: String,
    val ramUsedPercent: Int,
    val ramSummary: String,
    val cpuCores: Int,
    val animationMode: String
)

internal object Portal3dBridge {

    const val MAX_ACTION_BYTES = 4096
    const val JS_INTERFACE_NAME = "AeternumHost"
    const val ALLOWED_ORIGIN_HOST = "aeternum.local"
    const val ALLOWED_BASE_URL = "https://aeternum.local/"

    private val SAFE_ID_REGEX = Regex("""^[A-Za-z0-9_-]{1,64}$""")

    fun parseCommand(rawJson: String?): Portal3dCommand? {
        if (rawJson.isNullOrBlank() || rawJson.toByteArray(Charsets.UTF_8).size > MAX_ACTION_BYTES) {
            return null
        }
        return try {
            val obj = JSONObject(rawJson)
            val actionRaw = obj.optString("type", "").trim().uppercase()
            val action = Portal3dActionType.entries.firstOrNull { it.name == actionRaw } ?: return null
            val section = if (action == Portal3dActionType.SELECT_SECTION) {
                val secRaw = obj.optString("section", "").trim().uppercase()
                PortalSection.entries.firstOrNull { it.name == secRaw } ?: return null
            } else {
                null
            }
            val gameId = if (
                action == Portal3dActionType.FOCUS_GAME ||
                action == Portal3dActionType.LAUNCH_GAME ||
                action == Portal3dActionType.INSPECT_GAME ||
                action == Portal3dActionType.TOGGLE_FAVORITE
            ) {
                val id = obj.optString("gameId", "").trim()
                if (!SAFE_ID_REGEX.matches(id)) return null
                id
            } else {
                null
            }
            Portal3dCommand(type = action, section = section, gameId = gameId)
        } catch (_: Exception) {
            null
        }
    }

    fun encodeState(snapshot: Portal3dStateSnapshot): String {
        val gamesArray = JSONArray()
        snapshot.games.forEach { g ->
            gamesArray.put(
                JSONObject().apply {
                    put("id", g.id)
                    put("title", g.title)
                    put("engine", g.engineLabel)
                    put("status", g.statusLabel)
                    put("playtime", g.playtimeLabel)
                    put("favorite", g.isFavorite)
                    put("accent", g.accentHex)
                }
            )
        }
        val backendsArray = JSONArray()
        snapshot.backendSummaries.forEach { (name, status) ->
            backendsArray.put(
                JSONObject().apply {
                    put("name", name)
                    put("status", status)
                }
            )
        }
        val sectionsArray = JSONArray()
        PortalSection.entries.forEach { sec ->
            sectionsArray.put(
                JSONObject().apply {
                    put("id", sec.name)
                    put("label", sec.label)
                    put("glyph", sec.iconGlyph)
                }
            )
        }
        return JSONObject().apply {
            put("isDemoData", snapshot.isDemoData)
            put("activeSection", snapshot.activeSection.name)
            put("selectedGameId", snapshot.selectedGameId)
            put("sections", sectionsArray)
            put("games", gamesArray)
            put("collectionsCount", snapshot.collectionsCount)
            put("favoritesCount", snapshot.favoritesCount)
            put("backends", backendsArray)
            put("telemetry", JSONObject().apply {
                put("gles", snapshot.glesLabel)
                put("ramUsedPercent", snapshot.ramUsedPercent.coerceIn(0, 100))
                put("ramSummary", snapshot.ramSummary)
                put("cpuCores", snapshot.cpuCores)
            })
            put("animationMode", snapshot.animationMode)
        }.toString()
    }

    /**
     * Clearly separated demonstration catalog for evaluating the isolated 3D
     * command lounge without modifying or duplicating live user library data.
     */
    fun buildDemoSnapshot(context: Context): Portal3dStateSnapshot {
        val caps = DeviceGraphicsCapabilities.probe(context)
        val totalRam = caps.totalRamMb.coerceAtLeast(1L)
        val usedRam = (totalRam - caps.availableRamMb).coerceAtLeast(0L)
        val usedPct = ((usedRam * 100L) / totalRam).toInt().coerceIn(0, 100)
        val backendSummaries = CrossworldsBackendManager.snapshotAll(context).map { snap ->
            snap.id.shortName to snap.availability.label
        }
        val demoGames = listOf(
            Portal3dGameDto(
                id = "demo_1",
                title = "DELTARUNE",
                engineLabel = "GameMaker",
                statusLabel = "Prototype Demo",
                playtimeLabel = "Demo Slot",
                isFavorite = true,
                accentHex = "#E6B84D"
            ),
            Portal3dGameDto(
                id = "demo_2",
                title = "Undertale",
                engineLabel = "GameMaker",
                statusLabel = "Prototype Demo",
                playtimeLabel = "Demo Slot",
                isFavorite = true,
                accentHex = "#A8B3C7"
            ),
            Portal3dGameDto(
                id = "demo_3",
                title = "Vault Sample",
                engineLabel = "GameMaker",
                statusLabel = "Inspect Only",
                playtimeLabel = "Demo Slot",
                isFavorite = false,
                accentHex = "#7A89A6"
            )
        )
        return Portal3dStateSnapshot(
            isDemoData = true,
            activeSection = PortalSection.HOME,
            selectedGameId = demoGames.first().id,
            games = demoGames,
            collectionsCount = 1,
            favoritesCount = demoGames.count { it.isFavorite },
            backendSummaries = backendSummaries,
            glesLabel = caps.glesLabel,
            ramUsedPercent = usedPct,
            ramSummary = "${caps.availableRamMb} MB free / ${caps.totalRamMb} MB",
            cpuCores = caps.cpuCores,
            animationMode = "FULL"
        )
    }

    class JsInterface(
        private val stateProvider: () -> String,
        private val onCommand: (Portal3dCommand) -> Unit
    ) {
        private val mainHandler = Handler(Looper.getMainLooper())

        @JavascriptInterface
        fun getInitialStateJson(): String = stateProvider()

        @JavascriptInterface
        fun onUserAction(actionJson: String?) {
            val cmd = parseCommand(actionJson) ?: return
            mainHandler.post { onCommand(cmd) }
        }
    }
}
