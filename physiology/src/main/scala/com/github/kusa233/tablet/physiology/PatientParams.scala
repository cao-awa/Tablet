package com.github.kusa233.tablet.physiology

/** Per-patient parameters (compensation capacity, organ function, etc.). */
final case class PatientParams(
  ageYears: Int,           // years
  sex: String,            // "male" / "female"
  weightKg: Double,       // kg
  lungHealth: Double,     // 0–1, 1 = healthy lungs
  renalFunction: Double, // 0–1, 1 = normal renal function
  cardiacIndex: Double,    // L/min/m² cardiac index
  basalMetabolicRate: Double, // relative basal metabolic rate (1.0 = normal)
  hemoglobin: Double,      // g/dL
  fixedRenalAcidExcretion: Double, // mmol/L/h fixed acid excreted by kidneys
  feverFactor: Double,     // relative heat production
  comorbidityTolerance: Double // 0–1, patient tolerance to acid–base derangement
) {
  require(weightKg > 0 && lungHealth >= 0 && lungHealth <= 1.0, "patient parameters out of range")
  require(renalFunction >= 0 && renalFunction <= 1.0, "renal function parameter out of range")
}

object PatientParams {
  def adult(): PatientParams = PatientParams(
    ageYears = 40,
    sex = "male",
    weightKg = 70.0,
    lungHealth = 1.0,
    renalFunction = 1.0,
    cardiacIndex = 3.2,
    basalMetabolicRate = 1.0,
    hemoglobin = 15.0,
    fixedRenalAcidExcretion = 1.0,
    feverFactor = 1.0,
    comorbidityTolerance = 1.0
  )

  def copd(): PatientParams = adult().copy(
    lungHealth = 0.35
  )

  def ckd(): PatientParams = adult().copy(
    renalFunction = 0.25
  )

  /** Java-friendly factory aliases. */
  def adultParams(): PatientParams = adult()
  def copdParams(): PatientParams = copd()
  def ckdParams(): PatientParams = ckd()
}
