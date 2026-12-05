package com.helio.infrastructure.persistence.pipelines

import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.pipelines.{LaneCycleOnReorderException, LaneCycleViolations}
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.time.Instant
import scala.concurrent.Future

private[pipelines] trait PipelineStepReorderOps { self: PipelineStepRepository =>

  import PipelineStepRepository._

  /** ACL-bypassing atomic reorder (HEL-407). Safe to call only after the
    * caller's editor or owner access has been confirmed by PipelineService
    * via findByIdShared, and after the service has confirmed `orderedIds` is
    * exactly a permutation of the pipeline's current step ids.
    *
    * HEL-904 follow-on ruling (2026-08-31): renumbers `position` WITHIN
    * each existing SIBLING group only, never across the whole pipeline --
    * `orderedIds` is grouped by each id's EXISTING `parentStepId` (read
    * fresh from the DB, never trusted from the caller), and within each
    * group the ids are renumbered `0..k-1` in the relative order they
    * appear in `orderedIds`. This never touches `parentStepId` itself, so
    * the position-0 = trunk-continuation invariant is preserved BY
    * CONSTRUCTION: a step can only ever be renumbered relative to its own
    * siblings, never promoted/demoted across a different parent's group.
    * (Before this fix, `orderedIds.zipWithIndex` set a single global
    * `0..N-1` index across the WHOLE pipeline regardless of sibling
    * grouping, which would silently re-break the trunk/tail invariant the
    * first time any user reordered steps.) Returns the pipeline's full step
    * set in [[executionOrder]] (trunk/tail structural order), not a
    * position sort. */
  def reorderInternal(pipelineId: PipelineId, orderedIds: Seq[PipelineStepId]): Future[Vector[PipelineStep]] = {
    val now = Instant.now()
    val idValues = orderedIds.map(_.value)
    val action = for {
      existingRows <- stepsTable.filter(_.id.inSet(idValues)).map(s => (s.id, s.parentStepId)).result
      parentById    = existingRows.toMap
      groups        = orderedIds.groupBy(id => parentById.getOrElse(id.value, None: Option[String]))
      updates       = groups.values.flatMap { group =>
                         group.zipWithIndex.map { case (id, index) =>
                           stepsTable.filter(_.id === id.value).map(s => (s.position, s.updatedAt)).update((index, now))
                         }
                       }
      _    <- DBIO.sequence(updates.toSeq)
      rows <- stepsTable.filter(_.pipelineId === pipelineId.value).result
    } yield executionOrder(rows.toVector.map(rowToDomain))
    ctx.withSystemContext((locks.lockPipelines(LockSite.StepReorder, Seq(pipelineId.value)) andThen action).transactionally)
  }

  /** ACL-bypassing trunk-to-trunk reorder (HEL-908, design.md decision 15 / non-goal waiver #2;
    * HEL-973 design.md Decision 2 makes it root-aware). Safe to call only after the caller's
    * editor or owner access has been confirmed by PipelineService via findByIdShared, and after
    * the service has validated `orderedTrunkIds` against [[PipelineService]]'s own trunk-only
    * permutation contract -- this method itself re-derives and re-validates the trunk from a
    * FRESH read rather than trusting the caller's earlier snapshot, so a race between the
    * service's check and this call cannot silently corrupt structure.
    *
    * HEL-973: `orderedTrunkIds` is a **whole-pipeline** contract -- a permutation of the UNION of
    * every root's current trunk, roots interleaved by position with no semantic weight given to
    * that interleaving (owner ruling, design.md Decision 1). The requested order is PARTITIONED
    * by each step's own current root (the root whose `trunkOfRoot` walk produced it), and each
    * partition is relinked as that root's own independent chain -- never one flat chain across
    * roots, which would merge root B's steps into root A's chain and reassign their membership
    * (design.md Decision 2's named trap). Root membership is therefore invariant under reorder
    * BY CONSTRUCTION: within partition `p` (root `r`), the first member's `parentStepId` becomes
    * `None` and its `root_id` becomes `r`'s own id (the head marker moves to that partition's
    * head), and every later member's `parentStepId` becomes its predecessor WITHIN THE SAME
    * PARTITION with `root_id = NULL`. Every trunk node's `position` is written as `0`.
    *
    * Per the human's ruling ("the tail FOLLOWS ITS TRUNK STEP"): a tail's own `parentStepId`
    * already references its trunk node's id, not a position/slot, and ids never change here --
    * so no tail row is read or written by this method. A moved trunk node's tail travels with
    * it automatically (the tail still points at the same node id, wherever that node's own
    * `parentStepId`/`position` now point); the node that ends up occupying the moved node's old
    * position in the trunk array does NOT inherit that tail, because the tail was never
    * attached to a "slot" -- only ever to the node's id.
    *
    * Returns `Left(error message)` (never partially applies a rejected request) when
    * `orderedTrunkIds` is not exactly a permutation of the union of every root's CURRENT trunk
    * ids -- any tail id present, any trunk id missing, or any duplicate. */
  def reorderTrunkInternal(pipelineId: PipelineId, orderedTrunkIds: Seq[PipelineStepId], actor: AuthenticatedUser): Future[Either[String, Vector[PipelineStep]]] =
    ctx.withSystemContext((locks.lockPipelines(LockSite.StepReorderTrunk, Seq(pipelineId.value)) andThen PipelineWriteAccess.requireAction(pipelineId.value, actor) andThen reorderTrunkAction(pipelineId, orderedTrunkIds)).transactionally)

  /** DBIO body of [[reorderTrunkInternal]] (HEL-1629 task 2.1), composable into a larger transaction. A rejected request is a
   *  `Left` that has written nothing; a lane cycle fails the action with [[LaneCycleOnReorderException]] so the enclosing
   *  transaction rolls the relink back. */
  def reorderTrunkAction(pipelineId: PipelineId, orderedTrunkIds: Seq[PipelineStepId]): DBIO[Either[String, Vector[PipelineStep]]] = {
    val now = Instant.now()
    for {
      rows        <- stepsTable.filter(_.pipelineId === pipelineId.value).result
      steps        = rows.toVector.map(rowToDomain)
      rootIds     <- rootsTable.filter(_.pipelineId === pipelineId.value).map(_.id).result
      // HEL-973 task 2.1: the head-step seed map for `trunkOfRoot`, read as a DBIO inside THIS
      // action/transaction -- `rootIdsOf` returns a Future in its own `withSystemContext` and is
      // not composable here.
      rootIdOfStepRows <- stepsTable
        .filter(s => s.pipelineId === pipelineId.value && s.rootId.isDefined)
        .map(s => (s.id, s.rootId))
        .result
      rootIdOfStep = rootIdOfStepRows.collect { case (id, Some(rid)) => PipelineStepId(id) -> PipelineRootId(rid) }.toMap
      // Union of every root's trunk, each step labelled with the root whose walk produced it --
      // the ONLY correct partition key (design.md Decision 2 step 3). `rootIdOfStep` above is
      // NOT usable as a per-step partition lookup: it filters `s.rootId.isDefined` and so
      // contains only parentless head steps, leaving every non-head trunk step unlabelled.
      unionWithLabels = rootIds.flatMap { rid =>
        val rootId = PipelineRootId(rid)
        trunkOfRoot(steps, rootIdOfStep, rootId).map(step => step.id -> rootId)
      }
      currentTrunk    = unionWithLabels.map(_._1).toVector
      labelOfStep     = unionWithLabels.toMap
      validation      = validateTrunkReorderRequest(currentTrunk, orderedTrunkIds)
      result        <- validation match {
        case Left(err) => DBIO.successful(Left(err): Either[String, Vector[PipelineStep]])
        case Right(())  =>
          // Partition `orderedTrunkIds` by each step's current root, preserving requested
          // relative order within each partition (design.md Decision 2 step 3/4). Relink each
          // partition independently -- a step's destination chain is derived from its own
          // current root, so there is no path that could assign it a different one.
          val partitions: Vector[(PipelineRootId, Vector[PipelineStepId])] =
            orderedTrunkIds.toVector.groupBy(labelOfStep).toVector
          val updates = partitions.flatMap { case (rootId, ids) =>
            ids.zipWithIndex.map { case (id, idx) =>
              val newParent: Option[String] = if (idx == 0) None else Some(ids(idx - 1).value)
              val newRootId: Option[String] = if (idx == 0) Some(rootId.value) else None
              stepsTable.filter(_.id === id.value).map(s => (s.parentStepId, s.rootId, s.position, s.updatedAt)).update((newParent, newRootId, 0, now))
            }
          }
          for {
            _         <- DBIO.sequence(updates)
            finalRows <- stepsTable.filter(_.pipelineId === pipelineId.value).result
            finalSteps = finalRows.toVector.map(rowToDomain)
            // HEL-1523: a reorder may not leave a stored `lane` reference naming its own step's ancestor or
            // descendant where it did not before. Checked against the rows this transaction just wrote and
            // raised with `DBIO.failed` so the relink ROLLS BACK -- a `Left` here would commit the updates.
            // (READ COMMITTED, no row locks: this narrows the window against a concurrent step update, it does
            // not close it; the run-time rejection is the backstop.)
            _         <- LaneCycleViolations.introduced(steps, finalSteps).headOption match {
              case Some(v) => DBIO.failed(new LaneCycleOnReorderException(
                s"Reorder would create a cycle: step '${v.stepId}' has a lane reference to '${v.targetId}', which would be ${v.relation.describe}."
              ))
              case None => DBIO.successful(())
            }
          } yield Right(executionOrder(finalSteps)): Either[String, Vector[PipelineStep]]
      }
    } yield result
  }

  /** Pure validation for [[reorderTrunkInternal]]'s request-shape contract (HEL-973 design.md
    * Decision 4): `requested` must be exactly a permutation of `currentTrunk` -- now the UNION of
    * every root's trunk, not a single root's -- same length, same set, no duplicates. Named
    * per-violation messages so a rejected request is diagnosable by the caller, not a generic
    * "invalid" 422. */
  private def validateTrunkReorderRequest(
      currentTrunk: Vector[PipelineStepId],
      requested: Seq[PipelineStepId]
  ): Either[String, Unit] = {
    val currentSet   = currentTrunk.toSet
    val requestedSet = requested.toSet
    if (requested.size != requestedSet.size)
      Left("orderedTrunkIds must not contain duplicate step ids")
    else if (requestedSet != currentSet) {
      val missing = currentSet -- requestedSet
      val extra   = requestedSet -- currentSet
      val parts = Vector(
        if (missing.nonEmpty) Some(s"missing trunk step ids (union of every root's trunk): ${missing.map(_.value).mkString(", ")}") else None,
        if (extra.nonEmpty) Some(s"unexpected step ids (tail ids are not accepted here, only current trunk ids across all roots): ${extra.map(_.value).mkString(", ")}") else None
      ).flatten
      Left(s"orderedTrunkIds must be exactly the permutation of the union of every root's current trunk step ids: ${parts.mkString("; ")}")
    } else Right(())
  }
}
