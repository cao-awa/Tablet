import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.bridge.copy
import com.github.kusa233.tablet.bridge.PhysiologyBridge.BloodGas
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Tests for the per-tick homeostasis integrator (100 ms = 1 tick). */
class HomeostasisTest {

    private val adult = PhysiologyBridge.adultParams()

    private fun healthy(): BloodGas = PhysiologyBridge.healthy(adult)

    private fun run(state: BloodGas, ticks: Int): BloodGas {
        var s = state
        repeat(ticks) { s = PhysiologyBridge.tick(s, adult) }
        return s
    }

    @Test
    fun `healthy patient stays near normal over 10 minutes`() {
        val end = run(healthy(), ticks = 6000) // 600 s
        val d = PhysiologyBridge.derive(end, adult)
        assertEquals(140.0, end.sodium, 3.0)
        assertEquals(4.0, end.potassium, 0.5)
        assertEquals(24.0, end.bicarbonate, 2.0)
        assertEquals(40.0, end.paCO2, 5.0)
        assertEquals(7.40, d.ph, 0.04)
        assertTrue(d.sO2 > 90.0)
    }

    @Test
    fun `ketoacidosis consumes bicarbonate lowers pH and drives K up`() {
        // Sustained ketoacid production of 20 mmol/L/h for 1 hour.
        var s = healthy()
        repeat(36000) { // 3600 s
            s = PhysiologyBridge.tick(s.copy(acidGenerationRate = 20.0), adult)
        }
        val d = PhysiologyBridge.derive(s, adult)
        assertTrue(s.bicarbonate < 20.0, "bicarbonate should fall, was ${s.bicarbonate}")
        assertTrue(d.ph < 7.30, "pH should fall, was ${d.ph}")
        assertTrue(s.potassium > 4.3, "potassium should rise with acidosis, was ${s.potassium}")
        // Respiratory compensation: PaCO2 should head toward Winter value.
        assertTrue(s.paCO2 < 36.0, "compensatory hyperventilation should lower PaCO2, was ${s.paCO2}")
        assertEquals(d.expectedPaCO2, s.paCO2, 8.0, "PaCO2 should approach the Winter target")
    }

    @Test
    fun `COPD patient retains CO2`() {
        val copd = PhysiologyBridge.copdParams()
        var s = PhysiologyBridge.healthy(copd)
        repeat(18000) { s = PhysiologyBridge.tick(s, copd) } // 30 minutes
        assertTrue(s.paCO2 > 45.0, "COPD should retain CO2, was ${s.paCO2}")
    }

    @Test
    fun `CO poisoning decays faster on high FiO2`() {
        // Room air: half-life ~300 min. After 30 min only a small decay.
        var s = healthy().copy(carboxyHb = 30.0)
        repeat(18000) { s = PhysiologyBridge.tick(s, adult) } // 30 min
        assertTrue(s.carboxyHb in 27.0..30.5, "room-air decay should be slow, was ${s.carboxyHb}")

        // FiO2 1.0: half-life ~45 min. After 30 min the decay should be substantial.
        var s2 = healthy().copy(carboxyHb = 30.0, fio2 = 1.0)
        repeat(18000) { s2 = PhysiologyBridge.tick(s2, adult) }
        assertTrue(s2.carboxyHb < 21.0, "high-FiO2 decay should be fast, was ${s2.carboxyHb}")
    }

    @Test
    fun `bicarbonate infusion corrects metabolic acidosis`() {
        var s = healthy()
        // First create acidosis.
        repeat(36000) { s = PhysiologyBridge.tick(s.copy(acidGenerationRate = 20.0), adult) }
        val acidoticPh = PhysiologyBridge.derive(s, adult).ph
        // Then stop acid production and give bicarbonate.
        repeat(18000) {
            s = PhysiologyBridge.tick(
                s.copy(acidGenerationRate = 0.0, bicarbonateInflux = 4.0), adult
            )
        }
        val treatedPh = PhysiologyBridge.derive(s, adult).ph
        assertTrue(treatedPh > acidoticPh, "treatment should raise pH")
    }
}
