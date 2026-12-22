package com.cyndyr.crossworlds.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal enum class GameEngine(val storageKey: String, val displayName: String) {
    GAMEMAKER("gamemaker", "GameMaker"),
    UNKNOWN("unknown", "Unknown");

    companion object {
        fun fromStorageKey(key: String?): GameEngine = when (key?.lowercase()) {
            "gamemaker" -> GAMEMAKER
            else -> UNKNOWN
        }
    }
}

internal enum class ValidationStatus {
    VALID_GAMEMAKER,
    MISSING_DATA_FILE,
    INVALID_CONTAINER,
    UNREADABLE;

    val isVerified: Boolean
        get() = this == VALID_GAMEMAKER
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
    val summary: String
)

/**
 * Pure-Kotlin SAF game folder inspector for GameMaker titles.
 * Reads only small binary headers and text metadata.
 */
internal object GameDataInspector {

    private val GM_DATA_CANDIDATES = setOf("data.win", "game.unx", "game.droid", "game.ios")
    private val GM_SUBDIR_HINTS = setOf("assets", "game", "data", "pc", "windows", "gamefiles")
    private const val MAX_CHUNKS = 128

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

            // 1. Check for GameMaker at root (data.win / game.unx / game.droid / game.ios)
            inspectGameMakerInDir(context, treeUri, rootChildren, folderName)?.let { return it }

            // 2. Check 1-level subfolders for GameMaker (e.g. assets/data.win, game/game.unx)
            for (child in rootChildren.filter { it.isDir && it.lower in GM_SUBDIR_HINTS }) {
                val subChildren = listChildren(context, treeUri, child.id)
                inspectGameMakerInDir(context, treeUri, subChildren, folderName)?.let { return it }
            }

            GameValidationInfo(
                status = ValidationStatus.MISSING_DATA_FILE,
                engine = GameEngine.GAMEMAKER,
                detectedTitle = folderName,
                summary = "No GameMaker data files (data.win / game.unx) found"
            )
        } catch (_: Exception) {
            GameValidationInfo(
                status = ValidationStatus.UNREADABLE,
                engine = GameEngine.GAMEMAKER,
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
