package com.github.kusa233.tablet.persistence

import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.server.Patient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * One line of a lab report.
 */
@Serializable
data class BloodResultRow(
    val name: String,        // e.g. "Potassium"
    val value: Double,       // measured value
    val unit: String,        // e.g. "mmol/L"
    val reference: String,   // e.g. "3.5-5.0"
    val low: Double,         // reference lower bound (for colouring)
    val high: Double,        // reference upper bound (for colouring)
)

/** Immutable lab snapshot taken once at admission. */
@Serializable
data class BloodResultData(
    val patientId: String,
    val patientName: String,
    val takenAtTick: Long,
    val rows: List<BloodResultRow>,
)

/**
 * Blood test results: generated ONCE when a patient is admitted and then
 * never changed (no repeat measurements unless a new lab order is added).
 * Stored as one JSON file per patient under saves/blood.
 */
class BloodResultStore(
    private val directory: Path = Path.of("saves", "blood"),
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** In-memory cache of loaded results, so files are read at most once. */
    private val cache = ConcurrentHashMap<UUID, BloodResultData>()

    init {
        Files.createDirectories(directory)
    }

    /**
     * Take the one-time snapshot for a patient (capturing the CURRENT
     * physiology, i.e. the poisoning state at admission) and write it to
     * disk. If a snapshot already exists it is left untouched — labs are
     * never reordered automatically.
     */
    suspend fun snapshotIfAbsent(patient: Patient, tick: Long): BloodResultData {
        val id = patient.id
        cache[id]?.let { return it }
        // Everything below runs on the IO dispatcher and tolerates a missing
        // (or concurrently recreated) save directory.
        return withContext(Dispatchers.IO) {
            val file = directory.resolve("$id.json")
            val existing = loadFromDisk(id)
            if (existing != null) {
                cache[id] = existing
                return@withContext existing
            }
            val data = measure(patient, tick)
            runCatching { writeAtomic(file, data) }
                .onFailure {
                    // A failed write must not break the game; the snapshot
                    // stays in memory and the next launch retries the file.
                    System.err.println("blood result write failed for $id: $it")
                }
            cache[id] = data
            data
        }
    }

    /** Get the stored results, or null if this patient was never sampled. */
    suspend fun load(patientId: UUID): BloodResultData? {
        cache[patientId]?.let { return it }
        val data = loadFromDisk(patientId) ?: return null
        cache[patientId] = data
        return data
    }

    /** Forget a departed patient's cached entry. */
    fun forget(patientId: UUID) {
        cache.remove(patientId)
    }

    private fun loadFromDisk(patientId: UUID): BloodResultData? {
        val file = directory.resolve("$patientId.json")
        if (!Files.isRegularFile(file)) return null
        return runCatching {
            json.decodeFromString<BloodResultData>(
                Files.readString(file, StandardCharsets.UTF_8)
            )
        }.getOrNull()
    }

    private fun writeAtomic(file: Path, data: BloodResultData) {
        // Recreate the directory if it disappeared (e.g. the user wiped
        // saves/ while the game was running).
        Files.createDirectories(file.parent)
        val text = json.encodeToString(BloodResultData.serializer(), data)
        val temp = Files.createTempFile(file.parent, "blood", ".tmp")
        try {
            Files.writeString(
                temp, text, StandardCharsets.UTF_8,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING
            )
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    /** Read the patient's current physiology into a lab report. */
    private fun measure(patient: Patient, tick: Long): BloodResultData {
        val bg = patient.bloodGas
        val d = patient.derived
        val ranges = PhysiologyBridge.ranges()

        fun row(name: String, value: Double, unit: String, rangeKey: String): BloodResultRow {
            val r = ranges[rangeKey]
            return BloodResultRow(
                name = name,
                value = value,
                unit = unit,
                reference = if (r != null) "%.1f-%.1f".format(r.min(), r.max()) else "-",
                low = r?.min() ?: 0.0,
                high = r?.max() ?: 0.0,
            )
        }

        val rows = listOf(
            row("Sodium", bg.sodium, "mmol/L", "sodium"),
            row("Potassium", bg.potassium, "mmol/L", "potassium"),
            row("Chloride", bg.chloride, "mmol/L", "chloride"),
            row("Calcium", bg.calcium, "mg/dL", "calcium"),
            row("Magnesium", bg.magnesium, "mg/dL", "magnesium"),
            row("Bicarbonate", bg.bicarbonate, "mmol/L", "bicarbonate"),
            row("Lactate", bg.lactate, "mmol/L", "lactate"),
            row("pH", d.ph, "", "pH"),
            row("PaCO2", bg.paCO2, "mmHg", "paCO2"),
            row("PaO2", bg.paO2, "mmHg", "paO2"),
            row("SaO2", d.sO2, "%", "sO2"),
            row("COHb", bg.carboxyHb, "%", "carboxyHb"),
            row("MetHb", bg.methemoglobin, "%", "methemoglobin"),
            row("Anion gap", d.anionGap, "mEq/L", "anionGap"),
            row("Base excess", d.baseExcess, "mEq/L", "baseExcess"),
        )
        return BloodResultData(
            patientId = patient.id.toString(),
            patientName = patient.name,
            takenAtTick = tick,
            rows = rows,
        )
    }
}
