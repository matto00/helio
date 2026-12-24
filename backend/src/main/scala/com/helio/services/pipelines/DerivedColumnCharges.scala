package com.helio.services.pipelines

import com.helio.domain.connectors.{SchemaPhase, SchemaUnit}
import com.helio.domain.engine.{ProjectionMeter, ProjectionRefused, SchemaField}
import com.helio.domain.model.PipelineStepKind

import java.lang.{Boolean => JavaBoolean}
import java.util.{Collections, IdentityHashMap, Set => JavaSet}

/** HEL-2239 D4: the charge for the column lists a projection DERIVES. The source lists are already charged (by the claim that read them); a step that
 *  keeps its columns shares its parent's vector and costs nothing; a new vector costs a pointer and at most one new entry per column, so it is charged
 *  [[DerivedColumnCharges.DerivedBytesPerColumn]] per column, once, by identity. `compute` also builds a name set and a type map over its input while
 *  it runs: that is a phase, given back when the step is done.
 *
 *  A request whose unit is not open read lists of ordinary size only, and charges nothing (D3). Used by one walk at a time (a walk is synchronous);
 *  several walks of one request may share the set of vectors already counted. */
private[services] final class DerivedColumnCharges(
    unit: SchemaUnit,
    counted: JavaSet[AnyRef] = DerivedColumnCharges.newCounted()
) extends ProjectionMeter {
  import DerivedColumnCharges._

  private var held: List[SchemaPhase] = Nil

  /** Vectors the request already holds a charge for: the lists it read. */
  def alreadyCharged(lists: Iterable[Vector[SchemaField]]): Unit = lists.foreach { l => counted.add(l); () }

  def node(op: String, input: Vector[SchemaField])(infer: => (Vector[SchemaField], Option[String])): (Vector[SchemaField], Option[String]) =
    if (!unit.isOpen) infer
    else {
      val transient = if (op == PipelineStepKind.Compute) Some(take(ComputeTransientBytesPerColumn * input.size)) else None
      val result    = try infer finally transient.foreach(_.release())
      val derived   = result._1
      if (derived.nonEmpty && counted.add(derived)) held = take(DerivedBytesPerColumn * derived.size) :: held
      result
    }

  private def take(bytes: Long): SchemaPhase = unit.phase(bytes).fold(message => throw new ProjectionRefused(message), identity)

  /** Gives this walk's charges back: its vectors are no longer held. */
  def release(): Unit = { held.foreach(_.release()); held = Nil }

  /** A meter for a further walk of the same request: its own charges, the same vectors counted once. */
  def sibling(): DerivedColumnCharges = new DerivedColumnCharges(unit, counted)
}

private[services] object DerivedColumnCharges {
  val DerivedBytesPerColumn: Long          = 48L
  val ComputeTransientBytesPerColumn: Long = 96L

  def newCounted(): JavaSet[AnyRef] = Collections.newSetFromMap(new IdentityHashMap[AnyRef, JavaBoolean]())
}
