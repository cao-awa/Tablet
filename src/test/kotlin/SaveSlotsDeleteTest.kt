package com.github.kusa233.tablet

import com.github.kusa233.tablet.persistence.SaveSlots
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Deleting a slot removes its directory and it disappears from the list. */
class SaveSlotsDeleteTest {
    @Test
    fun `delete removes the slot directory and refreshes the list`() {
        val root: Path = Files.createTempDirectory("tablet-slots")
        try {
            val slot1 = SaveSlots.slotDir(root, 1)
            Files.createDirectories(slot1.resolve("patients"))
            Files.writeString(slot1.resolve("level.json"), "{}")
            Files.writeString(slot1.resolve("patients").resolve("a.json"), "{}")
            assertTrue(Files.isDirectory(slot1), "setup: slot dir should exist")
            assertEquals(2, SaveSlots.nextFree(root), "next free should skip the used slot 1")

            // Two-step flow: arm then confirm (both call deleteSlot -> delete).
            assertTrue(SaveSlots.delete(root, 1), "delete should report success")
            assertFalse(Files.exists(slot1), "slot dir must be gone after delete")
            assertTrue(SaveSlots.list(root).isEmpty(), "list should be empty after delete")
            assertEquals(1, SaveSlots.nextFree(root), "number 1 should be reusable after delete")
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}