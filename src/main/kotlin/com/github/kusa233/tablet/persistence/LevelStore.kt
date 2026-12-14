package com.github.kusa233.tablet.persistence

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID

/** Persisted level/room state: active patients and player position. */
@Serializable
data class LevelData(
    /** Ids of patients loaded into the room (at most 5 bed slots). */
    val activePatients: List<String> = emptyList(),
    /** Ids of all patients that ever existed but are not in the room now. */
    val benchedPatients: List<String> = emptyList(),
    /** Player x position in scene coordinates (0..sceneWidth). */
    val playerX: Double = -1.0,
    /** Player facing: true = left, false = right. */
    val playerFacingLeft: Boolean = false,
    /** When this save slot was created (ISO-8601). Blank for fresh slots. */
    val createdAt: String = "",
)

/**
 * Level save file (level.json inside a save slot): records WHICH patients
 * are loaded into the room so the roster can exceed the five beds (the rest
 * stay on the bench and are not simulated in the scene), plus the player's
 * last position and the slot's creation time.
 */
class LevelStore(
    private val file: Path = Path.of("saves", "level.json"),
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        file.parent?.let { Files.createDirectories(it) }
    }

    /** Load the level state; a fresh (default) one if missing/corrupt. */
    suspend fun load(): LevelData = withContext(Dispatchers.IO) {
        if (!Files.isRegularFile(file)) return@withContext LevelData()
        runCatching {
            json.decodeFromString<LevelData>(
                Files.readString(file, StandardCharsets.UTF_8)
            )
        }.getOrElse { LevelData() }
    }

    /** Write the level state atomically. */
    suspend fun save(data: LevelData) = withContext(Dispatchers.IO) {
        runCatching {
            val text = json.encodeToString(LevelData.serializer(), data)
            val temp = Files.createTempFile(file.parent, "level", ".tmp")
            try {
                Files.writeString(
                    temp, text, StandardCharsets.UTF_8,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING
                )
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(temp)
            }
        }.onFailure {
            System.err.println("level save failed: $it")
        }
        Unit
    }

    companion object {
        /** Parse a stored id list into UUIDs, dropping invalid entries. */
        fun toUuids(ids: List<String>): List<UUID> =
            ids.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
    }
}