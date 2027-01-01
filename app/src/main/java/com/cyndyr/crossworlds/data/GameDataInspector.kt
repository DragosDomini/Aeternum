package com.cyndyr.crossworlds.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal enum class GameEngine(val storageKey: String, val displayName: String) {
    GAMEMAKER("gamemaker", "GameMaker"),
    UNITY("unity", "Unity"),
    LIBRETRO("libretro", "Retro (Libretro)"),
    UNKNOWN("unknown", "Unknown");

    companion object {
        fun fromStorageKey(key: String?): GameEngine = when (key?.lowercase()) {
            "gamemaker" -> GAMEMAKER
            "unity" -> UNITY
            "libretro" -> LIBRETRO
            else -> UNKNOWN
        }
    }
}

internal enum class ValidationStatus {
    VALID_GAMEMAKER,
    VALID_UNITY,
    VALID_LIBRETRO,
    MISSING_DATA_FILE,
    INVALID_CONTAINER,
    UNREADABLE;

    val isVerified: Boolean
        get() = this == VALID_GAMEMAKER || this == VALID_UNITY || this == VALID_LIBRETRO
}

internal enum class DetectionConfidence(val label: String) {
    HIGH("High"),
    MEDIUM("Medium"),
    LOW("Low"),
    UNCERTAIN("Uncertain")
}

internal data class GameValidationInfo(
    val status: ValidationStatus,
    val engine: GameEngine = GameEngine.GAMEMAKER,
    val confidence: DetectionConfidence = DetectionConfidence.UNCERTAIN,
    val detectedTitle: String? = null,
    val developer: String? = null,
    val dataFileName: String? = null,
    val engineVersion: String? = null,
    val scriptingBackend: String? = null,
    val bytecodeVersion: Int? = null,
    val hasGen8: Boolean = false,
    val hasCode: Boolean = false,
    val hasTextures: Boolean = false,
    val hasStreamingAssets: Boolean = false,
    val audioGroupCount: Int = 0,
    val windowSize: String? = null,
    val missingDependencies: List<String> = emptyList(),
    val recommendedConfig: String? = null,
    val summary: String,
    val architecture: String? = null
)

/**
 * Pure-Kotlin SAF game folder inspector for GameMaker and Unity PC titles.
 * Reads only small binary headers and text metadata.
 */
internal object GameDataInspector {

    private val GM_DATA_CANDIDATES = setOf("data.win", "game.unx", "game.droid", "game.ios")
    private val GM_SUBDIR_HINTS = setOf("assets", "game", "data", "pc", "windows", "gamefiles")
    private val UNITY_ASSET_FILES = setOf(
        "globalgamemanagers",
        "globalgamemanagers.assets",
        "data.unity3d",
        "level0",
        "resources.assets",
        "maindata"
    )
    private val UNITY_AUXILIARY_EXES = setOf(
        "unitycrashhandler64.exe",
        "unitycrashhandler32.exe",
        "unins000.exe",
        "unins001.exe"
    )
    private val UNITY_VERSION_REGEX = Regex("""(?<!\d)((?:[45]|20\d{2}|6000)\.\d+\.\d+[a-z]\d+)\b""")
    private const val MAX_CHUNKS = 128

    internal data class PeBinaryInfo(
        val hasMz: Boolean,
        val hasPe: Boolean,
        val architecture: String?
    )

    data class DocChild(
        val id: String,
        val name: String,
        val lower: String,
        val isDir: Boolean
    ) {
        constructor(id: String, name: String, isDir: Boolean) : this(id, name, name.lowercase(), isDir)
    }

    fun getFolderDisplayName(context: Context, treeUriString: String): String? {
        return try {
            val treeUri = Uri.parse(treeUriString)
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            context.contentResolver.query(docUri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun inspectEntry(
        context: Context,
        treeUriString: String,
        engineHint: GameEngine = GameEngine.GAMEMAKER
    ): GameValidationInfo {
        return try {
            val treeUri = Uri.parse(treeUriString)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootChildren = listChildren(context, treeUri, rootDocId)
            val folderName = getFolderDisplayName(context, treeUriString)

            val subdirs by lazy {
                rootChildren
                    .filter { it.isDir && it.lower in GM_SUBDIR_HINTS }
                    .map { child -> listChildren(context, treeUri, child.id) }
            }

            fun checkGameMaker(): GameValidationInfo? {
                inspectGameMakerInDir(context, treeUri, rootChildren, folderName)?.let { return it }
                for (subChildren in subdirs) {
                    inspectGameMakerInDir(context, treeUri, subChildren, folderName)?.let { return it }
                }
                return null
            }

            fun checkUnity(): GameValidationInfo? {
                inspectUnityInDir(context, treeUri, rootChildren, folderName)?.let { return it }
                for (subChildren in subdirs) {
                    inspectUnityInDir(context, treeUri, subChildren, folderName)?.let { return it }
                }
                return null
            }

            if (engineHint == GameEngine.UNITY) {
                checkUnity()?.let { return it }
                checkGameMaker()?.let { return it }
            } else {
                checkGameMaker()?.let { return it }
                checkUnity()?.let { return it }
            }

            val fallbackEngine = if (engineHint == GameEngine.UNITY) GameEngine.UNITY else GameEngine.GAMEMAKER
            val missingSummary = if (fallbackEngine == GameEngine.UNITY) {
                "No Unity PC game files (*_Data / UnityPlayer.dll + .exe) found"
            } else {
                "No GameMaker (data.win / game.unx) or Unity (*_Data + .exe) files found"
            }
            GameValidationInfo(
                status = ValidationStatus.MISSING_DATA_FILE,
                engine = fallbackEngine,
                detectedTitle = folderName,
                summary = missingSummary
            )
        } catch (_: Exception) {
            GameValidationInfo(
                status = ValidationStatus.UNREADABLE,
                engine = if (engineHint == GameEngine.UNITY) GameEngine.UNITY else GameEngine.GAMEMAKER,
                summary = "Folder unreadable — try re-importing"
            )
        }
    }

    private fun inspectUnityInDir(
        context: Context,
        treeUri: Uri,
        children: List<DocChild>,
        folderName: String?
    ): GameValidationInfo? {
        val unityPlayerDll = children.firstOrNull { !it.isDir && it.lower == "unityplayer.dll" }
        val gameAssemblyDll = children.firstOrNull { !it.isDir && it.lower == "gameassembly.dll" }
        val monoRootDir = children.firstOrNull {
            it.isDir && (it.lower == "monobleedingedge" || it.lower == "mono")
        }
        val dataDirs = children.filter { it.isDir && it.lower.endsWith("_data") }

        val exeCandidates = children.filter {
            !it.isDir && it.lower.endsWith(".exe") && it.lower !in UNITY_AUXILIARY_EXES
        }

        // Inspect *_Data directory contents to confirm authentic Unity structure
        var matchedDataDir: DocChild? = null
        var dataChildren: List<DocChild> = emptyList()
        for (candidate in dataDirs) {
            val listed = listChildren(context, treeUri, candidate.id)
            val hasAssetFile = listed.any { !it.isDir && it.lower in UNITY_ASSET_FILES }
            val hasManagedOrIl2Cpp = listed.any {
                it.isDir && (it.lower == "managed" || it.lower == "il2cpp_data")
            }
            if (hasAssetFile || hasManagedOrIl2Cpp || unityPlayerDll != null) {
                matchedDataDir = candidate
                dataChildren = listed
                break
            }
        }
        if (matchedDataDir == null && dataDirs.size == 1 && unityPlayerDll != null) {
            matchedDataDir = dataDirs.first()
            dataChildren = listChildren(context, treeUri, matchedDataDir.id)
        }

        val hasUnityStructure = unityPlayerDll != null ||
            matchedDataDir != null ||
            (gameAssemblyDll != null && exeCandidates.isNotEmpty())
        if (!hasUnityStructure) return null

        val dataBaseName = matchedDataDir?.name?.dropLast(5) // strip "_Data"
        val primaryExe = if (!dataBaseName.isNullOrBlank()) {
            exeCandidates.firstOrNull {
                it.name.removeSuffix(".exe").removeSuffix(".EXE").equals(dataBaseName, ignoreCase = true)
            } ?: exeCandidates.firstOrNull()
        } else {
            exeCandidates.firstOrNull()
        }

        val hasStreamingAssets = dataChildren.any { it.isDir && it.lower == "streamingassets" }
        val hasIl2CppData = dataChildren.any { it.isDir && it.lower == "il2cpp_data" }
        val hasManagedDir = dataChildren.any { it.isDir && it.lower == "managed" }
        val scriptingBackend = when {
            gameAssemblyDll != null || hasIl2CppData -> "IL2CPP"
            monoRootDir != null || hasManagedDir -> "Mono"
            else -> null
        }

        val versionHeaderFile = dataChildren.firstOrNull {
            !it.isDir && it.lower in setOf("globalgamemanagers", "data.unity3d", "maindata")
        }
        val unityVersion = versionHeaderFile?.let { file ->
            runCatching {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, file.id)
                context.contentResolver.openInputStream(docUri)?.use { stream ->
                    extractUnityVersionFromHeader(readUpTo(stream, 256))
                }
            }.getOrNull()
        }

        val resolvedTitle = primaryExe?.name
            ?.substringBeforeLast('.')
            ?.takeUnless { it.equals("game", ignoreCase = true) || it.equals("app", ignoreCase = true) }
            ?: dataBaseName?.takeIf { it.isNotBlank() }
            ?: folderName

        if (primaryExe == null) {
            return GameValidationInfo(
                status = ValidationStatus.MISSING_DATA_FILE,
                engine = GameEngine.UNITY,
                confidence = DetectionConfidence.MEDIUM,
                detectedTitle = resolvedTitle,
                dataFileName = matchedDataDir?.name ?: unityPlayerDll?.name,
                engineVersion = unityVersion,
                scriptingBackend = scriptingBackend,
                hasStreamingAssets = hasStreamingAssets,
                missingDependencies = listOf("Primary game .exe missing"),
                summary = "Unity data found (${matchedDataDir?.name ?: "UnityPlayer.dll"}), but primary game .exe is missing"
            )
        }

        val exeUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, primaryExe.id)
        val exeBytes = context.contentResolver.openInputStream(exeUri)?.use { stream ->
            readUpTo(stream, 1024)
        } ?: return GameValidationInfo(
            status = ValidationStatus.UNREADABLE,
            engine = GameEngine.UNITY,
            detectedTitle = resolvedTitle,
            dataFileName = primaryExe.name,
            engineVersion = unityVersion,
            scriptingBackend = scriptingBackend,
            hasStreamingAssets = hasStreamingAssets,
            summary = "Could not open ${primaryExe.name}"
        )

        val peInfo = inspectPeHeader(exeBytes)
        if (!peInfo.hasMz) {
            return GameValidationInfo(
                status = ValidationStatus.INVALID_CONTAINER,
                engine = GameEngine.UNITY,
                detectedTitle = resolvedTitle,
                dataFileName = primaryExe.name,
                engineVersion = unityVersion,
                scriptingBackend = scriptingBackend,
                hasStreamingAssets = hasStreamingAssets,
                summary = "${primaryExe.name} is not a valid Windows PE executable"
            )
        }

        val dllArch = if (peInfo.architecture == null && unityPlayerDll != null) {
            runCatching {
                val dllUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, unityPlayerDll.id)
                context.contentResolver.openInputStream(dllUri)?.use { stream ->
                    inspectPeHeader(readUpTo(stream, 1024)).architecture
                }
            }.getOrNull()
        } else {
            null
        }
        val architecture = peInfo.architecture ?: dllArch ?: "x86_64"
        val translatorLabel = if (architecture == "x86") "Box86/WoW64" else "Box64"

        val missingDeps = buildList {
            if (matchedDataDir == null) add("*_Data folder missing")
            if (unityPlayerDll == null && gameAssemblyDll != null) add("UnityPlayer.dll missing")
        }

        val summaryParts = buildList {
            add(primaryExe.name)
            add(architecture)
            scriptingBackend?.let { add(it) }
            unityVersion?.let { add("Unity $it") }
            if (hasStreamingAssets) add("StreamingAssets")
        }

        val confidence = if (matchedDataDir != null && (unityPlayerDll != null || scriptingBackend != null)) {
            DetectionConfidence.HIGH
        } else {
            DetectionConfidence.MEDIUM
        }

        return GameValidationInfo(
            status = ValidationStatus.VALID_UNITY,
            engine = GameEngine.UNITY,
            confidence = confidence,
            detectedTitle = resolvedTitle,
            dataFileName = primaryExe.name,
            engineVersion = unityVersion,
            scriptingBackend = scriptingBackend,
            hasStreamingAssets = hasStreamingAssets,
            missingDependencies = missingDeps,
            recommendedConfig = buildString {
                append("PC Runtime · Wine + $translatorLabel + DXVK")
                if (!scriptingBackend.isNullOrBlank()) append(" · $scriptingBackend")
            },
            summary = summaryParts.joinToString(" · "),
            architecture = architecture
        )
    }

    internal fun inspectPeHeader(bytes: ByteArray): PeBinaryInfo {
        if (bytes.size < 2 || bytes[0] != 0x4D.toByte() || bytes[1] != 0x5A.toByte()) {
            return PeBinaryInfo(hasMz = false, hasPe = false, architecture = null)
        }
        if (bytes.size < 0x40) {
            return PeBinaryInfo(hasMz = true, hasPe = false, architecture = null)
        }
        val peOffset = readUInt32LE(bytes, 0x3C)
        if (peOffset < 0x40L || peOffset + 6L > bytes.size.toLong()) {
            return PeBinaryInfo(hasMz = true, hasPe = false, architecture = null)
        }
        val off = peOffset.toInt()
        val hasPe = bytes[off] == 'P'.code.toByte() &&
            bytes[off + 1] == 'E'.code.toByte() &&
            bytes[off + 2] == 0.toByte() &&
            bytes[off + 3] == 0.toByte()
        if (!hasPe) {
            return PeBinaryInfo(hasMz = true, hasPe = false, architecture = null)
        }
        val machine = (bytes[off + 4].toInt() and 0xFF) or ((bytes[off + 5].toInt() and 0xFF) shl 8)
        val arch = when (machine) {
            0x8664 -> "x86_64"
            0x014C -> "x86"
            0xAA64 -> "arm64"
            else -> null
        }
        return PeBinaryInfo(hasMz = true, hasPe = true, architecture = arch)
    }

    internal fun extractUnityVersionFromHeader(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        val ascii = buildString(bytes.size) {
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                append(if (c in 0x20..0x7E) c.toChar() else ' ')
            }
        }
        return UNITY_VERSION_REGEX.find(ascii)?.groupValues?.getOrNull(1)
    }

    private fun inspectGameMakerInDir(
        context: Context,
        treeUri: Uri,
        children: List<DocChild>,
        folderName: String?
    ): GameValidationInfo? {
        val dataChild = children.firstOrNull { !it.isDir && it.lower in GM_DATA_CANDIDATES }
            ?: return null
        val audioGroups = children.count {
            !it.isDir && it.lower.startsWith("audiogroup") && it.lower.endsWith(".dat")
        }
        val optionsTitle = children.firstOrNull { !it.isDir && it.lower == "options.ini" }
            ?.let { readGameMakerOptionsTitle(context, treeUri, it.id) }

        val targetUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, dataChild.id)
        val parsed = context.contentResolver.openInputStream(targetUri)?.use { stream ->
            parseGameMakerIffHeader(stream, dataChild.name, audioGroups)
        } ?: return GameValidationInfo(
            status = ValidationStatus.UNREADABLE,
            engine = GameEngine.GAMEMAKER,
            detectedTitle = optionsTitle ?: folderName,
            dataFileName = dataChild.name,
            audioGroupCount = audioGroups,
            summary = "Could not open ${dataChild.name}"
        )

        return parsed.copy(
            detectedTitle = optionsTitle ?: folderName
        )
    }

    private fun listChildren(context: Context, treeUri: Uri, parentDocId: String): List<DocChild> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val result = mutableListOf<DocChild>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

            while (cursor.moveToNext()) {
                if (idCol < 0 || nameCol < 0) continue
                val childId = cursor.getString(idCol) ?: continue
                val name = cursor.getString(nameCol) ?: continue
                val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                result.add(DocChild(childId, name, mime == DocumentsContract.Document.MIME_TYPE_DIR))
            }
        }
        return result
    }

    private fun readGameMakerOptionsTitle(context: Context, treeUri: Uri, docId: String): String? {
        return try {
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                readUpTo(stream, 4096)
            } ?: return null
            val lines = String(bytes, Charsets.UTF_8).lines()
            for (raw in lines) {
                val line = raw.trim()
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val key = line.substring(0, eq).trim().lowercase()
                if (key == "displayname" || key == "name" || key == "caption") {
                    val value = line.substring(eq + 1).trim().trim('"')
                    if (value.isNotEmpty() && !value.equals("GameMaker", ignoreCase = true)) {
                        return value
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun parseGameMakerIffHeader(
        stream: InputStream,
        fileName: String,
        audioGroups: Int
    ): GameValidationInfo {
        val header = readExact(stream, 8) ?: return GameValidationInfo(
            status = ValidationStatus.INVALID_CONTAINER,
            engine = GameEngine.GAMEMAKER,
            dataFileName = fileName,
            audioGroupCount = audioGroups,
            summary = "$fileName is too small"
        )

        val magic = String(header, 0, 4, Charsets.US_ASCII)
        if (magic != "FORM") {
            return GameValidationInfo(
                status = ValidationStatus.INVALID_CONTAINER,
                engine = GameEngine.GAMEMAKER,
                dataFileName = fileName,
                audioGroupCount = audioGroups,
                summary = "$fileName missing FORM header"
            )
        }

        val formLength = readUInt32LE(header, 4)
        var consumed = 0L
        var chunksSeen = 0
        var hasGen8 = false
        var hasCode = false
        var hasTextures = false
        var bytecodeVersion: Int? = null
        var windowSize: String? = null

        while (consumed + 8 <= formLength && chunksSeen < MAX_CHUNKS) {
            val chunkHeader = readExact(stream, 8) ?: break
            val tag = String(chunkHeader, 0, 4, Charsets.US_ASCII)
            val chunkLen = readUInt32LE(chunkHeader, 4)
            consumed += 8L
            chunksSeen++

            if (chunkLen < 0 || chunkLen > formLength) break

            when (tag) {
                "GEN8" -> {
                    hasGen8 = true
                    val readLen = minOf(chunkLen, 68L).toInt()
                    val gen8Bytes = readExact(stream, readLen)
                    if (gen8Bytes != null && gen8Bytes.size >= 2) {
                        bytecodeVersion = gen8Bytes[1].toInt() and 0xFF
                    }
                    if (gen8Bytes != null && gen8Bytes.size >= 68) {
                        val w = readUInt32LE(gen8Bytes, 60)
                        val h = readUInt32LE(gen8Bytes, 64)
                        if (w in 1..16384 && h in 1..16384) {
                            windowSize = "${w}×${h}"
                        }
                    }
                    val remaining = chunkLen - readLen
                    if (remaining > 0 && !skipExact(stream, remaining)) break
                }
                "CODE" -> {
                    hasCode = true
                    if (!skipExact(stream, chunkLen)) break
                }
                "TXTR" -> {
                    hasTextures = true
                    if (!skipExact(stream, chunkLen)) break
                }
                else -> {
                    if (!skipExact(stream, chunkLen)) break
                }
            }
            consumed += chunkLen
        }

        if (!hasGen8) {
            return GameValidationInfo(
                status = ValidationStatus.INVALID_CONTAINER,
                engine = GameEngine.GAMEMAKER,
                dataFileName = fileName,
                audioGroupCount = audioGroups,
                summary = "$fileName missing GEN8 chunk"
            )
        }

        val parts = buildList {
            add(fileName)
            bytecodeVersion?.let { add("BC v$it") }
            windowSize?.let { add(it) }
            if (audioGroups > 0) add("$audioGroups audio grp")
        }
        val gmMissing = buildList {
            if (!hasCode) add("CODE chunk missing")
            if (!hasTextures) add("TXTR chunk missing")
        }
        return GameValidationInfo(
            status = ValidationStatus.VALID_GAMEMAKER,
            engine = GameEngine.GAMEMAKER,
            confidence = if (hasGen8 && hasCode && hasTextures) DetectionConfidence.HIGH else DetectionConfidence.MEDIUM,
            dataFileName = fileName,
            bytecodeVersion = bytecodeVersion,
            hasGen8 = true,
            hasCode = hasCode,
            hasTextures = hasTextures,
            audioGroupCount = audioGroups,
            windowSize = windowSize,
            missingDependencies = gmMissing,
            recommendedConfig = "Butterscotch GLES3 · miniaudio streaming · Native resolution",
            summary = parts.joinToString(" · ")
        )
    }

    private fun readUpTo(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArray(maxBytes)
        var offset = 0
        while (offset < maxBytes) {
            val read = stream.read(out, offset, maxBytes - offset)
            if (read == -1) break
            offset += read
        }
        return if (offset == out.size) out else out.copyOf(offset)
    }

    private fun readExact(stream: InputStream, count: Int): ByteArray? {
        if (count <= 0) return ByteArray(0)
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = stream.read(out, offset, count - offset)
            if (read == -1) return null
            offset += read
        }
        return out
    }

    private fun skipExact(stream: InputStream, count: Long): Boolean {
        var remaining = count
        val scratch = ByteArray(4096)
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val read = stream.read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
                if (read == -1) return false
                remaining -= read
            }
        }
        return true
    }

    private fun readUInt32LE(bytes: ByteArray, offset: Int): Long {
        val value = ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
        return value.toLong() and 0xFFFF_FFFFL
    }
}
