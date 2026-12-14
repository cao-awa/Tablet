package com.github.kusa233.tablet.physiology.drugs

import com.github.kusa233.tablet.physiology._
import com.github.kusa233.tablet.physiology.Pharmacology.{Enzyme, Receptor}

/**
 * The drug catalogue. Every compound — parent drug or metabolite — is its own
 * [Drug] subclass; this object only holds the registry and the shared
 * pharmacokinetic helpers and orchestrates one pharmacology tick.
 *
 * Tick order (fixed, for reproducible behaviour):
 *   1. [Drug.tickEnzyme]     enzymes blocked by each drug at its current level
 *   2. [Drug.tickMetabolism] first-order elimination + metabolite generation
 *   3. enzyme wash-out       (global, 12 h half-life)
 *   4. [Drug.tickReceptor]   receptor occupancy from the new concentrations
 */
object Drugs {

  // =====================================================================
  // Opioid metabolites
  // =====================================================================

  class Morphine6Glucuronide extends Drug {
    val id = "M6G"
    val name = "Morphine-6-glucuronide"
    val kind = "active opioid metabolite"
    override val isMetabolite = true
    override val bindings = Seq(Binding(Receptor.MuOpioid, 1.4, true))
    override val clearedBy = Seq(Enzyme.RenalExcretionOnly)
    override val halfLifeHours = 8.0
    override val ecgEffect = EcgEffect(bradycardia = 3.0)
  }

  class Morphine3Glucuronide extends Drug {
    val id = "M3G"
    val name = "Morphine-3-glucuronide"
    val kind = "inactive opioid metabolite"
    override val isMetabolite = true
    override val clearedBy = Seq(Enzyme.RenalExcretionOnly)
    override val halfLifeHours = 8.0
  }

  class Oxymorphone extends Drug {
    val id = "OXYM"
    val name = "Oxymorphone"
    val kind = "active opioid metabolite"
    override val isMetabolite = true
    override val bindings = Seq(Binding(Receptor.MuOpioid, 1.7, true))
    override val clearedBy = Seq(Enzyme.Ugt2B7)
    override val halfLifeHours = 7.0
    override val ecgEffect = EcgEffect(bradycardia = 4.0)
  }

  class Nordiazepam extends Drug {
    val id = "NORDIAZ"
    val name = "Nordiazepam"
    val kind = "benzodiazepine metabolite"
    override val isMetabolite = true
    override val bindings = Seq(Binding(Receptor.GabaA, 0.55, true))
    override val clearedBy = Seq(Enzyme.Cyp3A4, Enzyme.Cyp2C19)
    override val halfLifeHours = 40.0
  }

  class ODesmethyltramadol extends Drug {
    val id = "M1"
    val name = "O-desmethyltramadol"
    val kind = "active opioid metabolite"
    override val isMetabolite = true
    override val bindings = Seq(Binding(Receptor.MuOpioid, 2.2, true))
    override val clearedBy = Seq(Enzyme.RenalExcretionOnly)
    override val halfLifeHours = 7.0
    override val ecgEffect = EcgEffect(bradycardia = 2.0)
  }

  // =====================================================================
  // Analgesics / opioids
  // =====================================================================

  class Morphine extends Drug {
    val id = "MORPH"
    val name = "Morphine"
    val kind = "opioid analgesic"
    override val bindings = Seq(Binding(Receptor.MuOpioid, 1.0, true))
    override val clearedBy = Seq(Enzyme.Ugt2B7)
    override val metaboliteId = Some("M6G")
    override val halfLifeHours = 2.5
    override val centralVolumeL = 230.0
    override val ecgEffect = EcgEffect(bradycardia = 4.0)
  }

  class Fentanyl extends Drug {
    val id = "FENT"
    val name = "Fentanyl"
    val kind = "short-acting opioid"
    override val bindings = Seq(Binding(Receptor.MuOpioid, 1.8, true))
    override val clearedBy = Seq(Enzyme.Cyp3A4)
    override val halfLifeHours = 3.0
    override val centralVolumeL = 60.0
    override val ecgEffect = EcgEffect(bradycardia = 6.0)
  }

  class Oxycodone extends Drug {
    val id = "OXY"
    val name = "Oxycodone"
    val kind = "opioid analgesic"
    override val bindings = Seq(Binding(Receptor.MuOpioid, 1.0, true))
    override val clearedBy = Seq(Enzyme.Cyp3A4)
    override val metaboliteId = Some("OXYM")
    override val halfLifeHours = 3.5
    override val centralVolumeL = 150.0
    override val ecgEffect = EcgEffect(bradycardia = 4.0)
  }

  class Tramadol extends Drug {
    val id = "TRAM"
    val name = "Tramadol"
    val kind = "atypical opioid + SNRI"
    override val bindings = Seq(Binding(Receptor.MuOpioid, 0.15, true))
    override val clearedBy = Seq(Enzyme.Cyp2D6)
    override val metaboliteId = Some("M1")
    override val halfLifeHours = 6.0
    override val centralVolumeL = 200.0
    override val ecgEffect = EcgEffect(qtProlongation = 0.06, bradycardia = 2.0)
  }

  class Naloxone extends Drug {
    val id = "NALOX"
    val name = "Naloxone"
    val kind = "opioid antagonist"
    override val bindings = Seq(Binding(Receptor.MuOpioid, 2.0, false))
    override val clearedBy = Seq(Enzyme.Ugt2B7)
    override val halfLifeHours = 1.2
    override val centralVolumeL = 200.0
  }

  class Ketorolac extends Drug {
    val id = "KETOR"
    val name = "Ketorolac"
    val kind = "NSAID analgesic"
    override val clearedBy = Seq(Enzyme.Ugt2B7)
    override val halfLifeHours = 5.0
    override val centralVolumeL = 15.0
  }

  class Paracetamol extends Drug {
    val id = "PARA"
    val name = "Paracetamol"
    val kind = "non-opioid analgesic"
    override val clearedBy = Seq(Enzyme.Ugt1A1, Enzyme.Cyp2E1)
    override val halfLifeHours = 3.0
    override val centralVolumeL = 50.0
  }

  // =====================================================================
  // Sedatives
  // =====================================================================

  class Diazepam extends Drug {
    val id = "DIAZ"
    val name = "Diazepam"
    val kind = "benzodiazepine"
    override val bindings = Seq(Binding(Receptor.GabaA, 1.0, true))
    override val clearedBy = Seq(Enzyme.Cyp3A4, Enzyme.Cyp2C19)
    override val metaboliteId = Some("NORDIAZ")
    override val halfLifeHours = 30.0
    override val centralVolumeL = 90.0
  }

  class Midazolam extends Drug {
    val id = "MIDAZ"
    val name = "Midazolam"
    val kind = "short-acting benzodiazepine"
    override val bindings = Seq(Binding(Receptor.GabaA, 0.9, true))
    override val clearedBy = Seq(Enzyme.Cyp3A4)
    override val halfLifeHours = 2.0
    override val centralVolumeL = 40.0
  }

  // =====================================================================
  // Vasoactive / autonomic
  // =====================================================================

  class Ephedrine extends Drug {
    val id = "EPH"
    val name = "Ephedrine"
    val kind = "mixed sympathomimetic"
    override val bindings = Seq(
      Binding(Receptor.Alpha1, 0.5, true),
      Binding(Receptor.Beta1, 0.6, true),
    )
    override val clearedBy = Seq(Enzyme.MaeoA)
    override val halfLifeHours = 4.0
    override val centralVolumeL = 120.0
    override val ecgEffect = EcgEffect(tachycardia = 14.0, respStimulation = 0.45)
    override val isStimulant = true
    override val stimulantToxicityThreshold = 250.0
  }

  /** Adrenaline: the classic stimulant — blood pressure AND heart rate rise. */
  class Adrenaline extends Drug {
    val id = "ADR"
    val name = "Adrenaline"
    val kind = "catecholamine stimulant"
    override val bindings = Seq(
      Binding(Receptor.Alpha1, 1.3, true),   // vasoconstriction -> MAP up
      Binding(Receptor.Beta1, 1.1, true),     // chronotropy + inotropy
      Binding(Receptor.Beta2, 0.2, true),
    )
    override val clearedBy = Seq(Enzyme.MaeoA)
    override val halfLifeHours = 0.15        // minutes: cleared fast by MAO/COMT
    override val centralVolumeL = 40.0
    override val ecgEffect = EcgEffect(tachycardia = 30.0, tAmplitude = 0.1, respStimulation = 0.55)
    override val isStimulant = true
    override val stimulantToxicityThreshold = 80.0
  }

  /** Dopamine: pressor-range stimulant, raises BP and HR together. */
  class Dopamine extends Drug {
    val id = "DA"
    val name = "Dopamine"
    val kind = "catecholamine stimulant"
    override val bindings = Seq(
      Binding(Receptor.Alpha1, 0.8, true),
      Binding(Receptor.Beta1, 0.9, true),
      Binding(Receptor.Dopamine2, 0.3, true),
    )
    override val clearedBy = Seq(Enzyme.MaeoA)
    override val halfLifeHours = 0.2
    override val centralVolumeL = 60.0
    override val ecgEffect = EcgEffect(tachycardia = 22.0, respStimulation = 0.40)
    override val isStimulant = true
    override val stimulantToxicityThreshold = 120.0
  }

  class Phenylephrine extends Drug {
    val id = "PHENO"
    val name = "Phenylephrine"
    val kind = "pure alpha-1 agonist"
    override val bindings = Seq(Binding(Receptor.Alpha1, 1.2, true))
    override val clearedBy = Seq(Enzyme.MaeoA)
    override val halfLifeHours = 2.5
    override val centralVolumeL = 200.0
    override val ecgEffect = EcgEffect(bradycardia = 8.0) // reflex bradycardia
  }

  class Atropine extends Drug {
    val id = "ATROP"
    val name = "Atropine"
    val kind = "antimuscarinic"
    override val bindings = Seq(Binding(Receptor.Muscarinic, 0.9, false))
    override val clearedBy = Seq(Enzyme.MaeoA)
    override val halfLifeHours = 2.0
    override val centralVolumeL = 200.0
    override val ecgEffect = EcgEffect(tachycardia = 20.0, respStimulation = 0.25)
  }

  class Neostigmine extends Drug {
    val id = "NEO"
    val name = "Neostigmine"
    val kind = "acetylcholinesterase inhibitor"
    override val bindings = Seq(Binding(Receptor.Muscarinic, 0.3, false))
    override val clearedBy = Seq(Enzyme.RenalExcretionOnly)
    override val halfLifeHours = 0.8
    override val centralVolumeL = 30.0
    override val ecgEffect = EcgEffect(bradycardia = 15.0)
  }

  // =====================================================================
  // Antipsychotics / antiemetics / antimicrobials / anticoagulants
  // =====================================================================

  class Haloperidol extends Drug {
    val id = "HALOP"
    val name = "Haloperidol"
    val kind = "typical antipsychotic"
    override val bindings = Seq(Binding(Receptor.Dopamine2, 0.8, false))
    override val clearedBy = Seq(Enzyme.Cyp3A4, Enzyme.Cyp2D6)
    override val halfLifeHours = 18.0
    override val centralVolumeL = 900.0
    // Classic QT-prolonging antipsychotic.
    override val ecgEffect = EcgEffect(qtProlongation = 0.35, tAmplitude = 0.2)
  }

  class Metoclopramide extends Drug {
    val id = "METOC"
    val name = "Metoclopramide"
    val kind = "prokinetic + D2 antagonist"
    override val bindings = Seq(Binding(Receptor.Dopamine2, 0.5, false))
    override val clearedBy = Seq(Enzyme.Cyp2D6)
    override val halfLifeHours = 5.0
    override val centralVolumeL = 60.0
    override val ecgEffect = EcgEffect(qtProlongation = 0.15)
  }

  class Fluconazole extends Drug {
    val id = "FLUCON"
    val name = "Fluconazole"
    val kind = "azole antifungal + CYP3A4/2C9 inhibitor"
    override val clearedBy = Seq(Enzyme.RenalExcretionOnly)
    override val inhibits = Seq(Enzyme.Cyp2C9, Enzyme.Cyp3A4)
    override val halfLifeHours = 30.0
    override val centralVolumeL = 45.0
    override val ecgEffect = EcgEffect(qtProlongation = 0.20)
  }

  class Cefazolin extends Drug {
    val id = "CEFA"
    val name = "Cefazolin"
    val kind = "first-generation cephalosporin"
    override val clearedBy = Seq(Enzyme.RenalExcretionOnly)
    override val halfLifeHours = 1.8
    override val centralVolumeL = 15.0
  }

  class Enoxaparin extends Drug {
    val id = "ENOX"
    val name = "Enoxaparin"
    val kind = "low-molecular-weight heparin"
    override val clearedBy = Seq(Enzyme.RenalExcretionOnly)
    override val halfLifeHours = 4.5
    override val centralVolumeL = 8.0
  }

  // =====================================================================
  // Registry
  // =====================================================================

  /** Every compound, parents first then metabolites. */
  val all: Seq[Drug] = Seq(
    new Morphine, new Fentanyl, new Oxycodone, new Tramadol, new Naloxone,
    new Ketorolac, new Paracetamol, new Diazepam, new Midazolam,
    new Ephedrine, new Adrenaline, new Dopamine, new Phenylephrine,
    new Atropine, new Neostigmine,
    new Haloperidol, new Metoclopramide, new Fluconazole, new Cefazolin,
    new Enoxaparin,
    // metabolites
    new Morphine6Glucuronide, new Morphine3Glucuronide, new Oxymorphone,
    new Nordiazepam, new ODesmethyltramadol,
  )

  val byId: Map[String, Drug] = all.map(d => d.id -> d).toMap

  def apply(id: String): Option[Drug] = byId.get(id)

  // =====================================================================
  // Shared pharmacokinetics
  // =====================================================================

  /**
   * Elimination rate constant (per hour), adjusted for renal function and for
   * any hepatic enzyme inhibition currently present.
   */
  def eliminationRate(drug: Drug, renalFunction: Double, inhibition: Map[Enzyme, Double]): Double = {
    val renalBranch = drug.clearedBy.contains(Enzyme.RenalExcretionOnly)
    val hepatic = drug.clearedBy.filterNot(_ == Enzyme.RenalExcretionOnly)
    val enzymeFactor = hepatic.foldLeft(1.0) { (acc, enzyme) =>
      acc * (1.0 - 0.85 * inhibition.getOrElse(enzyme, 0.0))
    }
    val capacity = if (renalBranch) 0.15 + 0.85 * renalFunction else enzymeFactor
    val effectiveHalfLife = drug.halfLifeHours / capacity
    scala.math.log(2.0) / effectiveHalfLife
  }

  /** Fraction of cleared parent that becomes the active metabolite. */
  def metaboliteFraction(drug: Drug, inhibition: Map[Enzyme, Double]): Double = {
    if (drug.metaboliteId.isEmpty) 0.0
    else {
      val pathway = drug.clearedBy.filterNot(_ == Enzyme.RenalExcretionOnly)
      val blocked = pathway.map(inhibition.getOrElse(_, 0.0)).sum
      (1.0 - 0.7 * blocked).max(0.1)
    }
  }

  // =====================================================================
  // State transitions
  // =====================================================================

  /** Advance every drug by one tick and rebuild the derived maps. */
  def tick(current: Map[String, Double], inhibition: Map[Enzyme, Double],
           renalFunction: Double, dtHours: Double): (Map[String, Double], Map[Enzyme, Double], Map[Receptor, Double]) = {
    val state = new PharmaState(current, inhibition, Map.empty)
    val ctx = PharmaContext(dtHours, renalFunction)

    // 1) enzyme blockade offered by each drug at its current concentration
    all.foreach(_.tickEnzyme(state))
    // 2) elimination + metabolite generation
    all.foreach(_.tickMetabolism(state, ctx))
    // 3) global enzyme wash-out (inhibitors disappear with a 12 h half-life)
    val washed = state.enzymeInhibition.map { case (enzyme, level) =>
      (enzyme, level * scala.math.pow(0.5, dtHours / 12.0))
    }.filter { case (_, level) => level > 0.01 }
    state.enzymeInhibition = washed
    // 4) receptor occupancy from the post-elimination concentrations
    state.concentrations = state.concentrations.filter { case (_, c) => c > 0.0001 }
    all.foreach(_.tickReceptor(state))

    (state.concentrations, state.enzymeInhibition, state.receptorEffects)
  }

  /** Bolus dose: mg -> ng/mL through the central volume, plus enzyme blockade. */
  def administer(current: Map[String, Double], inhibition: Map[Enzyme, Double],
                 drugId: String, mg: Double): (Map[String, Double], Map[Enzyme, Double]) = {
    byId.get(drugId) match {
      case None => (current, inhibition)
      case Some(drug) =>
        val ngPerMl = mg * 1e6 / drug.centralVolumeL / 1000.0
        val concentrations = current.updated(
          drugId, current.getOrElse(drugId, 0.0) + ngPerMl)
        val blocked = drug.inhibits.foldLeft(inhibition) { (map, enzyme) =>
          map.updated(enzyme, scala.math.min(1.0, map.getOrElse(enzyme, 0.0) + 0.7))
        }
        (concentrations, blocked)
    }
  }

  /** Net receptor occupancy of the current concentrations. */
  def receptorEffects(concentrations: Map[String, Double]): Map[Receptor, Double] = {
    val state = new PharmaState(concentrations, Map.empty, Map.empty)
    all.foreach(_.tickReceptor(state))
    state.receptorEffects
  }

  /**
   * Concentration-weighted ECG effects of everything on board.
   *
   * Stimulants escalate NON-LINEARLY: once their concentration passes the
   * toxicity threshold, every further multiple of the threshold multiplies
   * the sympathomimetic gain quadratically (catecholamine crisis), so a
   * runaway tachycardia / hypertension / respiratory-stimulation response
   * develops instead of the mild linear effect seen at therapeutic doses.
   */
  def ecgEffect(concentrations: Map[String, Double]): EcgEffect = {
    concentrations.foldLeft(EcgEffect()) { case (acc, (id, conc)) =>
      byId.get(id) match {
        case None => acc
        case Some(drug) =>
          // Linear region: sensitive occupancy, half-effect at 40 ng/mL.
          val base = conc / (conc + 40.0)
          // Runaway region for stimulants above their toxicity threshold.
          val w = if (drug.isStimulant && conc > drug.stimulantToxicityThreshold) {
            val excess = conc / drug.stimulantToxicityThreshold
            val crisis = 1.0 + 6.0 * (excess - 1.0) * (excess - 1.0)
            base * crisis
          } else base
          val e = drug.ecgEffect
          EcgEffect(
            qtProlongation = acc.qtProlongation + e.qtProlongation * w,
            qrsWidening = acc.qrsWidening + e.qrsWidening * w,
            tachycardia = acc.tachycardia + e.tachycardia * w,
            bradycardia = acc.bradycardia + e.bradycardia * w,
            tAmplitude = acc.tAmplitude + e.tAmplitude * w,
            stDeviation = acc.stDeviation + e.stDeviation * w,
            respStimulation = acc.respStimulation + e.respStimulation * w,
          )
      }
    }
  }
}