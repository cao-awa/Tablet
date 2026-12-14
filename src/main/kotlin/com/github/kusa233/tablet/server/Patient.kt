package com.github.kusa233.tablet.server

import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.bridge.PhysiologyBridge.BloodGas
import com.github.kusa233.tablet.bridge.PhysiologyBridge.Derived
import com.github.kusa233.tablet.bridge.PhysiologyBridge.PatientParams
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * One patient in the simulation. The immutable blood gas state is held in an
 * [AtomicReference] so the server tick loop and UI/intervention callers can
 * read and CAS-update it concurrently without locks.
 *
 * All physiology numbers are produced by the Scala core through the Java
 * bridge; this class only manages identity, state ownership, and history.
 */
class Patient(
    val id: UUID,
    val name: String,
    val params: PatientParams,
    initialState: BloodGas = PhysiologyBridge.healthy(params),
) {
    private val stateRef = AtomicReference(initialState)

    /** Latest derived values (pH, SO2, anion gap...) — refreshed each tick. */
    @Volatile
    var derived: Derived = Derived(
        7.40, 97.5, 12.0, 0.0, 5.0, 40.0, 14.0
    )
        private set

    /** Current blood gas state (thread-safe immutable snapshot). */
    val bloodGas: BloodGas get() = stateRef.get()

    /** Ring buffer of recent history entries for the dev window trends. */
    private val historyLock = Any()
    private val historyArray = arrayOfNulls<HistoryEntry>(HISTORY_CAPACITY)
    private var historySize = 0
    private var historyHead = 0

    /**
     * Apply a transformation to the blood gas state atomically (CAS retry).
     * Used both by the tick loop and by interventions (infusions, FiO2...).
     */
    fun updateState(transform: (BloodGas) -> BloodGas): BloodGas {
        while (true) {
            val current = stateRef.get()
            val next = transform(current)
            if (stateRef.compareAndSet(current, next)) return next
        }
    }

    /**
     * Administer a drug bolus (mg). The Scala pharmacology core distributes,
     * metabolizes and clears it from here on.
     */
    fun administerDrug(drugId: String, mg: Double) {
        updateState { PhysiologyBridge.administer(it, params, drugId, mg) }
    }

    /** Advance the physiology by one tick (0.1 s); called from the server loop. */
    fun advanceTick(): BloodGas {
        val next = updateState { PhysiologyBridge.tick(it, params) }
        derived = PhysiologyBridge.derive(next, params)
        recordHistory(next)
        return next
    }

    /** Record a history point for trend display. */
    private fun recordHistory(state: BloodGas) {
        synchronized(historyLock) {
            historyArray[historyHead] = HistoryEntry(
                ph = derived.ph,
                potassium = state.potassium,
                bicarbonate = state.bicarbonate,
                paO2 = state.paO2,
                paCO2 = state.paCO2,
                carboxyHb = state.carboxyHb,
                lactate = state.lactate,
                map = state.map,
                heartRate = state.heartRate
            )
            historyHead = (historyHead + 1) % HISTORY_CAPACITY
            if (historySize < HISTORY_CAPACITY) historySize++
        }
    }

    /** Copy of the history in chronological order (oldest first). */
    fun history(): List<HistoryEntry> = synchronized(historyLock) {
        val start = (historyHead - historySize + HISTORY_CAPACITY) % HISTORY_CAPACITY
        (0 until historySize).map { i ->
            historyArray[(start + i) % HISTORY_CAPACITY]!!
        }
    }

    companion object {
        const val HISTORY_CAPACITY = 600 // 60 s of history at 10 ticks/s

        /** Create a patient with a fresh random UUID. */
        fun create(name: String, params: PatientParams, state: BloodGas? = null): Patient =
            Patient(UUID.randomUUID(), name, params, state ?: PhysiologyBridge.healthy(params))
    }
}

/** One point of trend history (subset of values the dev window plots). */
data class HistoryEntry(
    val ph: Double,
    val potassium: Double,
    val bicarbonate: Double,
    val paO2: Double,
    val paCO2: Double,
    val carboxyHb: Double,
    val lactate: Double,
    val map: Double,
    val heartRate: Double,
)
