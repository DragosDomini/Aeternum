package com.cyndyr.crossworlds.runtime

import android.content.Context
import android.os.Build
import android.util.Base64
import com.cyndyr.crossworlds.data.SafeFileOps
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipInputStream

internal enum class BackendPackageType(val key: String, val label: String) {
    BUTTERSCOTCH("butterscotch", "Butterscotch"),
    LIBRETRO_FRONTEND("libretro_frontend", "Libretro Frontend"),
    LIBRETRO_CORE("libretro_core", "Libretro Core");

    companion object {
        fun fromKey(key: String?): BackendPackageType? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

internal data class PackageDependency(
    val packageId: String,
    val minVersion: String
)

/**
 * Full versioned package manifest matching Crossworlds' modular backend specification.
 * Note: Crossworlds never fabricates download URLs, checksums, signatures, or versions.
 */
internal data class PackageManifest(
    val packageId: String,
    val version: String,
    val publisher: String,
    val packageType: BackendPackageType,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val signatureBase64: String,
    val minAndroidApi: Int,
    val maxAndroidApi: Int?,
    val supportedAbis: List<String>,
    val minCrossworldsVersion: String,
    val backendApiVersion: Int,
    val dependencies: List<PackageDependency>,
    val licenseId: String,
    val sourceRepository: String,
    val releaseNotes: String,
    val redistributionAllowed: Boolean = true
)

internal data class InstalledPackageRecord(
    val packageId: String,
    val version: String,
    val publisher: String,
    val packageType: BackendPackageType,
    val sha256: String,
    val licenseId: String,
    val sourceRepository: String,
    val releaseNotes: String,
    val installPath: String,
    val installedAtMs: Long,
    val verifiedSignature: Boolean,
    val dependencies: List<PackageDependency> = emptyList(),
    val previousVersion: String? = null
)

internal data class PackageVersionHistoryEntry(
    val packageId: String,
    val version: String,
    val installedAtMs: Long,
    val action: String // "installed", "updated", "rolled_back", "removed"
)

internal data class PackageLicenseNotice(
    val componentName: String,
    val licenseId: String,
    val sourceRepository: String,
    val redistributionNotes: String
)

internal sealed class PackageInstallResult {
    data class Installed(val record: InstalledPackageRecord) : PackageInstallResult()
    data class Rejected(val reason: String) : PackageInstallResult()
}

/**
 * Modular, independently versioned Backend Package Manager.
 *
 * Security & Compliance rules:
 * - Stores backend data strictly in secured app-private noBackupFilesDir/backend_packages/.
 * - HTTPS-only downloads with streaming SHA-256 verification.
 * - Cryptographic X.509 ECDSA (SHA256withECDSA) signature verification — fails closed when
 *   no trusted publisher public key is pinned. No private signing keys are ever embedded.
 * - Validates manifest schema, SemVer, Android API bounds, ABI compatibility, and dependencies.
 * - Atomic staging installation with automatic rollback on failure.
 * - Never executes downloaded .dex, .jar, or unverified .so files automatically (Play DCL safe).
 */
internal object BackendPackageManager {

    const val BACKEND_API_VERSION = 1
    private const val INDEX_FILE_NAME = "installed_packages.json"
    private const val HISTORY_FILE_NAME = "version_history.json"
    private const val REGISTRY_CACHE_FILE_NAME = "user_registry_manifests.json"
    private const val MAX_ARCHIVE_BYTES = 1024L * 1024L * 1024L // 1 GiB safety cap
    private const val MAX_ZIP_ENTRIES = 20_000

    private val lock = ReentrantLock()
    private val semverRegex = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-[0-9A-Za-z.-]+)?$""")

    // Pinned trusted publisher public keys (X.509 SubjectPublicKeyInfo, Base64).
    // Intentionally empty until official Crossworlds publisher signing infrastructure is provisioned.
    // Fail-closed: no unsigned or untrusted remote binary package is accepted for execution.
    private val trustedPublisherPublicKeys: Map<String, String> = emptyMap()

    /**
     * Authoritative licensing metadata for components referenced by Crossworlds.
     * No commercial binaries, firmware, BIOS files, or unlicensed cores are redistributed.
     */
    val licenseNotices: List<PackageLicenseNotice> = listOf(
        PackageLicenseNotice(
            componentName = "Butterscotch",
            licenseId = "Upstream MIT/permissive (verify UPSTREAM_REVISION.txt)",
            sourceRepository = "Bundled native source (commit 34367cf7d3ce74b9bda6d9e9dd44eafdd280745f)",
            redistributionNotes = "Compiled natively from app/src/main/cpp/butterscotch/ via Gradle/CMake."
        ),
        PackageLicenseNotice(
            componentName = "RetroArch / Libretro (optional)",
            licenseId = "GPL-3.0-or-later (per-core licenses vary)",
            sourceRepository = "https://github.com/libretro/RetroArch",
            redistributionNotes = "Optional only; each core must be audited individually before redistribution."
        )
    )

    fun packagesRoot(context: Context): File =
        File(context.noBackupFilesDir, "backend_packages").apply { mkdirs() }

    private fun indexFile(context: Context): File =
        File(packagesRoot(context), INDEX_FILE_NAME)

    private fun historyFile(context: Context): File =
        File(packagesRoot(context), HISTORY_FILE_NAME)

    private fun userRegistryFile(context: Context): File =
        File(packagesRoot(context), REGISTRY_CACHE_FILE_NAME)

    fun hasTrustedSigningKeys(): Boolean = trustedPublisherPublicKeys.isNotEmpty()

    fun listInstalled(context: Context): List<InstalledPackageRecord> {
        lock.lock()
        try {
            val file = indexFile(context)
            if (!file.exists()) return emptyList()
            return try {
                val arr = JSONArray(file.readText(Charsets.UTF_8))
                val out = mutableListOf<InstalledPackageRecord>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val type = BackendPackageType.fromKey(obj.optString("packageType")) ?: continue
                    val deps = parseDependencies(obj.optJSONArray("dependencies"))
                    val installPath = obj.optString("installPath")
                    if (installPath.isBlank()) continue
                    out.add(
                        InstalledPackageRecord(
                            packageId = obj.optString("packageId"),
                            version = obj.optString("version"),
                            publisher = obj.optString("publisher"),
                            packageType = type,
                            sha256 = obj.optString("sha256"),
                            licenseId = obj.optString("licenseId"),
                            sourceRepository = obj.optString("sourceRepository"),
                            releaseNotes = obj.optString("releaseNotes"),
                            installPath = installPath,
                            installedAtMs = obj.optLong("installedAtMs"),
                            verifiedSignature = obj.optBoolean("verifiedSignature", false),
                            dependencies = deps,
                            previousVersion = obj.optString("previousVersion").takeIf { it.isNotBlank() }
                        )
                    )
                }
                out.sortedBy { it.packageId.lowercase() }
            } catch (_: Exception) {
                emptyList()
            }
        } finally {
            lock.unlock()
        }
    }

    fun installedPackage(context: Context, type: BackendPackageType): InstalledPackageRecord? =
        listInstalled(context).firstOrNull { it.packageType == type && File(it.installPath).exists() }

    fun listAvailableManifests(context: Context): List<PackageManifest> {
        lock.lock()
        try {
            val file = userRegistryFile(context)
            if (!file.exists()) return emptyList()
            return try {
                val arr = JSONArray(file.readText(Charsets.UTF_8))
                val out = mutableListOf<PackageManifest>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { parseManifest(it) }?.let { out.add(it) }
                }
                out
            } catch (_: Exception) {
                emptyList()
            }
        } finally {
            lock.unlock()
        }
    }

    fun importUserManifestJson(context: Context, rawJson: String): PackageInstallResult {
        return try {
            val obj = JSONObject(rawJson)
            val manifest = parseManifest(obj)
                ?: return PackageInstallResult.Rejected("Manifest JSON is missing required fields.")
            val error = validateManifest(manifest, context)
            if (error != null) {
                return PackageInstallResult.Rejected(error)
            }
            lock.lock()
            try {
                val current = listAvailableManifests(context)
                    .filterNot { it.packageId == manifest.packageId && it.version == manifest.version }
                    .toMutableList()
                current.add(manifest)
                val arr = JSONArray()
                current.forEach { arr.put(manifestToJson(it)) }
                writeAtomic(userRegistryFile(context), arr.toString(2))
            } finally {
                lock.unlock()
            }
            PackageInstallResult.Rejected(
                "Manifest validated and saved to local registry (${manifest.packageId} v${manifest.version}). " +
                    if (hasTrustedSigningKeys()) "Ready for verified download."
                    else "Execution download blocked until trusted publisher signing keys are configured."
            )
        } catch (e: Exception) {
            PackageInstallResult.Rejected("Invalid manifest JSON: ${e.message ?: "parse error"}")
        }
    }

    fun listHistory(context: Context): List<PackageVersionHistoryEntry> {
        lock.lock()
        try {
            val file = historyFile(context)
            if (!file.exists()) return emptyList()
            return try {
                val arr = JSONArray(file.readText(Charsets.UTF_8))
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        add(
                            PackageVersionHistoryEntry(
                                packageId = obj.optString("packageId"),
                                version = obj.optString("version"),
                                installedAtMs = obj.optLong("installedAtMs"),
                                action = obj.optString("action")
                            )
                        )
                    }
                }.sortedByDescending { it.installedAtMs }
            } catch (_: Exception) {
                emptyList()
            }
        } finally {
            lock.unlock()
        }
    }

    /**
     * Strictly validates manifest fields, HTTPS URL, SemVer, API compatibility, ABI support,
     * dependencies, and redistribution flag before any network download or install.
     */
    fun validateManifest(manifest: PackageManifest, context: Context): String? {
        if (manifest.packageId.isBlank() || !manifest.packageId.matches(Regex("""^[a-z0-9._-]{3,80}$"""))) {
            return "Invalid packageId format."
        }
        if (!semverRegex.matches(manifest.version)) {
            return "Invalid semantic version: ${manifest.version}"
        }
        if (manifest.publisher.isBlank()) return "Publisher is required."
        if (!manifest.downloadUrl.startsWith("https://", ignoreCase = true)) {
            return "Only HTTPS download URLs are permitted."
        }
        if (manifest.sizeBytes <= 0L || manifest.sizeBytes > MAX_ARCHIVE_BYTES) {
            return "Invalid package size (${manifest.sizeBytes} bytes)."
        }
        if (!manifest.sha256.matches(Regex("""^[0-9a-fA-F]{64}$"""))) {
            return "SHA-256 checksum must be a 64-character hex string."
        }
        if (manifest.signatureBase64.isBlank()) {
            return "Cryptographic signature is required."
        }
        if (manifest.licenseId.isBlank()) return "License identifier is required."
        if (manifest.sourceRepository.isBlank()) return "Source repository URL is required."
        if (!manifest.redistributionAllowed) {
            return "Package manifest indicates binary redistribution is not permitted under ${manifest.licenseId}."
        }
        if (Build.VERSION.SDK_INT < manifest.minAndroidApi) {
            return "Requires Android API ${manifest.minAndroidApi}+ (device is API ${Build.VERSION.SDK_INT})."
        }
        val maxApi = manifest.maxAndroidApi
        if (maxApi != null && Build.VERSION.SDK_INT > maxApi) {
            return "Supports up to Android API $maxApi (device is API ${Build.VERSION.SDK_INT})."
        }
        if (manifest.backendApiVersion != BACKEND_API_VERSION) {
            return "Incompatible backend API version ${manifest.backendApiVersion} (expected $BACKEND_API_VERSION)."
        }
        if (manifest.supportedAbis.none { it in Build.SUPPORTED_ABIS }) {
            return "Incompatible ABI. Package supports ${manifest.supportedAbis.joinToString()}, device supports ${Build.SUPPORTED_ABIS.joinToString()}."
        }
        val installed = listInstalled(context)
        for (dep in manifest.dependencies) {
            val match = installed.firstOrNull { it.packageId == dep.packageId }
                ?: return "Missing required dependency: ${dep.packageId} (>= ${dep.minVersion})."
            if (compareSemver(match.version, dep.minVersion) < 0) {
                return "Dependency ${dep.packageId} version ${match.version} is older than required ${dep.minVersion}."
            }
        }
        return null
    }

    /**
     * Downloads, verifies SHA-256 + ECDSA signature (fail-closed), extracts atomically,
     * and commits the package record with rollback support on failure.
     */
    fun downloadAndInstall(
        context: Context,
        manifest: PackageManifest,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): PackageInstallResult {
        val manifestError = validateManifest(manifest, context)
        if (manifestError != null) return PackageInstallResult.Rejected(manifestError)

        val trustedPubKeyB64 = trustedPublisherPublicKeys[manifest.publisher]
            ?: return PackageInstallResult.Rejected(
                "No trusted public signing key is pinned for publisher \"${manifest.publisher}\". " +
                    "Crossworlds refuses to download or execute unverified native binaries."
            )

        val stageRoot = File(context.cacheDir, "pkg_dl_${System.currentTimeMillis()}").apply { mkdirs() }
        val archiveFile = File(stageRoot, "package.zip")
        return try {
            val url = URL(manifest.downloadUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false // Prevent HTTPS -> HTTP downgrade
                requestMethod = "GET"
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return PackageInstallResult.Rejected("Download failed with HTTP $code.")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val buf = ByteArray(16 * 1024)
            conn.inputStream.use { input ->
                FileOutputStream(archiveFile).use { out ->
                    while (true) {
                        val r = input.read(buf)
                        if (r == -1) break
                        total += r
                        if (total > MAX_ARCHIVE_BYTES) {
                            return PackageInstallResult.Rejected("Package exceeds maximum allowed download size.")
                        }
                        digest.update(buf, 0, r)
                        out.write(buf, 0, r)
                        onProgress(total, manifest.sizeBytes)
                    }
                    out.fd.sync()
                }
            }
            conn.disconnect()

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(manifest.sha256, ignoreCase = true)) {
                return PackageInstallResult.Rejected("SHA-256 verification failed. Expected ${manifest.sha256.take(12)}…, got ${actualSha.take(12)}….")
            }

            val sigOk = verifyEcdsaSignature(archiveFile, manifest.signatureBase64, trustedPubKeyB64)
            if (!sigOk) {
                return PackageInstallResult.Rejected("Cryptographic signature verification failed.")
            }

            commitVerifiedArchive(context, manifest, archiveFile, actualSha, verifiedSig = true)
        } catch (e: Exception) {
            PackageInstallResult.Rejected(e.message ?: "Package download/install failed.")
        } finally {
            SafeFileOps.deleteRecursively(stageRoot, allowedRoot = context.cacheDir)
        }
    }

    private fun commitVerifiedArchive(
        context: Context,
        manifest: PackageManifest,
        archiveFile: File,
        sha256: String,
        verifiedSig: Boolean
    ): PackageInstallResult {
        lock.lock()
        try {
            val pkgParent = File(packagesRoot(context), manifest.packageId).apply { mkdirs() }
            val stageDir = File(pkgParent, "${manifest.version}.cw_tmp").apply {
                if (exists()) SafeFileOps.deleteRecursively(this, allowedRoot = pkgParent)
                mkdirs()
            }
            val finalDir = File(pkgParent, manifest.version)
            val canonicalStage = stageDir.canonicalFile

            var entryCount = 0
            var totalBytes = 0L
            val buf = ByteArray(8192)
            archiveFile.inputStream().use { raw ->
                ZipInputStream(raw).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.isDirectory) {
                            zip.closeEntry()
                            continue
                        }
                        val name = entry.name
                        if (name.startsWith("/") || name.contains("\\") || name.contains("..")) {
                            SafeFileOps.deleteRecursively(stageDir, allowedRoot = pkgParent)
                            return PackageInstallResult.Rejected("Archive contains unsafe path entry.")
                        }
                        entryCount++
                        if (entryCount > MAX_ZIP_ENTRIES) {
                            SafeFileOps.deleteRecursively(stageDir, allowedRoot = pkgParent)
                            return PackageInstallResult.Rejected("Archive exceeds maximum entry count.")
                        }
                        val outFile = File(stageDir, name).canonicalFile
                        if (!outFile.path.startsWith(canonicalStage.path + File.separator)) {
                            SafeFileOps.deleteRecursively(stageDir, allowedRoot = pkgParent)
                            return PackageInstallResult.Rejected("Archive entry escapes install directory.")
                        }
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val r = zip.read(buf)
                                if (r == -1) break
                                totalBytes += r
                                if (totalBytes > MAX_ARCHIVE_BYTES) {
                                    SafeFileOps.deleteRecursively(stageDir, allowedRoot = pkgParent)
                                    return PackageInstallResult.Rejected("Extracted package exceeds size limit.")
                                }
                                fos.write(buf, 0, r)
                            }
                            fos.fd.sync()
                        }
                        zip.closeEntry()
                    }
                }
            }

            val existing = listInstalled(context).toMutableList()
            val prevRecord = existing.firstOrNull { it.packageId == manifest.packageId }
            val backupDir = if (finalDir.exists()) File(pkgParent, "${manifest.version}.cw_bak") else null
            if (backupDir != null) {
                if (backupDir.exists()) SafeFileOps.deleteRecursively(backupDir, allowedRoot = pkgParent)
                if (!finalDir.renameTo(backupDir)) {
                    SafeFileOps.deleteRecursively(stageDir, allowedRoot = pkgParent)
                    return PackageInstallResult.Rejected("Could not prepare rollback snapshot for existing version.")
                }
            }

            if (!stageDir.renameTo(finalDir)) {
                backupDir?.renameTo(finalDir)
                SafeFileOps.deleteRecursively(stageDir, allowedRoot = pkgParent)
                return PackageInstallResult.Rejected("Atomic installation swap failed; rolled back.")
            }
            if (backupDir != null) {
                SafeFileOps.deleteRecursively(backupDir, allowedRoot = pkgParent)
            }

            val record = InstalledPackageRecord(
                packageId = manifest.packageId,
                version = manifest.version,
                publisher = manifest.publisher,
                packageType = manifest.packageType,
                sha256 = sha256,
                licenseId = manifest.licenseId,
                sourceRepository = manifest.sourceRepository,
                releaseNotes = manifest.releaseNotes,
                installPath = finalDir.absolutePath,
                installedAtMs = System.currentTimeMillis(),
                verifiedSignature = verifiedSig,
                dependencies = manifest.dependencies,
                previousVersion = prevRecord?.version?.takeIf { it != manifest.version }
            )
            existing.removeAll { it.packageId == manifest.packageId }
            existing.add(record)
            saveInstalledIndex(context, existing)
            appendHistory(
                context,
                PackageVersionHistoryEntry(
                    packageId = record.packageId,
                    version = record.version,
                    installedAtMs = record.installedAtMs,
                    action = if (prevRecord == null) "installed" else "updated"
                )
            )
            return PackageInstallResult.Installed(record)
        } finally {
            lock.unlock()
        }
    }

    fun rollbackPackage(context: Context, packageId: String): PackageInstallResult {
        lock.lock()
        try {
            val all = listInstalled(context).toMutableList()
            val current = all.firstOrNull { it.packageId == packageId }
                ?: return PackageInstallResult.Rejected("Package $packageId is not installed.")
            val prevVer = current.previousVersion
                ?: return PackageInstallResult.Rejected("No previous version is retained for rollback.")
            val prevDir = File(packagesRoot(context), "$packageId/$prevVer")
            if (!prevDir.exists()) {
                return PackageInstallResult.Rejected("Rollback target directory ($prevVer) is missing.")
            }
            val updated = current.copy(
                version = prevVer,
                installPath = prevDir.absolutePath,
                previousVersion = null,
                installedAtMs = System.currentTimeMillis()
            )
            all.removeAll { it.packageId == packageId }
            all.add(updated)
            saveInstalledIndex(context, all)
            appendHistory(
                context,
                PackageVersionHistoryEntry(packageId, prevVer, updated.installedAtMs, "rolled_back")
            )
            return PackageInstallResult.Installed(updated)
        } finally {
            lock.unlock()
        }
    }

    fun removePackage(context: Context, packageId: String): PackageInstallResult {
        lock.lock()
        try {
            val all = listInstalled(context).toMutableList()
            val target = all.firstOrNull { it.packageId == packageId }
                ?: return PackageInstallResult.Rejected("Package not installed.")
            val dependents = all.filter { rec ->
                rec.packageId != packageId && rec.dependencies.any { it.packageId == packageId }
            }
            if (dependents.isNotEmpty()) {
                return PackageInstallResult.Rejected(
                    "Cannot remove $packageId: required by ${dependents.joinToString { it.packageId }}."
                )
            }
            val root = packagesRoot(context)
            runCatching { SafeFileOps.deleteRecursively(File(root, packageId), allowedRoot = root) }
            all.removeAll { it.packageId == packageId }
            saveInstalledIndex(context, all)
            appendHistory(
                context,
                PackageVersionHistoryEntry(target.packageId, target.version, System.currentTimeMillis(), "removed")
            )
            return PackageInstallResult.Installed(target)
        } finally {
            lock.unlock()
        }
    }

    fun compareSemver(a: String, b: String): Int {
        val pa = parseSemverCore(a) ?: return -1
        val pb = parseSemverCore(b) ?: return 1
        for (i in 0..2) {
            if (pa[i] != pb[i]) return pa[i].compareTo(pb[i])
        }
        return 0
    }

    private fun parseSemverCore(v: String): IntArray? {
        val m = semverRegex.matchEntire(v.trim()) ?: return null
        return intArrayOf(
            m.groupValues[1].toIntOrNull() ?: return null,
            m.groupValues[2].toIntOrNull() ?: return null,
            m.groupValues[3].toIntOrNull() ?: return null
        )
    }

    private fun verifyEcdsaSignature(file: File, sigB64: String, pubKeyB64: String): Boolean {
        return try {
            val pubBytes = Base64.decode(pubKeyB64, Base64.DEFAULT)
            val sigBytes = Base64.decode(sigB64, Base64.DEFAULT)
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(pubBytes))
            val verifier = Signature.getInstance("SHA256withECDSA").apply {
                initVerify(key)
            }
            file.inputStream().use { stream ->
                val buf = ByteArray(8192)
                while (true) {
                    val r = stream.read(buf)
                    if (r == -1) break
                    verifier.update(buf, 0, r)
                }
            }
            verifier.verify(sigBytes)
        } catch (_: Exception) {
            false
        }
    }

    private fun parseDependencies(arr: JSONArray?): List<PackageDependency> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("packageId").trim()
                val minVer = obj.optString("minVersion", "0.0.0").trim()
                if (id.isNotEmpty()) add(PackageDependency(id, minVer))
            }
        }
    }

    private fun parseManifest(obj: JSONObject): PackageManifest? {
        val type = BackendPackageType.fromKey(obj.optString("packageType")) ?: return null
        val abisArr = obj.optJSONArray("supportedAbis") ?: return null
        val abis = buildList {
            for (i in 0 until abisArr.length()) {
                abisArr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }
        return PackageManifest(
            packageId = obj.optString("packageId").trim(),
            version = obj.optString("version").trim(),
            publisher = obj.optString("publisher").trim(),
            packageType = type,
            downloadUrl = obj.optString("downloadUrl").trim(),
            sizeBytes = obj.optLong("sizeBytes", -1L),
            sha256 = obj.optString("sha256").trim(),
            signatureBase64 = obj.optString("signatureBase64").trim(),
            minAndroidApi = obj.optInt("minAndroidApi", 26),
            maxAndroidApi = if (obj.has("maxAndroidApi") && !obj.isNull("maxAndroidApi")) obj.optInt("maxAndroidApi") else null,
            supportedAbis = abis,
            minCrossworldsVersion = obj.optString("minCrossworldsVersion", "0.1.0").trim(),
            backendApiVersion = obj.optInt("backendApiVersion", -1),
            dependencies = parseDependencies(obj.optJSONArray("dependencies")),
            licenseId = obj.optString("licenseId").trim(),
            sourceRepository = obj.optString("sourceRepository").trim(),
            releaseNotes = obj.optString("releaseNotes").trim(),
            redistributionAllowed = obj.optBoolean("redistributionAllowed", true)
        )
    }

    private fun manifestToJson(m: PackageManifest): JSONObject = JSONObject().apply {
        put("packageId", m.packageId)
        put("version", m.version)
        put("publisher", m.publisher)
        put("packageType", m.packageType.key)
        put("downloadUrl", m.downloadUrl)
        put("sizeBytes", m.sizeBytes)
        put("sha256", m.sha256)
        put("signatureBase64", m.signatureBase64)
        put("minAndroidApi", m.minAndroidApi)
        if (m.maxAndroidApi != null) put("maxAndroidApi", m.maxAndroidApi)
        put("supportedAbis", JSONArray(m.supportedAbis))
        put("minCrossworldsVersion", m.minCrossworldsVersion)
        put("backendApiVersion", m.backendApiVersion)
        put("dependencies", JSONArray().apply {
            m.dependencies.forEach { d ->
                put(JSONObject().apply {
                    put("packageId", d.packageId)
                    put("minVersion", d.minVersion)
                })
            }
        })
        put("licenseId", m.licenseId)
        put("sourceRepository", m.sourceRepository)
        put("releaseNotes", m.releaseNotes)
        put("redistributionAllowed", m.redistributionAllowed)
    }

    private fun saveInstalledIndex(context: Context, records: List<InstalledPackageRecord>) {
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(JSONObject().apply {
                put("packageId", r.packageId)
                put("version", r.version)
                put("publisher", r.publisher)
                put("packageType", r.packageType.key)
                put("sha256", r.sha256)
                put("licenseId", r.licenseId)
                put("sourceRepository", r.sourceRepository)
                put("releaseNotes", r.releaseNotes)
                put("installPath", r.installPath)
                put("installedAtMs", r.installedAtMs)
                put("verifiedSignature", r.verifiedSignature)
                if (!r.previousVersion.isNullOrBlank()) put("previousVersion", r.previousVersion)
                put("dependencies", JSONArray().apply {
                    r.dependencies.forEach { d ->
                        put(JSONObject().apply {
                            put("packageId", d.packageId)
                            put("minVersion", d.minVersion)
                        })
                    }
                })
            })
        }
        writeAtomic(indexFile(context), arr.toString(2))
    }

    private fun appendHistory(context: Context, entry: PackageVersionHistoryEntry) {
        val list = listHistory(context).toMutableList()
        list.add(0, entry)
        val arr = JSONArray()
        list.take(100).forEach { h ->
            arr.put(JSONObject().apply {
                put("packageId", h.packageId)
                put("version", h.version)
                put("installedAtMs", h.installedAtMs)
                put("action", h.action)
            })
        }
        writeAtomic(historyFile(context), arr.toString(2))
    }

    private fun writeAtomic(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.cw_tmp")
        FileOutputStream(tmp).use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (tmp.renameTo(target)) return
        val bak = File(target.parentFile, "${target.name}.cw_bak")
        val had = target.exists()
        if (had) {
            if (bak.exists()) bak.delete()
            target.renameTo(bak)
        }
        if (tmp.renameTo(target)) {
            bak.delete()
        } else {
            if (had) bak.renameTo(target)
            tmp.delete()
        }
    }
}
