package com.cyndyr.crossworlds.data

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class PeBinaryInfo(
    val isValidPe: Boolean,
    val formatLabel: String? = null,      // "PE32" or "PE32+"
    val architectureLabel: String? = null, // "x86 (32-bit)", "x86_64 (64-bit)", "ARM64", etc.
    val subsystemLabel: String? = null,    // "Windows GUI", "Windows Console", etc.
    val isDotNet: Boolean = false,
    val isDll: Boolean = false,
    val sectionCount: Int = 0,
    val entryPointRva: Long = 0L,
    val error: String? = null
) {
    fun summaryParts(): List<String> = buildList {
        formatLabel?.let { add(it) }
        architectureLabel?.let { add(it) }
        if (isDotNet) add(".NET") else if (isValidPe) add("Native")
        subsystemLabel?.let {
            if (it == "Windows GUI") add("GUI") else if (it == "Windows Console") add("Console")
        }
    }
}

/**
 * Pure-Kotlin, read-only Windows PE (Portable Executable) header parser.
 * Never loads or executes external binaries — reads only small header bytes
 * (MZ DOS header, PE signature, COFF header, Optional Header, CLR directory).
 */
internal object PeExecutableInspector {

    private const val MAX_HEADER_BYTES = 64 * 1024
    private const val IMAGE_FILE_DLL = 0x2000

    fun parse(stream: InputStream): PeBinaryInfo {
        return try {
            val bytes = readUpTo(stream, MAX_HEADER_BYTES)
            parseBytes(bytes)
        } catch (e: Exception) {
            PeBinaryInfo(isValidPe = false, error = e.message ?: "Unreadable header")
        }
    }

    fun parseBytes(bytes: ByteArray): PeBinaryInfo {
        if (bytes.size < 64) {
            return PeBinaryInfo(isValidPe = false, error = "File too small for DOS/PE header")
        }
        // Check "MZ" magic
        if (bytes[0] != 0x4D.toByte() || bytes[1] != 0x5A.toByte()) {
            return PeBinaryInfo(isValidPe = false, error = "Missing MZ executable signature")
        }

        val peOffset = readUInt32LE(bytes, 0x3C).toInt()
        if (peOffset < 64 || peOffset + 24 > bytes.size) {
            return PeBinaryInfo(isValidPe = false, error = "Invalid or truncated PE header offset")
        }

        // Check "PE\0\0"
        if (bytes[peOffset] != 0x50.toByte() ||
            bytes[peOffset + 1] != 0x45.toByte() ||
            bytes[peOffset + 2] != 0x00.toByte() ||
            bytes[peOffset + 3] != 0x00.toByte()
        ) {
            return PeBinaryInfo(isValidPe = false, error = "Missing PE signature")
        }

        val coffOffset = peOffset + 4
        val machine = readUInt16LE(bytes, coffOffset)
        val sectionCount = readUInt16LE(bytes, coffOffset + 2)
        val optHeaderSize = readUInt16LE(bytes, coffOffset + 16)
        val characteristics = readUInt16LE(bytes, coffOffset + 18)

        val archLabel = when (machine) {
            0x014C -> "x86 (32-bit)"
            0x8664 -> "x86_64 (64-bit)"
            0x01C0, 0x01C4 -> "ARM (32-bit)"
            0xAA64 -> "ARM64"
            0x0200 -> "IA-64"
            else -> "Machine 0x${machine.toString(16).uppercase()}"
        }

        val optOffset = coffOffset + 20
        if (optHeaderSize < 2 || optOffset + 2 > bytes.size) {
            return PeBinaryInfo(
                isValidPe = true,
                architectureLabel = archLabel,
                isDll = (characteristics and IMAGE_FILE_DLL) != 0,
                sectionCount = sectionCount
            )
        }

        val optMagic = readUInt16LE(bytes, optOffset)
        val isPe32Plus = optMagic == 0x20B
        val formatLabel = when (optMagic) {
            0x10B -> "PE32"
            0x20B -> "PE32+"
            else -> "PE (0x${optMagic.toString(16).uppercase()})"
        }

        val entryPointRva = if (optOffset + 20 <= bytes.size) {
            readUInt32LE(bytes, optOffset + 16)
        } else 0L

        val subsystemCode = if (optOffset + 70 <= bytes.size) {
            readUInt16LE(bytes, optOffset + 68)
        } else -1

        val subsystemLabel = when (subsystemCode) {
            1 -> "Native"
            2 -> "Windows GUI"
            3 -> "Windows Console"
            9 -> "Windows CE GUI"
            10 -> "EFI Application"
            14 -> "Xbox"
            else -> null
        }

        // Data Directory #14 (index 14, 0-based) is the CLR Runtime Header (.NET)
        val numRvaOffset = if (isPe32Plus) optOffset + 108 else optOffset + 92
        val dataDirStart = if (isPe32Plus) optOffset + 112 else optOffset + 96
        var isDotNet = false
        if (numRvaOffset + 4 <= bytes.size) {
            val numRvas = readUInt32LE(bytes, numRvaOffset)
            val clrOffset = dataDirStart + 14 * 8
            if (numRvas > 14 && clrOffset + 8 <= bytes.size) {
                val clrRva = readUInt32LE(bytes, clrOffset)
                val clrSize = readUInt32LE(bytes, clrOffset + 4)
                isDotNet = clrRva > 0L && clrSize > 0L
            }
        }

        return PeBinaryInfo(
            isValidPe = true,
            formatLabel = formatLabel,
            architectureLabel = archLabel,
            subsystemLabel = subsystemLabel,
            isDotNet = isDotNet,
            isDll = (characteristics and IMAGE_FILE_DLL) != 0,
            sectionCount = sectionCount,
            entryPointRva = entryPointRva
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

    private fun readUInt16LE(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF

    private fun readUInt32LE(bytes: ByteArray, offset: Int): Long =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL
}
