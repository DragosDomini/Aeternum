package com.cyndyr.crossworlds.libretro

import android.content.Context
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Modular Libretro core manager:
 * - Discovers, registers, validates, and unregisters user-supplied .so cores
 * - Checks ELF header & architecture compatibility (arm64-v8a / armeabi-v7a / x86_64 / x86)
 * - Performs SHA-256 verification when a trusted manifest is present
 * - Never treats an unverified core as trusted simply because it loads
 * - Manages per-core options and global Libretro preferences
 */
internal class LibretroCoreManager(
    private val context: Context?,
    private val storage: LibretroStorage,
    private val supportedAbisProvider: () -> List<String> = { Build.SUPPORTED_ABIS.toList() }
) {
    constructor(context: Context) : this(context.applicationContext, LibretroStorage(context.applicationContext))

    private val prefs by lazy {
        context?.getSharedPreferences("aeternum_libretro_prefs", Context.MODE_PRIVATE)
    }

    fun loadAllRegisteredCoresRaw(): List<LibretroCoreInfo> {
        storage.ensureLayout()
        val file = storage.registryFile
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { LibretroCoreInfo.fromJson(it) }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun listInstalledCores(): List<LibretroCoreInfo> =
        loadAllRegisteredCoresRaw().filter { File(it.absolutePath).exists() }

    fun getCore(coreId: String): LibretroCoreInfo? =
        listInstalledCores().firstOrNull { it.id == coreId }

    fun findCompatibleCoresForExtension(extension: String): List<LibretroCoreInfo> {
        val clean = extension.lowercase().removePrefix(".")
        if (clean.isEmpty()) return emptyList()
        return listInstalledCores().filter { it.supportsExtension(clean) }
    }

    fun loadTrustedManifest(): List<LibretroTrustedManifestEntry> {
        val f = storage.manifestFile
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val sha = obj.optString("sha256").takeIf { it.length == 64 } ?: return@mapNotNull null
                val extArr = obj.optJSONArray("supportedExtensions") ?: JSONArray()
                val biosArr = obj.optJSONArray("requiredBiosFiles") ?: JSONArray()
                LibretroTrustedManifestEntry(
                    id = id,
                    displayName = obj.optString("displayName", id),
                    sha256 = sha.lowercase(),
                    version = obj.optString("version", ""),
                    abi = obj.optString("abi", "arm64-v8a"),
                    supportedExtensions = (0 until extArr.length()).mapNotNull { extArr.optString(it).takeIf(String::isNotBlank) },
                    requiredBiosFiles = (0 until biosArr.length()).mapNotNull { biosArr.optString(it).takeIf(String::isNotBlank) },
                    supportsNoGame = obj.optBoolean("supportsNoGame", false),
                    licenseName = obj.optString("licenseName", "Verify upstream license")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun installCoreFromUri(
        uri: Uri,
        fileNameHint: String? = null,
        displayNameOverride: String? = null,
        extensionsOverride: List<String> = emptyList(),
        requiredBiosOverride: List<String> = emptyList(),
        supportsNoGameOverride: Boolean = false
    ): LibretroResult<LibretroCoreInfo> {
        val ctx = context ?: return LibretroResult.Error("Android context unavailable for SAF import.")
        val rawName = fileNameHint?.takeIf { it.isNotBlank() } ?: "core_${System.currentTimeMillis()}.so"
        val tempFile = File(storage.cacheDir, "import_${System.currentTimeMillis()}.tmp")
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return LibretroResult.Error("Could not open selected core file.")
            val res = installCoreFromFile(
                sourceFile = tempFile,
                fileName = rawName,
                displayNameOverride = displayNameOverride,
                extensionsOverride = extensionsOverride,
                requiredBiosOverride = requiredBiosOverride,
                supportsNoGameOverride = supportsNoGameOverride
            )
            res
        } catch (e: Exception) {
            LibretroResult.Error("Failed to import core: ${e.message ?: "unknown error"}", e)
        } finally {
            tempFile.delete()
        }
    }

    fun installCoreFromFile(
        sourceFile: File,
        fileName: String = sourceFile.name,
        displayNameOverride: String? = null,
        extensionsOverride: List<String> = emptyList(),
        requiredBiosOverride: List<String> = emptyList(),
        supportsNoGameOverride: Boolean = false
    ): LibretroResult<LibretroCoreInfo> {
        storage.ensureLayout()
        if (!sourceFile.exists() || !sourceFile.isFile || sourceFile.length() < 64L) {
            return LibretroResult.Error("Core file is missing or too small to be a valid ELF shared library.")
        }
        val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\')
        if (!cleanName.lowercase().endsWith(".so")) {
            return LibretroResult.Error("Libretro cores on Android must be shared library (.so) files.")
        }

        val detectedAbi = detectElfAbi(sourceFile)
            ?: return LibretroResult.Error("Selected file is not a valid ELF shared library.")

        val deviceAbis = supportedAbisProvider()
        if (deviceAbis.isNotEmpty() && detectedAbi !in deviceAbis) {
            return LibretroResult.Error(
                "Core architecture '$detectedAbi' is incompatible with device ABIs (${deviceAbis.joinToString(", ")})."
            )
        }

        val sha256 = LibretroStorage.sha256Hex(sourceFile)
        val manifestMatch = loadTrustedManifest().firstOrNull {
            it.id.equals(cleanName.removeSuffix(".so"), ignoreCase = true) ||
                it.sha256.equals(sha256, ignoreCase = true)
        }

        val verificationStatus = when {
            manifestMatch != null && manifestMatch.sha256.equals(sha256, ignoreCase = true) ->
                LibretroVerificationStatus.VERIFIED
            manifestMatch != null ->
                return LibretroResult.Error(
                    "Core SHA-256 mismatch against trusted manifest for '${manifestMatch.displayName}'. Installation blocked."
                )
            else -> LibretroVerificationStatus.UNVERIFIED
        }

        val destFile = storage.resolveChildSafely(storage.coresDir, storage.sanitizeSegment(cleanName.removeSuffix(".so")) + ".so")
        sourceFile.copyTo(destFile, overwrite = true)
        destFile.setReadable(true, true)
        destFile.setExecutable(true, true)

        val coreId = destFile.nameWithoutExtension
        val info = LibretroCoreInfo(
            id = coreId,
            displayName = displayNameOverride?.takeIf { it.isNotBlank() }
                ?: manifestMatch?.displayName
                ?: coreId.replace("_libretro_android", "").replace('_', ' '),
            version = manifestMatch?.version.orEmpty(),
            soFileName = destFile.name,
            absolutePath = destFile.absolutePath,
            abi = detectedAbi,
            sha256 = sha256,
            supportedExtensions = (extensionsOverride.ifEmpty { manifestMatch?.supportedExtensions.orEmpty() })
                .map { it.lowercase().removePrefix(".") }
                .filter { it.isNotBlank() }
                .distinct(),
            supportsNoGame = supportsNoGameOverride || (manifestMatch?.supportsNoGame == true),
            needFullpath = false,
            requiredBiosFiles = requiredBiosOverride.ifEmpty { manifestMatch?.requiredBiosFiles.orEmpty() },
            verificationStatus = verificationStatus,
            licenseName = manifestMatch?.licenseName ?: "User-supplied (verify upstream license)"
        )

        val rawRegistry = loadAllRegisteredCoresRaw().toMutableList()
        val existingIdx = rawRegistry.indexOfFirst { it.id == info.id }
        val mergedInfo = if (existingIdx >= 0) {
            val prev = rawRegistry[existingIdx]
            info.copy(
                coreOptions = prev.coreOptions.ifEmpty { info.coreOptions },
                version = info.version.ifBlank { prev.version },
                supportedExtensions = info.supportedExtensions.ifEmpty { prev.supportedExtensions },
                requiredBiosFiles = info.requiredBiosFiles.ifEmpty { prev.requiredBiosFiles },
                supportsNoGame = info.supportsNoGame || prev.supportsNoGame
            )
        } else {
            info
        }
        if (existingIdx >= 0) rawRegistry[existingIdx] = mergedInfo else rawRegistry.add(mergedInfo)
        saveRegistry(rawRegistry)

        LibretroDiagnostics.log(
            "INFO",
            "Registered core '${info.displayName}' (${info.abi}, ${info.verificationStatus.label})",
            storage
        )
        return LibretroResult.Ok(info)
    }

    fun updateCoreMetadata(
        coreId: String,
        displayName: String? = null,
        version: String? = null,
        supportedExtensions: List<String>? = null,
        supportsNoGame: Boolean? = null,
        needFullpath: Boolean? = null,
        coreOptions: Map<String, String>? = null
    ): Boolean {
        val current = loadAllRegisteredCoresRaw().toMutableList()
        val idx = current.indexOfFirst { it.id == coreId }
        if (idx < 0) return false
        val existing = current[idx]
        current[idx] = existing.copy(
            displayName = displayName?.takeIf { it.isNotBlank() } ?: existing.displayName,
            version = version ?: existing.version,
            supportedExtensions = supportedExtensions ?: existing.supportedExtensions,
            supportsNoGame = supportsNoGame ?: existing.supportsNoGame,
            needFullpath = needFullpath ?: existing.needFullpath,
            coreOptions = coreOptions ?: existing.coreOptions
        )
        saveRegistry(current)
        return true
    }

    fun setCoreOption(coreId: String, key: String, value: String): Boolean {
        val core = loadAllRegisteredCoresRaw().firstOrNull { it.id == coreId } ?: return false
        val updated = core.coreOptions.toMutableMap().apply { put(key, value) }
        return updateCoreMetadata(coreId, coreOptions = updated)
    }

    fun removeCore(coreId: String): Boolean {
        val current = loadAllRegisteredCoresRaw().toMutableList()
        val removed = current.firstOrNull { it.id == coreId } ?: return false
        runCatching { File(removed.absolutePath).delete() }
        current.removeAll { it.id == coreId }
        saveRegistry(current)
        if (getGlobalConfig().defaultCoreId == coreId) {
            saveGlobalConfig(getGlobalConfig().copy(defaultCoreId = null))
        }
        LibretroDiagnostics.log("INFO", "Removed core '${removed.displayName}' (${removed.id})", storage)
        return true
    }

    fun getGlobalConfig(): LibretroGlobalConfig {
        val p = prefs ?: return LibretroGlobalConfig()
        return LibretroGlobalConfig(
            defaultCoreId = p.getString("default_core_id", null)?.takeIf { it.isNotBlank() },
            linearFiltering = p.getBoolean("linear_filtering", false),
            preserveAspectRatio = p.getBoolean("preserve_aspect_ratio", true),
            audioEnabled = p.getBoolean("audio_enabled", true),
            audioVolumePercent = p.getInt("audio_volume_percent", 100).coerceIn(0, 100),
            audioLatencyMs = p.getInt("audio_latency_ms", 64).coerceIn(32, 200),
            touchControlsEnabled = p.getBoolean("touch_controls_enabled", true),
            touchControlsOpacity = p.getFloat("touch_controls_opacity", 0.72f).coerceIn(0.2f, 1.0f),
            autoHideTouchOnGamepad = p.getBoolean("auto_hide_touch_gamepad", true),
            autoSaveRamOnExit = p.getBoolean("auto_sram_exit", true)
        )
    }

    fun saveGlobalConfig(config: LibretroGlobalConfig) {
        prefs?.edit()?.apply {
            if (config.defaultCoreId.isNullOrBlank()) remove("default_core_id")
            else putString("default_core_id", config.defaultCoreId)
            putBoolean("linear_filtering", config.linearFiltering)
            putBoolean("preserve_aspect_ratio", config.preserveAspectRatio)
            putBoolean("audio_enabled", config.audioEnabled)
            putInt("audio_volume_percent", config.audioVolumePercent.coerceIn(0, 100))
            putInt("audio_latency_ms", config.audioLatencyMs.coerceIn(32, 200))
            putBoolean("touch_controls_enabled", config.touchControlsEnabled)
            putFloat("touch_controls_opacity", config.touchControlsOpacity.coerceIn(0.2f, 1.0f))
            putBoolean("auto_hide_touch_gamepad", config.autoHideTouchOnGamepad)
            putBoolean("auto_sram_exit", config.autoSaveRamOnExit)
        }?.apply()
    }

    private fun saveRegistry(cores: List<LibretroCoreInfo>) {
        val arr = JSONArray()
        cores.forEach { arr.put(it.toJson()) }
        storage.writeAtomic(storage.registryFile, arr.toString(2).toByteArray(Charsets.UTF_8))
    }

    companion object {
        /**
         * Reads the ELF header e_machine field to identify Android ABI without executing untrusted code.
         */
        fun detectElfAbi(file: File): String? {
            return try {
                val header = ByteArray(20)
                val read = file.inputStream().use { it.read(header) }
                if (read < 20) return null
                detectElfAbi(header)
            } catch (_: Exception) {
                null
            }
        }

        fun detectElfAbi(header: ByteArray): String? {
            if (header.size < 20) return null
            if (header[0] != 0x7F.toByte() ||
                header[1] != 'E'.code.toByte() ||
                header[2] != 'L'.code.toByte() ||
                header[3] != 'F'.code.toByte()
            ) {
                return null
            }
            val dataOrder = if (header[5].toInt() == 2) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
            val machine = ByteBuffer.wrap(header, 18, 2).order(dataOrder).short.toInt() and 0xFFFF
            return when (machine) {
                0x00B7 -> "arm64-v8a"
                0x0028 -> "armeabi-v7a"
                0x003E -> "x86_64"
                0x0003 -> "x86"
                else -> null
            }
        }
    }
}
