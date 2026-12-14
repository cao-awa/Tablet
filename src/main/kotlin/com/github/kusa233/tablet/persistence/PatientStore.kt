package com.github.kusa233.tablet.persistence

import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.bridge.PhysiologyBridge.PatientParams
import com.github.kusa233.tablet.server.Patient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID

/**
 * Asynchronous JSON persistence for patients using kotlinx.serialization.
 * Each patient is one JSON file named by its UUID under the save directory.
 * All file IO runs on Dispatchers.IO; saves of different patients run in
 * parallel coroutines; writes are atomic (temp file + move) so a crash never
 * corrupts a save.
 */
interface PatientPersistence {
    /** Save all patients asynchronously. */
    suspend fun saveAll(patients: List<Patient>, tick: Long)

    /** Load all patients from disk asynchronously. */
    suspend fun loadAll(): List<Patient>
}

/** File-based [PatientPersistence] implementation. */
class PatientStore(
    private val directory: Path = Path.of("saves", "patients"),
) : PatientPersistence {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        Files.createDirectories(directory)
    }

    override suspend fun saveAll(patients: List<Patient>, tick: Long) {
        if (patients.isEmpty()) return
        // One async write per patient, in parallel, all on Dispatchers.IO.
        coroutineScope {
            patients.map { patient ->
                async(Dispatchers.IO) { saveOne(patient, tick) }
            }.awaitAll()
        }
    }

    override suspend fun loadAll(): List<Patient> = withContext(Dispatchers.IO) {
        Files.list(directory).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".json") }
                .map { runCatching { loadOne(it) }.getOrNull() }
                .toList()
                .filterNotNull()
        }
    }

    /** Load a single patient's file; null if the file is gone or unreadable. */
    private fun loadOne(path: Path): Patient? {
        if (!Files.isRegularFile(path)) return null
        val data = json.decodeFromString<PatientData>(
            Files.readString(path, StandardCharsets.UTF_8)
        )
        val params = PatientParams(
            ageYears = data.params.ageYears,
            sex = data.params.sex,
            weightKg = data.params.weightKg,
            lungHealth = data.params.lungHealth,
            renalFunction = data.params.renalFunction,
            cardiacIndex = data.params.cardiacIndex,
            basalMetabolicRate = data.params.basalMetabolicRate,
            hemoglobin = data.params.hemoglobin,
            fixedRenalAcidExcretion = data.params.fixedRenalAcidExcretion,
            feverFactor = data.params.feverFactor,
            comorbidityTolerance = data.params.comorbidityTolerance,
        )
        val id = runCatching { UUID.fromString(data.id) }.getOrElse { return null }
        val values = data.bloodGas
        return if (data.tick > 0 && values.size == PhysiologyBridge.fieldNames().size) {
            val state = PhysiologyBridge.fromValuesArrayWithPharma(
                values.toDoubleArray(),
                data.drugConcentrations,
                data.enzymeInhibition,
                data.receptorEffects,
                params,
            )
            Patient(id, data.name, params, state)
        } else {
            Patient(id, data.name, params, PhysiologyBridge.healthy(params))
        }
    }

    /** Atomic single-file save: write to a temp file, then move into place. */
    private fun saveOne(patient: Patient, tick: Long) {
        val p = patient.params
        val data = PatientData(
            id = patient.id.toString(),
            name = patient.name,
            tick = tick,
            params = PatientParamsData(
                ageYears = p.ageYears(),
                sex = p.sex(),
                weightKg = p.weightKg(),
                lungHealth = p.lungHealth(),
                renalFunction = p.renalFunction(),
                cardiacIndex = p.cardiacIndex(),
                basalMetabolicRate = p.basalMetabolicRate(),
                hemoglobin = p.hemoglobin(),
                fixedRenalAcidExcretion = p.fixedRenalAcidExcretion(),
                feverFactor = p.feverFactor(),
                comorbidityTolerance = p.comorbidityTolerance(),
            ),
            bloodGas = PhysiologyBridge.valuesArray(patient.bloodGas).toList(),
            drugConcentrations = patient.bloodGas.drugConcentrations,
            enzymeInhibition = patient.bloodGas.enzymeInhibition,
            receptorEffects = patient.bloodGas.receptorEffects,
        )
        val text = json.encodeToString(PatientData.serializer(), data)
        val target = directory.resolve("${patient.id}.json")
        val temp = Files.createTempFile(directory, "${patient.id}", ".tmp")
        try {
            Files.writeString(
                temp, text, StandardCharsets.UTF_8,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING
            )
            moveAtomically(temp, target)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    /**
     * Move the temp file into place, tolerating concurrent writers of the
     * same patient (autosave + admit + manual save can overlap): Windows
     * ATOMIC_MOVE intermittently throws AccessDeniedException when the
     * destination was just replaced by another thread, so retry, and fall
     * back to a non-atomic move if the filesystem refuses atomicity.
     */
    private fun moveAtomically(temp: Path, target: Path) {
        var attempt = 0
        while (true) {
            attempt++
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                return
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
                return
            } catch (_: java.nio.file.AccessDeniedException) {
                if (attempt >= 3) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
                    return
                }
                Thread.sleep(15L * attempt)
            }
        }
    }
}
