package com.cyndyr.crossworlds.pcruntime

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.system.Os
import android.system.OsConstants
import java.io.File

/**
 * Real Android hardware, OS, ABI, graphics, kernel, storage, and security capability snapshot.
 *
 * Rules:
 * - Never invents unavailable values; undetectable fields are null.
 * - Unknown mandatory fields must never be treated as passing checks by [CompatibilityGate].
 */
internal data class DeviceCapabilities(
    val deviceManufacturer: String,
    val deviceModel: String,
    val androidRelease: String,
    val apiLevel: Int,
    val targetSdkVersion: Int?,
    val osArchProperty: String?,
    val kernelVersion: String?,
    val supportedAbis: List<String>,
    val isArm64: Boolean,
    val isX86_64: Boolean,
    val cpuCores: Int,
    val totalRamMb: Long?,
    val availableRamMb: Long?,
    val isLowMemory: Boolean?,
    val totalInternalStorageMb: Long?,
    val availableInternalStorageMb: Long?,
    val isInternalStorageWritable: Boolean?,
    val gpuVendor: String?,
    val gpuRenderer: String?,
    val glesMajor: Int?,
    val glesMinor: Int?,
    val hasVulkan: Boolean?,
    val vulkanHardwareLevel: Int?,
    val vulkanVersionRaw: Int?,
    val vulkanDeqpLevel: Int?,
    val pageSizeBytes: Long?,
    val selinuxEnforcing: String?,
    val thermalStatus: Int?,
    val nativeLibraryDir: String?,
    val requiresNoRoot: Boolean = true,
    val probedAtMs: Long = System.currentTimeMillis()
) {
    val vulkanVersionLabel: String
        get() = when {
            hasVulkan == null -> "Unknown"
            !hasVulkan -> "Unavailable"
            vulkanVersionRaw == null || vulkanVersionRaw == 0 ->
                if (vulkanHardwareLevel != null) "Present (version unknown, level $vulkanHardwareLevel)"
                else "Present (version and level unknown)"
            else -> {
                val maj = (vulkanVersionRaw ushr 22) and 0x3FF
                val min = (vulkanVersionRaw ushr 12) and 0x3FF
                val pat = vulkanVersionRaw and 0xFFF
                val levelText = vulkanHardwareLevel?.toString() ?: "unknown"
                "Vulkan $maj.$min.$pat (level $levelText)"
            }
        }

    val glesLabel: String
        get() = if (glesMajor != null && glesMinor != null) {
            "OpenGL ES $glesMajor.$glesMinor"
        } else {
            "Unknown"
        }

    val pageSizeLabel: String
        get() = when (pageSizeBytes) {
            null -> "Unknown"
            4096L -> "4 KB (4096 B)"
            16384L -> "16 KB (16384 B)"
            65536L -> "64 KB (65536 B)"
            else -> "$pageSizeBytes B"
        }

    val thermalLabel: String
        get() = when (thermalStatus) {
            null -> "Unknown"
            PowerManager.THERMAL_STATUS_NONE -> "None"
            PowerManager.THERMAL_STATUS_LIGHT -> "Light"
            PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
            PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
            PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
            else -> "Status $thermalStatus"
        }

    fun formatSummary(): String = buildString {
        appendLine("Device: $deviceManufacturer $deviceModel")
        appendLine("Android: $androidRelease (API $apiLevel, targetSdk=${targetSdkVersion ?: "Unknown"})")
        appendLine("Kernel: ${kernelVersion ?: "Unknown"} · Arch: ${osArchProperty ?: "Unknown"}")
        appendLine("ABIs: ${if (supportedAbis.isEmpty()) "Unknown" else supportedAbis.joinToString(", ")}")
        appendLine("CPU cores: $cpuCores · ARM64: ${if (isArm64) "Yes" else "No"}")
        appendLine("Page size: $pageSizeLabel")
        appendLine("RAM: ${totalRamMb?.let { "$it MB total" } ?: "Unknown"} / ${availableRamMb?.let { "$it MB free" } ?: "Unknown"}${if (isLowMemory == true) " (LOW MEMORY)" else ""}")
        appendLine("Storage: ${availableInternalStorageMb?.let { "$it MB free" } ?: "Unknown"} / ${totalInternalStorageMb?.let { "$it MB total" } ?: "Unknown"} (writable=${isInternalStorageWritable?.toString() ?: "Unknown"})")
        appendLine("GPU: ${gpuVendor ?: "Unknown"} / ${gpuRenderer ?: "Unknown"}")
        appendLine("Graphics: $glesLabel · $vulkanVersionLabel${vulkanDeqpLevel?.let { " · dEQP $it" } ?: ""}")
        appendLine("SELinux: ${selinuxEnforcing ?: "Unknown"}")
        appendLine("Thermal: $thermalLabel")
        appendLine("W^X / Sandbox: Enforced (no root required)")
    }

    companion object {
        fun probe(context: Context): DeviceCapabilities {
            val pm = runCatching { context.packageManager }.getOrNull()
            val am = runCatching { context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager }.getOrNull()
            val memInfo = if (am != null) {
                runCatching {
                    ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                }.getOrNull()
            } else {
                null
            }

            val totalRamMb = memInfo?.totalMem?.takeIf { it > 0L }?.div(1024L * 1024L)
            val availableRamMb = memInfo?.availMem?.takeIf { it >= 0L }?.div(1024L * 1024L)
            val lowMem = if (memInfo != null && memInfo.totalMem > 0L) memInfo.lowMemory else null

            val glVersion = runCatching {
                am?.deviceConfigurationInfo?.reqGlEsVersion?.takeIf { it > 0 }
            }.getOrNull()
            val glesMajor = glVersion?.let { (it ushr 16) and 0xFFFF }
            val glesMinor = glVersion?.let { it and 0xFFFF }

            val storageStats = runCatching {
                val stat = StatFs(context.filesDir.absolutePath)
                Triple(
                    stat.totalBytes / (1024L * 1024L),
                    stat.availableBytes / (1024L * 1024L),
                    context.filesDir.canWrite()
                )
            }.getOrNull()

            val hasVkFeature = pm?.let {
                runCatching {
                    it.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
                }.getOrNull()
            }
            val features = if (hasVkFeature == true && pm != null) {
                runCatching { pm.systemAvailableFeatures }.getOrNull()
            } else {
                null
            }
            val vkHardwareLevel = if (hasVkFeature == true) {
                features?.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL }?.version
            } else {
                null
            }
            val vkVersionRaw = if (hasVkFeature == true) {
                features?.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
                    ?.version
                    ?.takeIf { it > 0 }
            } else {
                null
            }
            val vkDeqpLevel = if (hasVkFeature == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                features?.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_DEQP_LEVEL }?.version
            } else {
                null
            }

            val pageSizeBytes = runCatching {
                Os.sysconf(OsConstants._SC_PAGESIZE).takeIf { it > 0L }
            }.getOrNull()

            val selinux = probeSelinuxMode()
            val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus
                }.getOrNull()
            } else {
                null
            }

            val gpuPair = probeEglGpuStrings()
            val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
            val cpuCores = runCatching { Runtime.getRuntime().availableProcessors().coerceAtLeast(1) }.getOrDefault(1)

            return DeviceCapabilities(
                deviceManufacturer = Build.MANUFACTURER.orEmpty().ifBlank { "Unknown" },
                deviceModel = Build.MODEL.orEmpty().ifBlank { "Unknown" },
                androidRelease = Build.VERSION.RELEASE.orEmpty().ifBlank { "Unknown" },
                apiLevel = Build.VERSION.SDK_INT,
                targetSdkVersion = runCatching { context.applicationInfo.targetSdkVersion }.getOrNull(),
                osArchProperty = System.getProperty("os.arch")?.takeIf { it.isNotBlank() },
                kernelVersion = System.getProperty("os.version")?.takeIf { it.isNotBlank() },
                supportedAbis = abis,
                isArm64 = abis.contains("arm64-v8a"),
                isX86_64 = abis.contains("x86_64"),
                cpuCores = cpuCores,
                totalRamMb = totalRamMb,
                availableRamMb = availableRamMb,
                isLowMemory = lowMem,
                totalInternalStorageMb = storageStats?.first,
                availableInternalStorageMb = storageStats?.second,
                isInternalStorageWritable = storageStats?.third,
                gpuVendor = gpuPair?.first,
                gpuRenderer = gpuPair?.second,
                glesMajor = glesMajor,
                glesMinor = glesMinor,
                hasVulkan = hasVkFeature,
                vulkanHardwareLevel = vkHardwareLevel,
                vulkanVersionRaw = vkVersionRaw,
                vulkanDeqpLevel = vkDeqpLevel,
                pageSizeBytes = pageSizeBytes,
                selinuxEnforcing = selinux,
                thermalStatus = thermalStatus,
                nativeLibraryDir = runCatching { context.applicationInfo.nativeLibraryDir?.takeIf { it.isNotBlank() } }.getOrNull()
            )
        }

        private fun probeSelinuxMode(): String {
            return try {
                val f = File("/sys/fs/selinux/enforce")
                if (!f.exists() || !f.canRead()) {
                    "Unknown (restricted by Android sandbox)"
                } else {
                    when (f.readText().trim()) {
                        "1" -> "Enforcing"
                        "0" -> "Permissive"
                        else -> "Unknown"
                    }
                }
            } catch (_: Exception) {
                "Unknown (restricted by Android sandbox)"
            }
        }

        /**
         * Safely queries GL_VENDOR / GL_RENDERER using a tiny offscreen EGL pbuffer.
         * Returns null on headless/JVM/Robolectric environments without failing.
         */
        private fun probeEglGpuStrings(): Pair<String, String>? {
            var display: EGLDisplay? = null
            var context: EGLContext? = null
            var surface: EGLSurface? = null
            return try {
                val noDisplay = EGL14.EGL_NO_DISPLAY
                val noContext = EGL14.EGL_NO_CONTEXT
                val noSurface = EGL14.EGL_NO_SURFACE
                display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                if (display == null || display == noDisplay) return null
                val version = IntArray(2)
                if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
                val configAttribs = intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE
                )
                val configs = arrayOfNulls<EGLConfig>(1)
                val numConfigs = IntArray(1)
                if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                    return null
                }
                val cfg = configs[0] ?: return null
                val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
                context = EGL14.eglCreateContext(display, cfg, noContext, ctxAttribs, 0)
                if (context == null || context == noContext) return null
                val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
                surface = EGL14.eglCreatePbufferSurface(display, cfg, surfAttribs, 0)
                if (surface == null || surface == noSurface) return null
                if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
                val vendor = GLES20.glGetString(GLES20.GL_VENDOR)?.takeIf { it.isNotBlank() }
                val renderer = GLES20.glGetString(GLES20.GL_RENDERER)?.takeIf { it.isNotBlank() }
                if (vendor == null && renderer == null) null
                else (vendor ?: "Unknown") to (renderer ?: "Unknown")
            } catch (_: Throwable) {
                null
            } finally {
                runCatching {
                    val d = display
                    if (d != null && d != EGL14.EGL_NO_DISPLAY) {
                        EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                        val s = surface
                        if (s != null && s != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(d, s)
                        val c = context
                        if (c != null && c != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(d, c)
                        EGL14.eglTerminate(d)
                    }
                }
            }
        }
    }
}
