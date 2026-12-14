package com.github.kusa233.tablet.physiology.drugs

import com.github.kusa233.tablet.physiology._
import com.github.kusa233.tablet.physiology.Pharmacology.{Enzyme, Receptor}

/**
 * Mutable pharmacology working state. The per-drug simulation steps
 * ([Drug.tickMetabolism], [Drug.tickReceptor], [Drug.tickEnzyme]) read and
 * write this, and [Drugs.tick] folds it back into a [BloodGasState].
 */
final class PharmaState(
  var concentrations: Map[String, Double] = Map.empty,
  var enzymeInhibition: Map[Enzyme, Double] = Map.empty,
  var receptorEffects: Map[Receptor, Double] = Map.empty,
)

/** Per-tick context: how long the step lasts and how well the kidneys work. */
final case class PharmaContext(dtHours: Double, renalFunction: Double)

/** Receptor binding of one drug: potency and agonist/antagonist behaviour. */
final case class Binding(receptor: Receptor, potency: Double, agonist: Boolean)

/**
 * ECG changes a drug causes on top of its receptor pharmacology, expressed as
 * fractions of the normal morphology (0 = no change).
 */
final case class EcgEffect(
  qtProlongation: Double = 0.0,    // lengthens the QT interval
  qrsWidening: Double = 0.0,       // widens the QRS complex
  tachycardia: Double = 0.0,       // beats/min added at full occupancy
  bradycardia: Double = 0.0,       // beats/min subtracted at full occupancy
  tAmplitude: Double = 0.0,        // additional T-wave height (fraction)
  stDeviation: Double = 0.0,       // ST segment shift (fraction of QRS height)
  respStimulation: Double = 0.0,   // respiratory drive added at full occupancy
)

/**
 * One drug. Every compound in the simulator is its own subclass, so a drug's
 * pharmacokinetics and pharmacodynamics live next to its definition and are
 * advanced by three independent steps per tick:
 *
 *  - [tickMetabolism]  first-order elimination plus metabolite generation,
 *  - [tickReceptor]    receptor occupancy from the current concentration,
 *  - [tickEnzyme]      hepatic enzyme inhibition from the current concentration.
 *
 * The ECG effects and heart-rate effects declared here are consumed by
 * [Ecg] and by the cardiovascular model in [Homeostasis].
 */
abstract class Drug {

  // ------------------------------------------------------------------
  // Identity
  // ------------------------------------------------------------------

  def id: String
  def name: String
  def kind: String

  // ------------------------------------------------------------------
  // Pharmacodynamics / pharmacokinetics
  // ------------------------------------------------------------------

  /** Receptor affinity profile. */
  def bindings: Seq[Binding] = Nil

  /** Enzymes (or renal excretion) that clear the parent compound. */
  def clearedBy: Seq[Enzyme] = Nil

  /** Hepatic enzymes this drug inhibits (DDIs). */
  def inhibits: Seq[Enzyme] = Nil

  /** Metabolite produced by this compound, if any. */
  def metaboliteId: Option[String] = None

  /** Parent elimination half-life in hours at full organ function. */
  def halfLifeHours: Double = 1.0

  /** Central volume of distribution in litres (mg -> ng/mL conversion). */
  def centralVolumeL: Double = 50.0

  /** True when this compound is itself a metabolite. */
  def isMetabolite: Boolean = false

  /** ECG morphology changes. */
  def ecgEffect: EcgEffect = EcgEffect()

  /**
   * True for sympathomimetic stimulants whose cardiovascular and respiratory
   * effects escalate non-linearly once the dose passes the toxicity
   * threshold (catecholamine crisis): tachycardia, hypertension and
   * respiratory stimulation all run away at high doses.
   */
  def isStimulant: Boolean = false

  /** Concentration (ng/mL) above which the stimulant effects run away. */
  def stimulantToxicityThreshold: Double = 200.0

  // ------------------------------------------------------------------
  // Simulation steps (called once per tick by Drugs.tick)
  // ------------------------------------------------------------------

  /**
   * Eliminate the current concentration and generate metabolites. Only the
   * parent compound produces metabolites; children just decay.
   */
  def tickMetabolism(state: PharmaState, ctx: PharmaContext): Unit = {
    val conc = state.concentrations.getOrElse(id, 0.0)
    if (conc <= 0.0) return
    val rate = Drugs.eliminationRate(this, ctx.renalFunction, state.enzymeInhibition)
    val remaining = conc * scala.math.exp(-rate * ctx.dtHours)
    state.concentrations = state.concentrations.updated(id, remaining)
    metaboliteId.foreach { child =>
      val fraction = Drugs.metaboliteFraction(this, state.enzymeInhibition)
      val born = 0.7 * fraction * (conc - remaining)
      if (born > 0.0) {
        state.concentrations = state.concentrations.updated(
          child, state.concentrations.getOrElse(child, 0.0) + born)
      }
    }
  }

  /**
   * Contribute this drug's receptor occupancy to the net receptor effect.
   * Agonists add, antagonists subtract (hyperbolic occupancy, 0..1).
   */
  def tickReceptor(state: PharmaState): Unit = {
    val conc = state.concentrations.getOrElse(id, 0.0)
    if (conc <= 0.0) return
    bindings.foreach { b =>
      val occupancy = conc * b.potency / (conc + 10.0)
      val signed = if (b.agonist) occupancy else -occupancy
      state.receptorEffects = state.receptorEffects.updated(
        b.receptor, state.receptorEffects.getOrElse(b.receptor, 0.0) + signed)
    }
  }

  /**
   * Raise the inhibition of the enzymes this drug blocks, proportional to
   * its current concentration. Wash-out itself is handled globally by
   * [Drugs.tick] so an enzyme recovers once every inhibitor is gone.
   */
  def tickEnzyme(state: PharmaState): Unit = {
    if (inhibits.isEmpty) return
    val conc = state.concentrations.getOrElse(id, 0.0)
    if (conc <= 0.0) return
    val occupancy = conc / (conc + 100.0)
    val target = 0.7 * occupancy
    inhibits.foreach { enzyme =>
      val current = state.enzymeInhibition.getOrElse(enzyme, 0.0)
      if (target > current) {
        state.enzymeInhibition = state.enzymeInhibition.updated(enzyme, target)
      }
    }
  }
}