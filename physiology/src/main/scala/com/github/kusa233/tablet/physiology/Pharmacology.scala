package com.github.kusa233.tablet.physiology

import scala.collection.immutable
import scala.math.{exp, log, min, pow}

/**
 * Pharmacology model: common drugs, their receptor affinities, the enzymes
 * they inhibit, and their active metabolites.
 *
 * Concentrations are in ng/mL, doses in mg, time in hours. This is a
 * game-scale model tuned for readable dynamics (not clinical dosing).
 */
object Pharmacology {

  // =====================================================================
  // Value types
  // =====================================================================

  /** Receptor systems the game models. */
  sealed trait Receptor
  object Receptor {
    case object MuOpioid extends Receptor
    case object Beta1 extends Receptor
    case object Beta2 extends Receptor
    case object Alpha1 extends Receptor
    case object Alpha2 extends Receptor
    case object Muscarinic extends Receptor
    case object Dopamine2 extends Receptor
    case object Serotonin2A extends Receptor
    case object GabaA extends Receptor
    case object Nmda extends Receptor
    case object AmphetamineTarget extends Receptor
  }

  /** CYP450 / other metabolic enzymes the game models. */
  sealed trait Enzyme
  object Enzyme {
    case object Cyp2D6 extends Enzyme
    case object Cyp3A4 extends Enzyme
    case object Cyp2C9 extends Enzyme
    case object Cyp2C19 extends Enzyme
    case object Cyp1A2 extends Enzyme
    case object Cyp2E1 extends Enzyme
    case object MaeoA extends Enzyme // monoamine oxidase A
    case object Pseudocholinesterase extends Enzyme
    case object XanthineOxidase extends Enzyme
    case object RenalExcretionOnly extends Enzyme // marker: cleared by kidney, not metabolism
    case object Ugt1A1 extends Enzyme
    case object Ugt2B7 extends Enzyme
  }

  /** Drug in the library. */
  /**
   * Compatibility view of a drug, exposed to the Java bridge and the dev
   * window. The actual simulation lives in [drugs.Drug] subclasses; these
   * records are generated from them.
   */
  final case class DrugDef(
    id: String,                       // short code used in state maps
    name: String,                     // display name
    kind: String,                     // class label, e.g. "opioid analgesic"
    activeDrugEffect: Boolean = false, // whether the parent compound is active
    drugReceptor: Option[(Receptor, Double, Boolean)] = None, // (receptor, potency, agonist?)
    enzymeMetabolizers: List[Enzyme] = Nil, // enzymes that clear the parent
    enzymesInhibited: List[Enzyme] = Nil,   // enzymes this drug inhibits (DDI)
    activeMetabolite: Option[String] = None, // id of the active metabolite
    metaboliteReceptor: Option[(Receptor, Double, Boolean)] = None,
    halfLifeH: Double = 1.0,
    metaboliteHalfLifeH: Double = 1.0,
    onsetH: Double = 0.25,
    vCentralL: Double = 50.0,
    isMetabolite: Boolean = false,
  )

  private def toDef(drug: drugs.Drug): DrugDef = DrugDef(
    id = drug.id,
    name = drug.name,
    kind = drug.kind,
    activeDrugEffect = drug.bindings.nonEmpty,
    drugReceptor = drug.bindings.headOption.map(b => (b.receptor, b.potency, b.agonist)),
    enzymeMetabolizers = drug.clearedBy.toList,
    enzymesInhibited = drug.inhibits.toList,
    activeMetabolite = drug.metaboliteId,
    halfLifeH = drug.halfLifeHours,
    metaboliteHalfLifeH = drug.metaboliteId
      .flatMap(id => drugs.Drugs.byId.get(id))
      .map(_.halfLifeHours).getOrElse(drug.halfLifeHours),
    vCentralL = drug.centralVolumeL,
    isMetabolite = drug.isMetabolite,
  )

  /** Parent drugs, keyed by id (metabolites excluded). */
  val Drugs: immutable.Map[String, DrugDef] =
    drugs.Drugs.all.filterNot(_.isMetabolite).map(d => d.id -> toDef(d)).toMap

  /** Metabolites, keyed by id. */
  val Metabolites: immutable.Map[String, DrugDef] =
    drugs.Drugs.all.filter(_.isMetabolite).map(d => d.id -> toDef(d)).toMap

  /** All definitions: parents plus metabolites. */
  val All: immutable.Map[String, DrugDef] = Drugs ++ Metabolites

  def byId(id: String): Option[DrugDef] = All.get(id)

  // =====================================================================
  // Pharmacokinetics (delegated to the per-drug classes)
  // =====================================================================

  /** Elimination rate constant (per hour) for a definition. */
  def eliminationRate(defn: DrugDef, renalFunction: Double,
                      enzymeInhibition: Map[Enzyme, Double]): Double =
    drugs.Drugs.byId.get(defn.id) match {
      case Some(drug) => drugs.Drugs.eliminationRate(drug, renalFunction, enzymeInhibition)
      case None =>
        val capacity = if (defn.enzymeMetabolizers.contains(Enzyme.RenalExcretionOnly))
          0.15 + 0.85 * renalFunction else 1.0
        log(2.0) / (defn.halfLifeH / capacity)
    }

  /** Fraction of cleared parent that becomes the active metabolite. */
  def metaboliteGenerationFraction(defn: DrugDef,
                                   enzymeInhibition: Map[Enzyme, Double]): Double =
    drugs.Drugs.byId.get(defn.id) match {
      case Some(drug) => drugs.Drugs.metaboliteFraction(drug, enzymeInhibition)
      case None => if (defn.activeMetabolite.isEmpty) 0.0 else 1.0
    }

  // =====================================================================
  // Pharmacodynamics
  // =====================================================================

  /** Net receptor effect from the current concentrations (ng/mL). */
  def receptorEffects(drugConcentrations: Map[String, Double]): Map[Receptor, Double] =
    drugs.Drugs.receptorEffects(drugConcentrations)

  /**
   * Advance the pharmacology by one tick: every drug runs its enzyme,
   * metabolism and receptor steps (see [drugs.Drug]).
   */
  def tick(state: BloodGasState): BloodGasState = {
    val dtH = Homeostasis.TickSeconds / 3600.0
    val (concentrations, inhibition, effects) = drugs.Drugs.tick(
      state.drugConcentrations, state.enzymeInhibition,
      state.params.renalFunction, dtH)
    state.copy(
      drugConcentrations = concentrations,
      enzymeInhibition = inhibition,
      receptorEffects = effects,
    )
  }

  /** Administer a bolus dose (mg). */
  def administer(state: BloodGasState, drugId: String, mg: Double): BloodGasState = {
    val (concentrations, inhibition) = drugs.Drugs.administer(
      state.drugConcentrations, state.enzymeInhibition, drugId, mg)
    state.copy(drugConcentrations = concentrations, enzymeInhibition = inhibition)
  }

  // ---------------------------------------------------------------------
  // Names (used by the dev window and serialization keys)
  // ---------------------------------------------------------------------

  def receptorName(r: Receptor): String = r match {
    case Receptor.MuOpioid => "mu-opioid"
    case Receptor.Beta1 => "beta1"
    case Receptor.Beta2 => "beta2"
    case Receptor.Alpha1 => "alpha1"
    case Receptor.Alpha2 => "alpha2"
    case Receptor.Muscarinic => "muscarinic"
    case Receptor.Dopamine2 => "D2"
    case Receptor.Serotonin2A => "5-HT2A"
    case Receptor.GabaA => "GABA-A"
    case Receptor.Nmda => "NMDA"
    case Receptor.AmphetamineTarget => "TAAR1/VMAT2"
  }

  def enzymeName(e: Enzyme): String = e match {
    case Enzyme.Cyp2D6 => "CYP2D6"
    case Enzyme.Cyp3A4 => "CYP3A4"
    case Enzyme.Cyp2C9 => "CYP2C9"
    case Enzyme.Cyp2C19 => "CYP2C19"
    case Enzyme.Cyp1A2 => "CYP1A2"
    case Enzyme.Cyp2E1 => "CYP2E1"
    case Enzyme.MaeoA => "MAO-A"
    case Enzyme.Pseudocholinesterase => "Pseudocholinesterase"
    case Enzyme.XanthineOxidase => "Xanthine oxidase"
    case Enzyme.RenalExcretionOnly => "Renal excretion"
    case Enzyme.Ugt1A1 => "UGT1A1"
    case Enzyme.Ugt2B7 => "UGT2B7"
  }

  /** Stable string keys for receptors (serialization + Java bridge). */
  def receptorKey(r: Receptor): String = receptorName(r)

  /** Stable string keys for enzymes (serialization + Java bridge). */
  def enzymeKey(e: Enzyme): String = enzymeName(e)

  /** Java-friendly: all enzyme values in a plain array. */
  def enzymeValues(): Array[Enzyme] = Array(
    Enzyme.Cyp2D6, Enzyme.Cyp3A4, Enzyme.Cyp2C9, Enzyme.Cyp2C19, Enzyme.Cyp1A2,
    Enzyme.Cyp2E1, Enzyme.MaeoA, Enzyme.Pseudocholinesterase, Enzyme.XanthineOxidase,
    Enzyme.RenalExcretionOnly, Enzyme.Ugt1A1, Enzyme.Ugt2B7
  )

  /** Java-friendly: all receptor values in a plain array. */
  def receptorValues(): Array[Receptor] = Array(
    Receptor.MuOpioid, Receptor.Beta1, Receptor.Beta2, Receptor.Alpha1, Receptor.Alpha2,
    Receptor.Muscarinic, Receptor.Dopamine2, Receptor.Serotonin2A, Receptor.GabaA,
    Receptor.Nmda, Receptor.AmphetamineTarget
  )
}
