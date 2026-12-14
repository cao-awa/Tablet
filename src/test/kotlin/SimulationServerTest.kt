import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.bridge.copy
import com.github.kusa233.tablet.persistence.PatientStore
import com.github.kusa233.tablet.server.Patient
import com.github.kusa233.tablet.server.PatientManager
import com.github.kusa233.tablet.server.ServerCommand
import com.github.kusa233.tablet.server.SimulationServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** End-to-end test of the coroutine tick loop with multiple patients. */
class SimulationServerTest {

    @Test
    fun `server ticks all patients in parallel and autosaves`() = runBlocking {
        val dir = Files.createTempDirectory("tablet-server-test")
        val store = PatientStore(dir)
        val patients = PatientManager()
        val server = SimulationServer(patients, store)

        // Three patients with different pathophysiology.
        val p1 = Patient.create("Healthy", PhysiologyBridge.adultParams())
        val p2 = Patient.create("DKA", PhysiologyBridge.adultParams())
        p2.updateState { it.copy(acidGenerationRate = 8.0) }
        val p3 = Patient.create("COPD", PhysiologyBridge.copdParams())
        listOf(p1, p2, p3).forEach { server.submit(ServerCommand.AddPatient(it)) }

        server.start()
        try {
            // Let it run ~2 s (about 20 ticks).
            val start = System.currentTimeMillis()
            while (server.tick < 20 && System.currentTimeMillis() - start < 10_000) {
                delay(100)
            }
            assertTrue(server.tick >= 20, "expected at least 20 ticks, got ${server.tick}")
            assertEquals(3, patients.size)

            // The DKA patient should be acidifying; the healthy one should not.
            val healthyPh = p1.derived.ph
            val dkaPh = p2.derived.ph
            assertTrue(healthyPh > 7.30, "healthy pH should stay near normal, was $healthyPh")
            assertTrue(dkaPh < healthyPh, "DKA pH should fall below healthy, was $dkaPh")
        } finally {
            server.shutdownBlocking()
        }

        // Persistence happened through autosave or shutdown flush.
        val loaded = store.loadAll()
        assertEquals(3, loaded.size, "all patients should be saved with their UUIDs")
    }

    @Test
    fun `fixed rate keeps 100ms period under budget`() = runBlocking {
        val patients = PatientManager()
        val store = PatientStore(Files.createTempDirectory("tablet-rate-test"))
        val server = SimulationServer(patients, store)
        repeat(5) { i ->
            server.submit(ServerCommand.AddPatient(Patient.create("P$i", PhysiologyBridge.adultParams())))
        }
        server.start()
        try {
            delay(1500)
            val snapshot = server.snapshot
            // Average period is 100 ms; with 5 patients the tick itself must
            // stay well below the budget (checked loosely to avoid flakiness).
            assertTrue(
                snapshot.tickDurationNanos < 50_000_000,
                "tick took ${snapshot.tickDurationNanos / 1_000_000.0} ms, too slow"
            )
        } finally {
            server.shutdownBlocking()
        }
    }
}
