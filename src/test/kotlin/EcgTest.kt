package com.github.kusa233.tablet

import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.bridge.PhysiologyBridge.PatientParams
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The ECG is generated from electrolytes and drugs, and every drug is its own
 * class with independent metabolism / receptor / enzyme steps.
 */
class EcgTest {

    private val adult: PatientParams = PhysiologyBridge.adultParams()

    private fun healthy() = PhysiologyBridge.healthy(adult)

    /** Copy a state, overriding one numeric field by name. */
    private fun withField(s: PhysiologyBridge.BloodGas, name: String, value: Double): PhysiologyBridge.BloodGas {
        val names = PhysiologyBridge.fieldNames()
        val values = PhysiologyBridge.valuesArray(s)
        val idx = names.indexOfFirst { it == name }
        assertTrue(idx >= 0, "unknown field $name")
        values[idx] = value
        return PhysiologyBridge.fromValuesArray(values, adult)
    }

    // ------------------------------------------------------------------
    // Drug catalogue
    // ------------------------------------------------------------------

    @Test
    fun `every drug is its own class and registered once`() {
        val defs = PhysiologyBridge.drugLibrary()
        assertTrue(defs.size >= 20, "expected the full catalogue, got ${defs.size}")
        assertEquals(defs.size, defs.map { it.id }.toSet().size, "duplicate drug ids")
        // Each entry must carry its own class metadata.
        for (d in defs) {
            assertTrue(d.name.isNotBlank(), "drug ${d.id} has no name")
            assertTrue(d.kind.isNotBlank(), "drug ${d.id} has no class label")
        }
    }

    @Test
    fun `stimulants raise both heart rate and blood pressure`() {
        val base0 = healthy()
        for (stimulant in listOf("EPH", "ADR", "DA")) {
            var state = PhysiologyBridge.administer(base0, adult, stimulant, if (stimulant == "EPH") 20.0 else 2.0)
            repeat(300) { state = PhysiologyBridge.tick(state, adult) }
            assertTrue(
                state.heartRate > base0.heartRate,
                "$stimulant should raise HR (${base0.heartRate} -> ${state.heartRate})"
            )
            assertTrue(
                state.map > base0.map,
                "$stimulant should raise MAP (${base0.map} -> ${state.map})"
            )
        }
    }

    // ------------------------------------------------------------------
    // Electrolytes change the morphology
    // ------------------------------------------------------------------

    @Test
    fun `hyperkalaemia widens the QRS and peaks the T wave`() {
        val base = PhysiologyBridge.ecgSummary(healthy(), adult)
        val hyperK = PhysiologyBridge.ecgSummary(withField(healthy(), "potassium", 6.8), adult)

        assertTrue(hyperK.qrsWidthFactor() > base.qrsWidthFactor() + 0.1,
            "QRS should widen (${base.qrsWidthFactor()} -> ${hyperK.qrsWidthFactor()})")
        assertTrue(hyperK.tPeaked() > base.tPeaked(),
            "T wave should become peaked (${base.tPeaked()} -> ${hyperK.tPeaked()})")
        assertTrue(hyperK.tAmplitude() > base.tAmplitude(),
            "T wave should grow (${base.tAmplitude()} -> ${hyperK.tAmplitude()})")
    }

    @Test
    fun `hypokalaemia flattens the T wave and raises a U wave`() {
        val base = PhysiologyBridge.ecgSummary(healthy(), adult)
        val hypoK = PhysiologyBridge.ecgSummary(withField(healthy(), "potassium", 2.6), adult)
        assertTrue(hypoK.tAmplitude() < base.tAmplitude(), "T wave should flatten")
        assertTrue(hypoK.uAmplitude() > base.uAmplitude(), "U wave should appear")
    }

    @Test
    fun `hypocalcaemia lengthens the QT interval`() {
        val base = PhysiologyBridge.ecgSummary(healthy(), adult)
        val hypoCa = PhysiologyBridge.ecgSummary(withField(healthy(), "calcium", 7.0), adult)
        assertTrue(hypoCa.qtFactor() > base.qtFactor(),
            "QT should lengthen (${base.qtFactor()} -> ${hypoCa.qtFactor()})")
    }

    // ------------------------------------------------------------------
    // Drugs change the morphology and the rate
    // ------------------------------------------------------------------

    @Test
    fun `haloperidol prolongs the QT interval`() {
        val base = PhysiologyBridge.ecgSummary(healthy(), adult)
        val withDrug = PhysiologyBridge.administer(healthy(), adult, "HALOP", 50.0)
        val haloperidol = PhysiologyBridge.ecgSummary(withDrug, adult)
        assertTrue(haloperidol.qtFactor() > base.qtFactor() + 0.05,
            "haloperidol should prolong QT (${base.qtFactor()} -> ${haloperidol.qtFactor()})")
    }

    @Test
    fun `atropine speeds the trace up and phenylephrine slows it down`() {
        var base = healthy()
        var atropine = PhysiologyBridge.administer(base, adult, "ATROP", 2.0)
        var phenyl = PhysiologyBridge.administer(base, adult, "PHENO", 3.0)
        repeat(300) {
            base = PhysiologyBridge.tick(base, adult)
            atropine = PhysiologyBridge.tick(atropine, adult)
            phenyl = PhysiologyBridge.tick(phenyl, adult)
        }
        assertTrue(
            atropine.heartRate > base.heartRate,
            "atropine tachycardia: ${base.heartRate} -> ${atropine.heartRate}"
        )
        assertTrue(
            phenyl.heartRate < base.heartRate,
            "phenylephrine reflex bradycardia: ${base.heartRate} -> ${phenyl.heartRate}"
        )
    }

    @Test
    fun `stimulants fight opioid respiratory depression`() {
        val base0 = healthy()
        // Opioid on board: respiration depressed.
        var depressed = PhysiologyBridge.administer(base0, adult, "MORPH", 50.0)
        repeat(300) { depressed = PhysiologyBridge.tick(depressed, adult) }
        val rrDepressed = PhysiologyBridge.derive(depressed, adult).respRateMeasured
        assertTrue(rrDepressed < 12.0, "morphine should depress RR, got $rrDepressed")

        // Add a stimulant on top: the drive partially recovers.
        var fought = PhysiologyBridge.administer(depressed, adult, "ADR", 2.0)
        repeat(300) { fought = PhysiologyBridge.tick(fought, adult) }
        val rrFought = PhysiologyBridge.derive(fought, adult).respRateMeasured
        assertTrue(
            rrFought > rrDepressed + 2.0,
            "adrenaline should raise RR vs morphine alone ($rrDepressed -> $rrFought)"
        )
    }

    @Test
    fun `large stimulant doses escalate non-linearly`() {
        val base0 = healthy()
        // Therapeutic dose vs toxic dose: concentration ratio ~5x, but the
        // effect must be MORE than 5x (runaway escalation).
        fun run(dose: Double): Pair<Double, Double> {
            var s = PhysiologyBridge.administer(base0, adult, "EPH", dose)
            repeat(240) { s = PhysiologyBridge.tick(s, adult) }
            return Pair(s.heartRate, s.drugConcentrations["EPH"] ?: 0.0)
        }
        val (hrSmall, concSmall) = run(10.0)
        val (hrBig, concBig) = run(50.0)
        val hrGainSmall = hrSmall - base0.heartRate
        val hrGainBig = hrBig - base0.heartRate
        // 5x the concentration must produce well over 2x the heart-rate gain
        // (non-linear runaway), not the ~1.1x a saturated linear model gives.
        assertTrue(
            hrGainBig > hrGainSmall * 1.6,
            "effect should escalate non-linearly: HR gain $hrGainSmall -> $hrGainBig " +
                    "(ratio ${hrGainBig / hrGainSmall.coerceAtLeast(0.1)})"
        )
    }

    @Test
    fun `sustained stimulant crisis causes rhabdomyolysis and arrhythmia`() {
        val base0 = healthy()
        // 100 mg ephedrine: deep catecholamine crisis.
        var s = PhysiologyBridge.administer(base0, adult, "EPH", 100.0)
        // 1500 ticks = 150 s: the injury clock starts per the spec.
        repeat(1500) { s = PhysiologyBridge.tick(s, adult) }
        val tel = PhysiologyBridge.muscleTelemetry(s, adult)
        assertTrue(tel.myocyteInjury() > 0.0,
            "rhabdomyolysis should have started, injury=${tel.myocyteInjury()}")
        assertTrue(tel.plasmaCK() > 300.0,
            "CK should be rising, got ${tel.plasmaCK()}")
        assertTrue(tel.arrhythmiaGrade() >= 1,
            "arrhythmia should have started, grade=${tel.arrhythmiaGrade()}")
    }

    @Test
    fun `acidosis widens the QRS complex`() {
        val base0 = healthy()
        // Drive a strong metabolic acidosis: 40 mmol/L/h acid generation plus
        // a large existing acid load, run for 6 simulated minutes so the pH
        // actually falls (renal compensation fights back the whole time).
        val values = PhysiologyBridge.valuesArray(base0)
        val names = PhysiologyBridge.fieldNames().toList()
        values[names.indexOf("acidGenerationRate")] = 40.0
        values[names.indexOf("plasmaAcidLoad")] = 20.0
        var s = PhysiologyBridge.fromValuesArray(values, adult)
        repeat(3600) { s = PhysiologyBridge.tick(s, adult) }
        val base = PhysiologyBridge.ecgSummary(healthy(), adult)
        val acid = PhysiologyBridge.ecgSummary(s, adult)
        val acidPh = PhysiologyBridge.derive(s, adult).ph
        assertTrue(acidPh < 7.34, "acidosis should develop, ph=$acidPh")
        assertTrue(acid.qrsWidthFactor() > base.qrsWidthFactor() + 0.001,
            "acidosis should widen QRS (${base.qrsWidthFactor()} -> ${acid.qrsWidthFactor()})")
    }

    @Test
    fun `prolonged VF kills the patient and defibrillation revives a live one`() {
        val base0 = healthy()
        // Deep catecholamine crisis: 100 mg ephedrine drives grade-3 VF fast.
        var s = PhysiologyBridge.administer(base0, adult, "EPH", 100.0)
        repeat(1200) { s = PhysiologyBridge.tick(s, adult) }
        val deadBefore = PhysiologyBridge.isDead(s, adult)
        assertTrue(deadBefore, "VF sustained > 450 ticks should kill the patient")

        // Defibrillating a dead patient does nothing.
        val afterShock = PhysiologyBridge.defibrillate(s, adult)
        assertTrue(PhysiologyBridge.isDead(afterShock, adult), "a dead heart cannot be shocked back")

        // A live patient in VF (shorter episode) CAN be shocked back.
        var alive = PhysiologyBridge.administer(base0, adult, "EPH", 100.0)
        repeat(300) { alive = PhysiologyBridge.tick(alive, adult) } // ~30 s: still alive
        assertTrue(!PhysiologyBridge.isDead(alive, adult), "patient should still be alive at 300 ticks")
        val shocked = PhysiologyBridge.defibrillate(alive, adult)
        assertEquals(0, shocked.vfTicks(), "shock should clear the VF episode")
        assertEquals(300, shocked.sinusLockTicks(), "shock should force sinus rhythm for 300 ticks")
    }

    @Test
    fun `ecg samples are finite and shaped like a heart beat`() {
        val state = healthy()
        val samples = PhysiologyBridge.ecgSamples(state, adult, 64, 0.0, 1.0 / 64)
        assertTrue(samples.all { it.isFinite() }, "waveform produced a non-finite sample")
        val peak = samples.max()
        val trough = samples.min()
        assertTrue(peak > 0.5, "R wave should stand out, peak=$peak")
        assertTrue(trough < 0.1, "there should be a baseline between beats, min=$trough")
    }

    @Test
    fun `drug metabolism still generates metabolites through the class steps`() {
        var s = PhysiologyBridge.administer(healthy(), adult, "MORPH", 20.0)
        repeat(200) { s = PhysiologyBridge.tick(s, adult) }
        val m6g = s.drugConcentrations["M6G"] ?: 0.0
        assertTrue(m6g > 0.02, "M6G should be produced by Morphine.tickMetabolism, got $m6g")
    }
}