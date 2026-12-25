package com.cyndyr.crossworlds.runtime

import com.cyndyr.crossworlds.data.SafeFileOps
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/**
 * Live save file inspector and character stat modifier for running GameMaker games
 * (with first-class support for Undertale, Deltarune Chapter 1-5+, and generic INI saves).
 */
internal object GameStatEditor {

    data class CharacterStats(
        var name: String = "Player",
        var lv: Int = 1,
        var currentHp: Int = 20,
        var maxHp: Int = 20,
        var attack: Int = 10,
        var defense: Int = 10,
        var gold: Int = 0,
        var exp: Int = 0,
        var magic: Int? = null,
        var kills: Int? = null,
        var room: Int? = null,
        val isDeltarune: Boolean = false,
        val isUndertale: Boolean = false,
        val rawLineCount: Int = 0
    ) {
        fun applyFullHeal() {
            currentHp = maxHp
        }

        fun applyGodMode(hpVal: Int = 999, statVal: Int = 99) {
            maxHp = hpVal
            currentHp = hpVal
            attack = statVal
            defense = statVal
            magic?.let { magic = statVal }
        }

        fun applyMaxGold(goldVal: Int = 99999) {
            gold = goldVal
        }

        fun applyMaxLevel(maxLv: Int = 20) {
            lv = maxLv
            if (isUndertale) {
                exp = 99999
                maxHp = 99
                currentHp = 99
            }
        }

        fun applyPacifistReset() {
            kills = 0
            if (isUndertale) {
                lv = 1
                exp = 0
                maxHp = 20
                currentHp = 20
            }
        }
    }

    /**
     * Finds candidate save files in the game's durable save directory.
     */
    fun findSaveFiles(saveDir: File): List<File> {
        if (!saveDir.exists() || !saveDir.isDirectory) return emptyList()
        val all = saveDir.listFiles() ?: return emptyList()
        return all.filter { f ->
            f.isFile && (
                f.name.startsWith("file", ignoreCase = true) ||
                f.name.endsWith(".ini", ignoreCase = true) ||
                f.name.endsWith(".sav", ignoreCase = true) ||
                f.name.endsWith(".save", ignoreCase = true) ||
                f.name.endsWith(".dat", ignoreCase = true) ||
                f.name.endsWith(".json", ignoreCase = true) ||
                f.name.endsWith(".txt", ignoreCase = true)
            )
        }.sortedWith(
            compareBy<File>(
                { if (it.name.startsWith("filech", ignoreCase = true)) 0 else if (it.name.startsWith("file", ignoreCase = true)) 1 else 2 },
                { it.name.lowercase() }
            )
        )
    }

    /**
     * Parses a save file into CharacterStats if recognized as Undertale or Deltarune line-based save.
     */
    fun readCharacterStats(file: File): CharacterStats? {
        if (!file.exists() || !file.isFile || file.length() > 512 * 1024L) return null
        val lines = try {
            file.readLines(StandardCharsets.UTF_8).toMutableList()
        } catch (_: Exception) {
            return null
        }
        if (lines.size < 11) return null

        val name = file.name.lowercase()
        val isDeltarune = name.startsWith("filech")
        val isUndertale = name == "file0" || name == "file9" || (!isDeltarune && lines.size >= 12)

        return try {
            if (isDeltarune) {
                // Deltarune structure:
                // 0: Name, 1: LV, 2: MaxHP, 3: CurHP, 4: AT, 5: DF, 6: Mag, ... 9/10: Gold/D$
                val charName = lines.getOrNull(0)?.trim().orEmpty().ifBlank { "Kris" }
                val lv = lines.getOrNull(1)?.trim()?.toIntOrNull() ?: 1
                val maxHp = lines.getOrNull(2)?.trim()?.toIntOrNull() ?: 90
                val curHp = lines.getOrNull(3)?.trim()?.toIntOrNull() ?: maxHp
                val at = lines.getOrNull(4)?.trim()?.toIntOrNull() ?: 10
                val df = lines.getOrNull(5)?.trim()?.toIntOrNull() ?: 2
                val mag = lines.getOrNull(6)?.trim()?.toIntOrNull() ?: 0
                val gold = lines.getOrNull(9)?.trim()?.toIntOrNull()
                    ?: lines.getOrNull(10)?.trim()?.toIntOrNull() ?: 0

                CharacterStats(
                    name = charName,
                    lv = lv,
                    currentHp = curHp,
                    maxHp = maxHp,
                    attack = at,
                    defense = df,
                    gold = gold,
                    exp = 0,
                    magic = mag,
                    kills = null,
                    isDeltarune = true,
                    isUndertale = false,
                    rawLineCount = lines.size
                )
            } else {
                // Undertale structure:
                // 0: Name, 1: LV, 2: MaxHP, 3: MaxHP, 4: CurHP, 5: AT, 6: Weapon AT, 7: DF, 8: Armor DF, 9: EXP, 10: Gold, 11: Kills
                val charName = lines.getOrNull(0)?.trim().orEmpty().ifBlank { "Frisk" }
                val lv = lines.getOrNull(1)?.trim()?.toIntOrNull() ?: 1
                val maxHp = lines.getOrNull(2)?.trim()?.toIntOrNull() ?: 20
                val curHp = lines.getOrNull(4)?.trim()?.toIntOrNull() ?: maxHp
                val at = lines.getOrNull(5)?.trim()?.toIntOrNull() ?: 10
                val df = lines.getOrNull(7)?.trim()?.toIntOrNull() ?: 10
                val exp = lines.getOrNull(9)?.trim()?.toIntOrNull() ?: 0
                val gold = lines.getOrNull(10)?.trim()?.toIntOrNull() ?: 0
                val kills = lines.getOrNull(11)?.trim()?.toIntOrNull() ?: 0
                val room = lines.getOrNull(547)?.trim()?.toIntOrNull()

                CharacterStats(
                    name = charName,
                    lv = lv,
                    currentHp = curHp,
                    maxHp = maxHp,
                    attack = at,
                    defense = df,
                    gold = gold,
                    exp = exp,
                    magic = null,
                    kills = kills,
                    room = room,
                    isDeltarune = false,
                    isUndertale = true,
                    rawLineCount = lines.size
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Atomically updates character stats into the given save file.
     */
    fun writeCharacterStats(file: File, stats: CharacterStats): Boolean {
        if (!file.exists() || !file.isFile) return false
        val lines = try {
            file.readLines(StandardCharsets.UTF_8).toMutableList()
        } catch (_: Exception) {
            return false
        }
        if (lines.size < 11) return false

        try {
            if (stats.isDeltarune) {
                if (lines.size > 0 && stats.name.isNotBlank()) lines[0] = stats.name
                if (lines.size > 1) lines[1] = stats.lv.toString()
                if (lines.size > 2) lines[2] = stats.maxHp.toString()
                if (lines.size > 3) lines[3] = stats.currentHp.toString()
                if (lines.size > 4) lines[4] = stats.attack.toString()
                if (lines.size > 5) lines[5] = stats.defense.toString()
                if (lines.size > 6 && stats.magic != null) lines[6] = stats.magic.toString()
                if (lines.size > 9) lines[9] = stats.gold.toString()
            } else {
                if (lines.size > 0 && stats.name.isNotBlank()) lines[0] = stats.name
                if (lines.size > 1) lines[1] = stats.lv.toString()
                if (lines.size > 2) lines[2] = stats.maxHp.toString()
                if (lines.size > 3) lines[3] = stats.maxHp.toString()
                if (lines.size > 4) lines[4] = stats.currentHp.toString()
                if (lines.size > 5) lines[5] = stats.attack.toString()
                if (lines.size > 7) lines[7] = stats.defense.toString()
                if (lines.size > 9) lines[9] = stats.exp.toString()
                if (lines.size > 10) lines[10] = stats.gold.toString()
                if (lines.size > 11 && stats.kills != null) lines[11] = stats.kills.toString()
                if (stats.room != null && lines.size > 547) lines[547] = stats.room.toString()
            }

            val tmp = File(file.parentFile, "${file.name}.tmp_${System.currentTimeMillis()}")
            tmp.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                lines.forEach { line ->
                    writer.write(line)
                    writer.newLine()
                }
            }
            return if (tmp.renameTo(file)) {
                true
            } else {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
                true
            }
        } catch (_: Exception) {
            return false
        }
    }

    /**
     * Parses INI files into [Section -> [Key -> Value]].
     */
    fun readIni(file: File): Map<String, MutableMap<String, String>> {
        val result = mutableMapOf<String, MutableMap<String, String>>()
        if (!file.exists() || !file.isFile) return result
        var currentSection = "General"
        try {
            file.forEachLine(StandardCharsets.UTF_8) { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith(";") || trimmed.startsWith("#")) return@forEachLine
                if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                    currentSection = trimmed.substring(1, trimmed.length - 1).trim()
                } else if (trimmed.contains("=")) {
                    val eq = trimmed.indexOf('=')
                    val key = trimmed.substring(0, eq).trim()
                    val value = trimmed.substring(eq + 1).trim()
                    result.computeIfAbsent(currentSection) { mutableMapOf() }[key] = value
                }
            }
        } catch (_: Exception) {}
        return result
    }

    /**
     * Atomically writes INI sections back to disk.
     */
    fun writeIni(file: File, sections: Map<String, Map<String, String>>): Boolean {
        val tmp = File(file.parentFile, "${file.name}.tmp_${System.currentTimeMillis()}")
        return try {
            tmp.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                sections.forEach { (sec, entries) ->
                    writer.write("[$sec]")
                    writer.newLine()
                    entries.forEach { (k, v) ->
                        writer.write("$k=$v")
                        writer.newLine()
                    }
                    writer.newLine()
                }
            }
            if (tmp.renameTo(file)) {
                true
            } else {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
                true
            }
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }
}
