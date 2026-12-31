package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRunId}
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[pipelines] trait PipelineRunInsertOps { self: PipelineRunRepository =>

  import PipelineRunRepository._

  // HEL-1626 ordering contract for every run read below: `started_at DESC, id DESC`. Run ids are random UUIDs, so the
  // `id` tie-break makes the order of equal-`started_at` runs DETERMINISTIC (every read, and the reaper, agree on one
  // "latest"), not "more recent": no column records which of two tied runs really started later. Assertion reads
  // order `created_at ASC, id ASC` (see `insertAssertions` for why that is evaluation order for new rows).

  private[pipelines] def pipelineOwnedAction(pipelineId: PipelineId, user: AuthenticatedUser) = {
    val ownerUuid = UUID.fromString(user.id.value)
    pipelinesTable.filter(p => p.id === pipelineId.value && p.ownerId === ownerUuid).exists.result
  }

  /** Owner-scoped insert. Silent no-op when the caller does not own the
    * parent pipeline. `triggerSource` defaults to `"manual"` (rather than
    * requiring every test/caller to pass the literal) -- the real callers
    * that care (`PipelineRunExecutor.executeRun`, the HEL-415 scheduler path)
    * always pass it explicitly. `triggeredByTokenId` (HEL-369) is the id of
    * the scoped or unscoped PAT that authenticated an external trigger, or
    * `None` for every other trigger source. */
  def insertRun(
      runId: PipelineRunId,
      pipelineId: PipelineId,
      startedAt: Instant,
      user: AuthenticatedUser,
      triggerSource: String = "manual",
      triggeredByTokenId: Option[String] = None,
      triggeredByUserId: Option[String] = None
  ): Future[Unit] =
    ctx.withUserContext(user.id.value)(pipelineOwnedAction(pipelineId, user)).flatMap {
      case false => Future.successful(())
      case true  => insertRunInternal(runId, pipelineId, startedAt, triggerSource, triggeredByTokenId, triggeredByUserId)
    }

  /** ACL-bypassing insertRun, for a caller that has already authorized the run.
    * `triggeredByTokenId` is the domain-facing `ApiTokenId.value` string;
    * converted to the column's `UUID` type here (mirrors every other
    * String-domain-id-over-UUID-column conversion in this repository, e.g.
    * `user.id.value` -> `UUID.fromString` above). */
  def insertRunInternal(
      runId: PipelineRunId,
      pipelineId: PipelineId,
      startedAt: Instant,
      triggerSource: String = "manual",
      triggeredByTokenId: Option[String] = None,
      triggeredByUserId: Option[String] = None
  ): Future[Unit] =
    ctx.withSystemContext(insertRunRowAction(runId, pipelineId, startedAt, triggerSource, triggeredByTokenId, triggeredByUserId)).map(_ => ())

  /** The queued-row insert as a plain `DBIO`, factored out of [[insertRunInternal]] so
    * [[insertRunIfUnderConcurrencyCap]] (HEL-505) can compose it into the SAME `DBIO` chain as the
    * concurrency check, rather than issuing it as a second, separately-transacted call. */
  private[pipelines] def insertRunRowAction(
      runId: PipelineRunId,
      pipelineId: PipelineId,
      startedAt: Instant,
      triggerSource: String,
      triggeredByTokenId: Option[String],
      triggeredByUserId: Option[String]
  ): DBIO[Unit] = {
    val row = PipelineRunRow(
      id                 = runId.value,
      pipelineId         = pipelineId.value,
      status             = "queued",
      startedAt          = startedAt,
      completedAt        = None,
      rowCount           = None,
      errorLog           = None,
      triggerSource      = triggerSource,
      triggeredByTokenId = triggeredByTokenId.map(UUID.fromString),
      triggeredByUserId  = triggeredByUserId.map(UUID.fromString),
      // HEL-873 (design.md Decision 2a): a queued row's truncation facts do not exist yet -- it
      // has not reached a terminal status and persists no row count, so NULL here is the one
      // decided, non-escalation exception to "every terminal row is non-null" (task 2.7).
      truncatedReads     = None,
      // HEL-1511 (design.md D1): a freshly admitted run is never "legacy" -- its first heartbeat is its start.
      heartbeatAt        = Some(startedAt)
    )
    (runsTable += row).map(_ => ())
  }

  /** HEL-505 (design.md Decision 3, C1/C2): the concurrency-cap-gated counterpart to `insertRun`,
    * replacing (not supplementing) that plain call in `PipelineRunExecutor.executeRun`'s `preExec`
    * for the non-dry path. Composes THREE steps into ONE chained `DBIO`, passed to a SINGLE
    * `ctx.withUserContext` call -- never as separate repository calls issuing separate DB
    * round-trips -- because `DbContext.withUserContext` wraps exactly the `DBIO` it is given in
    * one transaction, and only a single shared transaction makes the advisory lock actually
    * serialize the count-then-insert decision against a second concurrent writer (a lock held
    * across two SEPARATE `withUserContext` calls, each its own transaction, would not prevent both
    * from reading the pre-insert count under READ COMMITTED before either commits):
    *
    *   1. The pipeline row's owner id read `FOR KEY SHARE` (`keyShareOwnerAction`, HEL-1503): an absent row
    *      yields `PipelineGone`, another owner `NotAuthorized` (defensive here -- this method is only reached
    *      post-ACL-check from `executeRun`), and nothing is counted or inserted for either. The key-share lock
    *      conflicts only with a `DELETE`, so a concurrent delete either committed first or waits for this
    *      transaction, and the insert's `pipeline_id` FK can never fail.
    *   2. `pg_advisory_xact_lock(hashtext('pipeline-run-concurrency:' || userId))` -- serializes
    *      concurrent submits from the SAME owner; auto-released at commit/rollback. Taken AFTER the row lock
    *      on both admission paths (uniform lock order).
    *   3. A live count of this owner's non-terminal REAL runs (`status NOT IN ('succeeded',
    *      'failed', 'dry_run')`, across every pipeline they own) -- `< maxConcurrent` inserts the
    *      new queued row inside the SAME transaction; otherwise rolls back without inserting.
    *
    * Dry runs never reach this method (C7) -- `insertDryRun`/`insertDryRunInternal` write their
    * own already-terminal row from an entirely different call site, `onDryRunSuccess`, reached
    * only after the dry run has already executed.
    *
    * Returns [[PipelineRunRepository.ConcurrencyCapResult]]: `NotAuthorized` (the caller does not own
    * the pipeline) is distinguished from `CapExceeded` so the caller
    * can map it to `Forbidden` rather than a 429. It is NEVER an admission: only `Inserted` admits a
    * run (HEL-1492 retired the former `NotOwned` arm that executed the run without recording it).
    * An editor grantee's submit goes through [[insertGranteeRunIfUnderOwnerCap]] instead. */
  def insertRunIfUnderConcurrencyCap(
      runId: PipelineRunId,
      pipelineId: PipelineId,
      startedAt: Instant,
      user: AuthenticatedUser,
      triggerSource: String,
      triggeredByTokenId: Option[String],
      maxConcurrent: Int,
      triggeredByUserId: Option[String] = None
  ): Future[PipelineRunRepository.ConcurrencyCapResult] = {
    import PipelineRunRepository.ConcurrencyCapResult._
    val action: DBIO[PipelineRunRepository.ConcurrencyCapResult] =
      keyShareOwnerAction(pipelineId).flatMap {
        // HEL-1503 (design.md D3): gone (deleted before the key-share lock -- or hidden by RLS) is told apart from
        // an existing pipeline someone else owns; the row stays key-share locked until this transaction ends.
        case None => DBIO.successful(PipelineGone)
        case Some(rowOwner) if rowOwner != UUID.fromString(user.id.value) => DBIO.successful(NotAuthorized)
        case Some(_) =>
          concurrencyLockAction(user.id.value).flatMap { _ =>
            countAndInsertAction(UUID.fromString(user.id.value), runId, pipelineId, startedAt, triggerSource, triggeredByTokenId, triggeredByUserId, maxConcurrent)
          }
      }
    ctx.withUserContext(user.id.value)(action)
  }

  /** The ONE definition of the concurrency cap's count: the run ids of an owner's non-terminal REAL runs
    * (`status NOT IN ('succeeded', 'failed', 'dry_run')`) across every pipeline they own. Shared by
    * [[countAndInsertAction]] (the authoritative cap) and [[countOwnerInFlightRealRunsInternal]]
    * (HEL-1504's read-only pre-flight), so the two can never disagree about what "in flight" means.
    * HEL-2258 D5: live runs are not counted; they have bounds of their own ([[insertLiveRun]]). */
  private[pipelines] def ownerInFlightRealRunsQuery(ownerUuid: UUID) =
    for {
      run      <- runsTable if run.status =!= "succeeded" && run.status =!= "failed" && run.status =!= "dry_run" &&
                    run.triggerSource =!= PipelineRunRepository.LiveTriggerSource
      pipeline <- pipelinesTable if pipeline.id === run.pipelineId && pipeline.ownerId === ownerUuid
    } yield run.id
}
