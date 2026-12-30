package com.cyndyr.crossworlds.pcruntime

import android.content.Context
import com.cyndyr.crossworlds.data.SafeFileOps
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipInputStream

internal enum class PcComponentType(
    val key: String,
    val displayName: String,
    val requiredForBaseline: Boolean,
    val upstreamRepo: String,
    val licenseId: String,
    val redistributionNotes: String
) {
    LINUX_USERSPACE(
        key = "linux_userspace",
        displayName = "ARM64 Linux Userspace",
        requiredForBaseline = true,
        upstreamRepo = "https://www.debian.org / Alpine ARM64 rootfs",
        licenseId = "Mixed open-source (GPL/LGPL/MIT/BSD)",
        redistributionNotes = "Must be independently packaged with full corresponding source offers for GPL/LGPL components."
    ),
    WINE(
        key = "wine",
        displayName = "Wine",
        requiredForBaseline = true,
        upstreamRepo = "https://gitlab.winehq.org/wine/wine",
        licenseId = "LGPL-2.1-or-later",
        redistributionNotes = "Independently versioned and replaceable; preserve LGPL notices and source availability."
    ),
    BOX64(
        key = "box64",
        displayName = "Box64 (x86_64 Translator)",
        requiredForBaseline = true,
        upstreamRepo = "https://github.com/ptitSeb/box64",
        licenseId = "MIT",
        redistributionNotes = "Requires ARM64 host ABI; 16 KB page devices require patched/compatible builds."
    ),
    BOX86(
        key = "box86",
        displayName = "Box86 (x86 Translator)",
        requiredForBaseline = false,
        upstreamRepo = "https://github.com/ptitSeb/box86",
        licenseId = "MIT",
        redistributionNotes = "Optional for 32-bit x86 binaries; requires ARM32 userspace/libs on devices without 32-bit ABI."
    ),
    DXVK(
        key = "dxvk",
        displayName = "DXVK (D3D9/10/11 → Vulkan)",
        requiredForBaseline = false,
        upstreamRepo = "https://github.com/doitsujin/dxvk",
        licenseId = "zlib",
        redistributionNotes = "Requires working host Vulkan driver (1.3+ recommended for recent releases)."
    ),
    VKD3D_PROTON(
        key = "vkd3d_proton",
        displayName = "VKD3D-Proton (D3D12 → Vulkan)",
        requiredForBaseline = false,
        upstreamRepo = "https://github.com/HansKristian-Work/vkd3d-proton",
        licenseId = "LGPL-2.1-or-later",
        redistributionNotes = "Requires modern Vulkan driver extensions; experimental on mobile GPUs."
    ),
    MESA_TURNIP(
        key = "mesa_turnip",
        displayName = "Mesa Turnip (Adreno Vulkan)",
        requiredForBaseline = false,
        upstreamRepo = "https://gitlab.freedesktop.org/mesa/mesa",
        licenseId = "MIT",
        redistributionNotes = "Applicable only to supported Qualcomm Adreno GPUs; never used on Mali/PowerVR/Xclipse."
    );

    companion object {
        fun fromKey(key: String?): PcComponentType? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

internal data class PcComponentManifest(
    val componentType: PcComponentType,
    val version: String,
    val downloadUrl: String,
    val sha256: String,
    val signatureBase64: String,
    val supportedAbis: List<String>,
    val minAndroidApi: Int = CompatibilityGate.MIN_ANDROID_API,
    val maxAndroidApi: Int? = null,
    val sizeBytes: Long? = null,
    val supports16KbPages: Boolean = false,
    val licenseId: String = componentType.licenseId,
    val sourceRepository: String = componentType.upstreamRepo
)

internal data class InstalledPcComponent(
    val componentType: PcComponentType,
    val version: String,
    val installPath: String,
    val sha256: String,
    val signatureVerified: Boolean,
    val installedAtMs: Long,
    val entryBinaryRelPath: String? = null
)

internal sealed class ArchiveExtractionResult {
    data class Extracted(val entryCount: Int, val totalBytes: Long) : ArchiveExtractionResult()
    data class Rejected(val reason: String) : ArchiveExtractionResult()
}

/**
 * Defines Aeternum's strictly isolated PC Gaming Runtime directories under app-private
 * noBackupFilesDir/pc_runtime/ so existing Butterscotch saves, backups, and Main Storage/Aeternum/
 * folders are never altered or mixed.
 */
internal object PcRuntimeDirectories {
    fun root(context: Context): File = File(context.noBackupFilesDir, "pc_runtime")
    fun componentsDir(context: Context): File = File(root(context), "components")
    fun rootfsDir(context: Context): File = File(root(context), "rootfs")
    fun containersDir(context: Context): File = File(root(context), "containers")
    fun prefixesDir(context: Context): File = File(root(context), "prefixes")
    fun profilesDir(context: Context): File = File(root(context), "profiles")
    fun workshopDir(context: Context): File = File(root(context), "workshop")
    fun modsDir(context: Context): File = File(root(context), "mods")
    fun logsDir(context: Context): File = File(root(context), "logs")
    fun tmpDir(context: Context): File = File(root(context), "tmp")

    fun ensureLayout(context: Context): Boolean = runCatching {
        listOf(
            root(context),
            componentsDir(context),
            rootfsDir(context),
            containersDir(context),
            prefixesDir(context),
            profilesDir(context),
            workshopDir(context),
            modsDir(context),
            logsDir(context),
            tmpDir(context)
        ).all { dir ->
            val exists = dir.exists() || dir.mkdirs()
            exists && dir.isDirectory && !Files.isSymbolicLink(dir.toPath())
        }
    }.getOrDefault(false)
}

/**
 * Persistent index and security verifier for independently versioned PC runtime components.
 * Zero binaries, URLs, checksums, or signing keys are fabricated or bundled here.
 */
internal object PcComponentRegistry {
    private const val INDEX_FILE = "components_index.json"
    const val MAX_ARCHIVE_BYTES = 1024L * 1024L * 1024L // 1 GiB cap
    const val MAX_ZIP_ENTRIES = 20_000

    // Version tags must start alphanumeric, stay <= 48 chars, and never contain path traversal ("..").
    private val semverOrTagRegex = Regex("""^[0-9A-Za-z][0-9A-Za-z._-]{0,47}$""")
    private val sha256Regex = Regex("""^[0-9a-fA-F]{64}$""")
    private val registryLock = ReentrantLock()

    // Fail-closed: empty until official signed Aeternum PC runtime artifacts are published.
    private val trustedComponentPublicKeys: Map<String, String> = emptyMap()

    @Volatile
    private var lastIndexCorrupted: Boolean = false

    fun hasTrustedSigningKeys(): Boolean = trustedComponentPublicKeys.isNotEmpty()

    fun isIndexCorrupted(): Boolean = lastIndexCorrupted

    private fun indexFile(context: Context): File =
        File(PcRuntimeDirectories.componentsDir(context), INDEX_FILE)

    fun listInstalled(context: Context): List<InstalledPcComponent> {
        registryLock.lock()
        try {
            val f = indexFile(context)
            if (!f.exists()) {
                lastIndexCorrupted = false
                return emptyList()
            }
            if (Files.isSymbolicLink(f.toPath())) {
                lastIndexCorrupted = true
                return emptyList()
            }
            val componentsRoot = PcRuntimeDirectories.componentsDir(context)
            val rootfsRoot = PcRuntimeDirectories.rootfsDir(context)
            return try {
                val arr = JSONArray(f.readText(Charsets.UTF_8))
                val out = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val type = PcComponentType.fromKey(obj.optString("type")) ?: continue
                        val path = obj.optString("installPath").trim()
                        val version = obj.optString("version").trim()
                        val sha = obj.optString("sha256").trim()
                        if (path.isBlank() || !isValidVersionTag(version) || !sha256Regex.matches(sha)) continue
                        val installDir = File(path)
                        val confined = isPathConfinedTo(installDir, componentsRoot) ||
                            isPathConfinedTo(installDir, rootfsRoot)
                        if (!confined || Files.isSymbolicLink(installDir.toPath())) continue
                        val entryRel = obj.optString("entryBinaryRelPath").trim().takeIf { it.isNotEmpty() }
                        if (entryRel != null && !isSafeRelativeEntryPath(entryRel)) continue
                        add(
                            InstalledPcComponent(
                                componentType = type,
                                version = version,
                                installPath = installDir.canonicalPath,
                                sha256 = sha,
                                signatureVerified = obj.optBoolean("signatureVerified", false),
                                installedAtMs = obj.optLong("installedAtMs", 0L),
                                entryBinaryRelPath = entryRel
                            )
                        )
                    }
                }
                lastIndexCorrupted = false
                out
            } catch (_: Exception) {
                lastIndexCorrupted = true
                emptyList()
            }
        } finally {
            registryLock.unlock()
        }
    }

    fun isValidVersionTag(version: String): Boolean =
        semverOrTagRegex.matches(version) && !version.contains("..")

    fun isStrictHttpsUrl(rawUrl: String): Boolean {
        if (rawUrl.isBlank() || rawUrl.any { it.isWhitespace() || it.code < 0x20 }) return false
        return runCatching {
            val uri = URI(rawUrl)
            uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank() &&
                uri.userInfo == null &&
                uri.fragment == null
        }.getOrDefault(false)
    }

    /**
     * Validates an HTTP redirect target so HTTPS-only downloads cannot be downgraded to HTTP
     * or redirected to malformed/credential-bearing URLs.
     */
    fun isRedirectUrlAllowed(redirectLocation: String?): Boolean {
        val loc = redirectLocation?.trim() ?: return false
        return isStrictHttpsUrl(loc)
    }

    fun isSafeRelativeEntryPath(entryPath: String): Boolean {
        if (entryPath.isBlank() || entryPath.contains('\u0000')) return false
        if (entryPath.startsWith("/") || entryPath.contains("\\")) return false
        if (entryPath.contains(':')) return false // Reject Windows drive prefixes (e.g. C:\...)
        val segments = entryPath.split('/')
        return segments.none { it == ".." || it == "." }
    }

    /**
     * Confirms [target] resolves strictly inside [allowedRoot] with a trailing separator
     * boundary check and rejects symbolic links on [allowedRoot] or [target] itself.
     */
    fun isPathConfinedTo(target: File, allowedRoot: File): Boolean {
        return runCatching {
            val rootPath = allowedRoot.toPath().toAbsolutePath().normalize()
            val targetPath = target.toPath().toAbsolutePath().normalize()
            if (Files.isSymbolicLink(rootPath) || Files.isSymbolicLink(targetPath)) return@runCatching false
            val canonicalRoot = allowedRoot.canonicalPath
            val canonicalTarget = target.canonicalPath
            if (canonicalTarget == canonicalRoot) return@runCatching false
            val prefix = if (canonicalRoot.endsWith(File.separator)) canonicalRoot else canonicalRoot + File.separator
            canonicalTarget.startsWith(prefix)
        }.getOrDefault(false)
    }

    fun validateManifest(
        manifest: PcComponentManifest,
        caps: DeviceCapabilities
    ): String? {
        if (!isValidVersionTag(manifest.version)) {
            return "Invalid component version tag: ${manifest.version}"
        }
        if (!isStrictHttpsUrl(manifest.downloadUrl)) {
            return "Only valid HTTPS download URLs without credentials or fragments are permitted."
        }
        if (!sha256Regex.matches(manifest.sha256)) {
            return "Invalid SHA-256 checksum (expected 64 hex characters)."
        }
        val sigBytes = runCatching { Base64.getDecoder().decode(manifest.signatureBase64.trim()) }.getOrNull()
        if (sigBytes == null || sigBytes.isEmpty()) {
            return "Component cryptographic signature is missing or invalid Base64."
        }
        if (manifest.licenseId.isBlank()) {
            return "Component license identifier is required."
        }
        if (manifest.sourceRepository.isBlank()) {
            return "Component upstream source repository reference is required."
        }
        val size = manifest.sizeBytes
        if (size != null && (size <= 0L || size > MAX_ARCHIVE_BYTES)) {
            return "Component archive size ($size bytes) is outside allowed bounds."
        }
        if (caps.apiLevel < manifest.minAndroidApi) {
            return "${manifest.componentType.displayName} requires API ${manifest.minAndroidApi}+ (device is API ${caps.apiLevel})."
        }
        val maxApi = manifest.maxAndroidApi
        if (maxApi != null && caps.apiLevel > maxApi) {
            return "${manifest.componentType.displayName} supports up to API $maxApi (device is API ${caps.apiLevel})."
        }
        if (manifest.supportedAbis.none { it in caps.supportedAbis }) {
            return "${manifest.componentType.displayName} supports ${manifest.supportedAbis.joinToString()}, incompatible with ${caps.supportedAbis.joinToString()}."
        }
        if (caps.pageSizeBytes == 16384L && !manifest.supports16KbPages) {
            return "${manifest.componentType.displayName} v${manifest.version} does not declare 16 KB page-size support."
        }
        return null
    }

    /**
     * Real X.509 ECDSA (SHA256withECDSA) verifier used once trusted signing keys are pinned.
     * Fails closed on any malformed key, signature, or I/O error.
     */
    fun verifyEcdsaSignature(file: File, signatureBase64: String, publicKeyBase64: String): Boolean {
        if (!file.exists() || !file.isFile || Files.isSymbolicLink(file.toPath())) return false
        return try {
            val decoder = Base64.getDecoder()
            val pubBytes = decoder.decode(publicKeyBase64.trim())
            val sigBytes = decoder.decode(signatureBase64.trim())
            if (pubBytes.isEmpty() || sigBytes.isEmpty()) return false
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(pubBytes))
            val verifier = Signature.getInstance("SHA256withECDSA").apply {
                initVerify(key)
            }
            file.inputStream().use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val r = input.read(buf)
                    if (r == -1) break
                    verifier.update(buf, 0, r)
                }
            }
            verifier.verify(sigBytes)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Verifies a downloaded package's SHA-256 checksum AND ECDSA signature against pinned keys.
     * Always fails closed when [trustedComponentPublicKeys] is empty.
     */
    fun verifyPackageForInstall(
        file: File,
        expectedSha256: String,
        signatureBase64: String,
        publisherKeyId: String
    ): String? {
        val pinnedKey = trustedComponentPublicKeys[publisherKeyId]
            ?: return "No trusted signing key pinned for '$publisherKeyId' (fail-closed)."
        if (!sha256Regex.matches(expectedSha256)) {
            return "Invalid expected SHA-256 checksum."
        }
        if (!verifyFileIntegrity(file, expectedSha256, requireElf = false)) {
            return "SHA-256 integrity verification failed."
        }
        if (!verifyEcdsaSignature(file, signatureBase64, pinnedKey)) {
            return "Cryptographic signature verification failed."
        }
        return null
    }

    /**
     * Safely extracts a ZIP archive into [stageDir] strictly confined within [allowedRoot].
     * Rejects zip-slip paths, absolute paths, backslashes, Windows drive prefixes, null bytes,
     * symbolic link targets, excessive entry counts, and extraction size bombs.
     * Always removes [stageDir] on rejection or error.
     */
    fun extractArchiveSafely(
        archiveFile: File,
        stageDir: File,
        allowedRoot: File,
        maxEntries: Int = MAX_ZIP_ENTRIES,
        maxTotalBytes: Long = MAX_ARCHIVE_BYTES
    ): ArchiveExtractionResult {
        if (!archiveFile.exists() || !archiveFile.isFile || Files.isSymbolicLink(archiveFile.toPath())) {
            return ArchiveExtractionResult.Rejected("Archive file does not exist or is a symbolic link.")
        }
        if (!isPathConfinedTo(stageDir, allowedRoot)) {
            return ArchiveExtractionResult.Rejected("Staging directory escapes allowed runtime root.")
        }
        if (stageDir.exists()) {
            SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
        }
        if (!stageDir.mkdirs() || Files.isSymbolicLink(stageDir.toPath())) {
            return ArchiveExtractionResult.Rejected("Unable to create isolated staging directory.")
        }

        val canonicalStage = runCatching { stageDir.canonicalPath }.getOrNull()
            ?: return ArchiveExtractionResult.Rejected("Unable to resolve staging directory path.")
        val stagePrefix = if (canonicalStage.endsWith(File.separator)) canonicalStage else canonicalStage + File.separator

        var entryCount = 0
        var totalBytes = 0L
        val buf = ByteArray(8192)
        return try {
            archiveFile.inputStream().use { raw ->
                ZipInputStream(raw).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val name = entry.name
                        if (!isSafeArchiveEntryName(name, entry.isDirectory)) {
                            SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
                            return ArchiveExtractionResult.Rejected("Archive contains unsafe path entry: $name")
                        }
                        if (entry.isDirectory) {
                            val dirTarget = File(stageDir, name)
                            if (dirTarget.canonicalPath != canonicalStage &&
                                !dirTarget.canonicalPath.startsWith(stagePrefix)
                            ) {
                                SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
                                return ArchiveExtractionResult.Rejected("Archive directory entry escapes staging root.")
                            }
                            if (Files.isSymbolicLink(dirTarget.toPath())) {
                                SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
                                return ArchiveExtractionResult.Rejected("Archive targets an existing symbolic link directory.")
                            }
                            dirTarget.mkdirs()
                            zip.closeEntry()
                            continue
                        }
                        entryCount++
                        if (entryCount > maxEntries) {
                            SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
                            return ArchiveExtractionResult.Rejected("Archive exceeds maximum entry count ($maxEntries).")
                        }
                        val outFile = File(stageDir, name)
                        val outCanonical = outFile.canonicalPath
                        if (!outCanonical.startsWith(stagePrefix)) {
                            SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
                            return ArchiveExtractionResult.Rejected("Archive entry escapes staging directory.")
                        }
                        val parent = outFile.parentFile
                        if (parent != null) {
                            if (Files.isSymbolicLink(parent.toPath())) {
                                SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
                                return ArchiveExtractionResult.Rejected("Archive entry parent is a symbolic link.")
                            }
                            parent.mkdirs()
                            if (!parent.canonicalPath.let { it == canonicalStage || it.startsWith(stagePrefix) }) {
                                SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
                                return ArchiveExtractionResult.Rejected("Archive parent escapes staging directory.")
                            }
                        }
                        if (Files.isSymbolicLink(outFile.toPath())) {
                            SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
                            return ArchiveExtractionResult.Rejected("Archive entry targets a symbolic link.")
                        }
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val r = zip.read(buf)
                                if (r == -1) break
                                totalBytes += r
                                if (totalBytes > maxTotalBytes) {
                                    SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
                                    return ArchiveExtractionResult.Rejected("Extracted archive exceeds maximum byte limit ($maxTotalBytes).")
                                }
                                fos.write(buf, 0, r)
                            }
                            fos.fd.sync()
                        }
                        zip.closeEntry()
                    }
                }
            }
            ArchiveExtractionResult.Extracted(entryCount, totalBytes)
        } catch (e: Exception) {
            SafeFileOps.deleteRecursively(stageDir, allowedRoot = allowedRoot)
            ArchiveExtractionResult.Rejected("Archive extraction failed: ${e.message ?: "I/O error"}")
        }
    }

    private fun isSafeArchiveEntryName(name: String, isDirectory: Boolean): Boolean {
        if (name.isBlank() || name.contains('\u0000')) return false
        if (name.startsWith("/") || name.contains("\\") || name.contains(':')) return false
        val trimmed = if (isDirectory) name.trimEnd('/') else name
        if (trimmed.isEmpty()) return false
        return trimmed.split('/').none { it == ".." || it == "." || it.isEmpty() }
    }

    /**
     * Checks that a regular non-symlink file matches expected SHA-256 and, when [requireElf] is true,
     * begins with the ELF magic header (\x7FELF), safely handling partial reads.
     */
    fun verifyFileIntegrity(file: File, expectedSha256: String, requireElf: Boolean = false): Boolean {
        if (!sha256Regex.matches(expectedSha256)) return false
        val path = runCatching { file.toPath() }.getOrNull() ?: return false
        if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return false
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            val header = ByteArray(4)
            var headerRead = 0
            file.inputStream().use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val r = input.read(buf)
                    if (r == -1) break
                    if (headerRead < 4) {
                        val copyLen = minOf(4 - headerRead, r)
                        System.arraycopy(buf, 0, header, headerRead, copyLen)
                        headerRead += copyLen
                    }
                    digest.update(buf, 0, r)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expectedSha256, ignoreCase = true)) return@runCatching false
            if (requireElf) {
                headerRead == 4 &&
                    header[0] == 0x7F.toByte() &&
                    header[1] == 'E'.code.toByte() &&
                    header[2] == 'L'.code.toByte() &&
                    header[3] == 'F'.code.toByte()
            } else {
                true
            }
        }.getOrDefault(false)
    }

    internal fun saveIndex(context: Context, components: List<InstalledPcComponent>): Boolean {
        registryLock.lock()
        try {
            if (!PcRuntimeDirectories.ensureLayout(context)) return false
            val arr = JSONArray()
            components.forEach { c ->
                arr.put(
                    JSONObject().apply {
                        put("type", c.componentType.key)
                        put("version", c.version)
                        put("installPath", c.installPath)
                        put("sha256", c.sha256)
                        put("signatureVerified", c.signatureVerified)
                        put("installedAtMs", c.installedAtMs)
                        if (!c.entryBinaryRelPath.isNullOrBlank()) put("entryBinaryRelPath", c.entryBinaryRelPath)
                    }
                )
            }
            val ok = writeAtomic(indexFile(context), arr.toString(2))
            if (ok) lastIndexCorrupted = false
            return ok
        } finally {
            registryLock.unlock()
        }
    }

    internal fun writeAtomic(target: File, content: String): Boolean {
        return runCatching {
            val parent = target.parentFile ?: return@runCatching false
            if (!parent.exists() && !parent.mkdirs()) return@runCatching false
            val tmp = File(parent, "${target.name}.cw_tmp")
            val bak = File(parent, "${target.name}.cw_bak")
            if (Files.isSymbolicLink(target.toPath()) || Files.isSymbolicLink(tmp.toPath())) {
                return@runCatching false
            }
            FileOutputStream(tmp).use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (tmp.renameTo(target)) return@runCatching true
            val hadExisting = target.exists()
            if (hadExisting) {
                if (bak.exists()) bak.delete()
                if (!target.renameTo(bak)) {
                    tmp.delete()
                    return@runCatching false
                }
            }
            if (tmp.renameTo(target)) {
                bak.delete()
                true
            } else {
                if (hadExisting) bak.renameTo(target)
                tmp.delete()
                false
            }
        }.getOrDefault(false)
    }
}
