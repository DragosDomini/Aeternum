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
    WINDOWS_EXE("exe", "Windows EXE"),
    UNKNOWN("unknown", "Unknown");

    companion object {
        fun fromStorageKey(key: String?): GameEngine = when (key?.lowercase()) {
            "gamemaker" -> GAMEMAKER
            "unity" -> UNITY
            "exe", "windows_exe" -> WINDOWS_EXE
            else -> UNKNOWN
        }
    }
}

internal enum class ValidationStatus {
    VALID_GAMEMAKER,
    VALID_UNITY,
    VALID_WINDOWS_EXE,
    MISSING_DATA_FILE,
    INVALID_CONTAINER,
    UNREADABLE;

    val isVerified: Boolean
        get() = this == VALID_GAMEMAKER || this == VALID_UNITY || this == VALID_WINDOWS_EXE
}

internal enum class DetectionConfidence(val label: String) {
    HIGH("High"),
    MEDIUM("Medium"),
    LOW("Low"),
    UNCERTAIN("Uncertain")
}

internal data class GameValidationInfo(
    val status: ValidationStatus,
    val engine: GameEngine = GameEngine.UNKNOWN,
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
    val exeFileName: String? = null,
    val peFormat: String? = null,
    val peArchitecture: String? = null,
    val peSubsystem: String? = null,
    val peIsDotNet: Boolean = false,
    val peSectionCount: Int? = null,
    val exeSizeBytes: Long? = null,
    val exeEngineHint: String? = null,
    val missingDependencies: List<String> = emptyList(),
    val recommendedConfig: String? = null,
    val summary: String
)

/**
 * Pure-Kotlin SAF game folder inspector for both GameMaker and Unity titles.
 * Reads only small binary headers and text metadata (never loads full archives
 * or executes external code).
 */
internal object GameDataInspector {

    private val GM_DATA_CANDIDATES = setOf("data.win", "game.unx", "game.droid", "game.ios")
    private val GM_SUBDIR_HINTS = setOf("assets", "resources", "content", "game")
    private val UNITY_VERSION_REGEX = Regex("""\b(?:[45]|20[12]\d|6000)\.\d+\.\d+[abfp]\d+\b""")
    private const val MAX_CHUNKS = 128

    private data class DocChild(
        val id: String,
        val name: String,
        val isDir: Boolean
    ) {
        val lower: String get() = name.lowercase()
    }

    /**
     * Reads the human-readable folder name of a SAF tree URI, used for auto-naming
     * imported games when the user picks "Any GameMaker game" or "Unity game".
     */
    fun getFolderDisplayName(context: Context, treeUriString: String): String? {
        return try {
            val treeUri = Uri.parse(treeUriString)
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            context.contentResolver.query(docUri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.trim()?.takeIf { it.isNotEmpty() } else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private val SKIP_EXE_PREFIXES = listOf("unins", "unitycrashhandler", "vc_redist", "vcredist", "dxsetup", "crashpad")

    /**
     * Dispatches inspection cleanly for both SAF tree folders and standalone .exe document URIs.
     */
    fun inspectEntry(context: Context, uriString: String, engineHint: GameEngine = GameEngine.UNKNOWN): GameValidationInfo {
        val uri = Uri.parse(uriString)
        val isTree = try {
            DocumentsContract.isTreeUri(uri)
        } catch (_: Exception) {
            false
        }
        return if (!isTree || engineHint == GameEngine.WINDOWS_EXE && !isTree) {
            inspectSingleExecutable(context, uriString)
        } else {
            inspectFolder(context, uriString)
        }
    }

    fun inspectSingleExecutable(context: Context, fileUriString: String): GameValidationInfo {
        return try {
            val uri = Uri.parse(fileUriString)
            var fileName: String? = null
            var fileSize: Long? = null
            context.contentResolver.query(
                uri,
                arrayOf(
                    android.provider.OpenableColumns.DISPLAY_NAME,
                    android.provider.OpenableColumns.SIZE
                ),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    fileName = cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }
                    if (!cursor.isNull(1)) fileSize = cursor.getLong(1)
                }
            }

            val pe = context.contentResolver.openInputStream(uri)?.use { stream ->
                PeExecutableInspector.parse(stream)
            } ?: return GameValidationInfo(
                status = ValidationStatus.UNREADABLE,
                engine = GameEngine.WINDOWS_EXE,
                detectedTitle = fileName?.removeSuffix(".exe")?.removeSuffix(".EXE"),
                exeFileName = fileName,
                exeSizeBytes = fileSize,
                summary = "Could not open executable"
            )

            if (!pe.isValidPe) {
                return GameValidationInfo(
                    status = ValidationStatus.INVALID_CONTAINER,
                    engine = GameEngine.WINDOWS_EXE,
                    detectedTitle = fileName?.removeSuffix(".exe")?.removeSuffix(".EXE"),
                    exeFileName = fileName,
                    exeSizeBytes = fileSize,
                    summary = pe.error ?: "Not a valid Windows PE executable"
                )
            }

            val displayTitle = fileName
                ?.replace(Regex("\\.exe$", RegexOption.IGNORE_CASE), "")
                ?.takeIf { it.isNotBlank() }

            GameValidationInfo(
                status = ValidationStatus.VALID_WINDOWS_EXE,
                engine = GameEngine.WINDOWS_EXE,
                confidence = DetectionConfidence.HIGH,
                detectedTitle = displayTitle,
                dataFileName = fileName,
                exeFileName = fileName,
                peFormat = pe.formatLabel,
                peArchitecture = pe.architectureLabel,
                peSubsystem = pe.subsystemLabel,
                peIsDotNet = pe.isDotNet,
                peSectionCount = pe.sectionCount,
                exeSizeBytes = fileSize,
                missingDependencies = listOf("Windows compatibility runtime (Wine/Box64) not bundled"),
                recommendedConfig = "Inspection only — keep companion data folder together for future runtime support",
                summary = pe.summaryParts().joinToString(" · ").ifEmpty { "Windows PE Executable" }
            )
        } catch (_: Exception) {
            GameValidationInfo(
                status = ValidationStatus.UNREADABLE,
                engine = GameEngine.WINDOWS_EXE,
                summary = "Executable unreadable — try re-importing"
            )
        }
    }

    fun inspectFolder(context: Context, treeUriString: String): GameValidationInfo {
        return try {
            val treeUri = Uri.parse(treeUriString)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootChildren = listChildren(context, treeUri, rootDocId)
            val folderName = getFolderDisplayName(context, treeUriString)

            // 1. Check for GameMaker at root (prioritized so GameMaker .exe wrappers launch in Butterscotch)
            inspectGameMakerInDir(context, treeUri, rootChildren, folderName)?.let { return it }

            // 2. Check for Unity at root (looks for *_Data/, UnityPlayer.*, GameAssembly.dll, data.unity3d)
            inspectUnityInDir(context, treeUri, rootChildren, folderName)?.let { return it }

            // 3. Check 1-level subfolders for GameMaker (e.g. assets/data.win, game/game.unx)
            for (child in rootChildren.filter { it.isDir && it.lower in GM_SUBDIR_HINTS }) {
                val subChildren = listChildren(context, treeUri, child.id)
                inspectGameMakerInDir(context, treeUri, subChildren, folderName)?.let { return it }
            }

            // 4. Check 1-level subfolders for Unity (user picked parent folder wrapping a build, or macOS *.app bundle)
            for (child in rootChildren.filter { it.isDir && !it.lower.endsWith("_data") }) {
                val subChildren = listChildren(context, treeUri, child.id)
                inspectUnityInDir(context, treeUri, subChildren, child.name)?.let { return it }
                if (child.lower.endsWith(".app")) {
                    val contents = subChildren.firstOrNull { it.isDir && it.lower == "contents" }
                    val resources = contents?.let { listChildren(context, treeUri, it.id).firstOrNull { c -> c.isDir && c.lower == "resources" } }
                    val resChildren = resources?.let { listChildren(context, treeUri, it.id) }.orEmpty()
                    if (resChildren.isNotEmpty()) {
                        inspectUnityInDir(context, treeUri, resChildren, child.name.removeSuffix(".app"))?.let { return it }
                    }
                }
            }

            // 5. Fallback: inspect standalone Windows .exe inside the folder
            inspectWindowsExeInDir(context, treeUri, rootChildren, folderName)?.let { return it }

            GameValidationInfo(
                status = ValidationStatus.MISSING_DATA_FILE,
                engine = GameEngine.UNKNOWN,
                detectedTitle = folderName,
                summary = "No GameMaker (data.win), Unity (*_Data), or Windows (.exe) files found"
            )
        } catch (_: Exception) {
            GameValidationInfo(
                status = ValidationStatus.UNREADABLE,
                engine = GameEngine.UNKNOWN,
                summary = "Folder unreadable — try re-importing"
            )
        }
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

    private fun inspectUnityInDir(
        context: Context,
        treeUri: Uri,
        children: List<DocChild>,
        folderName: String?
    ): GameValidationInfo? {
        val hasUnityPlayer = children.any {
            !it.isDir && (it.lower == "unityplayer.dll" || it.lower == "unityplayer.so" || it.lower == "unityplayer.dylib")
        }
        val hasGameAssembly = children.any {
            !it.isDir && (it.lower == "gameassembly.dll" || it.lower == "gameassembly.so" || it.lower == "gameassembly.dylib")
        }
        val dataDir = children.firstOrNull {
            it.isDir && (it.lower.endsWith("_data") || it.lower == "data")
        }
        val rootBundle = children.firstOrNull { !it.isDir && it.lower == "data.unity3d" }

        // Require at least one strong Unity signature
        if (dataDir == null && !hasUnityPlayer && !hasGameAssembly && rootBundle == null) {
            return null
        }

        val dataChildren = dataDir?.let { listChildren(context, treeUri, it.id) }.orEmpty()
        val hasDataFiles = dataChildren.any {
            !it.isDir && (it.lower == "globalgamemanagers" || it.lower == "maindata" ||
                it.lower == "data.unity3d" || it.lower == "sharedassets0.assets" ||
                it.lower == "level0" || it.lower == "boot.config" ||
                it.lower == "unity default resources")
        }
        val looksLikeUnityData = dataDir?.lower?.endsWith("_data") == true || hasDataFiles || hasUnityPlayer || hasGameAssembly || rootBundle != null
        if (!looksLikeUnityData) return null

        val appInfoChild = dataChildren.firstOrNull { !it.isDir && it.lower == "app.info" }
        val (company, productName) = if (appInfoChild != null) {
            readUnityAppInfo(context, treeUri, appInfoChild.id)
        } else {
            null to null
        }

        val inferredTitle = productName
            ?: dataDir?.name?.takeIf { it.endsWith("_Data", ignoreCase = true) }?.dropLast(5)?.trim()?.takeIf { it.isNotEmpty() }
            ?: folderName

        val hasIl2cppDir = dataChildren.any { it.isDir && it.lower == "il2cpp_data" }
        val managedDir = dataChildren.firstOrNull { it.isDir && it.lower == "managed" }
        val hasManagedAssemblies = if (managedDir != null) {
            val managedChildren = listChildren(context, treeUri, managedDir.id)
            managedChildren.any { !it.isDir && it.lower.endsWith(".dll") }
        } else {
            false
        }
        val hasMonoBleedingEdge = children.any { it.isDir && it.lower.startsWith("monobleedingedge") }
        val hasStreamingAssets = dataChildren.any { it.isDir && it.lower == "streamingassets" }

        val backend = when {
            hasGameAssembly || hasIl2cppDir -> "IL2CPP"
            hasManagedAssemblies || hasMonoBleedingEdge -> "Mono"
            else -> null
        }

        // Optional companion Windows executable header inspection
        val primaryExe = pickPrimaryExe(children)
        val peInfo = primaryExe?.let { exe ->
            val exeUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, exe.id)
            context.contentResolver.openInputStream(exeUri)?.use { PeExecutableInspector.parse(it) }
        }?.takeIf { it.isValidPe }

        // Read Unity engine version from globalgamemanagers, mainData, data.unity3d, or sharedassets0.assets
        val versionCandidate = dataChildren.firstOrNull { !it.isDir && it.lower == "globalgamemanagers" }
            ?: dataChildren.firstOrNull { !it.isDir && it.lower == "maindata" }
            ?: dataChildren.firstOrNull { !it.isDir && it.lower == "data.unity3d" }
            ?: rootBundle
            ?: dataChildren.firstOrNull { !it.isDir && it.lower == "sharedassets0.assets" }
            ?: dataChildren.firstOrNull { !it.isDir && it.lower == "level0" }

        val unityVersion = versionCandidate?.let { readUnityVersionString(context, treeUri, it.id) }
        val primaryDataLabel = dataDir?.name ?: rootBundle?.name ?: versionCandidate?.name

        if (versionCandidate == null && !hasUnityPlayer && !hasGameAssembly) {
            return GameValidationInfo(
                status = ValidationStatus.MISSING_DATA_FILE,
                engine = GameEngine.UNITY,
                detectedTitle = inferredTitle,
                developer = company,
                summary = "Unity folder missing globalgamemanagers or data.unity3d"
            )
        }

        val bootConfigChild = dataChildren.firstOrNull { !it.isDir && it.lower == "boot.config" }
        val bootConfigHint = bootConfigChild?.let { readUnityBootConfigSummary(context, treeUri, it.id) }
        val hasPluginsDir = dataChildren.any { it.isDir && it.lower == "plugins" }

        val parts = buildList {
            add("Unity")
            unityVersion?.let { add(it) }
            backend?.let { add(it) }
            peInfo?.architectureLabel?.let { add(it) }
            if (hasStreamingAssets) add("StreamingAssets")
            if (hasPluginsDir) add("Plugins")
            bootConfigHint?.let { add(it) }
        }

        val missingUnity = buildList {
            if (versionCandidate == null) add("globalgamemanagers / data.unity3d")
            if (!hasUnityPlayer && !hasGameAssembly && backend == null) add("Mono or IL2CPP scripting metadata")
            add("PC Unity execution runtime not bundled")
        }
        val unityConfidence = when {
            versionCandidate != null && (hasUnityPlayer || hasGameAssembly || backend != null) -> DetectionConfidence.HIGH
            versionCandidate != null || dataDir?.lower?.endsWith("_data") == true -> DetectionConfidence.MEDIUM
            else -> DetectionConfidence.LOW
        }
        return GameValidationInfo(
            status = ValidationStatus.VALID_UNITY,
            engine = GameEngine.UNITY,
            confidence = unityConfidence,
            detectedTitle = inferredTitle,
            developer = company,
            dataFileName = primaryDataLabel,
            engineVersion = unityVersion,
            scriptingBackend = backend,
            hasStreamingAssets = hasStreamingAssets,
            exeFileName = primaryExe?.name,
            peFormat = peInfo?.formatLabel,
            peArchitecture = peInfo?.architectureLabel,
            peSubsystem = peInfo?.subsystemLabel,
            peIsDotNet = peInfo?.isDotNet ?: false,
            peSectionCount = peInfo?.sectionCount,
            missingDependencies = missingUnity,
            recommendedConfig = "Unity ${unityVersion ?: "PC"} · ${backend ?: "Unknown backend"} · Inspector mode only",
            summary = parts.joinToString(" · ")
        )
    }

    private fun pickPrimaryExe(children: List<DocChild>): DocChild? {
        val candidates = children.filter { child ->
            !child.isDir &&
                child.lower.endsWith(".exe") &&
                SKIP_EXE_PREFIXES.none { prefix -> child.lower.startsWith(prefix) }
        }
        return candidates.firstOrNull()
    }

    private fun inspectWindowsExeInDir(
        context: Context,
        treeUri: Uri,
        children: List<DocChild>,
        folderName: String?
    ): GameValidationInfo? {
        val exe = pickPrimaryExe(children) ?: return null
        val exeUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, exe.id)
        val pe = context.contentResolver.openInputStream(exeUri)?.use { stream ->
            PeExecutableInspector.parse(stream)
        } ?: return null
        if (!pe.isValidPe) return null

        val engineHint = when {
            children.any { it.isDir && it.lower == "www" } || children.any { !it.isDir && it.lower == "nw.exe" } -> "RPG Maker (NW.js)"
            children.any { !it.isDir && it.lower.endsWith(".pck") } -> "Godot"
            children.any { it.isDir && it.lower == "renpy" } -> "Ren'Py"
            children.any { it.isDir && it.lower == "engine" } -> "Unreal Engine"
            else -> null
        }

        val parts = buildList {
            engineHint?.let { add(it) }
            addAll(pe.summaryParts())
        }

        return GameValidationInfo(
            status = ValidationStatus.VALID_WINDOWS_EXE,
            engine = GameEngine.WINDOWS_EXE,
            confidence = if (engineHint != null) DetectionConfidence.MEDIUM else DetectionConfidence.HIGH,
            detectedTitle = folderName ?: exe.name.replace(Regex("\\.exe$", RegexOption.IGNORE_CASE), ""),
            dataFileName = exe.name,
            exeFileName = exe.name,
            peFormat = pe.formatLabel,
            peArchitecture = pe.architectureLabel,
            peSubsystem = pe.subsystemLabel,
            peIsDotNet = pe.isDotNet,
            peSectionCount = pe.sectionCount,
            exeEngineHint = engineHint,
            missingDependencies = listOf("Windows compatibility runtime (Wine/Box64) not bundled"),
            recommendedConfig = engineHint?.let { "Detected $it package · Inspection only" } ?: "Windows PE binary · Inspection only",
            summary = parts.joinToString(" · ").ifEmpty { "Windows PE Executable" }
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

    private fun readUnityAppInfo(context: Context, treeUri: Uri, docId: String): Pair<String?, String?> {
        return try {
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                readUpTo(stream, 512)
            } ?: return null to null
            val lines = String(bytes, Charsets.UTF_8)
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val company = lines.getOrNull(0)
            val product = lines.getOrNull(1)
            company to product
        } catch (_: Exception) {
            null to null
        }
    }

    private fun readUnityVersionString(context: Context, treeUri: Uri, docId: String): String? {
        return try {
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                readUpTo(stream, 4096)
            } ?: return null
            val ascii = String(bytes, Charsets.ISO_8859_1)
            UNITY_VERSION_REGEX.find(ascii)?.value
        } catch (_: Exception) {
            null
        }
    }

    private fun readUnityBootConfigSummary(context: Context, treeUri: Uri, docId: String): String? {
        return try {
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                readUpTo(stream, 2048)
            } ?: return null
            val map = mutableMapOf<String, String>()
            String(bytes, Charsets.UTF_8).lines().forEach { raw ->
                val eq = raw.indexOf('=')
                if (eq > 0) {
                    map[raw.substring(0, eq).trim().lowercase()] = raw.substring(eq + 1).trim()
                }
            }
            val flags = buildList {
                if (map["gfx-enable-gfx-jobs"] == "1" || map["gfx-enable-native-gfx-jobs"] == "1") add("GfxJobs")
                map["scripting-runtime-version"]?.takeIf { it.isNotEmpty() }?.let { add("RT:$it") }
            }
            flags.takeIf { it.isNotEmpty() }?.joinToString("/")
        } catch (_: Exception) {
            null
        }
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
