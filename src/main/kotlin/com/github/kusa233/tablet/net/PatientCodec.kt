package com.github.kusa233.tablet.net

import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.bridge.PhysiologyBridge.PatientParams
import com.github.kusa233.tablet.persistence.PatientData
import com.github.kusa233.tablet.persistence.PatientParamsData
import com.github.kusa233.tablet.server.Patient
import java.util.UUID

/** Patient <-> wire DTO mapping shared by the server and the client. */
object PatientCodec {

    fun toData(patient: Patient): PatientData {
        val p = patient.params
        return PatientData(
            id = patient.id.toString(),
            name = patient.name,
            tick = 0,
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
    }

    /** Rebuild a live [Patient] from the wire DTO; null if unparseable. */
    fun fromData(data: PatientData): Patient? {
        val p = data.params
        val params = PatientParams(
            ageYears = p.ageYears,
            sex = p.sex,
            weightKg = p.weightKg,
            lungHealth = p.lungHealth,
            renalFunction = p.renalFunction,
            cardiacIndex = p.cardiacIndex,
            basalMetabolicRate = p.basalMetabolicRate,
            hemoglobin = p.hemoglobin,
            fixedRenalAcidExcretion = p.fixedRenalAcidExcretion,
            feverFactor = p.feverFactor,
            comorbidityTolerance = p.comorbidityTolerance,
        )
        val id = runCatching { UUID.fromString(data.id) }.getOrElse { return null }
        val values = data.bloodGas
        return if (values.size == PhysiologyBridge.fieldNames().size) {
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
}
