package com.github.kusa233.tablet

import com.github.kusa233.tablet.persistence.LevelData
import com.github.kusa233.tablet.persistence.LevelStore
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import java.nio.file.Files

/** Level save: active/benched patients and the player position. */
class LevelStoreTest {

    @Test
    fun `save and reload round-trips the level state`() {
        val dir = createTempDirectory("level-test")
        val store = LevelStore(dir.resolve("level.json"))
        val data = LevelData(
            activePatients = listOf("11111111-1111-1111-1111-111111111111"),
            benchedPatients = listOf("22222222-2222-2222-2222-222222222222"),
            playerX = 625.0,
            playerFacingLeft = true,
        )
        runBlocking { store.save(data) }
        assertTrue(Files.isRegularFile(dir.resolve("level.json")))
        val loaded = runBlocking { store.load() }
        assertEquals(data, loaded)
    }

    @Test
    fun `missing file yields a fresh level`() {
        val dir = createTempDirectory("level-test-fresh")
        val store = LevelStore(dir.resolve("level.json"))
        val loaded = runBlocking { store.load() }
        assertEquals(LevelData(), loaded)
        assertTrue(loaded.activePatients.isEmpty())
        assertTrue(loaded.playerX < 0.0)
    }

    @Test
    fun `id parsing drops invalid entries`() {
        val ids = LevelStore.toUuids(listOf(
            "11111111-1111-1111-1111-111111111111",
            "not-a-uuid",
            "33333333-3333-3333-3333-333333333333",
        ))
        assertEquals(2, ids.size)
    }
}