package com.cyndyr.crossworlds.runtime

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Shared device hardware, ABI, OpenGL ES, Vulkan, and memory capability probe
 * used by Crossworlds Portal and the in-game Runtime & Performance diagnostics.
 */
internal data class DeviceGraphicsCapabilities(
    val supportedAbis: List<String>,
    val isArm64: Boolean,
    val glesVersionMajor: Int,
    val glesVersionMinor: Int,
    val hasVulkan: Boolean,
    val vulkanHardwareLevel: Int,
    val vulkanVersionRaw: Int,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val cpuCores: Int
) {
    val glesLabel: String get() = "OpenGL ES $glesVersionMajor.$glesVersionMinor"

    val vulkanLabel: String
        get() = if (!hasVulkan) {
            "Unavailable"
        } else {
            val maj = (vulkanVersionRaw ushr 22) and 0x3FF
            val min = (vulkanVersionRaw ushr 12) and 0x3FF
            val pat = vulkanVersionRaw and 0xFFF
            "Vulkan $maj.$min.$pat (level $vulkanHardwareLevel)"
        }

    companion object {
        fun probe(context: Context): DeviceGraphicsCapabilities {
            val pm = context.packageManager
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val glVersion = am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0x00020000
            val glMajor = (glVersion ushr 16) and 0xFFFF
            val glMinor = glVersion and 0xFFFF
            val hasVk = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
            val vkLevel = if (hasVk) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val info = pm.systemAvailableFeatures.firstOrNull {
                        it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL
                    }
                    info?.version ?: 0
                } else 0
            } else -1
            val vkVer = if (hasVk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                pm.systemAvailableFeatures.firstOrNull {
                    it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION
                }?.version ?: 0
            } else 0
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val abis = Build.SUPPORTED_ABIS.toList()
            return DeviceGraphicsCapabilities(
                supportedAbis = abis,
                isArm64 = abis.contains("arm64-v8a"),
                glesVersionMajor = glMajor,
                glesVersionMinor = glMinor,
                hasVulkan = hasVk,
                vulkanHardwareLevel = vkLevel,
                vulkanVersionRaw = vkVer,
                totalRamMb = memInfo.totalMem / (1024L * 1024L),
                availableRamMb = memInfo.availMem / (1024L * 1024L),
                cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            )
        }
    }
}
