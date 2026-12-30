package com.cyndyr.crossworlds.pcruntime

import android.content.Context
import com.cyndyr.crossworlds.data.SafeFileOps
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.locks.ReentrantLock

internal enum class PcCpuTranslator(val key: String, val label: String) {
    BOX64("box64", "Box64"),
    BOX86("box86", "Box86"),
    FEX("fex", "FEX");

    companion object {
        fun fromKey(key: String?): PcCpuTranslator =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: BOX64
    }
}

internal enum class PcGraphicsTranslator(val key: String, val label: String) {
    DXVK("dxvk", "DXVK (D3D9/10/11 → Vulkan)"),
    VKD3D_PROTON("vkd3d_proton", "VKD3D-Proton (D3D12 → Vulkan)"),
    WINED3D("wined3d", "WineD3D (Fallback)");

    companion object {
        fun fromKey(key: String?): PcGraphicsTranslator =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DXVK
    }
}

internal enum class PcGameSource(val key: String, val label: String) {
    STEAM_CONNECTED("steam_connected", "Steam-Connected"),
    AETERNUM_MANAGED("aeternum_managed", "Aeternum-Managed"),
    IMPORTED_PC("imported_pc", "Imported PC Folder");

    companion object {
        fun fromKey(key: String?): PcGameSource =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: IMPORTED_PC
    }
}

internal data class PcRuntimeProfile(
    val widthPx: Int = 1280,
    val heightPx: Int = 720,
    val targetFps: Int = 60,
    val cpuTranslator: PcCpuTranslator = PcCpuTranslator.BOX64,
    val graphicsTranslator: PcGraphicsTranslator = PcGraphicsTranslator.DXVK,
    val preferTurnipOnAdreno: Boolean = true,
    val launchArguments: String = "",
    val envOverrides: Map<String, String> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("widthPx", widthPx)
        put("heightPx", heightPx)
        put("targetFps", targetFps)
        put("cpuTranslator", cpuTranslator.key)
        put("graphicsTranslator", graphicsTranslator.key)
        put("preferTurnipOnAdreno", preferTurnipOnAdreno)
        put("launchArguments", launchArguments)
        put("envOverrides", JSONObject().apply {
            envOverrides.forEach { (k, v) -> put(k, v) }
        })
    }

    companion object {
        fun fromJson(obj: JSONObject?): PcRuntimeProfile {
            if (obj == null) return PcRuntimeProfile()
            val env = mutableMapOf<String, String>()
            obj.optJSONObject("envOverrides")?.let { e ->
                e.keys().forEach { k -> env[k] = e.optString(k, "") }
            }
            return PcRuntimeProfile(
                widthPx = obj.optInt("widthPx", 1280).coerceAtLeast(320),
                heightPx = obj.optInt("heightPx", 720).coerceAtLeast(240),
                targetFps = obj.optInt("targetFps", 60).coerceIn(15, 240),
                cpuTranslator = PcCpuTranslator.fromKey(obj.optString("cpuTranslator")),
                graphicsTranslator = PcGraphicsTranslator.fromKey(obj.optString("graphicsTranslator")),
                preferTurnipOnAdreno = obj.optBoolean("preferTurnipOnAdreno", true),
                launchArguments = obj.optString("launchArguments", ""),
                envOverrides = env
            )
        }
    }
}

internal data class GameContainerRecord(
    val containerId: String,
    val gameTitle: String,
    val source: PcGameSource,
    val steamAppId: Long? = null,
    val containerPath: String,
    val winePrefixPath: String,
    val executablePath: String? = null,
    val runtimeProfile: PcRuntimeProfile = PcRuntimeProfile(),
    val compatibilityStatus: GameCompatibilityStatus = GameCompatibilityStatus.UNTESTED,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

/**
 * Atomic, path-confined persistence for isolated per-game PC runtime containers and Wine prefixes.
 * Never modifies existing Aeternum native game saves, SharedPreferences, or backup archives.
 */
internal object PcGameContainerStore {
    private val containerIdRegex = Regex("""^ctr_[0-9a-f]{16}$""")
    private val storeLock = ReentrantLock()

    fun isValidContainerId(containerId: String): Boolean =
        containerIdRegex.matches(containerId)

    fun containerIdFor(key: String): String =
        "ctr_" + MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it) }

    private fun recordFile(context: Context, containerId: String): File? {
        if (!isValidContainerId(containerId)) return null
        val root = PcRuntimeDirectories.containersDir(context)
        val file = File(root, "$containerId.json")
        return if (PcComponentRegistry.isPathConfinedTo(file, root)) file else null
    }

    private fun expectedContainerDir(context: Context, containerId: String): File? {
        if (!isValidContainerId(containerId)) return null
        val root = PcRuntimeDirectories.containersDir(context)
        val dir = File(root, containerId)
        return if (PcComponentRegistry.isPathConfinedTo(dir, root)) dir else null
    }

    private fun expectedPrefixDir(context: Context, containerId: String): File? {
        if (!isValidContainerId(containerId)) return null
        val root = PcRuntimeDirectories.prefixesDir(context)
        val dir = File(root, containerId)
        return if (PcComponentRegistry.isPathConfinedTo(dir, root)) dir else null
    }

    fun createOrUpdate(
        context: Context,
        containerId: String,
        gameTitle: String,
        source: PcGameSource,
        steamAppId: Long? = null,
        executablePath: String? = null,
        profile: PcRuntimeProfile = PcRuntimeProfile(),
        compatibilityStatus: GameCompatibilityStatus = GameCompatibilityStatus.UNTESTED
    ): GameContainerRecord {
        require(isValidContainerId(containerId)) { "Invalid container identifier: $containerId" }
        storeLock.lock()
        try {
            check(PcRuntimeDirectories.ensureLayout(context)) { "Unable to initialize runtime directories." }
            val containerDir = expectedContainerDir(context, containerId)
                ?: throw SecurityException("Container directory escapes runtime root.")
            val prefixDir = expectedPrefixDir(context, containerId)
                ?: throw SecurityException("Wine prefix directory escapes runtime root.")
            if (!containerDir.exists() && !containerDir.mkdirs()) {
                throw IllegalStateException("Unable to create container directory.")
            }
            if (!prefixDir.exists() && !prefixDir.mkdirs()) {
                throw IllegalStateException("Unable to create Wine prefix directory.")
            }
            if (Files.isSymbolicLink(containerDir.toPath()) || Files.isSymbolicLink(prefixDir.toPath())) {
                throw SecurityException("Container or prefix directory must not be a symbolic link.")
            }
            val existing = loadLocked(context, containerId)
            val now = System.currentTimeMillis()
            val record = GameContainerRecord(
                containerId = containerId,
                gameTitle = gameTitle.trim(),
                source = source,
                steamAppId = steamAppId?.takeIf { it > 0L },
                containerPath = containerDir.canonicalPath,
                winePrefixPath = prefixDir.canonicalPath,
                executablePath = executablePath?.trim()?.takeIf { it.isNotEmpty() } ?: existing?.executablePath,
                runtimeProfile = profile,
                compatibilityStatus = compatibilityStatus,
                createdAtMs = existing?.createdAtMs ?: now,
                updatedAtMs = now
            )
            check(saveRecordLocked(context, record)) { "Unable to persist container record atomically." }
            return record
        } finally {
            storeLock.unlock()
        }
    }

    fun load(context: Context, containerId: String): GameContainerRecord? {
        storeLock.lock()
        try {
            return loadLocked(context, containerId)
        } finally {
            storeLock.unlock()
        }
    }

    private fun loadLocked(context: Context, containerId: String): GameContainerRecord? {
        val f = recordFile(context, containerId) ?: return null
        if (!f.exists() || Files.isSymbolicLink(f.toPath())) return null
        val expectedCtr = expectedContainerDir(context, containerId) ?: return null
        val expectedPrefix = expectedPrefixDir(context, containerId) ?: return null
        return runCatching {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val jsonId = obj.optString("containerId").trim()
            if (jsonId != containerId) return@runCatching null
            val rawCtrPath = obj.optString("containerPath").trim()
            val rawPrefixPath = obj.optString("winePrefixPath").trim()
            if (rawCtrPath.isBlank() || rawPrefixPath.isBlank()) return@runCatching null
            val ctrFile = File(rawCtrPath)
            val prefixFile = File(rawPrefixPath)
            if (Files.isSymbolicLink(ctrFile.toPath()) || Files.isSymbolicLink(prefixFile.toPath())) {
                return@runCatching null
            }
            val expectedCtrCanon = expectedCtr.canonicalPath
            val expectedPrefixCanon = expectedPrefix.canonicalPath
            if (ctrFile.canonicalPath != expectedCtrCanon || prefixFile.canonicalPath != expectedPrefixCanon) {
                return@runCatching null
            }
            val title = obj.optString("gameTitle").trim()
            if (title.isBlank()) return@runCatching null
            GameContainerRecord(
                containerId = jsonId,
                gameTitle = title,
                source = PcGameSource.fromKey(obj.optString("source")),
                steamAppId = if (obj.has("steamAppId") && !obj.isNull("steamAppId")) {
                    obj.optLong("steamAppId").takeIf { it > 0L }
                } else null,
                containerPath = expectedCtrCanon,
                winePrefixPath = expectedPrefixCanon,
                executablePath = obj.optString("executablePath").trim().takeIf { it.isNotEmpty() },
                runtimeProfile = PcRuntimeProfile.fromJson(obj.optJSONObject("runtimeProfile")),
                compatibilityStatus = GameCompatibilityStatus.entries.firstOrNull {
                    it.name == obj.optString("compatibilityStatus")
                } ?: GameCompatibilityStatus.UNTESTED,
                createdAtMs = obj.optLong("createdAtMs", 0L),
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
            )
        }.getOrNull()
    }

    fun listAll(context: Context): List<GameContainerRecord> {
        storeLock.lock()
        try {
            val dir = PcRuntimeDirectories.containersDir(context)
            if (!dir.exists() || Files.isSymbolicLink(dir.toPath())) return emptyList()
            return dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".json") && !Files.isSymbolicLink(it.toPath()) }
                ?.mapNotNull { loadLocked(context, it.name.removeSuffix(".json")) }
                ?.sortedByDescending { it.updatedAtMs }
                .orEmpty()
        } finally {
            storeLock.unlock()
        }
    }

    fun deleteContainer(context: Context, containerId: String): Boolean {
        storeLock.lock()
        try {
            val recFile = recordFile(context, containerId) ?: return false
            val ctrDir = expectedContainerDir(context, containerId) ?: return false
            val prefixDir = expectedPrefixDir(context, containerId) ?: return false
            val containersRoot = PcRuntimeDirectories.containersDir(context)
            val prefixesRoot = PcRuntimeDirectories.prefixesDir(context)
            val okRec = SafeFileOps.deleteRecursively(recFile, allowedRoot = containersRoot)
            val okCtr = SafeFileOps.deleteRecursively(ctrDir, allowedRoot = containersRoot)
            val okPrefix = SafeFileOps.deleteRecursively(prefixDir, allowedRoot = prefixesRoot)
            return okRec && okCtr && okPrefix
        } finally {
            storeLock.unlock()
        }
    }

    private fun saveRecordLocked(context: Context, record: GameContainerRecord): Boolean {
        val target = recordFile(context, record.containerId) ?: return false
        val obj = JSONObject().apply {
            put("containerId", record.containerId)
            put("gameTitle", record.gameTitle)
            put("source", record.source.key)
            if (record.steamAppId != null) put("steamAppId", record.steamAppId)
            put("containerPath", record.containerPath)
            put("winePrefixPath", record.winePrefixPath)
            put("executablePath", record.executablePath.orEmpty())
            put("runtimeProfile", record.runtimeProfile.toJson())
            put("compatibilityStatus", record.compatibilityStatus.name)
            put("createdAtMs", record.createdAtMs)
            put("updatedAtMs", record.updatedAtMs)
        }
        return PcComponentRegistry.writeAtomic(target, obj.toString(2))
    }
}
