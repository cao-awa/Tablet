package com.github.kusa233.tablet.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.github.kusa233.tablet.physiology.BloodGasState;
import com.github.kusa233.tablet.physiology.BloodGasState$;
import com.github.kusa233.tablet.physiology.GasMath$;
import com.github.kusa233.tablet.physiology.Homeostasis$;
import com.github.kusa233.tablet.physiology.PatientParams$;
import com.github.kusa233.tablet.physiology.Pharmacology$;

/**
 * Java bridge over the Scala physiology core.
 *
 * Kotlin calls this bridge; the bridge calls the Scala objects (via their
 * MODULE$ singletons, since Scala companions do not expose static forwarders).
 * All numeric computation stays in Scala; all orchestration (server loop,
 * patient management, persistence, UI) is Kotlin.
 *
 * Field order of {@link BloodGas} mirrors the Scala BloodGasState and the
 * serialization order defined by BloodGasState.FieldNames.
 */
public final class PhysiologyBridge {

    private PhysiologyBridge() {}

    private static final GasMath$ GAS_MATH = GasMath$.MODULE$;
    private static final Homeostasis$ HOMEOSTASIS = Homeostasis$.MODULE$;
    private static final BloodGasState$ BLOOD_GAS_STATE = BloodGasState$.MODULE$;
    private static final PatientParams$ PATIENT_PARAMS = PatientParams$.MODULE$;
    private static final Pharmacology$ PHARMACOLOGY = Pharmacology$.MODULE$;

    // =====================================================================
    // Value types (Kotlin sees only these plain Java records)
    // =====================================================================

    /** Normal reference range for one quantity (real-world units). */
    public record ValueRange(double min, double max) {
        public boolean contains(double v) { return v >= min && v <= max; }
        public double center() { return (min + max) / 2.0; }
    }

    /** Per-patient physiological parameters. */
    public record PatientParams(
            int ageYears, String sex, double weightKg,
            double lungHealth, double renalFunction, double cardiacIndex,
            double basalMetabolicRate, double hemoglobin,
            double fixedRenalAcidExcretion, double feverFactor,
            double comorbidityTolerance) {}

    /**
     * Immutable physiology snapshot; mirrors the scalar fields of the Scala
     * BloodGasState (blood gas + cardiovascular), in FieldNames order.
     */
    public record BloodGas(
            double sodium,        // mmol/L  (135-145)
            double chloride,      // mmol/L  (98-107)
            double potassium,     // mmol/L  (3.5-5.0)
            double calcium,       // mg/dL   (8.5-10.5)
            double magnesium,     // mg/dL   (1.7-2.2)
            double bicarbonate,   // mmol/L  (22-26)
            double lactate,       // mmol/L  (0.5-1.8)
            double paCO2,         // mmHg    (35-45)
            double paO2,          // mmHg    (80-100)
            double carboxyHb,     // %       (0-2)
            double temperature,   // °C      (36.1-37.2)
            double methemoglobin, // %       (0-2)
            double plasmaAcidLoad,          // mmol/L
            double acidGenerationRate,      // mmol/L/h
            double acidDiffusionRate,       // mmol/L/h
            double co2ProductionRate,       // mmHg/h
            double sodiumInflux,            // mmol/L/h
            double chlorideInflux,          // mmol/L/h
            double potassiumInflux,         // mmol/L/h
            double calciumInflux,           // mg/dL/h
            double magnesiumInflux,         // mg/dL/h
            double bicarbonateInflux,       // mmol/L/h
            double fluidRemovalRate,        // L/h
            double tidalVolume,             // mL
            double respRate,                // /min
            double fio2,                    // 0.21-1.00
            double heartRate,               // /min   (60-100)
            double map,                     // mmHg   (65-105) mean arterial pressure
            double cardiacOutput,           // L/min  (4-8)
            double svr,                     // dyn·s/cm^5 (800-1200)
            double urineOutput,             // mL/h   (>= 40)
            double bloodVolume,             // L      (~5.0)
            double myocyteInjury,           // 0..1 rhabdomyolysis damage
            double plasmaCK,                // U/L creatine kinase
            double plasmaMyoglobin,         // ug/L
            int vfTicks,                    // ticks in VF (-1 = not in VF)
            int sinusLockTicks,             // ticks of forced sinus rhythm
            Map<String, Double> drugConcentrations,  // ng/mL per drug/metabolite id
            Map<String, Double> enzymeInhibition,    // 0..1 per enzyme name
            Map<String, Double> receptorEffects) {   // net effect per receptor name
    }

    /** Derived blood gas quantities (computed on demand, never integrated). */
    public record Derived(
            double ph,            // 7.35-7.45
            double sO2,           // % 95-100
            double anionGap,      // mEq/L 8-12
            double baseExcess,    // mEq/L -2 to +2
            double aAGradient,    // mmHg
            double expectedPaCO2, // mmHg, Winter formula
            double respRateMeasured // /min, 12-20
    ) {}

    /** Drug library entry for the dev UI (administering + display). */
    public record DrugInfo(
            String id,
            String name,
            String kind,
            String receptorName,      // display name of the primary receptor
            String metabolizerNames, // comma-separated metabolizing enzymes
            String metaboliteId,     // active metabolite id or null
            String metaboliteName,   // active metabolite display name or null
            boolean agonist,
            boolean isMetabolite) {}

    // =====================================================================
    // Reference ranges
    // =====================================================================

    private static final Map<String, ValueRange> RANGES = buildRanges();

    public static Map<String, ValueRange> ranges() { return RANGES; }

    private static Map<String, ValueRange> buildRanges() {
        Map<String, ValueRange> m = new LinkedHashMap<>();
        m.put("sodium",        new ValueRange(135, 145));
        m.put("chloride",      new ValueRange(98, 107));
        m.put("potassium",     new ValueRange(3.5, 5.0));
        m.put("calcium",       new ValueRange(8.5, 10.5));
        m.put("magnesium",     new ValueRange(1.7, 2.2));
        m.put("bicarbonate",   new ValueRange(22, 26));
        m.put("lactate",       new ValueRange(0.5, 1.8));
        m.put("paCO2",         new ValueRange(35, 45));
        m.put("paO2",          new ValueRange(80, 100));
        m.put("carboxyHb",     new ValueRange(0, 2));
        m.put("temperature",   new ValueRange(36.1, 37.2));
        m.put("methemoglobin", new ValueRange(0, 2));
        m.put("pH",            new ValueRange(7.35, 7.45));
        m.put("anionGap",      new ValueRange(8, 12));
        m.put("sO2",           new ValueRange(95, 100));
        m.put("baseExcess",    new ValueRange(-2, 2));
        m.put("heartRate",     new ValueRange(60, 100));
        m.put("map",           new ValueRange(65, 105));
        m.put("cardiacOutput", new ValueRange(4, 8));
        m.put("svr",           new ValueRange(700, 1600));
        m.put("urineOutput",   new ValueRange(40, 400));
        m.put("bloodVolume",   new ValueRange(4.6, 5.4));
        m.put("respRateMeasured", new ValueRange(12, 20));
        return Collections.unmodifiableMap(m);
    }

    // =====================================================================
    // Pure math (pass-through to Scala GasMath)
    // =====================================================================

    /** Henderson-Hasselbalch pH from bicarbonate, PaCO2, temperature. */
    public static double pH(double hco3, double paco2, double temperature) {
        return GAS_MATH.pH(hco3, paco2, temperature);
    }

    /** Arterial oxygen saturation in % (curve with dyshemoglobin shifts). */
    public static double oxygenSaturation(double paO2, double temperature, double ph,
                                           double paco2, double carboxyHb, double metHb) {
        return GAS_MATH.oxygenSaturation(paO2, temperature, ph, paco2, carboxyHb, metHb);
    }

    /** Anion gap in mEq/L. */
    public static double anionGap(double sodium, double chloride, double hco3) {
        return GAS_MATH.anionGap(sodium, chloride, hco3);
    }

    /** Winter formula: expected compensatory PaCO2 for a given bicarbonate. */
    public static double winterFormulaPaCO2(double hco3) {
        return GAS_MATH.winterFormulaPaCO2(hco3);
    }

    /** Alveolar gas equation (R = 0.8, sea level). */
    public static double alveolarGasEquation(double fio2, double paco2) {
        return GAS_MATH.alveolarGasEquation(fio2, paco2);
    }

    // =====================================================================
    // Patient parameters
    // =====================================================================

    public static PatientParams adultParams() { return toRecord(PATIENT_PARAMS.adultParams()); }

    public static PatientParams copdParams() { return toRecord(PATIENT_PARAMS.copdParams()); }

    public static PatientParams ckdParams() { return toRecord(PATIENT_PARAMS.ckdParams()); }

    // =====================================================================
    // Simulation
    // =====================================================================

    /** Healthy adult resting defaults for the given patient parameters. */
    public static BloodGas healthy(PatientParams params) {
        return toRecord(BLOOD_GAS_STATE.create(toScala(params)));
    }

    /** Advance the state by one 100 ms tick. */
    public static BloodGas tick(BloodGas s, PatientParams params) {
        return toRecord(HOMEOSTASIS.tick(toScala(s, params)));
    }

    /** Compute all derived quantities. */
    public static Derived derive(BloodGas s, PatientParams params) {
        com.github.kusa233.tablet.physiology.DerivedBloodGas d =
                HOMEOSTASIS.derive(toScala(s, params));
        return new Derived(d.ph(), d.sO2(), d.anionGap(), d.baseExcess(), d.aAGradient(), d.expectedPaCO2(), d.respRateMeasured());
    }

  
    // ------------------------------------------------------------------
    // Electrocardiography
    // ------------------------------------------------------------------

    private static final com.github.kusa233.tablet.physiology.Ecg$ ECG =
            com.github.kusa233.tablet.physiology.Ecg$.MODULE$;

    /** Morphology summary for the dev window and tests. */
    public record EcgSummary(
            double qrsWidthFactor,
            double qtFactor,
            double pAmplitude,
            double tAmplitude,
            double tPeaked,
            double uAmplitude) {
    }

    /** ECG morphology derived from electrolytes and drugs. */
    public static EcgSummary ecgSummary(BloodGas bg, PatientParams params) {
        com.github.kusa233.tablet.physiology.EcgParams p = ECG.params(toScala(bg, params));
        return new EcgSummary(
                p.qrsWidth(), p.qtFactor(), p.pAmp(), p.tAmp(), p.tPeaked(), p.uAmp());
    }

    /**
     * Sample the ECG waveform for rendering. All morphology (QRS width, QT
     * interval, T-wave shape) comes from the Scala model, so the trace on the
     * monitor reflects the patient's electrolytes and drugs.
     *
     * @param count      number of samples to produce
     * @param startPhase cardiac-cycle phase of the first sample (0..1)
     * @param phaseStep  phase advance between consecutive samples
     */
    public static float[] ecgSamples(BloodGas bg, PatientParams params,
                                     int count, double startPhase, double phaseStep) {
        com.github.kusa233.tablet.physiology.EcgParams p = ECG.params(toScala(bg, params));
        float[] out = new float[count];
        for (int i = 0; i < count; i++) {
            out[i] = (float) ECG.sample(p, startPhase + i * phaseStep);
        }
        return out;
    }

    /** Single sample convenience. */
    public static double ecgSample(BloodGas bg, PatientParams params, double phase) {
        com.github.kusa233.tablet.physiology.EcgParams p = ECG.params(toScala(bg, params));
        return ECG.sample(p, phase);
    }

    /** Rhabdomyolysis / arrhythmia telemetry for the monitor UI. */
    public record MuscleTelemetry(
            int arrhythmiaGrade,     // 0 none, 1 PVC, 2 torsades, 3 VF
            double arrhythmiaRisk,   // 0..1
            double myocyteInjury,    // 0..1
            double plasmaCK,         // U/L
            double plasmaMyoglobin) {}

    public static MuscleTelemetry muscleTelemetry(BloodGas bg, PatientParams params) {
        com.github.kusa233.tablet.physiology.BloodGasState s = toScala(bg, params);
        return new MuscleTelemetry(
                ECG.arrhythmiaGrade(s),
                ECG.arrhythmiaRisk(s),
                s.myocyteInjury(),
                s.plasmaCK(),
                s.plasmaMyoglobin());
    }

    /** 360 J defibrillation: clears VF and forces 300 ticks of sinus rhythm. */
    public static BloodGas defibrillate(BloodGas bg, PatientParams params) {
        com.github.kusa233.tablet.physiology.BloodGasState s = toScala(bg, params);
        return toRecord(com.github.kusa233.tablet.physiology.Homeostasis$.MODULE$.defibrillate(s));
    }

    /** True once the patient is dead (VF sustained > 450 ticks). */
    public static boolean isDead(BloodGas bg, PatientParams params) {
        return toScala(bg, params).isDead();
    }

    /** Ticks accumulated in the current VF episode (-1 = not in VF). */
    public static int vfTicks(BloodGas bg, PatientParams params) {
        return toScala(bg, params).vfTicks();
    }
  // =====================================================================
    // Pharmacology
    // =====================================================================

    /**
     * Administer a bolus of a drug (mg) and recompute receptor effects.
     * The pharmacology tick (inside the regular state tick) handles
     * elimination and metabolite generation from there.
     */
    public static BloodGas administer(BloodGas s, PatientParams params, String drugId, double mg) {
        return toRecord(PHARMACOLOGY.administer(toScala(s, params), drugId, mg));
    }

    /** Drug library entries (parents only) for the dev UI. */
    @SuppressWarnings("unchecked")
    public static List<DrugInfo> drugLibrary() {
        List<DrugInfo> out = new ArrayList<>();
        scala.collection.Iterator<scala.Tuple2<String, com.github.kusa233.tablet.physiology.Pharmacology.DrugDef>> it =
                PHARMACOLOGY.Drugs().iterator();
        while (it.hasNext()) {
            scala.Tuple2<String, com.github.kusa233.tablet.physiology.Pharmacology.DrugDef> t = it.next();
            String id = t._1();
            com.github.kusa233.tablet.physiology.Pharmacology.DrugDef d = t._2();
            String receptor;
            boolean agonist = false;
            if (d.drugReceptor().isDefined()) {
                scala.Tuple3<com.github.kusa233.tablet.physiology.Pharmacology.Receptor, Object, Object> dr =
                        (scala.Tuple3<com.github.kusa233.tablet.physiology.Pharmacology.Receptor, Object, Object>) d.drugReceptor().get();
                receptor = PHARMACOLOGY.receptorName(dr._1());
                agonist = (Boolean) dr._3();
            } else {
                receptor = "-";
            }
            StringBuilder metabolizers = new StringBuilder();
            scala.collection.Iterator<com.github.kusa233.tablet.physiology.Pharmacology.Enzyme> eit =
                    d.enzymeMetabolizers().iterator();
            while (eit.hasNext()) {
                if (metabolizers.length() > 0) metabolizers.append(", ");
                metabolizers.append(PHARMACOLOGY.enzymeName(eit.next()));
            }
            String metaboliteId = d.activeMetabolite().isEmpty() ? null : (String) d.activeMetabolite().get();
            String metaboliteName = null;
            if (metaboliteId != null) {
                scala.Option<com.github.kusa233.tablet.physiology.Pharmacology.DrugDef> md =
                        PHARMACOLOGY.All().get(metaboliteId);
                metaboliteName = md.isDefined() ? md.get().name() : metaboliteId;
            }
            out.add(new DrugInfo(id, d.name(), d.kind(), receptor,
                    metabolizers.length() == 0 ? "-" : metabolizers.toString(),
                    metaboliteId, metaboliteName, agonist, d.isMetabolite()));
        }
        return Collections.unmodifiableList(out);
    }

    /** Human-readable display name for a drug/metabolite id. */
    public static String drugDisplayName(String id) {
        scala.Option<com.github.kusa233.tablet.physiology.Pharmacology.DrugDef> d = PHARMACOLOGY.All().get(id);
        return d.isDefined() ? d.get().name() : id;
    }

    // =====================================================================
    // Serialization support (flat arrays in BloodGasState.FieldNames order)
    // =====================================================================

    public static String[] fieldNames() { return BLOOD_GAS_STATE.fieldNamesArray(); }

    public static double[] valuesArray(BloodGas s) {
        return BLOOD_GAS_STATE.valuesArray(toScala(s));
    }

    public static BloodGas fromValuesArray(double[] arr, PatientParams params) {
        return fromValuesArrayWithPharma(arr, Map.of(), Map.of(), Map.of(), params);
    }

    /**
     * Full deserialization: scalar array plus the pharmacology maps
     * (drug concentrations, enzyme inhibition, receptor effects).
     */
    public static BloodGas fromValuesArrayWithPharma(
            double[] arr,
            Map<String, Double> drugConcentrations,
            Map<String, Double> enzymeInhibition,
            Map<String, Double> receptorEffects,
            PatientParams params) {
        BloodGasState s = BLOOD_GAS_STATE.fromValuesArrayWithPharma(
                arr,
                toScalaStringMap(drugConcentrations),
                toScalaEnzymeMap(enzymeInhibition),
                toScalaReceptorMap(receptorEffects),
                toScala(params));
        return toRecord(s);
    }

    // =====================================================================
    // Record <-> Scala conversions
    // =====================================================================

    private static BloodGasState toScala(BloodGas r) {
        return toScala(r, adultParams());
    }

    private static BloodGasState toScala(BloodGas r, PatientParams params) {
        return new BloodGasState(
                r.sodium(), r.chloride(), r.potassium(), r.calcium(), r.magnesium(),
                r.bicarbonate(), r.lactate(), r.paCO2(), r.paO2(), r.carboxyHb(),
                r.temperature(), r.methemoglobin(), r.plasmaAcidLoad(),
                r.acidGenerationRate(), r.acidDiffusionRate(), r.co2ProductionRate(),
                r.sodiumInflux(), r.chlorideInflux(), r.potassiumInflux(), r.calciumInflux(),
                r.magnesiumInflux(), r.bicarbonateInflux(), r.fluidRemovalRate(),
                r.tidalVolume(), r.respRate(), r.fio2(),
                r.heartRate(), r.map(), r.cardiacOutput(), r.svr(),
                r.urineOutput(), r.bloodVolume(),
                toScalaStringMap(r.drugConcentrations()),
                toScalaEnzymeMap(r.enzymeInhibition()),
                toScalaReceptorMap(r.receptorEffects()),
                r.myocyteInjury(), r.plasmaCK(), r.plasmaMyoglobin(),
                r.vfTicks(), r.sinusLockTicks(),
                toScala(params));
    }

    private static scala.collection.immutable.Map<String, Object> toScalaStringMap(
            Map<String, Double> m) {
        scala.collection.immutable.Map<String, Object> out = scala.collection.immutable.Map$.MODULE$.empty();
        for (Map.Entry<String, Double> e : m.entrySet()) {
            out = out.updated(e.getKey(), (Object) e.getValue());
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static scala.collection.immutable.Map<com.github.kusa233.tablet.physiology.Pharmacology.Enzyme, Object>
    toScalaEnzymeMap(Map<String, Double> m) {
        scala.collection.immutable.Map<com.github.kusa233.tablet.physiology.Pharmacology.Enzyme, Object> out =
                scala.collection.immutable.Map$.MODULE$.empty();
        for (Map.Entry<String, Double> e : m.entrySet()) {
            for (com.github.kusa233.tablet.physiology.Pharmacology.Enzyme enzyme : enzymeValues()) {
                if (PHARMACOLOGY.enzymeKey(enzyme).equals(e.getKey())) {
                    out = out.updated(enzyme, (Object) e.getValue());
                    break;
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static scala.collection.immutable.Map<com.github.kusa233.tablet.physiology.Pharmacology.Receptor, Object>
    toScalaReceptorMap(Map<String, Double> m) {
        scala.collection.immutable.Map<com.github.kusa233.tablet.physiology.Pharmacology.Receptor, Object> out =
                scala.collection.immutable.Map$.MODULE$.empty();
        for (Map.Entry<String, Double> e : m.entrySet()) {
            for (com.github.kusa233.tablet.physiology.Pharmacology.Receptor receptor : receptorValues()) {
                if (PHARMACOLOGY.receptorKey(receptor).equals(e.getKey())) {
                    out = out.updated(receptor, (Object) e.getValue());
                    break;
                }
            }
        }
        return out;
    }

    private static com.github.kusa233.tablet.physiology.Pharmacology.Enzyme[] enzymeValues() {
        return PHARMACOLOGY.enzymeValues();
    }

    private static com.github.kusa233.tablet.physiology.Pharmacology.Receptor[] receptorValues() {
        return PHARMACOLOGY.receptorValues();
    }

    private static com.github.kusa233.tablet.physiology.PatientParams toScala(PatientParams p) {
        return new com.github.kusa233.tablet.physiology.PatientParams(
                p.ageYears(), p.sex(), p.weightKg(), p.lungHealth(), p.renalFunction(),
                p.cardiacIndex(), p.basalMetabolicRate(), p.hemoglobin(),
                p.fixedRenalAcidExcretion(), p.feverFactor(), p.comorbidityTolerance());
    }

    private static PatientParams toRecord(com.github.kusa233.tablet.physiology.PatientParams p) {
        return new PatientParams(
                p.ageYears(), p.sex(), p.weightKg(), p.lungHealth(), p.renalFunction(),
                p.cardiacIndex(), p.basalMetabolicRate(), p.hemoglobin(),
                p.fixedRenalAcidExcretion(), p.feverFactor(), p.comorbidityTolerance());
    }

    private static BloodGas toRecord(BloodGasState s) {
        return new BloodGas(
                s.sodium(), s.chloride(), s.potassium(), s.calcium(), s.magnesium(),
                s.bicarbonate(), s.lactate(), s.paCO2(), s.paO2(), s.carboxyHb(),
                s.temperature(), s.methemoglobin(), s.plasmaAcidLoad(),
                s.acidGenerationRate(), s.acidDiffusionRate(), s.co2ProductionRate(),
                s.sodiumInflux(), s.chlorideInflux(), s.potassiumInflux(), s.calciumInflux(),
                s.magnesiumInflux(), s.bicarbonateInflux(), s.fluidRemovalRate(),
                s.tidalVolume(), s.respRate(), s.fio2(),
                s.heartRate(), s.map(), s.cardiacOutput(), s.svr(),
                s.urineOutput(), s.bloodVolumeL(),
                s.myocyteInjury(), s.plasmaCK(), s.plasmaMyoglobin(),
                s.vfTicks(), s.sinusLockTicks(),
                toJavaStringMap(s.drugConcentrations()),
                toJavaEnzymeMap(s.enzymeInhibition()),
                toJavaReceptorMap(s.receptorEffects()));
    }

    private static Map<String, Double> toJavaStringMap(scala.collection.immutable.Map<String, Object> m) {
        Map<String, Double> out = new LinkedHashMap<>();
        scala.collection.Iterator<scala.Tuple2<String, Object>> it = m.iterator();
        while (it.hasNext()) {
            scala.Tuple2<String, Object> t = it.next();
            out.put(t._1(), (Double) t._2());
        }
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Double> toJavaEnzymeMap(
            scala.collection.immutable.Map<com.github.kusa233.tablet.physiology.Pharmacology.Enzyme, Object> m) {
        Map<String, Double> out = new LinkedHashMap<>();
        scala.collection.Iterator<scala.Tuple2<com.github.kusa233.tablet.physiology.Pharmacology.Enzyme, Object>> it =
                m.iterator();
        while (it.hasNext()) {
            scala.Tuple2<com.github.kusa233.tablet.physiology.Pharmacology.Enzyme, Object> t = it.next();
            out.put(PHARMACOLOGY.enzymeKey(t._1()), (Double) t._2());
        }
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Double> toJavaReceptorMap(
            scala.collection.immutable.Map<com.github.kusa233.tablet.physiology.Pharmacology.Receptor, Object> m) {
        Map<String, Double> out = new LinkedHashMap<>();
        scala.collection.Iterator<scala.Tuple2<com.github.kusa233.tablet.physiology.Pharmacology.Receptor, Object>> it =
                m.iterator();
        while (it.hasNext()) {
            scala.Tuple2<com.github.kusa233.tablet.physiology.Pharmacology.Receptor, Object> t = it.next();
            out.put(PHARMACOLOGY.receptorKey(t._1()), (Double) t._2());
        }
        return Collections.unmodifiableMap(out);
    }
}
