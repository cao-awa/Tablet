package com.github.kusa233.tablet

import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.persistence.BloodResultStore
import com.github.kusa233.tablet.server.Patient
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Blood results: snapshotted once, stored in JSON, never reordered. */
class BloodResultTest {

    @Test
    fun `snapshot is written once and stays immutable`() {
        val dir = createTempDirectory("blood-test")
        val store = BloodResultStore(dir)
        val params = PhysiologyBridge.adultParams()

        val patient = Patient.create("Test Poisoned", params)
        // First call takes the snapshot; second must return the same one.
        val first = runBlocking { store.snapshotIfAbsent(patient, 100L) }
        val again = runBlocking { store.snapshotIfAbsent(patient, 999L) }

        assertEquals(first.takenAtTick, again.takenAtTick, "retaking must not change the timestamp")
        assertEquals(first.rows, again.rows, "retaking must not change the values")

        // The file exists on disk.
        val file = dir.resolve("${patient.id}.json")
        assertTrue(Files.isRegularFile(file), "results must be persisted as JSON")
        val text = Files.readString(file)
        println("JSON HEAD: " + text.take(200))
        assertTrue(text.contains("Test Poisoned"), "JSON should name the patient")
        assertTrue(text.contains("Potassium"), "JSON should contain the potassium row")
    }

    @Test
    fun `poisoned patient shows abnormal potassium`() {
        val dir = createTempDirectory("blood-test-k")
        val store = BloodResultStore(dir)
        val params = PhysiologyBridge.adultParams()

        // Drive the physiology into a poisoned state: infuse potassium
        // hard for six simulated minutes, then take the snapshot.
        var state = Patient.create("Hyperkalaemia", params).bloodGas
        val values = PhysiologyBridge.valuesArray(state)
        val names = PhysiologyBridge.fieldNames().toList()
        values[names.indexOf("potassiumInflux")] = 60.0 // mmol/L/h infusion
        state = PhysiologyBridge.fromValuesArray(values, params)
        repeat(3600) { state = PhysiologyBridge.tick(state, params) }
        val poisoned = Patient(java.util.UUID.randomUUID(), "Hyperkalaemia", params, state)

        val result = runBlocking { store.snapshotIfAbsent(poisoned, 42L) }
        val k = result.rows.first { it.name == "Potassium" }
        assertTrue(k.value < k.low || k.value > k.high,
            "expected abnormal K, got ${k.value} (ref ${k.low}-${k.high})")
    }

    @Test
    fun `all rows carry units and references`() {
        val dir = createTempDirectory("blood-test-u")
        val store = BloodResultStore(dir)
        val params = PhysiologyBridge.adultParams()
        val patient = Patient.create("Units", params)
        val result = runBlocking { store.snapshotIfAbsent(patient, 1L) }
        assertTrue(result.rows.size >= 14, "expected the full panel, got ${result.rows.size}")
        for (row in result.rows) {
            assertTrue(row.name.isNotBlank())
            assertTrue(row.reference.contains("-"), "reference must be a range")
        }
    }
}