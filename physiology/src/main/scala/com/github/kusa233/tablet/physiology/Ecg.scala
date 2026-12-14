package com.github.kusa233.tablet.physiology

import com.github.kusa233.tablet.physiology.drugs.{Drugs, EcgEffect}

/**
 * ECG morphology derived from the current physiology.
 *
 * The waveform is not a fixed template: the P/QRS/T/U amplitudes, the QRS
 * width and the QT interval all move with the electrolytes, the acid-base
 * state and the drugs on board, so hyperkalaemia really does produce peaked
 * T waves and widened QRS complexes, hypocalcaemia lengthens the QT interval,
 * and QT-prolonging drugs (haloperidol, metoclopramide, fluconazole) stretch
 * the trace in exactly the same way.
 */
final case class EcgParams(
  pAmp: Double,        // P-wave height
  qAmp: Double,        // Q deflection
  qrsAmp: Double,      // R height
  sAmp: Double,        // S depth
  tAmp: Double,        // T height
  tPeaked: Double,     // 0 = rounded T, 1 = tented/peaked T
  uAmp: Double,        // U-wave height
  qrsWidth: Double,    // QRS duration as a fraction of the normal complex
  qtFactor: Double,    // QT interval as a fraction of normal
  stLevel: Double,     // ST segment offset (fraction of R)
  wander: Double,      // low-frequency baseline wander amplitude
)

object Ecg {

  private val NormalK = 4.0
  private val NormalCa = 9.4
  private val NormalMg = 2.0
  private val NormalNa = 140.0

  /** ECG effect of the electrolytes alone. */
  private def electrolyteShape(bg: BloodGasState): EcgParams = {
    val k = bg.potassium
    val ca = bg.calcium
    val mg = bg.magnesium
    val na = bg.sodium
    val ph = GasMath.pH(bg.bicarbonate, bg.paCO2, bg.temperature)

    // Potassium: peaked T waves and a widening QRS when high; flat T with a
    // prominent U wave when low.
    val hyperK = (k - 5.0).max(0.0)
    val hypoK = (3.5 - k).max(0.0)
    // Potassium: peaked T waves and a widening QRS when high; flat T with a
    // prominent U wave when low.
    val tAmp = 0.30 + 0.16 * hyperK - 0.10 * hypoK
    val tPeaked = (0.28 * hyperK).min(1.0)
    val qrsWidth = 1.0 + 0.22 * hyperK + 0.06 * (na.max(140.0) - na).min(12.0) / 12.0
    val pAmp = (0.16 - 0.06 * hyperK).max(0.02)
    val uAmp = (0.10 * hypoK).min(0.35)

    // Calcium and magnesium lengthen the QT interval when low, shorten it
    // when high (and hypomagnesaemia flattens the T wave).
    val hypoCa = (NormalCa - ca).max(0.0)
    val hyperCa = (ca - NormalCa).max(0.0)
    val hypoMg = (NormalMg - mg).max(0.0)
    val qtFactor = (1.0 + 0.12 * hypoCa - 0.07 * hyperCa + 0.30 * hypoMg).max(0.6)

    // Acidosis widens the QRS slightly and flattens the T wave.
    val acidosis = (7.35 - ph).max(0.0)
    val tAmpPh = tAmp - 0.08 * acidosis
    val qrsWidthAcid = qrsWidth + 0.10 * acidosis

    // The QRS dips clearly below the baseline: the R peak is untouched but
    // the S wave is deep, and hyperkalaemia drags the trough further down.
    EcgParams(
      pAmp = pAmp,
      qAmp = -0.12,
      qrsAmp = 1.0,
      sAmp = -(0.42 + 0.08 * hyperK),
      tAmp = tAmpPh.max(0.0),
      tPeaked = tPeaked,
      uAmp = uAmp,
      qrsWidth = qrsWidthAcid,
      qtFactor = qtFactor,
      stLevel = 0.01 * hyperCa - 0.02 * hypoCa,
      wander = 0.02,
    )
  }

  /** ECG effect of the drugs on board, layered over the electrolyte shape. */
  private def applyDrugs(base: EcgParams, effect: EcgEffect): EcgParams =
    base.copy(
      qrsWidth = base.qrsWidth * (1.0 + effect.qrsWidening),
      qtFactor = base.qtFactor * (1.0 + effect.qtProlongation),
      tAmp = (base.tAmp + effect.tAmplitude).max(0.0),
      tPeaked = (base.tPeaked + effect.tAmplitude * 0.5).min(1.0),
      stLevel = base.stLevel + effect.stDeviation,
    )

  /** Full morphology for a patient state. */
  def params(bg: BloodGasState): EcgParams =
    applyDrugs(electrolyteShape(bg), Drugs.ecgEffect(bg.drugConcentrations))

  /**
   * Sample the waveform at [phase] (one cardiac cycle = 0..1) using the given
   * morphology. Returns roughly -0.4..+1.0.
   */
  def sample(p: EcgParams, phase: Double): Double = {
    val t = phase - math.floor(phase)
    // The QT interval scales the distance from the QRS to the end of the T wave.
    val tCentre = 0.46 + 0.14 * (p.qtFactor - 1.0)
    val tWidth = 0.045 * (0.7 + 0.6 * p.qtFactor)
    val qrsHalf = 0.010 * p.qrsWidth
    val qrsCentre = 0.32

    def g(mu: Double, sigma: Double): Double = {
      val d = t - mu
      math.exp(-(d * d) / (2.0 * sigma * sigma))
    }

    // P wave
    var v = p.pAmp * g(0.18, 0.030)
    // QRS complex: Q, R, S. A widened complex gets broader, not taller.
    v += p.qAmp * g(qrsCentre - qrsHalf * 1.2, qrsHalf * 0.9)
    v += p.qrsAmp * g(qrsCentre, qrsHalf)
    // The S wave sits clear of the R peak so the dip stays visible, and a
    // wider sigma keeps it readable at pixel scale.
    v += p.sAmp * g(qrsCentre + qrsHalf * 1.6, qrsHalf * 1.1)
    // ST segment shift
    v += p.stLevel * g(qrsCentre + 0.06, 0.035)
    // T wave: peaked T waves are taller and narrower.
    val tSigma = tWidth * (1.0 - 0.45 * p.tPeaked)
    v += p.tAmp * (1.0 + 0.8 * p.tPeaked) * g(tCentre, tSigma.max(0.012))
    // U wave after the T wave
    v += p.uAmp * g(tCentre + 0.14, 0.05)
    // Slow baseline wander
    v += p.wander * math.sin(2.0 * math.Pi * t)
    v
  }

  /**
   * Heart-rate contribution from the electrolytes: hyperkalaemia slows the
   * conduction system, acidosis drives tachycardia.
   */
  def electrolyteChronotropy(bg: BloodGasState): Double = {
    val hyperK = (bg.potassium - 5.0).max(0.0)
    val acidosis = (7.35 - GasMath.pH(bg.bicarbonate, bg.paCO2, bg.temperature)).max(0.0)
    val hypoCa = (NormalCa - bg.calcium).max(0.0)
    -7.0 * hyperK + 26.0 * acidosis - 1.2 * hypoCa
  }

  /** Heart-rate contribution from the drugs on board. */
  def drugChronotropy(bg: BloodGasState): Double = {
    val e = Drugs.ecgEffect(bg.drugConcentrations)
    e.tachycardia - e.bradycardia
  }

  /**
   * Respiratory-drive contribution from the drugs on board (0..~1).
   * Sympathomimetic stimulants fight opioid respiratory depression: their
   * stimulation is subtracted from the depressive effect in the drive
   * formula, so naloxone-like reversal also happens pharmacologically here.
   */
  def drugRespiratoryStimulation(bg: BloodGasState): Double =
    Drugs.ecgEffect(bg.drugConcentrations).respStimulation

  // ------------------------------------------------------------------
  // Stimulant overdose: arrhythmias and rhabdomyolysis
  // ------------------------------------------------------------------

  /**
   * How deep into the catecholamine-crisis region the patient currently is.
   * 0 = no stimulant toxicity; 1.0 = at the escalation threshold; above 1 is
   * the quadratic runaway gain. Gates arrhythmia onset and the injury clock.
   */
  def stimulantCrisisLevel(bg: BloodGasState): Double = {
    bg.drugConcentrations.flatMap { case (id, conc) =>
      Drugs.byId.get(id).filter(_.isStimulant).map { drug =>
        val base = conc / (conc + 40.0)
        if (conc > drug.stimulantToxicityThreshold) {
          val excess = conc / drug.stimulantToxicityThreshold
          base * (1.0 + 6.0 * (excess - 1.0) * (excess - 1.0)) * (conc / drug.stimulantToxicityThreshold)
        } else 0.0
      }
    }.foldLeft(0.0)(math.max)
  }

  /**
   * Ventricular arrhythmia risk (0..1) from the whole picture: stimulant
   * crisis depth, QT prolongation, acidosis and rhabdomyolysis-related
   * myocyte injury all push it up.
   */
  def arrhythmiaRisk(bg: BloodGasState): Double = {
    val crisis = stimulantCrisisLevel(bg).min(3.0)
    val p = params(bg)
    val ph = GasMath.pH(bg.bicarbonate, bg.paCO2, bg.temperature)
    val acidosis = (7.35 - ph).max(0.0)
    val qtcExcess = (p.qtFactor - 1.0).max(0.0)
    val hypokalemia = (3.5 - bg.potassium).max(0.0)
    var risk = 0.30 * crisis + 0.30 * qtcExcess + 0.25 * acidosis + 0.18 * hypokalemia
    risk += 0.20 * bg.myocyteInjury
    risk.min(1.0)
  }

  /** Grade of arrhythmia to display: 0 none, 1 PVC, 2 torsades, 3 VF. */
  def arrhythmiaGrade(bg: BloodGasState): Int = {
    val risk = arrhythmiaRisk(bg)
    if (risk >= 0.80) 3
    else if (risk >= 0.55) 2
    else if (risk >= 0.25) 1
    else 0
  }
}