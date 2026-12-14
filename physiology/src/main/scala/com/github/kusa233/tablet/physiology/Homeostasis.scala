package com.github.kusa233.tablet.physiology

import scala.math.{abs, max, min, pow, signum}

/**
 * Homeostasis integrator — advances a BloodGasState by one simulation tick.
 *
 * Model philosophy: plasma concentrations are driven toward homeostatic
 * targets by organ function (kidneys, lungs), disturbed by pathological
 * production rates (fixed acid, CO2, CO exposure) and intervention inputs
 * (infusion rates, fluid removal, ventilator settings). pH and SO2 are never
 * integrated — they are derived on demand by GasMath.
 *
 * All rates are expressed per hour; the tick step converts them internally.
 */
object Homeostasis {

  /** Tick duration in seconds (server tick loop: 100 ms = 1 tick). */
  final val TickSeconds: Double = 0.1

  private def clamp(v: Double, lo: Double, hi: Double): Double =
    if (v < lo) lo else if (v > hi) hi else v

  /**
   * Advance the state by one tick (0.1 s).
   * Returns a new immutable state; the input state is untouched.
   */
  def tick(state: BloodGasState): BloodGasState = {
    val p = state.params
    val dtH = TickSeconds / 3600.0 // tick duration in hours

    // ---- 0. Pharmacology first: concentrations, metabolites, receptor effects.
    // Running it first lets the rest of this tick see current drug effects
    // (opioid respiratory depression, alpha1 vasoconstriction, etc.).
    val pharma = Pharmacology.tick(state)
    val muOpioid = pharma.receptorEffects.getOrElse(Pharmacology.Receptor.MuOpioid, 0.0)

    // ---- 0b. Stimulant overload -> rhabdomyolysis --------------------------
    // Sustained sympathomimetic crisis damages myocytes: after ~1500 ticks
    // (150 s) of escalating stimulant effect, muscle injury accumulates,
    // releasing CK, myoglobin, potassium and acid into the plasma (which
    // feeds the acid-base model below through acidGenerationRate).
    val stimEffect = Ecg.drugRespiratoryStimulation(state)
    val crisisEscalation = Ecg.stimulantCrisisLevel(state)
    var myocyteInjury = state.myocyteInjury
    var plasmaCK = state.plasmaCK
    var plasmaMyoglobin = state.plasmaMyoglobin
    var acidGenerationRate = state.acidGenerationRate
    var potassiumInflux = state.potassiumInflux
    if (crisisEscalation > 1.0) {
      // Injury accrues once the crisis has persisted long enough: the
      // escalation level gates the rate, so mild overdose never triggers it.
      val injuryRate = clamp((crisisEscalation - 1.0) * 0.02, 0.0, 0.2) * dtH * 36.0
      myocyteInjury = clamp(myocyteInjury + injuryRate, 0.0, 1.0)
      // Markers wash into plasma proportionally to the injury.
      plasmaCK = clamp(plasmaCK + myocyteInjury * 900.0 * dtH * 36.0, 150.0, 120000.0)
      plasmaMyoglobin = clamp(plasmaMyoglobin + myocyteInjury * 900.0 * dtH * 36.0, 60.0, 50000.0)
      // Injured muscle leaks potassium and anaerobic acid.
      potassiumInflux = potassiumInflux + myocyteInjury * 8.0
      acidGenerationRate = acidGenerationRate + myocyteInjury * 6.0
    }

    // ---- 0c. Ventricular fibrillation: death clock and defibrillation ----
    // VF is detected with the Scala arrhythmia model; a sustained VF episode
    // longer than 450 ticks (45 s) kills the patient. A defibrillation
    // shock forces 300 ticks of normal sinus rhythm afterwards.
    // During the post-shock sinus lock the arrhythmia model is suppressed:
    // the heart holds a normal rhythm for 300 ticks.
    val inVF = state.sinusLockTicks <= 0 && Ecg.arrhythmiaGrade(pharma) == 3
    var vfTicks = state.vfTicks
    var sinusLockTicks = state.sinusLockTicks
    if (inVF) {
      vfTicks = if (vfTicks < 0) 1 else vfTicks + 1
      sinusLockTicks = 0
    } else {
      vfTicks = 0
      if (sinusLockTicks > 0) sinusLockTicks -= 1
    }

    // ---- 1. Acid production, buffering, renal excretion -------------------
    // Fixed acid (ketoacids etc.) above renal capacity consumes bicarbonate
    // 1:1. Lactate above its baseline adds its own acid load. The baseline
    // dietary acid production matches the healthy renal excretion capacity,
    // so a healthy patient is exactly in balance (net acid = 0).
    val baselineAcidProduction = p.fixedRenalAcidExcretion            // mmol/L/h normal dietary acid load
    val renalAcidExcretion = p.fixedRenalAcidExcretion * p.renalFunction // mmol/L/h
    val lactateAcid = max(0.0, state.lactate - 1.0) * 1.5              // mmol/L/h equivalent
    val totalAcidProduction = baselineAcidProduction + state.acidGenerationRate + lactateAcid
    val netAcid = totalAcidProduction - renalAcidExcretion              // mmol/L/h
    val acidLoad = clamp(state.plasmaAcidLoad + netAcid * dtH, 0.0, 60.0)

    // ---- 2. Bicarbonate ----------------------------------------------------
    // Chronic renal compensation target follows the chronic respiratory
    // compensation curves; metabolic normalization pulls toward 24.
    val chronicHco3Target =
      if (state.paCO2 > 45.0) GasMath.chronicRespAcidCompensation(state.paCO2)
      else if (state.paCO2 < 35.0) GasMath.chronicRespAlkCompensation(state.paCO2)
      else 24.0
    val renalHco3Rate = 0.3 * p.renalFunction                          // proportional rate /h
    var hco3 = state.bicarbonate
    hco3 -= netAcid * dtH                                             // acid consumption
    hco3 += state.bicarbonateInflux * dtH                             // exogenous bicarbonate
    hco3 += (chronicHco3Target - hco3) * renalHco3Rate * dtH          // renal regeneration
    hco3 = clamp(hco3, 1.0, 60.0)

    // ---- 3. PaCO2: alveolar ventilation vs production ----------------------
    // Chemoreceptor target: Winter compensation for metabolic derangement,
    // limited by lung health (COPD cannot hyperventilate to the Winter value
    // and chronically retains CO2 through hypoventilation).
    val winterTarget = GasMath.winterFormulaPaCO2(hco3)
    val ventilationBase =
      if (hco3 < 22.0) winterTarget                                   // metabolic acidosis: blow off
      else if (hco3 > 26.0) min(50.0, 0.7 * hco3 + 8.0)               // metabolic alkalosis: retain
      else 40.0
    val hypoventilation = (1.0 - p.lungHealth) * 35.0                  // chronic retention, mmHg
    // Opioid respiratory depression: ventilatory drive falls, CO2 rises.
    val respDepression = max(0.0, muOpioid) * 28.0                    // up to +28 mmHg at full effect
    val co2Target = clamp(ventilationBase * (0.55 + 0.45 * p.lungHealth) + hypoventilation + respDepression, 15.0, 110.0)
    val co2Production = state.co2ProductionRate + 2.5 * p.basalMetabolicRate // mmHg/h
    val ventRelax = 12.0 * (0.3 + 0.7 * p.lungHealth)                  // relaxation rate /h
    var paCO2 = state.paCO2
    paCO2 += co2Production * dtH
    paCO2 += (co2Target - paCO2) * ventRelax * dtH
    paCO2 = clamp(paCO2, 10.0, 150.0)

    // ---- 4. PaO2: FiO2, alveolar equation, V/Q mismatch -------------------
    val pao2Alveolar = GasMath.alveolarGasEquation(state.fio2, paCO2)
    val lungFactor = 0.45 + 0.55 * p.lungHealth                        // shunt + V/Q mismatch
    val pao2Target = clamp(pao2Alveolar * lungFactor, 20.0, 500.0)
    var paO2 = state.paO2 + (pao2Target - state.paO2) * 40.0 * dtH     // gas exchange is fast
    paO2 = clamp(paO2, 20.0, 500.0)

    // ---- 5. Sodium and chloride --------------------------------------------
    val renalNaRate = 3.0 * p.renalFunction                           // proportional rate /h
    var sodium = state.sodium
    sodium += state.sodiumInflux * dtH
    sodium += state.fluidRemovalRate * 2.7 * dtH                      // hemoconcentration effect
    sodium -= (sodium - 140.0) * renalNaRate * dtH
    sodium = clamp(sodium, 100.0, 190.0)

    // Chloride follows electroneutrality: when HCO3 falls, Cl rises
    // (hyperchloremic compensation); renal control drags Cl toward the
    // value that keeps the anion gap near 12.
    val clTarget = clamp(sodium - hco3 - 12.0, 80.0, 130.0)
    var chloride = state.chloride
    chloride += state.chlorideInflux * dtH
    chloride -= (chloride - clTarget) * renalNaRate * dtH
    chloride = clamp(chloride, 60.0, 150.0)

    // ---- 6. Potassium: renal excretion and pH-driven cell shift ------------
    val phNow = GasMath.pH(hco3, paCO2, state.temperature)
    val kPhTarget = 4.0 + 6.0 * (7.4 - phNow)                          // ~+0.6 mmol/L per 0.1 pH fall
    var potassium = state.potassium
    potassium += state.potassiumInflux * dtH
    potassium += (kPhTarget - potassium) * 0.5 * dtH                   // cellular shift, slow
    potassium -= (potassium - 4.0) * 0.35 * p.renalFunction * dtH     // renal excretion
    potassium = clamp(potassium, 1.0, 9.9)

    // ---- 7. Calcium and magnesium -----------------------------------------
    var calcium = state.calcium
    calcium += state.calciumInflux * dtH
    calcium -= (calcium - 9.4) * 0.25 * dtH                           // homeostatic pull
    calcium = clamp(calcium, 1.0, 20.0)

    var magnesium = state.magnesium
    magnesium += state.magnesiumInflux * dtH
    magnesium -= (magnesium - 2.0) * 0.20 * dtH
    magnesium = clamp(magnesium, 0.1, 10.0)

    // ---- 8. Lactate: hypoxic production, hepatic clearance -----------------
    val so2Now = GasMath.oxygenSaturation(paO2, state.temperature, phNow, paCO2, state.carboxyHb, state.methemoglobin)
    val hypoxia = if (so2Now < 85.0) (85.0 - so2Now) / 85.0 else 0.0
    val lactateProduction = hypoxia * 6.0                              // mmol/L/h from tissue hypoxia
    var lactate = state.lactate
    lactate += lactateProduction * dtH
    lactate -= (lactate - 0.5) * 1.2 * dtH                             // hepatic clearance (Cori cycle)
    lactate = clamp(lactate, 0.05, 30.0)

    // ---- 9. Carboxyhemoglobin: CO binding and clearance --------------------
    // COHb dissociates with a half-life of ~300 min on room air, ~90 min on
    // high-flow O2, ~45 min with near-100% FiO2; endogenous level ~0.5%.
    val coHalfLifeH = {
      val minutes = if (state.fio2 >= 0.99) 45.0 else if (state.fio2 >= 0.5) 90.0 else 300.0
      minutes / 60.0
    }
    var coHb = state.carboxyHb
    coHb -= (coHb - 0.5) * (math.log(2.0) / coHalfLifeH) * dtH
    coHb = clamp(coHb, 0.0, 90.0)

    // ---- 10. Methemoglobin: slow reduction toward baseline ------------------
    var metHb = state.methemoglobin
    metHb -= (metHb - 0.5) * (math.log(2.0) / 8.0) * dtH              // half-life ~8 h toward ~0.5%
    metHb = clamp(metHb, 0.0, 60.0)

    // ---- 11. Temperature: fever vs heat loss --------------------------------
    val tempTarget = 36.8 + 3.0 * (p.feverFactor - 1.0)
    var temperature = state.temperature
    temperature += (tempTarget - temperature) * 0.15 * dtH
    temperature = clamp(temperature, 28.0, 43.0)

    // ---- 12. Cardiovascular system -------------------------------------------
    // Receptor effects drive the autonomic tone (see section 0 for keys).
    val r = pharma.receptorEffects
    val alpha1 = r.getOrElse(Pharmacology.Receptor.Alpha1, 0.0)
    val beta1 = r.getOrElse(Pharmacology.Receptor.Beta1, 0.0)
    val muscarinic = r.getOrElse(Pharmacology.Receptor.Muscarinic, 0.0)

    // Heart rate: autonomics + temperature (fever ~+10 /min per °C).
    // Autonomic chronotropic response has a ~30 s time constant (120/h).
    val hrTarget = clamp(
      72.0 +
        45.0 * beta1 +                 // sympathetic stimulation
        60.0 * max(0.0, -muscarinic) - // anticholinergic tachycardia
        25.0 * max(0.0, muscarinic) -  // cholinergic bradycardia
        10.0 * (temperature - 37.0) -  // fever tachycardia
        12.0 * muOpioid +              // opioid vagal effect
        Ecg.drugChronotropy(state) +   // drug-specific chronotropy
        Ecg.electrolyteChronotropy(state), // K+/Ca2+/pH effects on rate
      20.0, 220.0
    )
    var heartRate = state.heartRate + (hrTarget - state.heartRate) * 120.0 * dtH
    heartRate = clamp(heartRate, 10.0, 240.0)

    // Cardiac output: HR-driven (proportional to HR/72) with beta1 boost.
    val strokeVolume = clamp(0.070 + 0.010 * beta1 - 0.02 * max(0.0, -beta1), 0.02, 0.12) // L
    var cardiacOutput = heartRate * strokeVolume
    cardiacOutput = clamp(cardiacOutput, 0.5, 15.0)

    // SVR: alpha1 vasoconstriction. Baseline 1440 dyn·s/cm^5 keeps the
    // hemodynamic identity (MAP = CO × SVR / 80) at 90 mmHg for CO 5 L/min.
    // Vascular tone responds within ~1 minute (60/h).
    var svr = state.svr +
      (1440.0 * (1.0 + 0.6 * alpha1 - 0.3 * max(0.0, -alpha1)) - state.svr) * 60.0 * dtH
    svr = clamp(svr, 300.0, 4000.0)

    // MAP = CO × SVR / 80 (standard hemodynamic identity).
    var map = cardiacOutput * svr / 80.0
    // Blood volume affects filling: low volume lowers MAP (hypovolemia).
    val volumeFactor = clamp(state.bloodVolumeL / 5.0, 0.3, 1.3)
    map = clamp(map * volumeFactor, 20.0, 250.0)

    // Blood volume: fluid removal (diuresis) vs no intake (small insensible
    // loss); rescue transfusion would be an intervention input.
    var bloodVolumeL = state.bloodVolumeL
    bloodVolumeL -= state.fluidRemovalRate * dtH
    bloodVolumeL -= 0.08 * dtH          // insensible loss
    bloodVolumeL = clamp(bloodVolumeL, 0.5, 8.0)

    // Urine output: MAP-driven renal perfusion; oliguria below MAP 65.
    // Renal tubular response has a ~30 min time constant (2/h).
    val perfusionFactor = clamp((map - 40.0) / 50.0, 0.0, 1.4) * p.renalFunction
    val urineTarget = clamp(60.0 * perfusionFactor, 0.0, 500.0)
    var urineOutput = state.urineOutput + (urineTarget - state.urineOutput) * 2.0 * dtH
    urineOutput = clamp(urineOutput, 0.0, 800.0)

    // ---- 13. Death: vitals collapse ---------------------------------------
    // After 45 s of untreated VF the patient is dead: circulation stops.
    // The dead state persists (no spontaneous resuscitation); the displayed
    // vitals decay to a lifeless flatline.
    val dead = state.isDead || vfTicks > 450
    var finalHr = heartRate
    var finalMap = map
    var finalCo = cardiacOutput
    var finalSpo2 = 0.0
    var finalRR = state.respRate
    if (dead) {
      finalHr = 1.0
      finalMap = 5.0
      finalCo = 0.5
      finalRR = 0.0
    }

    pharma.copy(
      sodium = sodium,
      chloride = chloride,
      potassium = potassium,
      calcium = calcium,
      magnesium = magnesium,
      bicarbonate = hco3,
      lactate = lactate,
      paCO2 = paCO2,
      paO2 = paO2,
      carboxyHb = coHb,
      methemoglobin = metHb,
      temperature = temperature,
      plasmaAcidLoad = acidLoad,
      acidGenerationRate = acidGenerationRate,
      potassiumInflux = potassiumInflux,
      heartRate = finalHr,
      map = finalMap,
      cardiacOutput = finalCo,
      svr = svr,
      urineOutput = urineOutput,
      bloodVolumeL = bloodVolumeL,
      myocyteInjury = myocyteInjury,
      plasmaCK = plasmaCK,
      plasmaMyoglobin = plasmaMyoglobin,
      vfTicks = vfTicks,
      sinusLockTicks = sinusLockTicks
    )
  }

  /**
   * Defibrillation: 360 J shock. Clears the VF episode (whatever its
   * duration) and forces 300 ticks of normal sinus rhythm afterwards.
   * Returns the new state, or the input unchanged when the patient is dead
   * (a dead heart cannot be shocked back).
   */
  def defibrillate(state: BloodGasState): BloodGasState =
    if (state.isDead) state
    else state.copy(vfTicks = 0, sinusLockTicks = 300)

  // ------------------- derived values -------------------'

  /** All derived (computed) quantities for display. */
  def derive(state: BloodGasState): DerivedBloodGas = {
    val ph = GasMath.pH(state.bicarbonate, state.paCO2, state.temperature)
    val so2 = GasMath.oxygenSaturation(state.paO2, state.temperature, ph, state.paCO2, state.carboxyHb, state.methemoglobin)
    // Measured respiratory rate: baseline with opioid-driven respiratory
    // depression, acidosis-driven hyperventilation and drug-driven
    // stimulation (sympathomimetics fight the opioid depression). The
    // baseline itself is never modified (no ratchet effect).
    val muOpioid = state.receptorEffects.getOrElse(Pharmacology.Receptor.MuOpioid, 0.0)
    val respStim = Ecg.drugRespiratoryStimulation(state)
    val respDrive = 1.0 - 0.55 * max(0.0, muOpioid) + 0.4 * (7.4 - ph) + 0.6 * respStim
    val respRateMeasured = clamp(state.respRate * respDrive, 2.0, 60.0)
    DerivedBloodGas(
      ph = ph,
      sO2 = so2,
      anionGap = GasMath.anionGap(state.sodium, state.chloride, state.bicarbonate),
      baseExcess = GasMath.baseExcess(state.bicarbonate, ph),
      aAGradient = GasMath.aAGradient(state.paO2, state.paCO2),
      expectedPaCO2 = GasMath.winterFormulaPaCO2(state.bicarbonate),
      respRateMeasured = respRateMeasured
    )
  }
}

/** Derived (never integrated) blood gas quantities, real units. */
final case class DerivedBloodGas(
  ph: Double,           // pH units (7.35–7.45)
  sO2: Double,          // %  (95–100)
  anionGap: Double,     // mEq/L (8–12)
  baseExcess: Double,   // mEq/L (−2 to +2)
  aAGradient: Double,   // mmHg
  expectedPaCO2: Double, // mmHg Winter formula
  respRateMeasured: Double // /min (12–20)
)
