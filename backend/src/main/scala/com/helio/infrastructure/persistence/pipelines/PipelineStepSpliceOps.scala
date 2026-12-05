package com.helio.infrastructure.persistence.pipelines

import com.helio.domain._
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[pipelines] trait PipelineStepSpliceOps { self: PipelineStepRepository =>

  import PipelineStepRepository._

  /** ACL-bypassing insert-at-index (HEL-410). Safe to call only after the
    * caller's editor or owner access has been confirmed by PipelineService via
    * findByIdShared, and after the service has validated `0 <= index <= count`
    * against a freshly-read sibling count. Builds the full target order — the
    * SIBLING group's existing steps sorted by position (HEL-904 task 1.6:
    * scoped to `parentStepId`, not the whole pipeline), with the new row
    * spliced in at `index` — and renumbers every sibling's position 0..n
    * within a single transaction (the `reorderInternal` idiom above). Other
    * sibling groups (other branches) are untouched. This also heals any
    * pre-existing position gaps left by deleteStep (HEL-407 finding) within
    * that same sibling group as a side effect. Returns the created step,
    * whose final position is `index`. */
  def insertAtInternal(
      pipelineId: PipelineId,
      kind: String,
      config: Any,
      index: Int,
      enabled: Boolean = true,
      parentStepId: Option[PipelineStepId] = None
  ): Future[PipelineStep] = {
    val now        = Instant.now()
    val configJson = encodeConfig(kind, config)
    val newId      = UUID.randomUUID().toString
    val action = for {
      // HEL-913: parentless insert needs `root_id` (V98 CHECK); see `insertInternalAction`.
      rootIdOpt <- parentStepId match {
        case None    => firstRootIdAction(pipelineId.value).map(Some(_))
        case Some(_) => DBIO.successful(None)
      }
      newRow    = PipelineStepRow(newId, pipelineId.value, index, kind, configJson, enabled, now, now, parentStepId.map(_.value), rootIdOpt)
      existing <- siblingsQuery(pipelineId, parentStepId).sortBy(_.position).result
      ordered   = existing.toVector.patch(index, Vector(newRow), 0)
      updates   = ordered.zipWithIndex.map {
        case (row, i) if row.id == newId => stepsTable += row.copy(position = i)
        case (row, i)                    => stepsTable.filter(_.id === row.id).map(s => (s.position, s.updatedAt)).update((i, now))
      }
      _        <- DBIO.sequence(updates)
    } yield rowToDomain(newRow.copy(position = index))
    ctx.withSystemContext((locks.lockPipelines(LockSite.StepInsertAt, Seq(pipelineId.value)) andThen action).transactionally)
  }

  /** ACL-bypassing splice-insert (HEL-904 cycle-7 fix, round-4 skeptic Finding
    * 1; ordering corrected cycle-8, round-5 skeptic Finding 1): inserts a
    * new step as the sole child of `parentStepId` (`None` = pipeline root),
    * RE-PARENTING **every** step that currently is a direct child of
    * `parentStepId` -- both the old position-0 trunk continuation AND any
    * position!=0 tail roots -- onto the new step, preserving each
    * reparented child's own `position` value (so their relative order among
    * themselves, and the position-0-is-trunk invariant, is unchanged; only
    * their common parent moves one hop down). This is the "insert directly
    * after this node" primitive `duplicateStep` and `persistNewStep`'s
    * whole-pipeline `position` index both actually need.
    *
    * `insertAtInternal` (sibling-scoped renumber, no re-parenting) is NOT
    * sufficient for this: calling it with `parentStepId = Some(anchor.id)`,
    * `index = 0` would renumber anchor's existing position-0 child (the old
    * trunk continuation) down to position 1, which `executionOrder` treats
    * as a TAIL emitted BEFORE the new step's own walk -- inverting the
    * entire remaining trunk to appear ahead of the just-inserted step.
    *
    * Round-4's fix reparented only the position-0 occupant (if any), which
    * is correct for a pure trunk anchor but wrong the moment the anchor
    * ALSO has one or more tail children (e.g. a V94-migrated aggregate
    * tail): those tails were left as direct children of the anchor, so
    * `executionOrder`'s `node +: (tails ++ trunkChild.walk)` emitted them
    * BEFORE the newly-inserted trunk continuation -- reproduced on 3 real
    * migrated pipelines (round-5 report). Reparenting ALL of the anchor's
    * existing children (not just the position-0 one) onto the new step
    * fixes this: the anchor now has exactly one child (the new step), and
    * the new step inherits everything the anchor used to own downstream
    * (both its old trunk continuation and its old tails), so those tails
    * are correctly emitted immediately after the new step rather than
    * immediately after the anchor.
    *
    * Returns the freshly `SELECT`-ed, actually-persisted row (not an echo
    * of the request), so callers never report a `position` the row does
    * not have. Safe to call only after the caller's editor or owner access
    * has been confirmed by PipelineService via findByIdShared. */
  def spliceInsertAtInternal(
      pipelineId:   PipelineId,
      kind:         String,
      config:       Any,
      parentStepId: Option[PipelineStepId],
      enabled:      Boolean = true,
      // HEL-913 task 7.3b: names WHICH root a PARENTLESS splice-insert attaches to. Defaulted
      // to `None` (auto-resolve the pipeline's lowest-positioned root via `firstRootIdAction`,
      // the pre-multi-root single-root-compatible behavior) so every pre-existing call site is
      // unaffected; `PipelineStepCreate.persistNewStep` passes it explicitly once a caller names a
      // root, never silently defaulting to `roots[0]` under multi-root (task 7.3d/7.3e: this
      // default is scheduled for removal once every caller states a root explicitly).
      explicitRootId: Option[PipelineRootId],
      // HEL-1101 task 3.4: the acting caller's id, threaded from `PipelineService.addStep`/
      // `updateStep`'s existing `user: AuthenticatedUser` -- needed so the graph-read queries
      // this method's own cycle check runs (`cycleCheckForUpsertAction`) are scoped to the REAL
      // acting caller's own visibility, never unfiltered, even though this whole DBIO runs on
      // the BYPASSRLS privileged connection (design.md Decision 2/4).
      actingUserId: String,
      actor: AuthenticatedUser
  ): Future[PipelineStep] =
    spliceInsertReportingInternal(pipelineId, kind, config, parentStepId, enabled, explicitRootId, actingUserId, actor)
      .map(_._1)

  /** HEL-1069: [[spliceInsertAtInternal]] plus the ids of the existing steps the splice moved
    * (re-parented), in a single transaction. With `rejectIfReparents = true`, the DBIO fails with
    * [[ReparentRejected]] naming those ids BEFORE any write when the splice would move one or more
    * steps, so nothing is persisted (absent/`false` = unchanged behaviour). */
  def spliceInsertReportingInternal(
      pipelineId:   PipelineId,
      kind:         String,
      config:       Any,
      parentStepId: Option[PipelineStepId],
      enabled:      Boolean,
      explicitRootId: Option[PipelineRootId],
      actingUserId: String,
      // HEL-1707: the ACTING user (owner-or-editor re-check right after lock (3)); required, see `updateInternal`.
      actor: AuthenticatedUser,
      rejectIfReparents: Boolean = false
  ): Future[(PipelineStep, Seq[String])] = {
    val now        = Instant.now()
    val configJson = encodeConfig(kind, config)
    val newId      = UUID.randomUUID().toString
    val action = for {
      // HEL-1101 task 3.4 (design.md Decision 4): the lock + graph-read + check runs INSIDE
      // this method's own existing DBIO chain, ahead of the `stepsTable += newRow` write below --
      // never a separate pre-flight `Future` in `PipelineService.addStep`/`updateStep`.
      _                <- cycleCheckForUpsertAction(pipelineId, kind, configJson, actingUserId)
      // HEL-913: parentless insert needs `root_id` (V98 CHECK); see `insertInternalAction`.
      rootIdOpt        <- (parentStepId, explicitRootId) match {
        case (None, Some(rid)) => DBIO.successful(Some(rid.value))
        case (None, None)      => firstRootIdAction(pipelineId.value).map(Some(_))
        case (Some(_), _)      => DBIO.successful(None)
      }
      newRow            = PipelineStepRow(newId, pipelineId.value, 0, kind, configJson, enabled, now, now, parentStepId.map(_.value), rootIdOpt)
      // Read every existing direct child of the anchor (trunk continuation
      // AND tails) BEFORE inserting, then insert the new row FIRST and
      // re-parent all of them onto it SECOND -- the FK on `parent_step_id`
      // referencing `pipeline_steps.id` would otherwise be violated by
      // pointing a child at a not-yet-existing `newId`.
      //
      // HEL-913 task 7.3b: `siblingsQuery(pipelineId, None)` matches EVERY root-level step in
      // the WHOLE PIPELINE, regardless of which root -- correct for a single-root pipeline
      // (there is only one root's worth of root-level children to consider), but WRONG under
      // multi-root: splicing a new step onto root B by explicit root id must reparent only root
      // B's own existing root-level children, never root A's. Scoped explicitly when a caller
      // names a root; the pre-existing whole-pipeline query is unchanged for every other case.
      existingChildren <- (parentStepId, explicitRootId) match {
        case (None, Some(rid)) =>
          stepsTable.filter(s => s.pipelineId === pipelineId.value && s.parentStepId.isEmpty && s.rootId === rid.value).result
        case _ => siblingsQuery(pipelineId, parentStepId).result
      }
      _                 <- if (rejectIfReparents && existingChildren.nonEmpty)
                             DBIO.failed(ReparentRejected(existingChildren.map(_.id)))
                           else DBIO.successful(())
      _                 <- stepsTable += newRow
      // HEL-913: a reparented child that used to be a trunk root (parent_step_id IS NULL,
      // root_id IS NOT NULL) MUST have its root_id cleared in the SAME update -- it is no longer
      // parentless, and V98's CHECK is a strict XOR, not merely "root_id present when needed".
      _                 <- if (existingChildren.nonEmpty)
                             DBIO.sequence(existingChildren.map { child =>
                               stepsTable.filter(_.id === child.id)
                                 .map(s => (s.parentStepId, s.rootId, s.updatedAt))
                                 .update((Some(newId), None, now))
                             })
                           else DBIO.successful(Seq.empty[Int])
      persisted         <- stepsTable.filter(_.id === newId).result.head
    } yield (rowToDomain(persisted), existingChildren.map(_.id))
    ctx.withSystemContext((locks.lockPipelines(LockSite.StepSplice, Seq(pipelineId.value)) andThen PipelineWriteAccess.requireAction(pipelineId.value, actor) andThen action).transactionally)
  }

  /** ACL-bypassing branch-attach (HEL-908): inserts a new step as a genuine NEW sibling of
    * `parentStepId`'s existing children -- a `position >= 1` tail root -- WITHOUT touching any
    * of them. This is the counterpart to [[spliceInsertAtInternal]] above, which inserts
    * directly after the anchor and REPARENTS every one of the anchor's existing children onto
    * the new step (a trunk-insert-deeper primitive). Neither is a substitute for the other:
    * splicing an anchor that already has a trunk continuation makes the new step the trunk
    * continuation (reparenting the old one one hop down); attaching makes the new step an
    * entirely separate branch, leaving the anchor's existing trunk continuation (and any other
    * tails) exactly where they were.
    *
    * Implementation is the sibling-scoped append idiom every other writer in this file uses
    * ([[siblingsQuery]] + max-position-then-append, same shape as [[insertInternal]]), with ONE
    * deliberate deviation from [[insertInternalAction]]: the computed position is floored at `1`
    * UNCONDITIONALLY, regardless of whether the anchor already has children. When the anchor
    * already has a `position == 0` trunk child, the new row lands at `max(existingMax + 1, 1)`
    * -- by [[tailsOf]]/[[executionOrder]]'s own `position != 0` rule, that is exactly what makes
    * it a tail rather than the trunk. When the anchor has NO children yet (the common case --
    * attaching a tail off the pipeline's current LAST/leaf trunk step), the new row STILL lands
    * at `position == 1`, not `position == 0`: this primitive's entire contract is "attach a tail",
    * and a leaf anchor is not an exception to that contract -- it is the modal case. (Evaluation-1
    * cycle-2 CR1: the earlier `position == 0` leaf fallback silently spliced the new step into the
    * trunk 100% of the time for the common leaf-anchor case, corrupting every downstream trunk
    * step and the pipeline's persisted run output. Fixed here at the primitive so every caller --
    * UI and route alike -- gets a real tail without having to branch on leaf-vs-non-leaf itself.)
    * `position == 0` is deliberately left EMPTY at the anchor in the leaf case; nothing back-fills
    * it, so the anchor's trunk simply ends there until a genuine trunk-continuation insert
    * ([[spliceInsertAtInternal]]) is used.
    *
    * `parentStepId` is a non-`Option` `PipelineStepId` (evaluation-1 cycle-2 non-blocking
    * suggestion): a `None` here would append at the root sibling group, a shape the "tail"
    * concept has no meaning for -- `PipelineService` only ever calls this from its
    * `parentStepId`-present branch, so the type now says so rather than leaving a `None` case
    * every caller has to reason was never actually reachable.
    *
    * Safe to call only after the caller's editor or owner access has been confirmed by
    * PipelineService via findByIdShared, exactly like every other `*Internal` method here. */
  def attachTailInternal(
      pipelineId:   PipelineId,
      kind:         String,
      config:       Any,
      parentStepId: PipelineStepId,
      enabled:      Boolean = true,
      // HEL-1101 task 3.4: see `spliceInsertAtInternal`'s matching parameter doc.
      actingUserId: String,
      // HEL-1707: the ACTING user (owner-or-editor re-check right after lock (3)); required, see `updateInternal`.
      actor: AuthenticatedUser
  ): Future[PipelineStep] =
    ctx.withSystemContext((locks.lockPipelines(LockSite.StepAttach, Seq(pipelineId.value)) andThen PipelineWriteAccess.requireAction(pipelineId.value, actor) andThen attachTailInternalAction(pipelineId, kind, config, parentStepId, enabled, actingUserId)).transactionally)

  /** DBIO body of [[attachTailInternal]] above -- extracted so route/service-level tests can
    * compose it into a larger transaction if ever needed, matching the `*InternalAction` idiom
    * already used by [[insertInternalAction]]. */
  private def attachTailInternalAction(
      pipelineId:   PipelineId,
      kind:         String,
      config:       Any,
      parentStepId: PipelineStepId,
      enabled:      Boolean,
      actingUserId: String
  ): DBIO[PipelineStep] = {
    val now        = Instant.now()
    val configJson = encodeConfig(kind, config)
    for {
      // HEL-1101 task 3.4 (design.md Decision 4): see `spliceInsertAtInternal`'s matching comment.
      _        <- cycleCheckForUpsertAction(pipelineId, kind, configJson, actingUserId)
      maxPos   <- siblingsQuery(pipelineId, Some(parentStepId)).map(_.position).max.result
      position  = maxPos.map(_ + 1).getOrElse(1).max(1)
      id        = UUID.randomUUID().toString
      row       = PipelineStepRow(id, pipelineId.value, position, kind, configJson, enabled, now, now, Some(parentStepId.value))
      _        <- stepsTable += row
    } yield rowToDomain(row)
  }
}
