package com.github.kusa233.tablet.physiology

import scala.math.{log10, pow}

/**
 * Blood gas mathematics — pH is computed on demand via Henderson–Hasselbalch,
 * oxygen saturation via the O2 dissociation curve (Hill approximation with
 * Bohr / temperature / COHb shifts), the alveolar gas equation, the Winter
 * formula, and the anion gap.
 */
object GasMath {

  /** pH = pK' + log10(HCO3 / (0.03 × PaCO2)) with temperature-corrected pK'. */
  def pH(hco3: Double, paco2: Double, temperature: Double): Double = {
    val pK = 6.1 - 0.0026 * (temperature - 37.0) // temperature correction
    val dissolved = 0.03 * paco2                  // dissolved CO2 in mmol/L
    pK + log10(hco3 / dissolved)
  }

  /** Solve HCO3 for a target pH (used by interventions). */
  def bicarbonateForTargetPH(targetPH: Double, paco2: Double, temperature: Double): Double = {
    val pK = 6.1 - 0.0026 * (temperature - 37.0)
    0.03 * paco2 * pow(10.0, targetPH - pK)
  }

  /** Solve HCO3 from a given pH and PaCO2 (read back current state). */
  def bicarbonateFromPH(ph: Double, paco2: Double, temperature: Double): Double = {
    val pK = 6.1 - 0.0026 * (temperature - 37.0)
    0.03 * paco2 * pow(10.0, ph - pK)
  }

  /** Anion gap Na⁺ − (Cl⁻ + HCO3⁻), mEq/L. */
  def anionGap(sodium: Double, chloride: Double, hco3: Double): Double =
    sodium - chloride - hco3

  /** Winter formula: expected compensatory PaCO2 = 1.5 × HCO3 + 8 (± 2). */
  def winterFormulaPaCO2(hco3: Double): Double = 1.5 * hco3 + 8.0

  /** Chronic respiratory acidosis compensation: HCO3 = 24 + 0.35 × (PaCO2 − 40). */
  def chronicRespAcidCompensation(paco2: Double): Double = 24.0 + 0.35 * (paco2 - 40.0)

  /** Chronic respiratory alkalosis compensation: HCO3 = 24 − 0.5 × (40 − PaCO2). */
  def chronicRespAlkCompensation(paco2: Double): Double = 24.0 - 0.5 * (40.0 - paco2)

  /** Alveolar gas equation with respiratory quotient R = 0.8: PAO2 = FiO2 × (Patm − PH2O) − PaCO2 / R. */
  def alveolarGasEquation(fio2: Double, paco2: Double): Double =
    fio2 * (760.0 - 47.0) - paco2 / 0.8

  /** A–a gradient = PAO2 − PaO2 (sea level, room air FiO2 = 0.21). */
  def aAGradient(paO2: Double, paco2: Double): Double =
    alveolarGasEquation(0.21, paco2) - paO2

  /** Base excess (simplified Van Slyke form, mEq/L). */
  def baseExcess(hco3: Double, ph: Double): Double =
    hco3 - 24.0 + 2.0 * (ph - 7.4) * 10.0

  // ---- O2 dissociation curve ----

  /**
   * Arterial oxygen saturation:
   * Hill equation with n = 2.7 approximating the standard curve, base P50 of
   * 26.8 mmHg; Bohr effect (pH / CO2) and temperature shifts applied to P50;
   * COHb and MetHb occupy binding sites and reduce functional saturation.
   * Returns SO2 in % (0–100).
   */
  def oxygenSaturation(paO2: Double, temperature: Double, ph: Double,
                       paco2: Double, carboxyHb: Double, metHb: Double): Double = {
    val phShift    = 1.0 - 0.48 * (ph - 7.4)               // Bohr: pH -0.1 raises P50 by ~4.8% (right shift)
    val co2Shift   = 1.0 + 0.006 * (paco2 - 40.0)          // higher CO2 favors O2 release (right shift)
    val tempShift  = 1.0 + 0.0238 * (temperature - 37.0)   // +1 °C raises P50 by 2.38%
    val p50        = 26.8 * phShift * co2Shift * tempShift
    val x          = paO2 / p50
    val so2        = pow(x, 2.7) / (1.0 + pow(x, 2.7))     // Hill equation, n = 2.7
    val functional = 100.0 * so2
    val withDyshb  = functional * (1.0 - carboxyHb / 100.0 - metHb / 100.0)
    clamp03100(withDyshb)
  }

  /** Mixed venous SO2 (no COHb input). */
  def venousOxygenSaturation(pvO2: Double, temperature: Double, ph: Double, paco2: Double): Double =
    oxygenSaturation(pvO2, temperature, ph, paco2, 0.0, 0.0)

  private def clamp03100(v: Double): Double =
    if (v < 0.0) 0.0 else if (v > 100.0) 100.0 else v
}
