package com.github.kusa233.tablet.persistence

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Global (per-installation) settings, independent of save slots. */
@Serializable
data class AppSettingsData(
    val fullscreen: Boolean = false,
)

/** Tiny JSON store for the global settings file (saves/settings.json). */
class SettingsStore(
    private val file: Path = Path.of("saves", "settings.json"),
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        file.parent?.let { Files.createDirectories(it) }
    }

    fun load(): AppSettingsData {
        if (!Files.isRegularFile(file)) return AppSettingsData()
        return runCatching {
            json.decodeFromString<AppSettingsData>(
                Files.readString(file, StandardCharsets.UTF_8)
            )
        }.getOrElse { AppSettingsData() }
    }

    fun save(data: AppSettingsData) {
        runCatching {
            Files.createDirectories(file.parent)
            val text = json.encodeToString(AppSettingsData.serializer(), data)
            val temp = Files.createTempFile(file.parent, "settings", ".tmp")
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
            System.err.println("settings save failed: $it")
        }
    }
}