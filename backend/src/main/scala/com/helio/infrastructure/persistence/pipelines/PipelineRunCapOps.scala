package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRunId, UserId}
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[pipelines] trait PipelineRunCapOps { self: PipelineRunRepository =>

  import PipelineRunRepository._

  /** HEL-1504 (design.md D2a): read-only, system-context count of the owner's in-flight real runs --
    * the same predicate as the concurrency cap, with no lock and no insert. The auto-run firer uses it
    * to hold an auto-run back BEFORE `submit` when the owner is already at the cap (a rejection inside
    * `submit` would first consume a rate slot). Never an admission: `submit` stays authoritative. */
  def countOwnerInFlightRealRunsInternal(ownerId: UserId): Future[Int] =
    ctx.withSystemContext(ownerInFlightRealRunsQuery(UUID.fromString(ownerId.value)).length.result)

  /** The owner's live count of non-terminal REAL runs across every pipeline they own, then the queued-row
    * insert when under `maxConcurrent`. Shared by the owner path and the grantee path so both count the
    * same thing: the PIPELINE OWNER's runs, whoever submitted them. */
  private[pipelines] def countAndInsertAction(
      ownerUuid: UUID,
      runId: PipelineRunId,
      pipelineId: PipelineId,
      startedAt: Instant,
      triggerSource: String,
      triggeredByTokenId: Option[String],
      triggeredByUserId: Option[String],
      maxConcurrent: Int
  ): DBIO[PipelineRunRepository.ConcurrencyCapResult] = {
    import PipelineRunRepository.ConcurrencyCapResult._
    ownerInFlightRealRunsQuery(ownerUuid).length.result.flatMap { count =>
      if (count < maxConcurrent)
        insertRunRowAction(runId, pipelineId, startedAt, triggerSource, triggeredByTokenId, triggeredByUserId).map(_ => Inserted)
      else DBIO.successful(CapExceeded)
    }
  }

  /** HEL-1492 (design.md D2): the privileged counterpart of [[insertRunIfUnderConcurrencyCap]] for an EDITOR
    * grantee's submit -- RLS (V35 `pipeline_runs_owner`) would reject the grantee's own insert (42501), so the
    * write runs in system context, but never blind. ONE transaction: (1) the pipeline's owner id is read
    * `FOR KEY SHARE` (HEL-1503: an absent row yields `PipelineGone` and writes nothing), (2) the SAME advisory
    * lock the owner's own submits take (keyed by OWNER id, so owner and editor submits for one owner serialize
    * against each other), (3) the submitter is re-verified as the pipeline owner or an `editor` row in
    * `resource_permissions` (the `findGrantRole` predicate) -- a grant revoked since `submit`'s check yields
    * `NotAuthorized` and writes nothing, (4) the OWNER's non-terminal count and the insert, exactly as the
    * owner path. Authorization is checked here, at admission; every later lifecycle write for the admitted run
    * goes through the `*Internal` methods unconditionally so an admitted run can never stay non-terminal and
    * hold one of the owner's slots. */
  def insertGranteeRunIfUnderOwnerCap(
      runId: PipelineRunId,
      pipelineId: PipelineId,
      startedAt: Instant,
      submitter: AuthenticatedUser,
      triggerSource: String,
      triggeredByTokenId: Option[String],
      maxConcurrent: Int,
      triggeredByUserId: Option[String]
  ): Future[PipelineRunRepository.ConcurrencyCapResult] = {
    import PipelineRunRepository.ConcurrencyCapResult._
    val action: DBIO[PipelineRunRepository.ConcurrencyCapResult] =
      keyShareOwnerAction(pipelineId).flatMap {
        case None => DBIO.successful(PipelineGone)
        case Some(ownerUuid) =>
          for {
            _          <- concurrencyLockAction(ownerUuid.toString)
            authorized <- submitterMayRunAction(pipelineId, ownerUuid, submitter)
            result     <- if (!authorized) DBIO.successful(NotAuthorized)
                          else countAndInsertAction(ownerUuid, runId, pipelineId, startedAt, triggerSource, triggeredByTokenId, triggeredByUserId, maxConcurrent)
          } yield result
      }
    // withSystemContext: the editor is not the pipeline owner, so V35 pipeline_runs_owner RLS would refuse this
    // INSERT; bypass is correct because the same transaction re-verifies owner-or-editor (HEL-1492 Q5).
    ctx.withSystemContext(action)
  }

  /** HEL-1503 (design.md D3): the pipeline's owner id read with `FOR KEY SHARE`, taken BEFORE the owner-keyed advisory
    * lock in both admission transactions (uniform order: row key-share lock, then advisory lock). It conflicts only
    * with a `DELETE` (or key update) of that row, so a concurrent delete either committed first (`None`) or waits
    * until admission commits -- the insert's `pipeline_id` FK can then never fail. Plain SQL because Slick has no
    * key-share option and a row lock cannot sit inside an `.exists` wrapper. */
  private[pipelines] def keyShareOwnerAction(pipelineId: PipelineId): DBIO[Option[UUID]] =
    sql"SELECT owner_id::text FROM pipelines WHERE id = ${pipelineId.value} FOR KEY SHARE".as[String].headOption.map(_.map(UUID.fromString))

  /** HEL-1503 (design.md D4): privileged, read-only re-verification that `submitter` may still run `pipelineId`
    * (owner, or an `editor` grant), made immediately before a DRY run executes. Never writes. */
  def checkRunAuthorizationInternal(pipelineId: PipelineId, submitter: AuthenticatedUser): Future[RunAuthorization] = {
    import RunAuthorization._
    val action: DBIO[RunAuthorization] =
      pipelinesTable.filter(_.id === pipelineId.value).map(_.ownerId).result.headOption.flatMap {
        case None => DBIO.successful(PipelineGone)
        case Some(ownerUuid) =>
          submitterMayRunAction(pipelineId, ownerUuid, submitter).map(ok => if (ok) Authorized else NotAuthorized)
      }
    // withSystemContext: a read-only owner-or-editor check for an editor whom RLS would hide the owner's pipeline from.
    ctx.withSystemContext(action)
  }

  /** The submitter is the pipeline's owner, or holds an `editor` grant on it (same predicate as
    * `PipelineRepository.findGrantRole`, evaluated in the caller's transaction). Private; the preview-side owner-or-editor
    * check is `PipelineRepository.checkPreviewAccessInternal` (HEL-1516), which encodes the same predicate. */
  private[pipelines] def submitterMayRunAction(pipelineId: PipelineId, ownerUuid: UUID, submitter: AuthenticatedUser): DBIO[Boolean] = {
    val submitterUuid = UUID.fromString(submitter.id.value)
    if (submitterUuid == ownerUuid) DBIO.successful(true)
    else
      permTable
        .filter(p => p.resourceType === "pipeline" && p.resourceId === pipelineId.value && p.granteeId === submitterUuid && p.role === "editor")
        .exists
        .result
  }

  /** Transaction-scoped advisory lock keyed by owner id (design.md Decision 3), mirroring
    * `PipelineCycleGuard.lockAction`'s exact `pg_advisory_xact_lock(...)::text` shape (a scalar
    * `void`-returning function called via `SELECT`, decoded as `String` then discarded -- Slick's
    * plain-SQL `.as[T]` needs a concrete `GetResult[T]`, which `void` has none of, so the
    * established idiom here is to cast the result to `text` and ignore it). `hashtext` returns
    * `int4`, which Postgres implicitly widens to the `bigint` `pg_advisory_xact_lock` expects. */
  private[pipelines] def concurrencyLockAction(userId: String): DBIO[Unit] =
    sql"SELECT pg_advisory_xact_lock(hashtext(${"pipeline-run-concurrency:" + userId}))::text".as[String].map(_ => ())
}
