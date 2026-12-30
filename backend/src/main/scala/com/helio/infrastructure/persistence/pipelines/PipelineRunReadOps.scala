package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{AssertionResult, AuthenticatedUser, PipelineId, PipelineRunId}
import slick.jdbc.PostgresProfile.api._
import slick.jdbc.SetParameter
import PipelineRepository.instantColumnType

import java.sql.{Timestamp, Types}
import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

/** HEL-2276 D3: one finished run, as the shared run stream reports it first and the latest-run answer lists it. */
final case class FinishedRun(runId: String, status: String, completedAt: Instant) {
  def ageMs(now: Instant): Long = math.max(0L, now.toEpochMilli - completedAt.toEpochMilli)
}

private[pipelines] trait PipelineRunReadOps { self: PipelineRunRepository =>

  import PipelineRunRepository._

  /** Owner-scoped list of runs for a pipeline. Empty vector when the caller
    * does not own the parent pipeline. */
  def listByPipeline(pipelineId: PipelineId, user: AuthenticatedUser): Future[Vector[PipelineRunRow]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    val query = for {
      run      <- runsTable if run.pipelineId === pipelineId.value
      pipeline <- pipelinesTable if pipeline.id === run.pipelineId && pipeline.ownerId === ownerUuid
    } yield run
    ctx.withUserContext(user.id.value)(query.sortBy(r => (r.startedAt.desc, r.id.desc)).result).map(_.toVector)
  }

  /** ACL-bypassing list of runs. Safe to call only after the caller's pipeline
    * access has been confirmed via PipelineRepository.findByIdShared. Used by
    * PipelineRunService.history to support viewer/editor grantees. */
  def listByPipelineInternal(pipelineId: PipelineId): Future[Vector[PipelineRunRow]] =
    ctx.withSystemContext(
      runsTable
        .filter(_.pipelineId === pipelineId.value)
        .sortBy(r => (r.startedAt.desc, r.id.desc))
        .result
    ).map(_.toVector)

  /** ACL-bypassing lookup of ONE run by primary key, scoped to its pipeline: a run recorded against a different
    * pipeline is `None`, so a caller who can read pipeline A cannot read B's run through A's path (HEL-1939). Safe to
    * call only after the caller's pipeline access has been confirmed via `PipelineRepository.findByIdShared`,
    * mirroring `listByPipelineInternal`'s contract. Backs `GET /api/pipelines/:id/run-history/:runId`. */
  def findByIdForPipelineInternal(pipelineId: PipelineId, runId: String): Future[Option[PipelineRunRow]] =
    ctx.withSystemContext(
      runsTable
        .filter(r => r.id === runId && r.pipelineId === pipelineId.value)
        .result
        .headOption
    )

  /** ACL-bypassing lookup of the single most recent run (by `startedAt` desc, any status -- not
   *  just successful) for a pipeline, or `None` for a never-run pipeline (HEL-1174, design.md
   *  Decision 2). Safe to call only after the caller's pipeline access has been confirmed via
   *  `PipelineRepository.findByIdShared`, mirroring `listByPipelineInternal`'s own contract --
   *  backs `GET /api/pipelines/:id/runs/latest`, the durable reconciliation read a (re)connecting
   *  SSE subscriber uses instead of the ephemeral push channel alone. `.take(1)` before `.result`
   *  so the LIMIT is pushed down to Postgres rather than fetching every row and taking the head
   *  in Scala. */
  def latestRunInternal(pipelineId: PipelineId): Future[Option[PipelineRunRow]] =
    ctx.withSystemContext(
      runsTable
        .filter(_.pipelineId === pipelineId.value)
        .sortBy(r => (r.startedAt.desc, r.id.desc))
        .take(1)
        .result
    ).map(_.headOption)

  /** HEL-1206 design.md D4 -- the single most recent NON-DRY run (`status != 'dry_run'`, the same
   *  load-bearing filter `OutputService.assertionStatus` applies in Scala), pushed down as a
   *  `LIMIT 1` so provenance never loads the pipeline's whole retained run history. ACL-bypassing:
   *  callers must already have cleared access (authenticated Output read / public dashboard gate). */
  def latestNonDryRunInternal(pipelineId: PipelineId): Future[Option[PipelineRunRow]] =
    ctx.withSystemContext(
      runsTable
        .filter(r => r.pipelineId === pipelineId.value && r.status =!= "dry_run")
        .sortBy(r => (r.startedAt.desc, r.id.desc))
        .take(1)
        .result
    ).map(_.headOption)

  /** ACL-bypassing lookup of the most recent SUCCESSFUL run's `completedAt`
   *  for a pipeline (HEL-946 Bug C(2)). Used to distinguish "this node was
   *  never materialized" from "this node ran and legitimately returned zero
   *  rows": `onUnblockedRunSuccess` writes `node_snapshots` (even an empty
   *  snapshot) for every node that already has an Output at the moment a
   *  run completes, so if a successful run finished AFTER the Output's
   *  `createdAt`, that node WAS materialized by that run regardless of the
   *  stored row count -- an empty `node_snapshots` result in that case is a
   *  genuine empty result set, not "never ran". */
  def latestSuccessfulCompletedAtInternal(pipelineId: PipelineId): Future[Option[Instant]] =
    ctx.withSystemContext(
      runsTable
        .filter(r => r.pipelineId === pipelineId.value && r.status === "succeeded" && r.completedAt.isDefined)
        .map(_.completedAt)
        .max
        .result
    )

  /** ACL-bypassing check for an in-flight run (`completed_at IS NULL`) for a
    * pipeline — the persisted half of `PipelineSchedulerService`'s overlap
    * guard (HEL-415). Catches a still-running run across a scheduler
    * restart (the in-memory guard is lost) or a manually-submitted run in
    * flight when a schedule comes due. System context: the scheduler
    * background job has no request-bound user. */
  def hasActiveRunInternal(pipelineId: PipelineId): Future[Boolean] =
    ctx.withSystemContext(
      runsTable.filter(r => r.pipelineId === pipelineId.value && r.completedAt.isEmpty).exists.result
    )

  /** ACL-bypassing lookup of the in-flight run (`completed_at IS NULL`) for a
    * pipeline, if any -- same predicate as [[hasActiveRunInternal]], but
    * returning the row so `HookTriggerService` can collapse a duplicate
    * external trigger into the existing run's id/status (HEL-369 design.md
    * Decision 6) instead of starting a second one. Several runs of one
    * pipeline CAN be open at once (manual submits -- a second tab, an editor,
    * a PAT or helio-mcp -- are not checked for overlap, and the overlap guards
    * are check-then-act), so the newest open run is returned, ordered
    * `(started_at DESC, id DESC)` like every latest-run read (HEL-1626). The
    * `id` tie-break makes the choice deterministic; it does not mean "more
    * recent" (ids are random UUIDs). */
  def findActiveRunInternal(pipelineId: PipelineId): Future[Option[PipelineRunRow]] =
    ctx.withSystemContext(
      runsTable
        .filter(r => r.pipelineId === pipelineId.value && r.completedAt.isEmpty)
        .sortBy(r => (r.startedAt.desc, r.id.desc))
        .take(1)
        .result
        .headOption
    )

  /** Privileged insert for the [[AssertionResult]]s evaluated during a run
    * (design.md Decision 6 — always `withSystemContext`, mirroring
    * `insertRunInternal`'s privileged pattern; the run itself was already
    * inserted owner-scoped, so there is no meaningfully-different ownership
    * check to perform here). No-op for an empty `results`. */
  def insertAssertions(runId: PipelineRunId, results: Seq[AssertionResult]): Future[Unit] =
    if (results.isEmpty) Future.successful(())
    else {
      // One random prefix per batch plus a zero-padded index: within a run `id ASC` is evaluation order, and across
      // runs the order is fixed (created_at first). Reads order `(created_at, id)`; no API exposes assertion ids.
      // `%05d` sorts correctly up to 99,999 results per run, far above any real assertion count.
      val batchId = UUID.randomUUID().toString
      val rows = results.zipWithIndex.map { case (r, i) =>
        PipelineRunAssertionRow(
          id       = f"$batchId-$i%05d",
          runId    = runId.value,
          stepId   = r.stepId,
          kind     = r.kind,
          field    = r.field,
          severity = r.severity,
          passed   = r.passed,
          observed = r.observed,
          message  = r.message
        )
      }
      ctx.withSystemContext(assertionsTable ++= rows).map(_ => ())
    }

  /** Owner-scoped list of assertion results for a run, via JOIN through the
    * parent `pipeline_runs` row to `pipelines.owner_id`. Empty vector when
    * the caller does not own the parent pipeline. */
  def listAssertionsByRun(runId: PipelineRunId, user: AuthenticatedUser): Future[Vector[PipelineRunAssertionRow]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    val query = for {
      a        <- assertionsTable if a.runId === runId.value
      run      <- runsTable if run.id === a.runId
      pipeline <- pipelinesTable if pipeline.id === run.pipelineId && pipeline.ownerId === ownerUuid
    } yield a
    ctx.withUserContext(user.id.value)(query.sortBy(a => (a.createdAt, a.id)).result).map(_.toVector)
  }

  /** HEL-2276 D3: for each of `pipelineIds`, its newest SUCCEEDED run and its newest finished one (succeeded, failed or
   *  dry), both by `completed_at`, in one query; often the same run, then listed once. A pipeline with no finished run is
   *  absent. Postgres picks the rows, so a long run history is never loaded. ACL-bypassing: the caller must feed it an id
   *  set it has ALREADY confirmed access to (`PipelineRepository.accessibleIds`). */
  def latestFinishedInternalBatch(pipelineIds: Set[PipelineId]): Future[Map[PipelineId, Vector[FinishedRun]]] =
    if (pipelineIds.isEmpty) Future.successful(Map.empty)
    else {
      implicit val textArray: SetParameter[Seq[String]] = SetParameter { (v, pp) =>
        pp.setObject(pp.ps.getConnection.createArrayOf("text", v.toArray[AnyRef]), Types.ARRAY)
      }
      val ids = pipelineIds.toSeq.map(_.value)
      ctx.withSystemContext(
        sql"""(SELECT DISTINCT ON (pipeline_id) pipeline_id, id, status, completed_at FROM pipeline_runs
                WHERE pipeline_id = ANY($ids) AND completed_at IS NOT NULL AND status = 'succeeded'
                ORDER BY pipeline_id, completed_at DESC, id DESC)
              UNION
              (SELECT DISTINCT ON (pipeline_id) pipeline_id, id, status, completed_at FROM pipeline_runs
                WHERE pipeline_id = ANY($ids) AND completed_at IS NOT NULL AND status IN ('succeeded', 'failed', 'dry_run')
                ORDER BY pipeline_id, completed_at DESC, id DESC)"""
          .as[(String, String, String, Timestamp)]
      ).map(_.toVector.groupMap(r => PipelineId(r._1))(r => FinishedRun(r._2, r._3, r._4.toInstant)))
    }

  /** HEL-1619: the batched sibling of `listByPipelineInternal(...).head` -- the id of the most
    * recent run (`startedAt` desc, any status, dry included) of each pipeline in `pipelineIds` that has
    * one, from ONE query that reads only `(pipeline_id, id, started_at)`. A never-run pipeline is
    * absent from the map. ACL-bypassing: the caller must feed it an id set it has ALREADY
    * confirmed access to (here, the ids `PipelineService.listSummaries` returned), never an
    * unvalidated caller-supplied set. */
  def latestRunIdsInternalBatch(pipelineIds: Set[PipelineId]): Future[Map[PipelineId, String]] =
    if (pipelineIds.isEmpty) Future.successful(Map.empty)
    else
      ctx.withSystemContext(
        runsTable
          .filter(_.pipelineId.inSet(pipelineIds.map(_.value)))
          .sortBy(r => (r.startedAt.desc, r.id.desc))
          .map(r => (r.pipelineId, r.id))
          .result
      ).map(_.foldLeft(Map.empty[PipelineId, String]) { case (acc, (pid, runId)) =>
        // Rows arrive newest-first, so the first one seen per pipeline is its latest run.
        if (acc.contains(PipelineId(pid))) acc else acc.updated(PipelineId(pid), runId)
      })

  /** HEL-1619: [[listAssertionsByRunInternal]] for many runs in one query, grouped by run id. A
    * run without assertion rows is absent from the map. Same ACL contract as the single-run method. */
  def listAssertionsByRunsInternalBatch(runIds: Set[String]): Future[Map[String, Vector[PipelineRunAssertionRow]]] =
    if (runIds.isEmpty) Future.successful(Map.empty)
    else
      ctx.withSystemContext(assertionsTable.filter(_.runId.inSet(runIds)).sortBy(a => (a.createdAt, a.id)).result)
        .map(_.toVector.groupBy(_.runId))

  /** ACL-bypassing list of assertion results for a run. Safe to call only
    * after the caller's run/pipeline access has been confirmed at the
    * service layer (mirrors `listByPipelineInternal` — a future
    * grantee-aware caller's job to wire up, per design.md Decision 6). */
  def listAssertionsByRunInternal(runId: PipelineRunId): Future[Vector[PipelineRunAssertionRow]] =
    ctx.withSystemContext(assertionsTable.filter(_.runId === runId.value).sortBy(a => (a.createdAt, a.id)).result).map(_.toVector)
}
