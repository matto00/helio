package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.domain.model.{PipelineRootId, PipelineStep, PipelineStepId}
import com.helio.domain.pipelines.LaneCycleViolations

import scala.annotation.tailrec

private[pipelines] trait PipelineServiceLaneChecks {

  /** HEL-911 (design.md Engine contract items 6a/7, write-time arm): reject a
   *  `lane`-kind `secondaryInput` naming a step that does not exist, belongs to a
   *  DIFFERENT pipeline (including another user's -- this is the security boundary
   *  Engine contract item 10's ACL skip is justified by, per round-1 skeptic CR2), or
   *  is the referencing step itself / one of its own ancestors / (HEL-1515) one of its descendants
   *  (a cycle, item 7). `None`
   *  means the config has no lane reference to validate (every other step kind, or a
   *  `source`-kind secondary input) -- nothing to check.
   *
   *  `pipelineSteps` MUST already be scoped to the referencing pipeline (callers pass
   *  `pipelineStepRepo.listByPipelineInternal(pipelineId)`'s result) -- membership is
   *  then simply "present in this list", the same shape the run-time defensive check in
   *  `InProcessPipelineEngine.executeTree` uses. `ancestorChainIds` is the set of step
   *  ids on the referencing step's own path back to the pipeline root (its OWN id
   *  included only when validating an update to an EXISTING step, via `selfId`). */
  private[pipelines] def validateLaneReference(
      typedConfig: Any,
      pipelineSteps: Vector[PipelineStep],
      ancestorChainIds: Set[String],
      // HEL-1515: the referencing step's own descendants (parent-chain), which the run could never schedule.
      descendantIds: Set[String],
      // HEL-1521: steps that depend on the referencing step through lane links (a superset of the descendants).
      dependentIds: Set[String],
      selfId: Option[String]
  ): Either[ServiceError, Unit] =
    PipelineStepConfigCodec.secondaryLaneStepId(typedConfig) match {
      case None => Right(())
      case Some(dep) =>
        // The relation comes from LaneCycleViolations.relationOf; only the missing-step 422 sits between self and
        // ancestor, so the status precedence of every pre-existing case is unchanged.
        val relation = LaneCycleViolations.relationOf(dep, selfId, ancestorChainIds, descendantIds, dependentIds)
        if (relation.contains(LaneCycleViolations.Itself))
          Left(ServiceError.BadRequest(s"Lane reference '$dep' cannot reference the step itself."))
        else if (!pipelineSteps.exists(_.id.value == dep))
          Left(ServiceError.UnprocessableEntity(s"Lane reference '$dep' does not exist in this pipeline."))
        else relation match {
          case Some(LaneCycleViolations.Ancestor) =>
            Left(ServiceError.BadRequest(s"Lane reference '$dep' would create a cycle (it is an ancestor of this step)."))
          case Some(LaneCycleViolations.Descendant) =>
            Left(ServiceError.BadRequest(s"Lane reference '$dep' would create a cycle (it is a descendant of this step)."))
          case Some(LaneCycleViolations.DependentViaLane) =>
            Left(ServiceError.BadRequest(s"Lane reference '$dep' would create a cycle (it depends on this step through a lane link)."))
          case _ => Right(())
        }
    }

  /** HEL-1345 (design D1/D3): the splice anchor for a `rootId` create, as an index into THAT root's
   *  trunk. Pure -- shared by `persistNewStep`'s rootId arm and `addStep`'s lane pre-check so the
   *  two never disagree.
   *
   *  The root's trunk: its head is the lowest-`position` root-level step of the root (ties keep
   *  `steps`' execution order, `sortBy` being stable), then each step's first `position == 0` child.
   *  When the root has a `position == 0` root-level step this equals `trunkOfRoot`; it also covers
   *  a root whose root-level steps all have `position != 0` (legacy tails left after the head was
   *  deleted) the way the editor renders it.
   *
   *  `position` absent -> the trunk-last step (`None` for an empty trunk); `0` -> `None` (the new
   *  step becomes that root's head); `0 < k <= trunk.size` -> `trunk(k - 1)`; else a 422 naming the
   *  root's trunk length. */
  private[pipelines] def resolveRootTrunkAnchor(
      steps: Vector[PipelineStep],
      rootIdOfStep: Map[PipelineStepId, PipelineRootId],
      rootId: PipelineRootId,
      position: Option[Int]
  ): Either[ServiceError, Option[PipelineStepId]] = {
    val head = steps
      .filter(s => s.parentStepId.isEmpty && rootIdOfStep.get(s.id).contains(rootId))
      .sortBy(_.position)
      .headOption
    @tailrec
    def walk(cur: Option[PipelineStep], acc: Vector[PipelineStep]): Vector[PipelineStep] = cur match {
      case Some(step) if acc.size < steps.size =>
        walk(steps.filter(c => c.parentStepId.contains(step.id) && c.position == 0).sortBy(_.position).headOption, acc :+ step)
      case _ => acc
    }
    val trunk = walk(head, Vector.empty)
    position match {
      case None                                      => Right(trunk.lastOption.map(_.id))
      case Some(0)                                   => Right(None)
      case Some(k) if k > 0 && k <= trunk.size       => Right(Some(trunk(k - 1).id))
      case Some(_) =>
        Left(ServiceError.UnprocessableEntity(
          s"position must be between 0 and ${trunk.size} (this root's trunk length)"
        ))
    }
  }

  /** HEL-913 task 7.5 (R7 phase 1's lane-reference refusal): every step id descending from
   *  `rootLevelIds` (a root's own root-level step ids), walked via `parentStepId` -- the
   *  SERVICE-layer twin of `PipelineStepRepository.descendantsOfRoot` (which operates on raw
   *  `PipelineStepRow`s inside the repo; this operates on domain `PipelineStep`s, since that's
   *  what `removeRoot`'s lane-reference check already has in hand from `listByPipelineInternal`
   *  -- no reason to make a second DB round-trip for the same shape of computation). */
  private[pipelines] def descendantStepIds(rootLevelIds: Set[String], steps: Vector[PipelineStep]): Set[String] = {
    def expand(frontier: Set[String], acc: Set[String]): Set[String] = {
      val children = steps.filter(s => s.parentStepId.exists(p => frontier.contains(p.value))).map(_.id.value).toSet
      val newOnes  = children -- acc
      if (newOnes.isEmpty) acc else expand(newOnes, acc ++ newOnes)
    }
    expand(rootLevelIds, rootLevelIds)
  }
}
