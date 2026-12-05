package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{RunResultResponse, TruncatedReadResponse}
import com.helio.domain.model.{PagingStopFact, AssertionResult, AssertionSink, AuthenticatedUser, DataSource, DataSourceId, Pipeline, PipelineId, PipelineRunId, TruncationSink, UserId, WriteBackSink}
import com.helio.services.sources.DataSourceService
import com.helio.domain.engine.{NodeKey, NodeOutcome, PipelineRowJson, SourceReadStats}
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository.RunState
import spray.json._
import java.time.Instant
import scala.concurrent.Future
import scala.util.control.NonFatal

private[pipelines] trait RunExecutorSuccessOps { this: PipelineRunExecutor =>

  import support.{pagingStopFacts, resolveAllRootDataSourcesInternal, truncationFields}
  import terminal.{executeRunFailure, onBlockedRun, onDryRunSuccess, onWriteBackFailure, publish}
  import succeeded.onUnblockedRunSuccess

  /** The `Success(...)` branch of `executeRun`'s original inline `transformWith` (HEL-505:
   *  factored out alongside `executeRunFailure`, unchanged in behavior). */
  private[pipelines] def executeRunSuccess(
      pipeline: Pipeline,
      roots: Vector[(String, DataSource)],
      pipelineId: PipelineId,
      runId: PipelineRunId,
      startAt: Instant,
      pidStr: String,
      isDry: Boolean,
      user: AuthenticatedUser,
      ownerRun: Boolean,
      triggerSource: String,
      assertionSink: AssertionSink,
      truncationSink: TruncationSink,
      writeBackSink: WriteBackSink,
      resultRows: Seq[Map[String, Any]],
      stepCounts: Map[String, Long],
      sourceCount: Long,
      primaryStats: SourceReadStats,
      nodeOutcomes: Map[NodeKey, NodeOutcome],
      retain: Set[NodeKey],
      autoRunGeneration: Option[Long]
  ): Future[Either[ServiceError, RunResultResponse]] = {
        val jsRows = resultRows.map { rowMap =>
          JsObject(rowMap.map { case (k, v) => k -> PipelineRowJson.anyToJsValue(v) })
        }.toVector
        // HEL-369: `runId` was already generated above for insertRun/insertDryRun;
        // surfacing it here is what lets HookTriggerService return it to the
        // external caller (design.md Decision 5).
        // HEL-570: `followUp` also carries the fail-policy's block decision
        // (`None` = not blocked, `Some(summary)` = blocked — design.md
        // Decision 8) so `RunResultResponse.blocked`/`blockedReason` can be
        // populated without a second computation of the summary. A dry run
        // is never blocked (design.md Decision 5), hence the `.map(_ => None)`.
        // HEL-905 (design.md Decision 5): a dry run persists nothing -- it never reaches
        // onUnblockedRunSuccess's per-node writes, only its own (unchanged) history/SSE bookkeeping.
        // HEL-873 (design.md task 2.4): computed BEFORE the success branch (moved up from below)
        // so the persisted write paths -- `onDryRunSuccess`/`onRunSuccess` -- have `truncatedReads`
        // in scope. R10: the lowest-positioned root's stats (`roots.head`, position-ordered by
        // the caller) -- same tiebreak as `TreeWalkResult.rows`/`primaryStats` above.
        val (truncated, availableRowCount, notice, truncatedReads) =
          truncationFields(roots.head._2.name, sourceCount, primaryStats, truncationSink)
        val pagingStops = pagingStopFacts(roots.head._2.id, truncationSink)
        val followUp: Future[Either[ServiceError, Option[String]]] =
          if (isDry) onDryRunSuccess(pipelineId, runId, startAt, pidStr, resultRows.size, user, ownerRun, assertionSink.results, availableRowCount, truncatedReads, pagingStops).map(_ => Right(None))
          else
            onRunSuccess(
              roots.head._2.id, roots.head._1, pipelineId, runId, pidStr, resultRows, jsRows, stepCounts, nodeOutcomes, user, ownerRun, triggerSource,
              assertionSink.results, availableRowCount, truncatedReads, pagingStops, writeBackSink, pipeline.ownerId, retain, autoRunGeneration
            )
        followUp.map {
          case Left(err) => Left(err)
          case Right(blockedSummary) =>
            // HEL-1696: the writes above received every row; only the response body is cut to a preview.
            val (previewRows, totalRows, rowsTruncated) = RunResultResponse.preview(jsRows)
            val response = RunResultResponse(
              previewRows, totalRows, stepCounts, sourceCount, runId = Some(runId.value),
              blocked = blockedSummary.isDefined, blockedReason = blockedSummary,
              sourceTruncated = truncated, sourceAvailableRowCount = availableRowCount,
              truncationNotice = notice, truncatedReads = truncatedReads, rowsTruncated = rowsTruncated
            )
            Right(response)
        }
  }

  /** HEL-570 (design.md Decisions 1-4, 8): computes `blockingFailures` first
   *  and branches into two paths before any write. When at least one
   *  `error`-severity assertion failed, the run is BLOCKED: only the terminal
   *  status/history writes run (`updateMeta`/`updateRun`/`assertionsInsert`),
   *  and `binaryRefsUpsert`/`alertEvaluation` are skipped entirely so the
   *  prior node snapshot is untouched. Otherwise the existing succeeded path
   *  runs completely unchanged. Returns `None` when not blocked, `Some(summary)`
   *  when blocked — the same summary used for `errorLog`, surfaced to
   *  `executeRun` so `RunResultResponse` can report `blocked`/`blockedReason`
   *  without recomputing it (Decision 8). */
  private def onRunSuccess(
      sourceDataSourceId: DataSourceId,
      lowestRootId:       String,
      pipelineId:         PipelineId,
      runId:              PipelineRunId,
      pidStr:             String,
      resultRows:         Seq[Map[String, Any]],
      jsRows:             Vector[JsObject],
      stepCounts:         Map[String, Long],
      nodeOutcomes:       Map[NodeKey, NodeOutcome],
      user:               AuthenticatedUser,
      ownerRun:           Boolean,
      triggerSource:      String,
      assertionResults:   Vector[AssertionResult],
      primaryAvailableRowCount: Option[Long],
      truncatedReads:     Vector[TruncatedReadResponse],
      pagingStops:        Vector[PagingStopFact],
      // HEL-1100 (design.md Decision 3): the deferred write-back sink populated by the just-
      // completed engine run, and the pipeline OWNER's id (D5: writes always run AS the owner,
      // never the triggering caller -- a grantee-triggered or scheduler-fired run still writes
      // under the owner's identity/RLS context).
      writeBackSink:      WriteBackSink,
      pipelineOwnerId:    UserId,
      retain:             Set[NodeKey],
      autoRunGeneration:  Option[Long]
  ): Future[Either[ServiceError, Option[String]]] = {
    val blockingFailures = assertionResults.filter(r => r.severity == "error" && !r.passed)
    if (blockingFailures.nonEmpty)
      // HEL-1100 (design.md Decision 3): blocked first -- a blocked run never applies its
      // pending writes at all, matching the pre-existing "no snapshot write on block" contract.
      onBlockedRun(pipelineId, runId, pidStr, user, ownerRun, assertionResults, blockingFailures).map(Right(_))
    else runState(runId).flatMap {
      // HEL-1511 (design.md D4): the run was reaped as abandoned while this instance stalled. Its late outcome is dropped
      // whole -- no write-back, snapshot, history, alert, assertion or last-run write -- so it cannot overwrite newer data.
      case RunState.Open => unblockedChain(sourceDataSourceId, lowestRootId, pipelineId, runId, pidStr, resultRows, jsRows, stepCounts, nodeOutcomes, user, ownerRun, triggerSource, assertionResults, primaryAvailableRowCount, truncatedReads, pagingStops, writeBackSink, pipelineOwnerId, retain, autoRunGeneration)
        // HEL-1518 (design.md D3/D4): a guard trip inside a node's snapshot transaction means the run was finalized
        // or deleted after the early check; it maps exactly like the early check does.
        .recoverWith { case PipelineRunRepository.RunNoLongerOpen(state) => lateFinisher(pipelineId, runId, state) }
      case state => lateFinisher(pipelineId, runId, state)
    }
  }

  /** HEL-1518 (design.md D2/D4): the answer for a run that is no longer open. A reaped (terminal) run answers 409; a
   *  missing one answers 404 when its pipeline is gone too (the cascade removed the run row) and 409 otherwise (the
   *  row was pruned). Publishes nothing. */
  private def lateFinisher(pipelineId: PipelineId, runId: PipelineRunId, state: RunState): Future[Either[ServiceError, Option[String]]] = state match {
    case RunState.Missing =>
      // Privileged existence check (read-only), keyed by the id `submit` already authorized -- the same pattern as
      // the submit-time `pipelineGone` check; the user pool may not see a pipeline the run's submitter only edits.
      pipelineRepo.findByIdInternal(pipelineId).map {
        case None =>
          log.warn(s"Run ${runId.value}: pipeline ${pipelineId.value} was deleted while its run executed; discarding its outcome")
          Left(pipelineGone(pipelineId))
        case Some(_) =>
          log.warn(s"Run ${runId.value} of pipeline ${pipelineId.value} finished after its run record was removed; discarding its outcome")
          Left(ServiceError.Conflict("Run record no longer exists; its outcome was discarded"))
      }
    case _ =>
      log.warn(s"Run ${runId.value} of pipeline ${pipelineId.value} finished after it was reaped as abandoned; discarding its outcome")
      Future.successful(Left(ServiceError.Conflict("Run was already finalized as abandoned before it finished")))
  }

  /** HEL-1511: whether the run is still non-terminal; trivially open when no run repository is wired (fixtures). */
  private def runState(runId: PipelineRunId): Future[RunState] =
    // Privileged read (`runStateInternal`): the run id is server-generated, inserted by this executor, and an
    // editor-admitted run belongs to the pipeline OWNER, so it is invisible to the editor's own RLS context. Bypassing
    // RLS is correct: the lookup discloses nothing to the caller beyond the open/terminal/missing outcome.
    if (pipelineRunRepo == null) Future.successful(RunState.Open) else pipelineRunRepo.runStateInternal(runId)

  /** The unblocked-success chain: apply the deferred write-backs, then materialize and finalize. */
  private def unblockedChain(
      sourceDataSourceId: DataSourceId,
      lowestRootId:       String,
      pipelineId:         PipelineId,
      runId:              PipelineRunId,
      pidStr:             String,
      resultRows:         Seq[Map[String, Any]],
      jsRows:             Vector[JsObject],
      stepCounts:         Map[String, Long],
      nodeOutcomes:       Map[NodeKey, NodeOutcome],
      user:               AuthenticatedUser,
      ownerRun:           Boolean,
      triggerSource:      String,
      assertionResults:   Vector[AssertionResult],
      primaryAvailableRowCount: Option[Long],
      truncatedReads:     Vector[TruncatedReadResponse],
      pagingStops:        Vector[PagingStopFact],
      writeBackSink:      WriteBackSink,
      pipelineOwnerId:    UserId,
      retain:             Set[NodeKey],
      autoRunGeneration:  Option[Long]
  ): Future[Either[ServiceError, Option[String]]] = {
    Future.unit.flatMap(_ => applyPendingWriteBacks(writeBackSink, pipelineOwnerId, user, runId)).recoverWith {
      // HEL-1541 (design.md D5): the write-back's run-open guard tripped -- the run was reaped or deleted after the early
      // check and nothing was written. A late finish, not a write-back failure: no `failed` terminal write, no event;
      // `onRunSuccess` maps it to `lateFinisher` (409 / 404).
      case e: PipelineRunRepository.RunNoLongerOpen => Future.failed(e)
      // HEL-1370: a failed (non-IllegalStateException) write-back Future is a run failure too:
      // record it and publish the one terminal `failed`, then re-fail with the original exception
      // (even if that bookkeeping fails) so every `submit` caller sees the outcome it always did.
      case NonFatal(ex) =>
        log.error(s"Pipeline write-back threw for pipeline ${pipelineId.value}, run ${runId.value}", ex)
        onWriteBackFailure(pipelineId, runId, pidStr, user, ownerRun, assertionResults, "Step (upsertsource): write-back failed")
          .transformWith(_ => Future.failed(ex))
    }.flatMap {
      case Left(reason) =>
        val errMsg = s"Step (upsertsource): $reason"
        onWriteBackFailure(pipelineId, runId, pidStr, user, ownerRun, assertionResults, errMsg).map(_ => Left(ServiceError.UnprocessableEntity(errMsg)))
      case Right(()) =>
        onUnblockedRunSuccess(sourceDataSourceId, lowestRootId, pipelineId, runId, pidStr, resultRows, jsRows, stepCounts, nodeOutcomes, user, ownerRun, triggerSource, assertionResults, primaryAvailableRowCount, truncatedReads, pagingStops, pipelineOwnerId, retain, autoRunGeneration).map(Right(_))
    }
  }

  /** HEL-1100 (design.md Decision 3): applies every `upsertsource` step's deferred write, as the
   *  pipeline OWNER (D5) -- never the triggering `user`, so a grantee-triggered or
   *  scheduler-fired run still writes under the owner's identity/RLS context. A no-op
   *  (`Right(())`) when nothing was deferred (every pipeline without an `upsertsource` step). */
  private def applyPendingWriteBacks(
      writeBackSink:   WriteBackSink,
      pipelineOwnerId: UserId,
      triggeringUser:  AuthenticatedUser,
      runId:           PipelineRunId
  ): Future[Either[String, Unit]] = {
    val writes = writeBackSink.writes
    if (writes.isEmpty) Future.successful(Right(()))
    else {
      val ownerUser = AuthenticatedUser(pipelineOwnerId, triggeringUser.source, triggeringUser.tokenId)
      // HEL-1541 (design.md D4): `None` when no run repository is wired (fixtures), matching the early-check rule.
      val guard = Option(pipelineRunRepo).map(_.runOpenGuardAction(runId))
      dataSourceRepo.applyWriteBacks(ownerUser, writes, pipelineStepRepo, DataSourceService.DatasetMaxRows, guard)
    }
  }
}
