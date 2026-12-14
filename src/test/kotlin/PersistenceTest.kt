import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.bridge.copy
import com.github.kusa233.tablet.persistence.PatientData
import com.github.kusa233.tablet.persistence.PatientParamsData
import com.github.kusa233.tablet.persistence.PatientStore
import com.github.kusa233.tablet.server.Patient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Serialization round-trip tests: patient -> JSON file -> patient. */
class PersistenceTest {

    @Test
    fun `kotlinx json round trips the DTO`() {
        val json = Json { encodeDefaults = true }
        val data = PatientData(
            id = "0b17a6e4-9d0c-4f9b-b6a3-2f0a1c8d5e7f",
            name = "Round\"Trip",
            tick = 42,
            params = PatientParamsData(
                ageYears = 55, sex = "female", weightKg = 62.0,
                lungHealth = 0.8, renalFunction = 0.9, cardiacIndex = 3.0,
                basalMetabolicRate = 1.1, hemoglobin = 13.5,
                fixedRenalAcidExcretion = 1.0, feverFactor = 1.2,
                comorbidityTolerance = 0.7,
            ),
            bloodGas = List(26) { it + 0.5 },
        )
        val text = json.encodeToString(PatientData.serializer(), data)
        val back = json.decodeFromString<PatientData>(text)
        assertEquals(data, back)
        assertTrue(text.contains("\"name\""))
    }

    @Test
    fun `patient round trips through disk with same uuid and state`() = runBlocking {
        val dir = Files.createTempDirectory("tablet-saves")
        val store = PatientStore(dir)
        val params = PhysiologyBridge.copdParams()
        val original = Patient.create("Round Trip", params)
        // Disturb the state so it is not just the defaults.
        original.updateState {
            it.copy(potassium = 5.8, bicarbonate = 18.0, carboxyHb = 12.0)
        }

        store.saveAll(listOf(original), tick = 42)
        val loaded = store.loadAll()

        assertEquals(1, loaded.size)
        val back = loaded.first()
        assertEquals(original.id, back.id)
        assertEquals("Round Trip", back.name)
        assertEquals(5.8, back.bloodGas.potassium, 1e-9)
        assertEquals(18.0, back.bloodGas.bicarbonate, 1e-9)
        assertEquals(12.0, back.bloodGas.carboxyHb, 1e-9)
        // Params survive too.
        assertEquals(params.lungHealth(), back.params.lungHealth(), 1e-9)
    }
}
