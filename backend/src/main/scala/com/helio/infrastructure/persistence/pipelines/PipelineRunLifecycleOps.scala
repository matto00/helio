package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRunId, UserId}
import slick.jdbc.PostgresProfile.api._
import PipelineRepository.instantColumnType

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[pipelines] trait PipelineRunLifecycleOps { self: PipelineRunRepository =>

  import PipelineRunRepository._

  /** Owner-scoped terminal update via JOIN to `pipelines.owner_id`. Silent
    * no-op when the caller does not own the parent pipeline. HEL-1511 (design.md D4): first terminal write wins --
    * returns whether THIS call finalized the run (`false`: not owned, or already terminal, e.g. reaped). */
  def updateRunTerminal(
      runId: PipelineRunId,
      status: String,
      completedAt: Instant,
      rowCount: Option[Int],
      errorLog: Option[String],
      user: AuthenticatedUser,
      // HEL-873 (design.md Decision 2a): every terminal write is required to pass a real value --
      // no default -- so a forgotten call site fails to compile rather than silently writing NULL
      // to a terminal row (the exact SparkJobSubmitter hazard task 2.8 calls out).
      truncatedReadsJson: Option[String],
      // HEL-1579: the run's per-step row counts (compact JSON, step id -> count), written in the same statement as
      // `rowCount`. Defaults to `None` = "not recorded": every failure/blocked/reaped/Spark path writes NULL here.
      stepRowCountsJson: Option[String] = None
  ): Future[Boolean] = {
    val ownerUuid = UUID.fromString(user.id.value)
    val ownedRunQuery = for {
      run      <- runsTable if run.id === runId.value
      pipeline <- pipelinesTable if pipeline.id === run.pipelineId && pipeline.ownerId === ownerUuid
    } yield run.id
    ctx.withUserContext(user.id.value)(ownedRunQuery.result.headOption).flatMap {
      case None      => Future.successful(false)
      case Some(rid) => updateRunTerminalInternal(PipelineRunId(rid), status, completedAt, rowCount, errorLog, truncatedReadsJson, stepRowCountsJson)
    }
  }

  /** ACL-bypassing terminal update for the privileged Spark driver path.
    * `truncatedReadsJson` has NO default (see `updateRunTerminal`'s doc) --
    * `SparkJobSubmitter`'s two call sites pass `PipelineRunService.EmptyTruncationJson`
    * explicitly (task 2.8, evaluation-2.md item 2). HEL-1511 (design.md D4): conditional on `completed_at IS NULL`,
    * so the first terminal write wins; returns `true` only when this call finalized the row. */
  def updateRunTerminalInternal(
      runId: PipelineRunId,
      status: String,
      completedAt: Instant,
      rowCount: Option[Int],
      errorLog: Option[String],
      truncatedReadsJson: Option[String],
      stepRowCountsJson: Option[String] = None
  ): Future[Boolean] =
    ctx.withSystemContext(
      runsTable
        .filter(r => r.id === runId.value && r.completedAt.isEmpty)
        .map(r => (r.status, r.completedAt, r.rowCount, r.errorLog, r.truncatedReads, r.stepRowCounts))
        .update((status, Some(completedAt), rowCount, errorLog, truncatedReadsJson, stepRowCountsJson))
    ).map(_ > 0)

  /** HEL-1511 (design.md D4) / HEL-1518 (design.md D1): the run's state -- open, terminal (reaped or otherwise
    * finalized) or missing (deleted with its pipeline, or pruned). The success chain reads it before any side effect,
    * so a run reaped while its instance stalled cannot write snapshots or write-backs. */
  def runStateInternal(runId: PipelineRunId): Future[RunState] =
    // Privileged: keyed by the server-generated run id the executor itself inserted. An editor-admitted run belongs to
    // the pipeline OWNER under the owner-JOIN RLS, so the user pool would not see it and would misread it as missing.
    ctx.withSystemContext(sql"SELECT completed_at IS NULL FROM pipeline_runs WHERE id = ${runId.value}".as[Boolean].headOption).map {
      case Some(true)  => RunState.Open
      case Some(false) => RunState.Terminal
      case None        => RunState.Missing
    }

  /** HEL-1518 (design.md D3): the in-transaction run guard, composed as the FIRST action of a node's snapshot
    * transaction. Locks the pipeline row `FOR KEY SHARE` (so a pipeline delete, whose `FOR UPDATE` conflicts, either
    * finishes first or waits for this transaction -- the delete's lock order stays pipeline row before cascaded rows)
    * and then the run row `FOR SHARE` (which conflicts with the reaper's non-key UPDATE, so a reap waits for this
    * transaction to commit). Fails the transaction with [[RunNoLongerOpen]] -- before anything was written -- when
    * the run is gone or was finalized by anything other than its own `succeeded` terminal write (that write is an
    * eager sibling of the node fold, so on a healthy run it can commit before a node's write). Must run inside an
    * already-privileged (`withSystemContext`) transaction: it reads rows the user pool's RLS may hide. */
  def runGuardAction(pipelineId: PipelineId, runId: PipelineRunId): DBIO[Unit] =
    (sql"SELECT 1 FROM pipelines WHERE id = ${pipelineId.value} FOR KEY SHARE".as[Int] andThen
      sql"SELECT status, completed_at IS NULL FROM pipeline_runs WHERE id = ${runId.value} FOR SHARE".as[(String, Boolean)].headOption).flatMap {
      case None                                                  => DBIO.failed(RunNoLongerOpen(RunState.Missing))
      case Some((status, open)) if open || status == "succeeded" => DBIO.successful(())
      case Some(_)                                               => DBIO.failed(RunNoLongerOpen(RunState.Terminal))
    }

  /** HEL-1541 (design.md D4): the write-back transaction's run-open guard, composed as the FIRST action of its owner
    * transaction. Takes the run-scoped SHARED advisory key (two-`int4` form with [[RunOpenClassId]], a key space PostgreSQL
    * keeps apart from every single-`bigint` advisory key such as the cycle lock), then reads whether the run is still open
    * (a plain read: no pipeline or run row lock, so Order O* gains no lock). [[reapStaleRunsInternal]] try-locks the same key
    * exclusively and skips a run whose write-back transaction is open. Fails the transaction with [[RunNoLongerOpen]] before
    * anything was written when the run is gone (`Missing`) or already terminal (`Terminal`: unlike [[runGuardAction]], the
    * run's own `succeeded` write cannot have landed yet, the write-back runs before it). Runs in the caller's user context;
    * the owner's `pipeline_runs_owner` policy admits the read (a run the owner cannot see reads as `Missing`). */
  def runOpenGuardAction(runId: PipelineRunId): DBIO[Unit] =
    (sql"SELECT count(*) FROM (SELECT pg_advisory_xact_lock_shared($RunOpenClassId, hashtext(${runId.value}))) k".as[Int] andThen
      sql"SELECT completed_at IS NULL FROM pipeline_runs WHERE id = ${runId.value}".as[Boolean].headOption).flatMap {
      case Some(true)  => DBIO.successful(())
      case Some(false) => DBIO.failed(RunNoLongerOpen(RunState.Terminal))
      case None        => DBIO.failed(RunNoLongerOpen(RunState.Missing))
    }

  /** HEL-1511 (design.md D1): one conditional UPDATE refreshing the heartbeat of the given live runs. Always
    * system context: on the RLS user pool there is no request-bound user, so it would match 0 rows in prod. An
    * empty set issues no query. Returns the number of rows stamped. */
  def stampHeartbeatsInternal(runIds: Set[String], now: Instant): Future[Int] =
    if (runIds.isEmpty) Future.successful(0)
    else
      ctx.withSystemContext(
        runsTable
          .filter(r => r.id.inSet(runIds) && r.completedAt.isEmpty)
          .map(_.heartbeatAt)
          .update(Some(now))
      )

  /** HEL-1511 (design.md D2): finalizes every stale non-terminal real run as `failed` in ONE statement. A run is
    * stale when its heartbeat is older than `staleAfterSeconds`, or (no heartbeat ever: a legacy row) when it
    * started more than `legacyAfterSeconds` ago. The conditional UPDATE needs no lock: under READ COMMITTED a
    * concurrent heartbeat or reap that commits first makes this statement re-evaluate its WHERE on the updated row
    * and skip it. The pipeline's `last_run_*` becomes failed only for a run with no newer non-dry run. "Newer" is
    * the row-value `(started_at, id)` order the latest-run reads use (HEL-1626): on an equal `started_at` the greater
    * id wins, a deterministic choice, not a claim that it started later (ids are random UUIDs).
    * HEL-1541 (design.md D4): the WHERE is a `CASE`, which fixes the evaluation order, so the run-open advisory key is
    * try-locked (never waited for) only for an open, non-dry, stale row; a run whose write-back transaction holds the key
    * is skipped and reaped by a later pass. */
  def reapStaleRunsInternal(
      now: Instant,
      staleAfterSeconds: Long,
      legacyAfterSeconds: Long,
      truncatedReadsJson: String
  ): Future[Vector[ReapedRun]] = {
    val nowTs        = Timestamp.from(now)
    val staleCutoff  = Timestamp.from(now.minusSeconds(staleAfterSeconds))
    val legacyCutoff = Timestamp.from(now.minusSeconds(legacyAfterSeconds))
    val legacyReason = s"Run abandoned: no heartbeat recorded and started over ${legacyAfterSeconds / 3600} h ago (the server running it likely stopped)"
    ctx.withSystemContext(
      sql"""WITH reaped AS (
              UPDATE pipeline_runs
              SET status = 'failed', completed_at = $nowTs, truncated_reads = $truncatedReadsJson::jsonb, step_row_counts = NULL,
                  error_log = CASE WHEN heartbeat_at IS NOT NULL
                                   THEN 'Run abandoned: no heartbeat for ' || floor(extract(epoch FROM ($nowTs::timestamptz - heartbeat_at)))::bigint
                                        || ' s (the server running it likely stopped)'
                                   ELSE $legacyReason END
              WHERE CASE WHEN completed_at IS NULL AND status <> 'dry_run'
                          AND ((heartbeat_at IS NOT NULL AND heartbeat_at < $staleCutoff)
                            OR (heartbeat_at IS NULL AND started_at < $legacyCutoff))
                         THEN pg_try_advisory_xact_lock($RunOpenClassId, hashtext(id))
                         ELSE false END
              RETURNING id, pipeline_id, started_at, error_log
            ), last_run AS (
              UPDATE pipelines p
              SET last_run_status = 'failed', last_run_at = $nowTs, last_run_row_count = NULL, last_run_truncated = false,
                  last_run_step_row_counts = NULL,
                  updated_at = $nowTs
              FROM reaped r
              WHERE p.id = r.pipeline_id
                AND NOT EXISTS (SELECT 1 FROM pipeline_runs n
                                WHERE n.pipeline_id = r.pipeline_id AND n.status <> 'dry_run'
                                  AND (n.started_at, n.id) > (r.started_at, r.id))
              RETURNING p.id
            )
            SELECT r.id, r.pipeline_id, p.owner_id::text, r.started_at, r.error_log
            FROM reaped r JOIN pipelines p ON p.id = r.pipeline_id"""
        .as[(String, String, String, Timestamp, String)]
    ).map(_.map { case (id, pid, owner, started, reason) =>
      ReapedRun(PipelineRunId(id), PipelineId(pid), UserId(owner), started.toInstant, reason)
    }.toVector)
  }
}
