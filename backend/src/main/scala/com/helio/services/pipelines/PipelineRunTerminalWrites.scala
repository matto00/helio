package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{RunResultResponse, TruncatedReadResponse}
import com.helio.api.routes.pipelines.{PipelineRunRegistry, RunStatusEvent}
import com.helio.domain.model.{AssertionResult, AssertionSink, AuthenticatedUser, PagingStopFact, Pipeline, PipelineId, PipelineRunId}
import com.helio.domain.engine.{SourceReadLimitException, StepExecutionException}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository}
import org.slf4j.LoggerFactory
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** The terminal persist-then-publish paths: the HEL-1366 `publishTerminalAfter` primitive and the failed,
 *  dry_run, write-back-failed and blocked terminal paths that publish through it. Split out of
 *  `PipelineRunService` (HEL-1371). */
private[pipelines] final class PipelineRunTerminalWrites(
    pipelineRepo: PipelineRepository,
    pipelineRunRepo: PipelineRunRepository,
    registry: PipelineRunRegistry,
    support: PipelineRunSupport
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[PipelineRunService])
  import support.{executionFailureError, logExecutionFailure, truncatedReadsToJson}

  private[pipelines] def publish(pipelineId: String, event: RunStatusEvent): Unit =
    if (registry != null) registry.publish(pipelineId, event)

  /** HEL-1366: publishes a run's TERMINAL event only once `writes` (the path's own durable terminal
   *  writes) has completed, so any subscriber reacting to it reads the terminal state. Publishes
   *  exactly once whether `writes` succeeds or fails (a subscriber is never left waiting), and
   *  returns `writes` unchanged. Every terminal path calls this exactly once per run. HEL-1518: `skipPublishOn`
   *  names the one failure after which nothing is published (the run guard tripping); default publishes always. */
  private[pipelines] def publishTerminalAfter[T](
      pipelineId: String, event: RunStatusEvent, writes: => Future[T], skipPublishOn: Throwable => Boolean = _ => false
  ): Future[T] =
    // `writes` is by-name and started inside `Future.unit.flatMap`, so a synchronous throw while
    // building the chain becomes a failed Future and still reaches the publish below.
    Future.unit.flatMap(_ => writes).transformWith { outcome =>
      if (!outcome.failed.toOption.exists(skipPublishOn)) publish(pipelineId, event)
      Future.fromTry(outcome)
    }

  /** HEL-1492 (design.md D4): the terminal `pipeline_runs` write for either kind of submitter. The OWNER's run keeps
   *  the user-scoped, RLS-enforced `updateRunTerminal`; an admitted EDITOR run (`ownerRun = false`) uses
   *  `updateRunTerminalInternal`, keyed by the server-generated run id. The editor path does not re-check the grant:
   *  authorization happened once, at admission (the run-row insert), and a lifecycle write must always complete or the
   *  admitted run would stay non-terminal and hold one of the OWNER's concurrency slots.
   *
   *  HEL-1511 (design.md D4): first terminal write wins. Resolves `true` when THIS call finalized the run, `false` when
   *  the run was already terminal (reaped as abandoned); a caller then skips its `last_run_*` and assertion writes. */
  private[pipelines] def writeTerminal(
      runId: PipelineRunId, status: String, at: Instant, rowCount: Option[Int], errorLog: Option[String],
      user: AuthenticatedUser, ownerRun: Boolean, truncatedReadsJson: Option[String],
      // HEL-1579 (design.md D9): only the succeeded path passes the engine's per-step counts; every other terminal
      // write leaves the default `None`, i.e. NULL = "not recorded".
      stepRowCountsJson: Option[String] = None
  ): Future[Boolean] =
    if (pipelineRunRepo == null) Future.successful(true)
    else if (ownerRun) pipelineRunRepo.updateRunTerminal(runId, status, at, rowCount, errorLog, user, truncatedReadsJson, stepRowCountsJson)
    else pipelineRunRepo.updateRunTerminalInternal(runId, status, at, rowCount, errorLog, truncatedReadsJson, stepRowCountsJson)

  /** HEL-1511 (design.md D4): the work that follows a terminal write -- run only when that write won; otherwise the
   *  run was already terminal (e.g. reaped) or not found, and the outcome is dropped with a WARN. */
  private[pipelines] def afterTerminalWin(runId: PipelineRunId, status: String, won: Boolean)(work: => Future[Unit]): Future[Unit] =
    if (won) work
    else {
      log.warn(s"Run ${runId.value}: terminal write skipped (run already terminal or not found) for its '$status' outcome; dropping the late outcome")
      Future.successful(())
    }

  /** HEL-1492 (design.md D4): the `pipelines.last_run_*` write for either kind of submitter -- see [[writeTerminal]]. */
  private[pipelines] def writeLastRun(
      pipelineId: PipelineId, status: String, at: Instant, rowCount: Option[Long],
      user: AuthenticatedUser, ownerRun: Boolean, truncated: Option[Boolean],
      stepRowCountsJson: Option[String] = None
  ): Future[Unit] =
    if (ownerRun) pipelineRepo.updateLastRun(pipelineId, status, at, rowCount, user, truncated, stepRowCountsJson)
    else pipelineRepo.updateLastRunInternal(pipelineId, status, at, rowCount, truncated, stepRowCountsJson)

  /** The `Failure(ex)` branch of `PipelineRunExecutor.executeRun`'s original inline `transformWith`
   *  (HEL-505: factored out, unchanged in behavior, so the guard-check nesting added to `executeRun`
   *  doesn't push that method's line count past the file-size budget). */
  private[pipelines] def executeRunFailure(
      pipelineId: PipelineId,
      runId: PipelineRunId,
      pidStr: String,
      isDry: Boolean,
      user: AuthenticatedUser,
      ownerRun: Boolean,
      assertionSink: AssertionSink,
      ex: Throwable
  ): Future[Either[ServiceError, RunResultResponse]] = {
    // HEL-311: this single `errMsg` fans out to three client-visible
    // surfaces — the SSE `errorLog` event, `RunStatusResponse.error`,
    // and the persisted `PipelineRunRecord.errorLog` returned by
    // run-history. Genericizing here (keeping the static prefix, logging
    // the raw cause server-side) covers all three at construction.
    logExecutionFailure(s"Pipeline execution failed for pipeline ${pipelineId.value}, run ${runId.value}", ex)
    // HEL-859 (design.md Decision 3, Decision 3a): when the failure was
    // attributed to a specific step by the in-process engine, forward its
    // curated message (id, kind, allowlisted reason); the Spark path
    // (out of scope) never produces a StepExecutionException, so it still
    // falls through to the generic constant.
    val errMsg = ex match {
      case see: StepExecutionException => see.getMessage
      case limit: SourceReadLimitException => limit.getMessage
      case _                           => "Pipeline execution failed"
    }
    def failWork(): Future[Unit] =
      // HEL-509 (419-B, design.md Decision 4): a failed dry run has no
      // `pipeline_runs` row to attach assertion results to (a dry run's
      // row is inserted only on success, see onDryRunSuccess below) — the
      // `insertAssertions` call below MUST stay nested inside this
      // existing `if (!isDry)` guard, never called unconditionally.
      if (!isDry) {
        // HEL-873 (design.md Decision 2a): a failed run records `[]`, never NULL.
        val updateRun =
          writeTerminal(runId, "failed", Instant.now(), rowCount = None, errorLog = Some(errMsg), user, ownerRun, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson))
        updateRun.flatMap { won =>
          afterTerminalWin(runId, "failed", won) {
            writeLastRun(pipelineId, "failed", Instant.now(), rowCount = None, user, ownerRun, truncated = Some(false))
              .flatMap(_ => persistAssertions(runId, assertionSink.results))
          }
        }
      } else Future.successful(())
    // HEL-1366: terminal event only after the failed status + last-run + assertions are written.
    publishTerminalAfter(pidStr, RunStatusEvent("failed", errorLog = Some(errMsg), runId = Some(runId.value)), failWork())
      .map(_ => Left(executionFailureError(ex)))
  }

  /** Best-effort persistence of assertion results — wrapped in `recoverWith`
   *  at every call site (design.md Decision 4a), mirroring the existing
   *  `insertRun`/`deleteOldRuns` (`PipelineRunExecutor`) and `insertDryRun`/
   *  `deleteOldDryRuns` (`onDryRunSuccess`, below) best-effort pattern. A run's parent
   *  `pipeline_runs` row can legitimately be absent when `insertAssertions` runs -- an editor
   *  grantee's dry run whose grant was revoked mid-run (`insertGranteeDryRun` re-authorizes and
   *  writes nothing), or a pipeline deleted mid-run -- so the FK would fail; without this guard that
   *  would turn a harmless no-op into an unhandled failed `Future`. Skips the call
   *  entirely when there is nothing to persist. */
  private[pipelines] def persistAssertions(runId: PipelineRunId, results: Vector[AssertionResult]): Future[Unit] =
    if (pipelineRunRepo != null && results.nonEmpty)
      pipelineRunRepo.insertAssertions(runId, results).recoverWith { case _ => Future.successful(()) }
    else Future.successful(())

  private[pipelines] def onDryRunSuccess(
      pipelineId:       PipelineId,
      runId:            PipelineRunId,
      startAt:          Instant,
      pidStr:           String,
      rowCount:         Int,
      user:             AuthenticatedUser,
      ownerRun:         Boolean,
      assertionResults: Vector[AssertionResult],
      // HEL-873 (evaluation-1.md CR1): persisted verbatim alongside `truncatedReads`, never
      // re-inferred from it on read -- see `truncatedReadsToJson`'s doc.
      primaryAvailableRowCount: Option[Long],
      // HEL-873 (design.md Decision 2a): a dry run inserts an already-terminal row in one
      // statement (bypassing `updateRunTerminalInternal` entirely) -- it must never persist NULL.
      truncatedReads:   Vector[TruncatedReadResponse],
      // HEL-1901: the run's early stops, persisted beside `reads`.
      pagingStops:      Vector[PagingStopFact]
  ): Future[Unit] = {
    // HEL-1366: the terminal event is published only after the dry-run record (and its assertions)
    // is durable -- `publishTerminalAfter` wraps the whole write chain below.
    def dryRunWrites(): Future[Unit] =
      if (pipelineRunRepo != null) {
        val json = truncatedReadsToJson(primaryAvailableRowCount, truncatedReads, pagingStops)
        val attribution = Some(user.id.value)
        // HEL-1492: an editor's dry-run row is inserted re-authorized in-transaction (`insertGranteeDryRun`), and its
        // retention pass is the ACL-bypassing one -- the owner-scoped `deleteOldDryRuns` would silently no-op for it.
        val insert =
          if (ownerRun) pipelineRunRepo.insertDryRun(runId, pipelineId, startAt, rowCount, user, json, attribution)
          else pipelineRunRepo.insertGranteeDryRun(runId, pipelineId, startAt, rowCount, user, json, attribution)
        insert
          .flatMap(_ => if (ownerRun) pipelineRunRepo.deleteOldDryRuns(pipelineId, user) else pipelineRunRepo.deleteOldDryRunsInternal(pipelineId))
          .recoverWith { case _ => Future.successful(()) }
          // HEL-509 (419-B, design.md Decision 5): insertAssertions must be
          // sequenced AFTER insertDryRun's own row insert completes — the FK
          // needs the parent `pipeline_runs` row to exist first. This dry run's
          // row is inserted above (unlike the real-run path, where insertRun
          // already ran during preExec).
          .flatMap(_ => persistAssertions(runId, assertionResults))
      } else Future.successful(())
    publishTerminalAfter(pidStr, RunStatusEvent("dry_run", rowCount = Some(rowCount), runId = Some(runId.value)), dryRunWrites())
  }

  /** HEL-1100 (design.md Decision 3): the SAME terminal-failure bookkeeping `executeRunFailure`
   *  (above, the `PipelineRunExecutor.executeRun` Failure branch) performs -- a write-back failure is a run failure,
   *  discovered one step later (after the engine's own Future already succeeded), so it must
   *  leave the pipeline/run rows in the identical terminal "failed" state, with the SAME
   *  assertion-persistence step (assertions were already evaluated even though the run's
   *  eventual write failed). */
  private[pipelines] def onWriteBackFailure(
      pipelineId: PipelineId,
      runId: PipelineRunId,
      pidStr: String,
      user: AuthenticatedUser,
      ownerRun: Boolean,
      assertionResults: Vector[AssertionResult],
      errMsg: String
  ): Future[Unit] = {
    log.error(s"Pipeline write-back failed for pipeline ${pipelineId.value}, run ${runId.value}: $errMsg")
    def writes(): Future[Unit] = {
      val updateRun =
        writeTerminal(runId, "failed", Instant.now(), rowCount = None, errorLog = Some(errMsg), user, ownerRun, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson))
      updateRun.flatMap { won =>
        afterTerminalWin(runId, "failed", won) {
          writeLastRun(pipelineId, "failed", Instant.now(), rowCount = None, user, ownerRun, truncated = Some(false))
            .flatMap(_ => persistAssertions(runId, assertionResults))
        }
      }
    }
    // HEL-1366: terminal event only after the failed status is durable.
    publishTerminalAfter(pidStr, RunStatusEvent("failed", errorLog = Some(errMsg), runId = Some(runId.value)), writes())
  }

  /** Blocked branch (design.md Decisions 2-4): terminal status `"failed"`
   *  with a real, structured `errorLog` (not the generic exception-path
   *  placeholder), `rowCount = None` (nothing was written, mirroring the
   *  execution-failure branch's own convention), and the FULL assertion
   *  results vector persisted unconditionally (419-B's existing behavior,
   *  unchanged). The Output's schema/row/binary-ref writes and alert
   *  evaluation are never invoked. */
  private[pipelines] def onBlockedRun(
      pipelineId:       PipelineId,
      runId:            PipelineRunId,
      pidStr:           String,
      user:             AuthenticatedUser,
      ownerRun:         Boolean,
      assertionResults: Vector[AssertionResult],
      blockingFailures: Vector[AssertionResult]
  ): Future[Option[String]] = {
    val summary = summarizeBlockingFailures(blockingFailures)
    def writes(): Future[Option[String]] = {
      val now = Instant.now()
      // HEL-873 (design.md Decision 2a): a blocked run is persisted as a failed run -- `[]`, never
      // NULL.
      writeTerminal(runId, "failed", now, rowCount = None, errorLog = Some(summary), user, ownerRun, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson))
        .flatMap { won =>
          afterTerminalWin(runId, "failed", won) {
            writeLastRun(pipelineId, "failed", now, rowCount = None, user, ownerRun, truncated = Some(false))
              .flatMap(_ => persistAssertions(runId, assertionResults))
          }
        }.map(_ => Some(summary))
    }
    // HEL-1366: terminal event only after the failed status + last-run + assertions are written.
    publishTerminalAfter(pidStr, RunStatusEvent("failed", errorLog = Some(summary), runId = Some(runId.value)), writes())
  }

  /** design.md Decision 2: joins each blocking failure's `kind`/`field`/
   *  `message` into one readable line — a real, structured summary (not the
   *  generic exception-path placeholder), used both for `errorLog` and for
   *  `RunResultResponse.blockedReason`. */
  private def summarizeBlockingFailures(failures: Vector[AssertionResult]): String = {
    val details = failures.map { f =>
      val fieldPart = f.field.map(fld => s"($fld)").getOrElse("")
      val messagePart = f.message.getOrElse("assertion failed")
      s"${f.kind}$fieldPart: $messagePart"
    }.mkString("; ")
    s"Run blocked: ${failures.size} error-severity assertion(s) failed — $details"
  }
}
