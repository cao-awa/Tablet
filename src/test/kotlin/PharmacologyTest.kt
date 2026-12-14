import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.bridge.copy
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pharmacokinetics / pharmacodynamics tests via the Java bridge. */
class PharmacologyTest {

    private val adult = PhysiologyBridge.adultParams()

    private fun healthy() = PhysiologyBridge.healthy(adult)

    private fun run(
        state: PhysiologyBridge.BloodGas,
        hours: Double,
        params: PhysiologyBridge.PatientParams = adult,
    ): PhysiologyBridge.BloodGas {
        var s = state
        val ticks = (hours * 36000).toInt() // 10 ticks per simulated second
        repeat(ticks) { s = PhysiologyBridge.tick(s, params) }
        return s
    }

    @Test
    fun `bolus appears in concentration and decays exponentially`() {
        // 10 mg morphine, Vd 230 L -> initial ~43.5 ng/mL.
        var s = PhysiologyBridge.administer(healthy(), adult, "MORPH", 10.0)
        val initial = s.drugConcentrations["MORPH"] ?: 0.0
        assertEquals(43.5, initial, 1.0)

        // After ~2 half-lives (5 h, t1/2 = 2.5 h) concentration should be ~25%.
        s = run(s, 5.0)
        val after = s.drugConcentrations["MORPH"] ?: 0.0
        assertTrue(after in (initial * 0.15)..(initial * 0.35),
            "expected ~25% remaining, got ${"%.1f".format(after)} of $initial")
    }

    @Test
    fun `active metabolite is generated and outlives parent`() {
        var s = PhysiologyBridge.administer(healthy(), adult, "MORPH", 20.0)
        // Run long enough for the parent to fall but M6G to accumulate.
        s = run(s, 4.0)
        val morphine = s.drugConcentrations["MORPH"] ?: 0.0
        val m6g = s.drugConcentrations["M6G"] ?: 0.0
        assertTrue(m6g > 1.0, "M6G should be generated, was $m6g ng/mL")
        assertTrue(morphine < m6g * 3, "M6G accumulates relative to parent: morphine=$morphine M6G=$m6g")

        // M6G (t1/2 8 h) decays slower than morphine (2.5 h).
        val s2 = run(s, 6.0)
        val morphine2 = s2.drugConcentrations["MORPH"] ?: 0.0
        val m6g2 = s2.drugConcentrations["M6G"] ?: 0.0
        assertTrue(morphine2 < m6g2, "after 10 h total M6G should dominate: morphine=$morphine2 M6G=$m6g2")
    }

    @Test
    fun `renal failure slows renal-cleared drugs`() {
        // Cefazolin is renally excreted (t1/2 1.8 h normal).
        val normal = run(PhysiologyBridge.administer(healthy(), adult, "CEFA", 1000.0), 2.0)
        val ckdParams = PhysiologyBridge.ckdParams()
        val ckdState = PhysiologyBridge.healthy(ckdParams)
        val ckd = run(
            PhysiologyBridge.administer(ckdState, ckdParams, "CEFA", 1000.0), 2.0, ckdParams)
        val normalLeft = normal.drugConcentrations["CEFA"] ?: 0.0
        val ckdLeft = ckd.drugConcentrations["CEFA"] ?: 0.0
        assertTrue(ckdLeft > normalLeft * 1.5,
            "CKD should retain far more cefazolin: normal=$normalLeft ckd=$ckdLeft")
    }

    @Test
    fun `fluconazole inhibits CYP3A4 and slows fentanyl clearance`() {
        // Fentanyl alone vs fentanyl + fluconazole (CYP3A4 inhibitor).
        val alone = run(PhysiologyBridge.administer(healthy(), adult, "FENT", 0.5), 3.0)
        var withInhibitor = PhysiologyBridge.administer(healthy(), adult, "FLUCON", 400.0)
        withInhibitor = PhysiologyBridge.administer(withInhibitor, adult, "FENT", 0.5)
        withInhibitor = run(withInhibitor, 3.0)
        val aloneLeft = alone.drugConcentrations["FENT"] ?: 0.0
        val inhibitedLeft = withInhibitor.drugConcentrations["FENT"] ?: 0.0
        assertTrue(inhibitedLeft > aloneLeft,
            "CYP3A4 inhibition should slow fentanyl clearance: alone=$aloneLeft inhibited=$inhibitedLeft")
        // The inhibition itself is tracked.
        assertTrue((withInhibitor.enzymeInhibition["CYP3A4"] ?: 0.0) > 0.0,
            "CYP3A4 inhibition level should be recorded")
    }

    @Test
    fun `naloxone antagonizes mu-opioid receptor effect`() {
        var s = PhysiologyBridge.administer(healthy(), adult, "MORPH", 30.0)
        // Let a tick compute receptor effects.
        s = run(s, 0.1)
        val opioidEffect = s.receptorEffects["mu-opioid"] ?: 0.0
        assertTrue(opioidEffect > 0.3, "morphine should activate mu-opioid, was $opioidEffect")

        // Naloxone (antagonist) reverses it.
        var s2 = PhysiologyBridge.administer(s, adult, "NALOX", 2.0)
        s2 = run(s2, 0.1)
        val afterNaloxone = s2.receptorEffects["mu-opioid"] ?: 0.0
        assertTrue(afterNaloxone < opioidEffect,
            "naloxone should reduce mu-opioid effect: before=$opioidEffect after=$afterNaloxone")
    }

    @Test
    fun `atropine raises heart rate via muscarinic antagonism`() {
        var s = PhysiologyBridge.administer(healthy(), adult, "ATROP", 2.0)
        s = run(s, 0.5)
        assertTrue(s.heartRate > 90.0, "atropine should cause tachycardia, HR=${s.heartRate}")
    }

    @Test
    fun `phenylephrine raises MAP and SVR via alpha1 agonism`() {
        var s = PhysiologyBridge.administer(healthy(), adult, "PHENO", 3.0)
        s = run(s, 0.5)
        assertTrue(s.map > 100.0, "phenylephrine should raise MAP, was ${s.map}")
        assertTrue(s.svr > 1100.0, "phenylephrine should raise SVR, was ${s.svr}")
    }

    @Test
    fun `morphine depresses respiration and naloxone reverses it`() {
        var s = PhysiologyBridge.administer(healthy(), adult, "MORPH", 50.0)
        s = run(s, 1.0)
        val rrDepressed = s.drugConcentrations.let { PhysiologyBridge.derive(s, adult).respRateMeasured }
        val co2Elevated = s.paCO2
        assertTrue(rrDepressed < 12.0, "morphine should depress respiration, RR=$rrDepressed")
        assertTrue(co2Elevated > 45.0, "opioid should raise PaCO2, was $co2Elevated")

        var s2 = PhysiologyBridge.administer(s, adult, "NALOX", 4.0)
        s2 = run(s2, 1.0)
        val rrRecovered = PhysiologyBridge.derive(s2, adult).respRateMeasured
        assertTrue(rrRecovered > rrDepressed + 2.0,
            "naloxone should reverse respiratory depression: before=$rrDepressed after=$rrRecovered")
    }

    @Test
    fun `hypotension lowers urine output`() {
        // Simulate hypovolemia: CRRT-style removal at 4 L/h for 1 h.
        var s = healthy().copy(fluidRemovalRate = 4.0)
        s = run(s, 1.0)
        // Volume dropped -> MAP dropped -> urine output fell.
        assertTrue(s.bloodVolume < 4.2, "blood volume should fall, was ${s.bloodVolume}")
        assertTrue(s.urineOutput < 40.0, "hypovolemia should cause oliguria, UO=${s.urineOutput}")
    }
}
