package com.cyndyr.crossworlds.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class GameValidationInfo(
    val status: ValidationStatus,
    val dataFileName: String? = null,
    val bytecodeVersion: Int? = null,
    val hasGen8: Boolean = false,
    val hasCode: Boolean = false,
    val hasTextures: Boolean = false,
    val audioGroupCount: Int = 0,
    val windowSize: String? = null,
    val summary: String
)

internal enum class ValidationStatus {
    VALID_GAMEMAKER,
    MISSING_DATA_FILE,
    INVALID_CONTAINER,
    UNREADABLE
}

/**
 * Pure-Kotlin GameMaker data container inspector using Android SAF.
 * Validates the IFF FORM magic, chunk table, and GEN8 header without loading
 * multi-megabyte data.win files into memory.
 */
internal object GameDataInspector {

    private val DATA_FILE_CANDIDATES = setOf("data.win", "game.unx", "game.droid", "game.ios")
    private const val MAX_CHUNKS = 128

    fun inspectFolder(context: Context, treeUriString: String): GameValidationInfo {
        return try {
            val treeUri = Uri.parse(treeUriString)
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)

            var dataFileUri: Uri? = null
            var dataFileName: String? = null
            var audioGroups = 0

            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )

            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

                while (cursor.moveToNext()) {
                    if (idCol < 0 || nameCol < 0) continue
                    val childId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue

                    val lower = name.lowercase()
                    if (lower in DATA_FILE_CANDIDATES && dataFileUri == null) {
                        dataFileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        dataFileName = name
                    } else if (lower.startsWith("audiogroup") && lower.endsWith(".dat")) {
                        audioGroups++
                    }
                }
            }

            val targetUri = dataFileUri ?: return GameValidationInfo(
                status = ValidationStatus.MISSING_DATA_FILE,
                audioGroupCount = audioGroups,
                summary = "No data.win / game.unx found in folder"
            )

            context.contentResolver.openInputStream(targetUri)?.use { stream ->
                parseIffHeader(stream, dataFileName ?: "data.win", audioGroups)
            } ?: GameValidationInfo(
                status = ValidationStatus.UNREADABLE,
                dataFileName = dataFileName,
                audioGroupCount = audioGroups,
                summary = "Could not open ${dataFileName ?: "data file"}"
            )
        } catch (_: Exception) {
            GameValidationInfo(
                status = ValidationStatus.UNREADABLE,
                summary = "Folder unreadable — try re-importing"
            )
        }
    }

    private fun parseIffHeader(
        stream: InputStream,
        fileName: String,
        audioGroups: Int
    ): GameValidationInfo {
        val header = readExact(stream, 8) ?: return GameValidationInfo(
            status = ValidationStatus.INVALID_CONTAINER,
            dataFileName = fileName,
            audioGroupCount = audioGroups,
            summary = "$fileName is too small"
        )

        val magic = String(header, 0, 4, Charsets.US_ASCII)
        if (magic != "FORM") {
            return GameValidationInfo(
                status = ValidationStatus.INVALID_CONTAINER,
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
        return GameValidationInfo(
            status = ValidationStatus.VALID_GAMEMAKER,
            dataFileName = fileName,
            bytecodeVersion = bytecodeVersion,
            hasGen8 = true,
            hasCode = hasCode,
            hasTextures = hasTextures,
            audioGroupCount = audioGroups,
            windowSize = windowSize,
            summary = parts.joinToString(" · ")
        )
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
