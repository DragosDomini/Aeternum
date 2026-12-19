
package com.cyndyr.crossworlds.runtime

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.cyndyr.crossworlds.data.GameEngine
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

internal data class StagedGameResult(
    val stagedDir: File,
    val primaryDataPath: String,
    val durableSaveDir: File,
    val engine: GameEngine
)

/**
 * Safely stages user-imported game files (GameMaker data.win/unx/audiogroups or Unity *_Data)
 * into app-private cache storage for read-only runtime access, while allocating a durable
 * persistent directory in filesDir/saves/ for game saves and user configuration.
 */
internal object GameRuntimeStaging {

    private val GM_DATA_FILES = setOf("data.win", "game.unx", "game.droid", "game.ios", "options.ini")

    fun stageGameFiles(context: Context, treeUriString: String, engine: GameEngine): StagedGameResult? {
        return try {
            val treeUri = Uri.parse(treeUriString)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val stagingRoot = File(context.cacheDir, "runtime_staging").apply { mkdirs() }
            val gameHash = safeKey(treeUriString)
            val stagedDir = File(stagingRoot, "game_$gameHash").apply { mkdirs() }
            val durableSaveDir = File(context.filesDir, "saves/game_$gameHash").apply { mkdirs() }

            val resolver = context.contentResolver
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )

            var primaryPath: String? = null

            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

                while (cursor.moveToNext()) {
                    if (idCol < 0 || nameCol < 0) continue
                    val childId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        // If it's a directory (e.g. Unity *_Data or assets folder), stage recursive contents
                        if (engine == GameEngine.UNITY || name.lowercase().endsWith("_data") || name.lowercase() in setOf("assets", "resources", "game")) {
                            val subDir = File(stagedDir, name).apply { mkdirs() }
                            stageSubtree(context, treeUri, childId, subDir)
                        }
                        continue
                    }

                    val lower = name.lowercase()
                    val shouldStage = when (engine) {
                        GameEngine.GAMEMAKER ->
                            lower in GM_DATA_FILES ||
                            lower.startsWith("audiogroup") ||
                            lower.endsWith(".ogg")

                        GameEngine.UNITY ->
                            lower.endsWith(".assets") ||
                            lower.endsWith(".resource") ||
                            lower == "globalgamemanagers" ||
                            lower == "maindata" ||
                            lower == "data.unity3d"

                        else -> true
                    }

                    if (shouldStage) {
                        val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        val outFile = File(stagedDir, name)
                        resolver.openInputStream(childUri)?.use { input ->
                            FileOutputStream(outFile).use { output ->
                                input.copyTo(output)
                            }
                        }

                        if (lower == "data.win" || lower == "game.unx" || lower == "globalgamemanagers" || lower == "maindata") {
                            primaryPath = outFile.absolutePath
                        }
                    }
                }
            }

            if (primaryPath == null) {
                // Fallback: pick any staged file
                primaryPath = stagedDir.listFiles()?.firstOrNull { it.isFile }?.absolutePath
            }

            if (primaryPath == null) return null
            StagedGameResult(stagedDir, primaryPath, durableSaveDir, engine)
        } catch (_: Exception) {
            null
        }
    }

    private fun stageSubtree(context: Context, treeUri: Uri, parentDocId: String, targetDir: File) {
        try {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            val resolver = context.contentResolver
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

                while (cursor.moveToNext()) {
                    if (idCol < 0 || nameCol < 0) continue
                    val childId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                    val outFile = File(targetDir, name)

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        outFile.mkdirs()
                        stageSubtree(context, treeUri, childId, outFile)
                    } else {
                        val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        resolver.openInputStream(childUri)?.use { input ->
                            FileOutputStream(outFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun safeKey(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
