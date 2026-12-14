package com.github.kusa233.tablet.persistence

import java.nio.file.Files
import java.nio.file.Path

/** One numbered save slot found on disk. */
data class SlotInfo(
    val number: Int,
    val createdAt: String,
    val patientCount: Int,
)

/**
 * Numbered save slots: each slot is a directory saves/slot/<n>/ holding that
 * run's patients, blood results and level.json. Slots are addressed by
 * number ("SAVE #1") so the player can keep several parallel runs.
 */
object SaveSlots {

    /** Slot dirs live in saves/slot/<n>/. */
    fun slotDir(root: Path, number: Int): Path = root.resolve(number.toString())

    /** List every slot on disk, sorted by number. */
    fun list(root: Path): List<SlotInfo> {
        if (!Files.isDirectory(root)) return emptyList()
        val out = mutableListOf<SlotInfo>()
        Files.newDirectoryStream(root).use { stream ->
            for (dir in stream) {
                val number = dir.fileName.toString().toIntOrNull() ?: continue
                if (!Files.isRegularFile(dir.resolve("level.json"))) continue
                val level = runCatching {
                    LevelStore(dir.resolve("level.json")).let { store ->
                        kotlinx.coroutines.runBlocking { store.load() }
                    }
                }.getOrNull() ?: continue
                val patients = runCatching {
                    Files.list(dir.resolve("patients")).use { s ->
                        s.filter { it.fileName.toString().endsWith(".json") }.count().toInt()
                    }
                }.getOrElse { 0 }
                out.add(SlotInfo(number, level.createdAt, patients))
            }
        }
        return out.sortedBy { it.number }
    }

    /** Lowest slot number not yet used — the target for a new game. */
    fun nextFree(root: Path): Int {
        var n = 1
        while (Files.isDirectory(root.resolve(n.toString()))) n++
        return n
    }

    /** Delete a slot directory recursively; true when it existed. */
    fun delete(root: Path, number: Int): Boolean {
        val dir = root.resolve(number.toString())
        if (!Files.isDirectory(dir)) return false
        // Depth-first manual recursion: files first, then the directory.
        // (Files.walk + reverseOrder can leave children behind on Windows.)
        deleteRecursively(dir)
        return !Files.exists(dir)
    }

    private fun deleteRecursively(dir: Path) {
        Files.newDirectoryStream(dir).use { stream ->
            for (entry in stream) {
                if (Files.isDirectory(entry)) deleteRecursively(entry)
                else runCatching { Files.deleteIfExists(entry) }
            }
        }
        runCatching { Files.deleteIfExists(dir) }
    }
}