import com.github.kusa233.tablet.bridge.PhysiologyBridge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Tests for the Scala blood gas math exposed via the Java bridge. */
class GasMathTest {

    @Test
    fun `henderson-hasselbalch gives pH 7_40 at standard values`() {
        // HCO3 24, PaCO2 40, T 37 -> pH ~ 7.40
        val ph = PhysiologyBridge.pH(24.0, 40.0, 37.0)
        assertEquals(7.40, ph, 0.01)
    }

    @Test
    fun `acidosis lowers pH and alkalosis raises it`() {
        val normal = PhysiologyBridge.pH(24.0, 40.0, 37.0)
        val acidotic = PhysiologyBridge.pH(12.0, 40.0, 37.0)
        val alkalotic = PhysiologyBridge.pH(36.0, 40.0, 37.0)
        assertTrue(acidotic < 7.2 && acidotic < normal)
        assertTrue(alkalotic > 7.5 && alkalotic > normal)
    }

    @Test
    fun `oxygen saturation curve passes through known points`() {
        // Standard: PaO2 100 -> ~98%, 50 -> ~85%, 40 -> ~75%
        val s100 = PhysiologyBridge.oxygenSaturation(100.0, 37.0, 7.40, 40.0, 0.0, 0.0)
        val s50 = PhysiologyBridge.oxygenSaturation(50.0, 37.0, 7.40, 40.0, 0.0, 0.0)
        val s40 = PhysiologyBridge.oxygenSaturation(40.0, 37.0, 7.40, 40.0, 0.0, 0.0)
        assertEquals(97.5, s100, 1.5)
        assertEquals(85.0, s50, 5.0)
        assertEquals(75.0, s40, 5.0)
    }

    @Test
    fun `bohr effect shifts the curve right with acidosis`() {
        val normal = PhysiologyBridge.oxygenSaturation(50.0, 37.0, 7.40, 40.0, 0.0, 0.0)
        val acidotic = PhysiologyBridge.oxygenSaturation(50.0, 37.0, 7.20, 40.0, 0.0, 0.0)
        assertTrue(acidotic < normal, "acidosis should lower saturation at the same PaO2")
    }

    @Test
    fun `carboxyhemoglobin reduces functional saturation`() {
        val clean = PhysiologyBridge.oxygenSaturation(100.0, 37.0, 7.40, 40.0, 0.0, 0.0)
        val poisoned = PhysiologyBridge.oxygenSaturation(100.0, 37.0, 7.40, 40.0, 25.0, 0.0)
        assertEquals(clean * 0.75, poisoned, 0.5, "25% COHb should cut functional SO2 by 25%")
    }

    @Test
    fun `winter formula and anion gap`() {
        assertEquals(26.0, PhysiologyBridge.winterFormulaPaCO2(12.0), 0.5)
        assertEquals(11.0, PhysiologyBridge.anionGap(140.0, 102.0, 27.0), 0.001)
    }

    @Test
    fun `alveolar gas equation on room air`() {
        // FiO2 0.21, PaCO2 40 -> ~100 mmHg
        assertEquals(99.5, PhysiologyBridge.alveolarGasEquation(0.21, 40.0), 1.0)
    }
}
