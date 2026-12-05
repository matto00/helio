package com.helio.infrastructure.persistence.pipelines

import com.helio.domain._
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[pipelines] trait PipelineStepWriteOps { self: PipelineStepRepository =>

  import PipelineStepRepository._

  /** Insert a new ROOT step into the pipeline in user context.
    *
    * HEL-949: deliberately root-only -- it has no `parentStepId` parameter and
    * cannot chain. To build a trunk/tail step under an existing step, use
    * `insertInternal(..., parentStepId = Some(...))` instead. This method was
    * previously named `insert`, which read as "add the next step" and caused
    * every test written on that assumption to silently exercise a
    * parallel-root topology instead of the chained one it intended.
    *
    * Gated by the caller having proven pipeline ownership at the service layer;
    * the repo itself only writes — the parent pipeline FK guards against the
    * pipeline disappearing mid-call.
    *
    * The V35 RLS policy on `pipeline_steps` uses an EXISTS subquery to
    * `pipelines.owner_id`. Running inside `withUserContext` means the policy
    * evaluates correctly: the new step is only insertable if the parent pipeline
    * is owned by the caller. */
  def insertRootStep(pipelineId: PipelineId, kind: String, config: Any, user: AuthenticatedUser, enabled: Boolean = true): Future[PipelineStep] = {
    val now = Instant.now()
    val configJson = encodeConfig(kind, config)
    val action = for {
      // HEL-904 cycle-8 (round-5 skeptic non-blocking note): scoped to root
      // siblings (`parentStepId.isEmpty`), not a whole-pipeline max -- this
      // method never sets `parentStepId`, so every row it creates is a root
      // sibling; scoping the max here keeps it from silently colliding with
      // (or being skewed by) a non-root step's position once any caller of
      // insertInternal/spliceInsertAtInternal has created one. Zero live
      // callers today (test-only); scoped anyway, per the "loaded gun"
      // finding, rather than left as a second whole-pipeline writer.
      maxPos   <- stepsTable.filter(s => s.pipelineId === pipelineId.value && s.parentStepId.isEmpty).map(_.position).max.result
      position  = maxPos.map(_ + 1).getOrElse(0)
      id        = UUID.randomUUID().toString
      rootId   <- firstRootIdAction(pipelineId.value)
      row       = PipelineStepRow(id, pipelineId.value, position, kind, configJson, enabled, now, now, rootId = Some(rootId))
      _        <- stepsTable += row
    } yield rowToDomain(row)
    ctx.withUserContext(user.id.value)(action.transactionally)
  }

  /** Owner-scoped partial update. Returns `None` if the step does not exist or
    * the caller does not own the parent pipeline. Cross-type PATCH is rejected
    * at the service boundary; here `kind` stays whatever the persisted row
    * carries. */
  def update(
      id: PipelineStepId,
      config: Option[Any],
      position: Option[Int],
      user: AuthenticatedUser,
      enabled: Option[Boolean] = None
  ): Future[Option[PipelineStep]] = {
    val now       = Instant.now()
    val ownerUuid = UUID.fromString(user.id.value)
    val ownedQuery = for {
      step     <- stepsTable if step.id === id.value
      pipeline <- pipelinesTable if pipeline.id === step.pipelineId && pipeline.ownerId === ownerUuid
    } yield step
    val action = for {
      existing <- ownedQuery.result.headOption
      updated  <- existing match {
        case None      => DBIO.successful(None)
        case Some(row) =>
          val newConfig = config match {
            case Some(cfg) => encodeConfig(row.op, cfg)
            case None      => row.config
          }
          positionScopedUpdateAction(row, newConfig, position, enabled, now).map(r => Some(rowToDomain(r)))
      }
    } yield updated
    ctx.withUserContext(user.id.value)(action.transactionally)
  }

  /** ACL-bypassing insert. Safe to call only after the caller's editor or
    * owner access has been confirmed by PipelineService via findByIdShared.
    *
    * HEL-904 task 1.6 (DB-backed remainder): `position` is scoped to
    * siblings sharing `parentStepId` (`None` = root), not the whole
    * pipeline -- appends after the highest-positioned existing sibling in
    * that same group. No PRODUCTION caller passes a non-`None`
    * `parentStepId` yet (P1.2 wires branch creation); the default
    * preserves today's flat/root-appended behavior exactly. HEL-949's test
    * tree now calls this with an explicit `parentStepId` to build real
    * trunks -- "no live caller" above means no production route, not "this
    * parameter goes untested." */
  def insertInternal(
      pipelineId: PipelineId,
      kind: String,
      config: Any,
      enabled: Boolean = true,
      parentStepId: Option[PipelineStepId] = None,
      explicitRootId: Option[PipelineRootId],
      // HEL-1101 skeptic-final-1.md CR1: see `insertInternalAction`'s matching parameter doc.
      actingUserId: String = ""
  ): Future[PipelineStep] =
    ctx.withSystemContext((locks.lockPipelines(LockSite.StepInsert, Seq(pipelineId.value)) andThen insertInternalAction(pipelineId, kind, config, enabled, parentStepId, explicitRootId, actingUserId)).transactionally)

  /** DBIO variant of `insertInternal` above -- extracted (HEL-906 task 3.1, coordinator ruling
   *  D3) so `PipelineService`'s single-call transactional pipeline-creation path can compose
   *  this step insert into the SAME database transaction as the pipeline row and every other
   *  step/Output insert, via `PipelineRepository.runTransactionally`, rather than each insert
   *  opening and committing its own transaction. Public (not `private`) for that cross-repository
   *  composition; still only safe to call after the caller's editor-or-owner pipeline access has
   *  been confirmed, exactly like `insertInternal`. */
  def insertInternalAction(
      pipelineId: PipelineId,
      kind: String,
      config: Any,
      enabled: Boolean = true,
      parentStepId: Option[PipelineStepId] = None,
      // HEL-913 task 7.3a: names WHICH root a PARENTLESS insert attaches to. Required (no default):
      // `None` auto-resolves the pipeline's lowest-positioned root via `firstRootIdAction`
      // (exactly the pre-multi-root single-root-compatible behavior); the single-call
      // transactional create path (`PipelineCreateTransaction.buildStepsAction`)
      // passes it explicitly once a request names more than one root, never silently defaulting
      // to `roots[0]` under multi-root.
      explicitRootId: Option[PipelineRootId],
      // HEL-1101 skeptic-final-1.md CR1 (round-1 REFUTE): the create path's own step insert had
      // NO cycle check at all -- `buildStepsAction` calls this method directly, bypassing every
      // other Internal method's `cycleCheckForUpsertAction` wiring, so a single `POST
      // /api/pipelines` request naming a root S plus an `upsertsource` step targeting S would
      // silently persist a direct self-cycle once HEL-1100 registers the kind. Defaulted to `""`
      // -- safe because `cycleCheckForUpsertAction` short-circuits on `kind != "upsertsource"`
      // BEFORE ever touching `actingUserId` (every one of this method's ~80 existing test call
      // sites inserts an ordinary registered kind, never `upsertsource`), exactly mirroring
      // `updateInternal`'s existing default. `PipelineCreateTransaction.buildStepsAction`'s own call site
      // always passes the real `user.id.value`.
      actingUserId: String = ""
  ): DBIO[PipelineStep] = {
    val now        = Instant.now()
    val configJson = encodeConfig(kind, config)
    for {
      // HEL-1101 skeptic-final-1.md CR1 (design.md Decision 4): the lock + graph-read + check
      // runs INSIDE this method's own existing DBIO chain, ahead of the `stepsTable += row`
      // write below -- reads the SAME transaction `PipelineRepository.createAction`'s root
      // inserts already ran in (same connection, same open transaction), so a brand-new
      // pipeline's own just-inserted roots are already visible to `findReadEdgesVisibleTo` here,
      // even though nothing has committed yet.
      _        <- cycleCheckForUpsertAction(pipelineId, kind, configJson, actingUserId)
      // HEL-913 task 7.3b: `siblingsQuery(pipelineId, None)` matches EVERY root-level step in
      // the WHOLE PIPELINE regardless of which root -- correct for a single-root pipeline, but
      // WRONG under multi-root: root B's first step would otherwise collide with root A's
      // position numbering instead of starting at its own position 0. Scoped explicitly when a
      // caller names a root.
      maxPos   <- (parentStepId, explicitRootId) match {
        case (None, Some(rid)) =>
          stepsTable.filter(s => s.pipelineId === pipelineId.value && s.parentStepId.isEmpty && s.rootId === rid.value).map(_.position).max.result
        case _ => siblingsQuery(pipelineId, parentStepId).map(_.position).max.result
      }
      position  = maxPos.map(_ + 1).getOrElse(0)
      id        = UUID.randomUUID().toString
      // HEL-913: a parentless (`parentStepId = None`) insert is a new trunk root and must carry
      // a `root_id` or V98's CHECK constraint aborts the write; a non-root insert must NOT carry
      // one (the same CHECK is `<>`, not `=>`).
      rootIdOpt <- (parentStepId, explicitRootId) match {
        case (None, Some(rid)) => DBIO.successful(Some(rid.value))
        case (None, None)      => firstRootIdAction(pipelineId.value).map(Some(_))
        case (Some(_), _)      => DBIO.successful(None)
      }
      row       = PipelineStepRow(id, pipelineId.value, position, kind, configJson, enabled, now, now, parentStepId.map(_.value), rootIdOpt)
      _        <- stepsTable += row
    } yield rowToDomain(row)
  }

  /** Lock (3) for a writer addressed by STEP id (the step's pipeline is read without a lock, then locked; the writer's own reads come
   *  after), plus HEL-1707's owner-or-editor re-check of `actor` right after the lock. A step already gone
   *  leaves the writer on its own not-found path (no pipeline to check). */
  private def lockPipelineOfStepRechecked(site: LockSite, stepId: PipelineStepId, actor: AuthenticatedUser): DBIO[Unit] =
    stepsTable.filter(_.id === stepId.value).map(_.pipelineId).result.headOption.flatMap {
      case Some(pipelineId) => locks.lockPipelines(site, Seq(pipelineId)).andThen(PipelineWriteAccess.requireAction(pipelineId, actor))
      case None             => DBIO.successful(())
    }

  /** ACL-bypassing update. Safe to call only after the caller's editor or
    * owner access has been confirmed by PipelineService via findByIdShared.
    *
    * HEL-904 cycle-8 fix (round-5 skeptic Finding 2 -- ESCALATION-CLASS,
    * resolved by the coordinator per this ticket's binding position-
    * renumbering ruling): `position` on this API is the SAME sibling-scoped
    * tiebreaker every other writer in this file now uses, not a whole-
    * pipeline index. A raw, unscoped write of the requested `position`
    * value was reproduced silently severing a real 20-step migrated trunk
    * (writing a non-zero `position` on a mid-trunk step broke `trunkOf`'s
    * exact `position == 0` match, reclassifying the rest of the trunk as
    * one giant tail -- and silently changing the node key
    * `PipelineStepRepository.trunkOf(steps).lastOption` writes run results
    * under). The write is now re-scoped via [[positionScopedUpdateAction]]:
    * a requested `position` moves the step to that (clamped) index WITHIN
    * its own existing sibling group only, by construction never producing
    * two position-0 children at one node, exactly like `reorderInternal`. */
  def updateInternal(
      id: PipelineStepId,
      config: Option[Any],
      position: Option[Int],
      enabled: Option[Boolean] = None,
      // HEL-1101 task 3.4: see `spliceInsertAtInternal`'s matching parameter doc. Only consulted
      // when `config` is `Some` -- an update that doesn't touch `config` cannot change this
      // step's write target, so there is no new edge to check (a no-op call site, e.g. a bare
      // `enabled`/`position` PATCH, never needs a real caller id here).
      actingUserId: String = "",
      // HEL-1707: the ACTING user, re-checked as owner-or-editor right after lock (3). Required, never defaulted: `actingUserId` is
      // the pipeline OWNER at every call site (the cycle guard's identity), so reusing it would always pass.
      actor: AuthenticatedUser
  ): Future[Option[PipelineStep]] =
    ctx.withSystemContext((lockPipelineOfStepRechecked(LockSite.StepUpdate, id, actor) andThen updateAction(id, config, position, enabled, actingUserId)).transactionally)

  /** DBIO body of [[updateInternal]] (HEL-1629 task 2.1), composable into a larger transaction. Behavior is exactly the
   *  pre-extraction body: read, cycle check for an `upsertsource` config, position-scoped update. */
  def updateAction(
      id: PipelineStepId,
      config: Option[Any],
      position: Option[Int],
      enabled: Option[Boolean] = None,
      actingUserId: String = ""
  ): DBIO[Option[PipelineStep]] = {
    val now = Instant.now()
    for {
      existing <- stepsTable.filter(_.id === id.value).result.headOption
      updated  <- existing match {
        case None      => DBIO.successful(None)
        case Some(row) =>
          val newConfig = config match {
            case Some(cfg) => encodeConfig(row.op, cfg)
            case None      => row.config
          }
          // HEL-1101 task 3.4 (design.md Decision 4): the lock + graph-read + check runs INSIDE
          // this method's own existing DBIO chain, ahead of the position-scoped update below --
          // never a separate pre-flight `Future` in `PipelineService.updateStep`.
          val cycleCheck: DBIO[Unit] =
            if (config.isDefined) cycleCheckForUpsertAction(PipelineId(row.pipelineId), row.op, newConfig, actingUserId, oldConfigJson = Some(row.config))
            else DBIO.successful(())
          cycleCheck.flatMap(_ => positionScopedUpdateAction(row, newConfig, position, enabled, now)).map(r => Some(rowToDomain(r)))
      }
    } yield updated
  }

  /** Shared position-scoped update body for [[update]]/[[updateInternal]]
    * (HEL-904 cycle-8, round-5 skeptic Finding 2). When `position` is
    * `None`, this is a plain in-place field update (config/enabled/
    * updatedAt), same as before. When `position` is `Some(requested)`, the
    * requested value is treated as a target index WITHIN `row`'s own
    * existing sibling group (siblings sharing `row.parentStepId`), clamped
    * to `[0, siblingCount]`, and the group is renumbered `0..k-1` around the
    * moved step -- the identical sibling-scoped idiom [[reorderInternal]]
    * and [[insertAtInternal]] already use. This can never produce two
    * position-0 children at one node: the moved step and every other
    * sibling are always assigned distinct indices from one contiguous
    * `zipWithIndex` pass over the same group. */
  private def positionScopedUpdateAction(
      row: PipelineStepRow,
      newConfig: String,
      position: Option[Int],
      enabled: Option[Boolean],
      now: Instant
  ) = {
    position match {
      case None =>
        val newRow = row.copy(config = newConfig, enabled = enabled.getOrElse(row.enabled), updatedAt = now)
        stepsTable.filter(_.id === row.id).update(newRow).map(_ => newRow)
      case Some(requested) =>
        val siblingsQ = siblingsQuery(PipelineId(row.pipelineId), row.parentStepId.map(PipelineStepId(_)))
        for {
          siblings <- siblingsQ.sortBy(_.position).result
          others    = siblings.toVector.filterNot(_.id == row.id)
          clamped   = requested.max(0).min(others.size)
          moved     = row.copy(config = newConfig, enabled = enabled.getOrElse(row.enabled), updatedAt = now)
          withMoved = others.patch(clamped, Vector(moved), 0)
          updates   = withMoved.zipWithIndex.map {
            case (r, i) if r.id == row.id => stepsTable.filter(_.id === r.id).update(r.copy(position = i))
            case (r, i)                   => stepsTable.filter(_.id === r.id).map(s => (s.position, s.updatedAt)).update((i, now))
          }
          _ <- DBIO.sequence(updates)
        } yield moved.copy(position = clamped)
    }
  }
}
