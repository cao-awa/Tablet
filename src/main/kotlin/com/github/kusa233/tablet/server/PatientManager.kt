package com.github.kusa233.tablet.server

import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.bridge.PhysiologyBridge.BloodGas
import com.github.kusa233.tablet.bridge.PhysiologyBridge.PatientParams
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Registry of live patients. Multiple patients exist simultaneously; the map
 * is concurrent so the server tick loop, persistence workers, and UI can all
 * access it safely.
 */
class PatientManager {
    private val patients = ConcurrentHashMap<UUID, Patient>()

    /** Stable display order (creation order independent of map hashing). */
    @Volatile
    private var ordered: List<Patient> = emptyList()

    fun add(patient: Patient) {
        patients[patient.id] = patient
        refreshOrder()
    }

    fun remove(id: UUID): Patient? {
        val removed = patients.remove(id)
        refreshOrder()
        return removed
    }

    fun get(id: UUID): Patient? = patients[id]

    fun all(): List<Patient> = ordered

    val size: Int get() = patients.size

    private fun refreshOrder() {
        ordered = patients.values.sortedBy { it.id }
    }
}
