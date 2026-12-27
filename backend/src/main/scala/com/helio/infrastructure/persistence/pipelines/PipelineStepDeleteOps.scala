package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.panels.PanelRowLocks
import com.helio.domain._
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import scala.concurrent.Future

private[pipelines] trait PipelineStepDeleteOps { self: PipelineStepRepository =>

  import PipelineStepRepository._

  /** ACL-bypassing delete, with splice-on-delete (HEL-904 task 1.6/1.7): safe
    * to call only after the caller's editor or owner access has been
    * confirmed by PipelineService via findByIdShared.
    *
    * Per ticket.md's repository semantics (`parent_step_id` has NO `ON
    * DELETE CASCADE` -- deletion splices instead): deleting a step
    * re-parents its position-0 child (if any) into the deleted step's own
    * `parentStepId`/`position` slot, so the trunk stays connected. Every
    * OTHER child is the root of a "tail" -- both it and its full descendant
    * subtree are deleted outright (a tail has no splice target of its own).
    * Any Outputs attached to a removed tail node are cascade-deleted by
    * `outputs.node_step_id ON DELETE CASCADE` once the step row itself is
    * gone.
    *
    * HEL-911 evaluation-1.md CR2 (cycle 2, re-derived sweep): a THIRD single-child collapse
    * site, found by the sweep and not one of the two the evaluator named --
    * `childrenSorted.headOption` below picks exactly ONE child (the lowest-position one) to
    * re-parent/splice, and every OTHER child's WHOLE SUBTREE IS DELETED, not merely dropped
    * from a listing. Unlike `trunkOf`/`tailsOf` above, this is NOT a HEL-930-class regression
    * introduced by removing the Phase-1 fence -- this exact "one continuation absorbed, every
    * other child's subtree deleted" policy already existed pre-HEL-911 for a node with
    * MULTIPLE tails (P1.2 already permitted several `position >= 1` children at one node, and
    * this method already deleted all-but-the-lowest-position one of them; the doc comment's
    * "Every OTHER child... is deleted outright" already said so, in the plural, before this
    * ticket). What HEL-911 changes is only that the absorbed child need no longer be
    * position-0 specifically -- but the SELECTION rule (lowest position survives, absorbed
    * regardless of whether that position happens to be 0) was already position-agnostic, so
    * its correctness never depended on the now-deleted "at most one position == 0" guarantee.
    * This is therefore a genuine, DELIBERATE product policy (documented, not accidental) that
    * predates this ticket -- flagged here rather than silently, per the sweep's own standard,
    * but NOT changed by this ticket: redesigning delete to preserve every lane (rather than
    * absorbing one and deleting the rest) is a product decision with its own migration/UX
    * implications P2.2's editor work should make deliberately, not an incidental fix bundled
    * into this engine ticket. Recorded as a spinoff candidate in the change record.
    *
    * Returns `None` if the step does not exist, otherwise
    * `Some(removedPlacementCount)` -- the count of steps deleted from tail
    * subtrees (NOT counting the target step itself), so a future caller
    * (P1.3) can warn the user how much was removed. The sole current live
    * caller (`PipelineService.deleteStep`) only needs the `Option`'s
    * presence to know whether the step existed; it does not consume the
    * count yet. */
  def deleteInternal(id: PipelineStepId, actor: AuthenticatedUser): Future[Option[Int]] = {
    def attempt(n: Int): Future[Option[Int]] =
      ctx.withSystemContext(deleteAttemptAction(id, actor).transactionally).flatMap {
        case Some(done)                         => Future.successful(done)
        case None if n < MaxDeleteAttempts      => attempt(n + 1)
        case None                               =>
          Future.failed(new IllegalStateException(s"step delete of ${id.value}: the removal set kept growing under the pipeline lock after $n attempts"))
      }
    attempt(1)
  }

  /** One attempt of [[deleteInternal]]: `Some(result)` when done, `None` when the removal set read under the lock holds a step
    * whose panels were NOT locked by the (1) call (a racer attached a tail below the target between the pre-lock read and the
    * lock). Panels are locked once and first and cannot be locked again after the pipeline row, so this attempt writes nothing
    * and the caller starts a fresh transaction whose pre-lock read includes that step. The deleted row's place, its existence
    * and the removal set that drive every write are all read AFTER the pipeline-row lock (HEL-1629 final gate F1: a delete that
    * waited behind a save used the pre-lock place of a step the save had moved). */
  private def deleteAttemptAction(id: PipelineStepId, actor: AuthenticatedUser): DBIO[Option[Option[Int]]] =
    for {
      existing <- stepsTable.filter(_.id === id.value).result.headOption
      result   <- existing match {
        case None => DBIO.successful(Some(None))
        case Some(preRow) =>
          for {
            preRows <- stepsTable.filter(_.pipelineId === preRow.pipelineId).map(s => (s.id, s.parentStepId, s.position)).result
            preRemoval = PipelineStepRepository.removalOf(preRow.id, preRows)
            // HEL-1498: lock the panels of EVERY Output this delete will cascade away -- the step's own and the tail
            // subtrees' -- in one id-ordered statement, before the first write. The promoted head child and its subtree
            // survive, so they are not locked.
            // HEL-1629: lock (3) after (1), then re-read EVERYTHING under it. (`StepDeletePanelsFirst` inactive is the deadlock
            // spec's recorded control: (3) before (1), the order the save's panels-then-pipeline order forms a cycle with.)
            _ <-
              if (locks.active(LockSite.StepDeletePanelsFirst))
                PanelRowLocks.lockForDeletion(steps = preRemoval.tailDescendants + preRow.id)
                  .andThen(locks.lockPipelinesForDelete(LockSite.StepDelete, Seq(preRow.pipelineId)))
              else
                locks.lockPipelinesForDelete(LockSite.StepDelete, Seq(preRow.pipelineId))
                  .andThen(PanelRowLocks.lockForDeletion(steps = preRemoval.tailDescendants + preRow.id))
            // HEL-1707 D2: still owner or editor, right after lock (3); a refusal is a final answer (never retried).
            _         <- PipelineWriteAccess.requireAction(preRow.pipelineId, actor)
            lockedRow <- stepsTable.filter(_.id === id.value).result.headOption
            outcome <- lockedRow match {
              case None => DBIO.successful(Some(None): Option[Option[Int]]) // a racer deleted the step: the not-found path
              case Some(deletedRow) =>
                for {
                  lockedRows <- stepsTable.filter(_.pipelineId === deletedRow.pipelineId).map(s => (s.id, s.parentStepId, s.position)).result
                  lockedRemoval = PipelineStepRepository.removalOf(deletedRow.id, lockedRows)
                  covered       = preRemoval.tailDescendants + preRow.id
                  r <-
                    if (!lockedRemoval.removed.subsetOf(covered)) DBIO.successful(None: Option[Option[Int]])
                    else
                      for {
                        // HEL-913 task 4.4d: the promoted head child inherits the LOCKED row's `root_id` in the same update as
                        // its `parent_step_id` (V98's CHECK rejects parent NULL and root NULL).
                        _ <- lockedRemoval.headChild match {
                          case Some(headChildId) =>
                            stepsTable
                              .filter(_.id === headChildId)
                              .map(s => (s.parentStepId, s.rootId, s.position))
                              .update((deletedRow.parentStepId, deletedRow.rootId, deletedRow.position))
                          case None => DBIO.successful(0)
                        }
                        _ <- deleteStepsCoreAction(lockedRemoval.removed)
                      } yield Some(Some(lockedRemoval.tailDescendants.size))
                } yield r
            }
          } yield outcome
      }
    } yield result

  /** The lock-free delete core (HEL-1629 task 2.1): removes exactly `ids` in ONE statement. Callers hold the locks
   *  (`PanelRowLocks.lockForDeletion` over the steps, and for the draft save the whole definition protocol). One statement,
   *  because `parent_step_id` is a NO ACTION FK checked at statement end: a removed subtree goes together, and every
   *  surviving step has been re-linked off it first. Outputs on the removed steps cascade by FK. */
  def deleteStepsCoreAction(ids: Set[String]): DBIO[Int] =
    if (ids.isEmpty) DBIO.successful(0) else stepsTable.filter(_.id.inSet(ids)).delete

  /** Read-only: every step id `deleteInternal(id)` would remove (the target and its tail subtrees; the promoted head
    * child and its subtree survive). Empty when the step does not exist. Shares [[PipelineStepRepository.removalOf]]
    * with the delete itself, so a preview fingerprint cannot drift from what the delete removes. */
  def removedByDeleteInternal(id: PipelineStepId): Future[Set[String]] =
    ctx.withSystemContext(for {
      existing <- stepsTable.filter(_.id === id.value).result.headOption
      rows <- existing match {
        case None => DBIO.successful(Vector.empty[(String, Option[String], Int)])
        case Some(row) => stepsTable.filter(_.pipelineId === row.pipelineId).map(s => (s.id, s.parentStepId, s.position)).result.map(_.toVector)
      }
    } yield if (existing.isEmpty) Set.empty[String] else PipelineStepRepository.removalOf(id.value, rows).removed)

  /** Query for the sibling group sharing `parentStepId` (`None` = root)
    * within `pipelineId`. HEL-904 task 1.6: `position` is scoped to this
    * group, not the whole pipeline. */
  private[pipelines] def siblingsQuery(pipelineId: PipelineId, parentStepId: Option[PipelineStepId]) =
    parentStepId match {
      case Some(pid) => stepsTable.filter(s => s.pipelineId === pipelineId.value && s.parentStepId === pid.value)
      case None      => stepsTable.filter(s => s.pipelineId === pipelineId.value && s.parentStepId.isEmpty)
    }
}
