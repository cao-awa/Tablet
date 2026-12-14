package com.github.kusa233.tablet.persistence

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/** Persisted patient DTO: everything needed to restore a patient exactly. */
@Serializable
data class PatientData(
    val id: String,
    val name: String,
    val tick: Long = 0,
    val params: PatientParamsData,
    /** Flat physiology values in BloodGasState.FieldNames order. */
    val bloodGas: List<Double>,
    /** Drug concentrations in ng/mL per drug/metabolite id. */
    val drugConcentrations: Map<String, Double> = emptyMap(),
    /** Enzyme inhibition level (0..1) per enzyme name. */
    val enzymeInhibition: Map<String, Double> = emptyMap(),
    /** Net receptor effect per receptor name. */
    val receptorEffects: Map<String, Double> = emptyMap(),
)

/** Persisted per-patient physiological parameters. */
@Serializable
data class PatientParamsData(
    val ageYears: Int,
    val sex: String,
    val weightKg: Double,
    val lungHealth: Double,
    val renalFunction: Double,
    val cardiacIndex: Double,
    val basalMetabolicRate: Double,
    val hemoglobin: Double,
    val fixedRenalAcidExcretion: Double,
    val feverFactor: Double,
    val comorbidityTolerance: Double,
)
