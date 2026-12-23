package com.helio.services.pipelines.draft

import com.helio.infrastructure.persistence.pipelines.StepWrite

import java.util.{HashMap => JHashMap}

/** Split out of [[DraftDiff]] (HEL-2221, file length): the insert order of the steps a draft save creates. */
private[draft] object DraftParentOrder {

  /** Parents before children, so an insert never references a row that does not exist yet. */
  def apply(created: Vector[StepWrite]): Vector[StepWrite] = {
    val ids = created.map(_.id).toSet
    // HEL-2221: a `java.util` map (a Scala `groupBy` is slow on keys sharing a bucket); children keep their order.
    val byParent = new JHashMap[String, Vector[StepWrite]]
    created.foreach(w => w.parentStepId.foreach(p => byParent.merge(p, Vector(w), _ ++ _)))
    def visit(w: StepWrite): Vector[StepWrite] = w +: Option(byParent.get(w.id)).getOrElse(Vector.empty).flatMap(visit)
    // Entry points: created steps whose parent is an existing step or a root.
    created.filter(w => w.parentStepId.forall(p => !ids.contains(p))).flatMap(visit)
  }
}
