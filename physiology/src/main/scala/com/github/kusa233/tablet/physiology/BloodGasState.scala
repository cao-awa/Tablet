package com.github.kusa233.tablet.physiology

import scala.collection.immutable

/** Normal reference range for one physiological quantity (real-world units and ranges). */
final case class ValueRange(min: Double, max: Double) {
  def contains(v: Double): Boolean = v >= min && v <= max
  def center: Double = (min + max) / 2.0
}

/** Dimensions and units. */
object Units {
  val MMOL_L   = "mmol/L"   // sodium, chloride, potassium, bicarbonate, lactate
  val MEQ_L    = "mEq/L"    // anion gap, base excess
  val MG_DL    = "mg/dL"    // serum calcium, magnesium
  val MMHG     = "mmHg"     // partial pressures
  val PERCENT  = "%"        // saturation, COHb
  val CELSIUS  = "°C"
  val CELSIUS_PER_HR = "°C/h"
  val L_MIN    = "L/min"    // cardiac output
  val L_MIN_PER_MMHG = "L/min/mmHg" // vascular / respiratory conductance
  val ML_PER_MIN = "mL/min" // renal clearance
  val HOURS    = "h"
}

/**
 * Blood gas and core electrolyte state — all values in real-world units
 * with realistic physiological ranges.
 *
 * pH is NOT stored: it is computed on demand via the Henderson–Hasselbalch
 * equation from HCO3 and PaCO2 (the Kotlin layer only sees raw values
 * such as bicarbonate).
 */
final case class BloodGasState(
  // ---- Electrolytes ----
  sodium: Double,        // mmol/L   (135–145)
  chloride: Double,      // mmol/L   (98–107)
  potassium: Double,    // mmol/L   (3.5–5.0)
  calcium: Double,      // mg/dL    (8.5–10.5) total calcium
  magnesium: Double,     // mg/dL    (1.7–2.2)
  // ---- Acid–base ----
  bicarbonate: Double,  // mmol/L   (22–26) actual bicarbonate
  lactate: Double,      // mmol/L   (0.5–1.8)
  // ---- Gases ----
  paCO2: Double,        // mmHg     (35–45)
  paO2: Double,         // mmHg     (80–100)
  // ---- Carboxyhemoglobin (carbon monoxide) ----
  carboxyHb: Double,    // %        (0–2) non-smoker
  // ---- Temperature and oxygen delivery ----
  temperature: Double,  // °C       (36.1–37.2)
  methemoglobin: Double, // %       (0–2)
  // ---- Physiological drivers (H–K exchange, renal K secretion, ventilatory drive) ----
  plasmaAcidLoad: Double, // mmol/L unneutralized metabolic acid driving H–K exchange
  // ---- Internal dynamic state ----
  acidGenerationRate: Double,   // mmol/L/h net metabolic acid production
  acidDiffusionRate: Double,    // mmol/L/h tissue acid buffered diffusion
  co2ProductionRate: Double,    // mmHg/h   VCO2 equivalent
  // ---- Infusion / net input rates (intervention inputs, called from Kotlin) ----
  sodiumInflux: Double,         // mmol/L/h
  chlorideInflux: Double,       // mmol/L/h
  potassiumInflux: Double,      // mmol/L/h
  calciumInflux: Double,        // mg/dL/h
  magnesiumInflux: Double,       // mg/dL/h
  bicarbonateInflux: Double,    // mmol/L/h
  fluidRemovalRate: Double,     // L/h net fluid removal (CRRT / diuresis)
  tidalVolume: Double,          // mL    resting tidal volume (drives PaCO2)
  respRate: Double,             // /min  resting respiratory rate
  fio2: Double,                // 0.21–1.00 fraction of inspired oxygen (drives PaO2 and COHb clearance)
  // ---- Cardiovascular system ----
  heartRate: Double,           // /min  (60–100)
  map: Double,                // mmHg  (65–105) mean arterial pressure
  cardiacOutput: Double,       // L/min (4–8)
  svr: Double,               // dyn·s/cm^5 (800–1200) systemic vascular resistance
  urineOutput: Double,        // mL/h  (>= 400) urine output
  bloodVolumeL: Double,        // L     (~5.0 for 70 kg) circulating volume
  // ---- Pharmacology state ----
  drugConcentrations: Map[String, Double] = Map.empty,   // ng/mL per drug/metabolite id
  enzymeInhibition: Map[Pharmacology.Enzyme, Double] = Map.empty, // 0..1 per enzyme
  receptorEffects: Map[Pharmacology.Receptor, Double] = Map.empty, // net effect per receptor
  // ---- Muscle injury / rhabdomyolysis state (default: healthy) ----
  myocyteInjury: Double = 0.0,        // 0..1 cumulative myocyte damage
  plasmaCK: Double = 150.0,           // U/L creatine kinase (normal 30-220)
  plasmaMyoglobin: Double = 60.0,     // ug/L myoglobin (normal 20-90)
  // ---- Cardiac arrest state ----
  vfTicks: Int = 0,                   // ticks spent in ventricular fibrillation
  sinusLockTicks: Int = 0,            // ticks of forced sinus rhythm after defib
  // ---- Patient parameters ----
  params: PatientParams
) {
  require(sodium > 0 && chloride > 0 && potassium > 0 && calcium > 0 &&
          bicarbonate > 0 && paCO2 > 0 && paO2 > 0, "blood gas state values must be positive")
  require(heartRate > 0 && map > 0 && cardiacOutput > 0 && svr > 0, "cardiovascular values must be positive")

  /** Ventricular fibrillation sustained for more than 450 ticks = death. */
  def isDead: Boolean = vfTicks > 450
}

object BloodGasState {
  /** Normal adult reference ranges (real-world units and ranges). */
  val Ranges: immutable.Map[String, ValueRange] = immutable.Map(
    "sodium"      -> ValueRange(135.0, 145.0),   // mmol/L
    "chloride"    -> ValueRange( 98.0, 107.0),   // mmol/L
    "potassium"   -> ValueRange(  3.5,   5.0),   // mmol/L
    "calcium"     -> ValueRange(  8.5,  10.5),   // mg/dL
    "magnesium"   -> ValueRange(  1.7,   2.2),   // mg/dL
    "bicarbonate" -> ValueRange( 22.0,  26.0),   // mmol/L
    "lactate"     -> ValueRange(  0.5,   1.8),   // mmol/L
    "paCO2"       -> ValueRange( 35.0,  45.0),   // mmHg
    "paO2"        -> ValueRange( 80.0, 100.0),   // mmHg
    "carboxyHb"   -> ValueRange(  0.0,   2.0),   // %
    "temperature" -> ValueRange(36.1,  37.2),    // °C
    "methemoglobin" -> ValueRange(0.0, 2.0),     // %
    "pH"          -> ValueRange( 7.35,  7.45),
    "anionGap"    -> ValueRange(  8.0,  12.0),   // mEq/L
    "sO2"         -> ValueRange( 95.0, 100.0),   // %
    "baseExcess"  -> ValueRange( -2.0,   2.0),   // mEq/L
    "heartRate"   -> ValueRange( 60.0, 100.0),   // /min
    "map"         -> ValueRange( 65.0, 105.0),   // mmHg
    "cardiacOutput" -> ValueRange(  4.0,   8.0), // L/min
    "svr"         -> ValueRange(700.0, 1600.0),  // dyn·s/cm^5
    "urineOutput" -> ValueRange(40.0, 400.0),    // mL/h
    "bloodVolume" -> ValueRange(  4.6,   5.4),   // L
    "respRateMeasured" -> ValueRange(12.0, 20.0) // /min
  )

  /** Healthy adult resting default state. */
  val Healthy: BloodGasState = BloodGasState(
    sodium = 140.0, chloride = 102.0, potassium = 4.0,
    calcium = 9.4, magnesium = 2.0,
    bicarbonate = 24.0, lactate = 1.0,
    paCO2 = 40.0, paO2 = 95.0,
    carboxyHb = 0.5, temperature = 36.8, methemoglobin = 0.5,
    plasmaAcidLoad = 0.0,
    acidGenerationRate = 0.0, acidDiffusionRate = 0.0, co2ProductionRate = 0.0,
    sodiumInflux = 0.0, chlorideInflux = 0.0, potassiumInflux = 0.0,
    calciumInflux = 0.0, magnesiumInflux = 0.0, bicarbonateInflux = 0.0,
    fluidRemovalRate = 0.0,
    tidalVolume = 500.0, respRate = 14.0, fio2 = 0.21,
    heartRate = 72.0, map = 90.0, cardiacOutput = 5.0, svr = 1440.0,
    urineOutput = 60.0, bloodVolumeL = 5.0,
    params = PatientParams.adult()
  )

  /** Snapshot field order (matches the Java bridge record fields one-to-one). */
  val FieldNames: List[String] = List(
    "sodium", "chloride", "potassium", "calcium", "magnesium",
    "bicarbonate", "lactate", "paCO2", "paO2", "carboxyHb",
    "temperature", "methemoglobin", "plasmaAcidLoad",
    "acidGenerationRate", "acidDiffusionRate", "co2ProductionRate",
    "sodiumInflux", "chlorideInflux", "potassiumInflux", "calciumInflux",
    "magnesiumInflux", "bicarbonateInflux", "fluidRemovalRate",
    "tidalVolume", "respRate", "fio2",
    "heartRate", "map", "cardiacOutput", "svr", "urineOutput", "bloodVolumeL",
    "myocyteInjury", "plasmaCK", "plasmaMyoglobin"
  )

  /** For serialization: values in FieldNames order. */
  def values(s: BloodGasState): Vector[Double] = Vector(
    s.sodium, s.chloride, s.potassium, s.calcium, s.magnesium,
    s.bicarbonate, s.lactate, s.paCO2, s.paO2, s.carboxyHb,
    s.temperature, s.methemoglobin, s.plasmaAcidLoad,
    s.acidGenerationRate, s.acidDiffusionRate, s.co2ProductionRate,
    s.sodiumInflux, s.chlorideInflux, s.potassiumInflux, s.calciumInflux,
    s.magnesiumInflux, s.bicarbonateInflux, s.fluidRemovalRate,
    s.tidalVolume, s.respRate, s.fio2,
    s.heartRate, s.map, s.cardiacOutput, s.svr, s.urineOutput, s.bloodVolumeL,
    s.myocyteInjury, s.plasmaCK, s.plasmaMyoglobin
  )

  /** For deserialization: rebuild from values in FieldNames order. */
  def fromValues(v: IndexedSeq[Double], params: PatientParams): BloodGasState = {
    require(v.length == FieldNames.length, s"expected ${FieldNames.length} fields, got ${v.length}")
    BloodGasState(
      sodium = v(0), chloride = v(1), potassium = v(2), calcium = v(3), magnesium = v(4),
      bicarbonate = v(5), lactate = v(6), paCO2 = v(7), paO2 = v(8), carboxyHb = v(9),
      temperature = v(10), methemoglobin = v(11), plasmaAcidLoad = v(12),
      acidGenerationRate = v(13), acidDiffusionRate = v(14), co2ProductionRate = v(15),
      sodiumInflux = v(16), chlorideInflux = v(17), potassiumInflux = v(18), calciumInflux = v(19),
      magnesiumInflux = v(20), bicarbonateInflux = v(21), fluidRemovalRate = v(22),
      tidalVolume = v(23), respRate = v(24), fio2 = v(25),
      heartRate = v(26), map = v(27), cardiacOutput = v(28), svr = v(29),
      urineOutput = v(30), bloodVolumeL = v(31),
      myocyteInjury = v(32), plasmaCK = v(33), plasmaMyoglobin = v(34),
      params = params
    )
  }

  /** For deserialization with pharmacology maps (used by the bridge). */
  def fromValuesWithPharma(
      v: IndexedSeq[Double],
      drugConcentrations: Map[String, Double],
      enzymeInhibition: Map[Pharmacology.Enzyme, Double],
      receptorEffects: Map[Pharmacology.Receptor, Double],
      params: PatientParams
  ): BloodGasState =
    fromValues(v, params).copy(
      drugConcentrations = drugConcentrations,
      enzymeInhibition = enzymeInhibition,
      receptorEffects = receptorEffects
    )

  /** Java-friendly variants (plain arrays, no Scala collections exposed). */
  def fieldNamesArray(): Array[String] = FieldNames.toArray
  def valuesArray(s: BloodGasState): Array[Double] = values(s).toArray
  def fromValuesArray(arr: Array[Double], params: PatientParams): BloodGasState =
    fromValues(arr.toIndexedSeq, params)

  /** Java-friendly factory: healthy defaults with the given patient parameters. */
  def create(params: PatientParams): BloodGasState = Healthy.copy(params = params)

  /** Java-friendly full deserialization (arrays + pharmacology maps). */
  def fromValuesArrayWithPharma(
      arr: Array[Double],
      drugConcentrations: Map[String, Double],
      enzymeInhibition: Map[Pharmacology.Enzyme, Double],
      receptorEffects: Map[Pharmacology.Receptor, Double],
      params: PatientParams
  ): BloodGasState =
    fromValuesWithPharma(
      arr.toIndexedSeq, drugConcentrations, enzymeInhibition, receptorEffects, params)
}
