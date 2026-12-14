package com.github.kusa233.tablet.server

import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.bridge.copy

/**
 * Poisoning archetypes for auto-arrivals: each archetype sets up a patient
 * with one of the classic acute-poisoning presentations supported by the
 * physiology model. Showcased in the 3D scene and the dev window.
 */
object Poisonings {

    data class Archetype(
        val name: String,
        val apply: (Patient) -> Unit,
    )

    val ALL: List<Archetype> = listOf(
        Archetype("CO poisoning") { p ->
            // Carbon monoxide: COHb occupies Hb, SpO2 reads falsely low,
            // tissue hypoxia, clears faster on high FiO2.
            p.updateState { it.copy(carboxyHb = 24.0) }
        },
        Archetype("Opioid overdose") { p ->
            // Mu-opioid agonism: respiratory depression, PaCO2 rises,
            // reversed by naloxone.
            p.administerDrug("MORPH", 150.0)
        },
        Archetype("Methanol toxicity") { p ->
            // Fixed-acid production: high anion gap metabolic acidosis
            // with compensatory hyperventilation (Winter).
            p.updateState { it.copy(acidGenerationRate = 15.0) }
        },
        Archetype("Hyperkalemia") { p ->
            // Potassium 6.9 mmol/L: ECG instability risk, shifted by
            // acid-base status and renal function.
            p.updateState { it.copy(potassium = 6.9) }
        },
        Archetype("Organophosphate") { p ->
            // Cholinergic crisis: bradycardia, bronchorrhea modeled via
            // muscarinic agonism (neostigmine stands in as the marker drug).
            p.administerDrug("NEO", 8.0)
        },
    )

    /** Create a poisoned arrival on the given manager via the app's spawner. */
    fun admit(
        counter: Int,
        spawn: (String, PhysiologyBridge.PatientParams) -> Patient,
    ): Patient {
        val archetype = ALL[counter % ALL.size]
        val patient = spawn("${archetype.name} $counter", PhysiologyBridge.adultParams())
        archetype.apply(patient)
        return patient
    }
}
