package com.cyndyr.crossworlds.data

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitOption
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.EnumSet

/**
 * Symlink-safe, boundary-checked filesystem utilities built on java.nio.file.Files.walkFileTree
 * without FOLLOW_LINKS. Never traverses symlinks, never deletes outside an explicit allowedRoot,
 * and rejects filesystem roots and parent-escaping paths.
 */
internal object SafeFileOps {

    fun isValidDeletionTarget(target: File, allowedRoot: File): Boolean {
        val targetPath = runCatching { target.toPath().toAbsolutePath().normalize() }.getOrNull() ?: return false
        val rootPath = runCatching { allowedRoot.toPath().toAbsolutePath().normalize() }.getOrNull() ?: return false

        // Reject filesystem roots (e.g. "/")
        if (targetPath.nameCount == 0 || rootPath.nameCount == 0) return false

        // Target must be strictly inside allowedRoot (never allowedRoot itself or an ancestor/sibling)
        if (targetPath == rootPath || !targetPath.startsWith(rootPath)) return false

        // Reject if allowedRoot itself is a symbolic link
        if (Files.isSymbolicLink(rootPath)) return false

        // Verify resolved parent directories stay inside resolved allowedRoot (prevents symlink parent escapes)
        if (Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS)) {
            val realRoot = runCatching { rootPath.toRealPath() }.getOrNull() ?: return false
            val parent = targetPath.parent ?: return false
            if (Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(parent)) return false
                val realParent = runCatching { parent.toRealPath() }.getOrNull() ?: return false
                if (!realParent.startsWith(realRoot)) return false
            }
        }
        return true
    }

    /**
     * Deletes [target] (file, symlink, or directory tree) strictly within [allowedRoot].
     * Symbolic links are unlinked directly without traversing into or modifying their targets.
     * Returns false without touching the filesystem if [target] fails boundary validation.
     */
    fun deleteRecursively(target: File, allowedRoot: File): Boolean {
        if (!isValidDeletionTarget(target, allowedRoot)) return false
        val targetPath = target.toPath().toAbsolutePath().normalize()

        if (!Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(targetPath)) {
            return true
        }

        if (Files.isSymbolicLink(targetPath)) {
            return runCatching {
                Files.deleteIfExists(targetPath)
                !Files.isSymbolicLink(targetPath) && !Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS)
            }.getOrDefault(false)
        }

        return try {
            Files.walkFileTree(
                targetPath,
                EnumSet.noneOf(FileVisitOption::class.java),
                Int.MAX_VALUE,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        val normDir = dir.toAbsolutePath().normalize()
                        if (!normDir.startsWith(targetPath)) {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        if (Files.isSymbolicLink(dir) || attrs.isSymbolicLink) {
                            Files.deleteIfExists(dir)
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        val normFile = file.toAbsolutePath().normalize()
                        if (normFile.startsWith(targetPath)) {
                            Files.deleteIfExists(file)
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                        val normFile = file.toAbsolutePath().normalize()
                        if (normFile.startsWith(targetPath) && Files.isSymbolicLink(file)) {
                            runCatching { Files.deleteIfExists(file) }
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        val normDir = dir.toAbsolutePath().normalize()
                        if (normDir.startsWith(targetPath) && !Files.isSymbolicLink(dir)) {
                            Files.deleteIfExists(dir)
                        }
                        return FileVisitResult.CONTINUE
                    }
                }
            )
            !Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(targetPath)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Collects non-symlink regular files under [rootDir] up to [maxDepth] without following symlinks.
     */
    fun collectRegularFiles(
        rootDir: File,
        maxDepth: Int = Int.MAX_VALUE,
        includeFile: (File) -> Boolean = { true }
    ): List<File> {
        val rootPath = rootDir.toPath().toAbsolutePath().normalize()
        if (!Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS) ||
            Files.isSymbolicLink(rootPath) ||
            !Files.isDirectory(rootPath, LinkOption.NOFOLLOW_LINKS)
        ) {
            return emptyList()
        }
        val out = mutableListOf<File>()
        runCatching {
            Files.walkFileTree(
                rootPath,
                EnumSet.noneOf(FileVisitOption::class.java),
                maxDepth,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (Files.isSymbolicLink(dir) || attrs.isSymbolicLink) {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (!attrs.isSymbolicLink && !Files.isSymbolicLink(file) && attrs.isRegularFile) {
                            val f = file.toFile()
                            if (includeFile(f)) out.add(f)
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                        FileVisitResult.CONTINUE
                }
            )
        }
        return out
    }

    /**
     * Collects non-symlink subdirectories under [rootDir] (excluding [rootDir] itself)
     * up to [maxDepth] without following symlinks.
     */
    fun collectDirectories(
        rootDir: File,
        maxDepth: Int = Int.MAX_VALUE,
        includeDir: (File) -> Boolean = { true }
    ): List<File> {
        val rootPath = rootDir.toPath().toAbsolutePath().normalize()
        if (!Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS) ||
            Files.isSymbolicLink(rootPath) ||
            !Files.isDirectory(rootPath, LinkOption.NOFOLLOW_LINKS)
        ) {
            return emptyList()
        }
        val out = mutableListOf<File>()
        runCatching {
            Files.walkFileTree(
                rootPath,
                EnumSet.noneOf(FileVisitOption::class.java),
                maxDepth,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (Files.isSymbolicLink(dir) || attrs.isSymbolicLink) {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        if (dir.toAbsolutePath().normalize() != rootPath) {
                            val f = dir.toFile()
                            if (includeDir(f)) out.add(f)
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        // walkFileTree reports directories at depth == maxDepth via visitFile
                        if (!attrs.isSymbolicLink &&
                            !Files.isSymbolicLink(file) &&
                            attrs.isDirectory &&
                            file.toAbsolutePath().normalize() != rootPath
                        ) {
                            val f = file.toFile()
                            if (includeDir(f)) out.add(f)
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                        FileVisitResult.CONTINUE
                }
            )
        }
        return out
    }
}
