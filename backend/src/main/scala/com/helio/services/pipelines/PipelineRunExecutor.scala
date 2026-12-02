package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{RunResultResponse, TruncatedReadResponse}
import com.helio.api.routes.pipelines.RunStatusEvent
import com.helio.domain.model.{PagingStopFact, AssertionResult, AssertionSink, AuthenticatedUser, DataSource, DataSourceId, Pipeline, PipelineId, PipelineRunId, PipelineStep, PipelineStepKind, TruncationSink, UserId, WriteBackSink}
import com.helio.services.sources.DataSourceService
import com.helio.domain.engine.{NodeKey, NodeOutcome, PipelineExecutionBackend, PipelineRowJson, RootKey, RunLimits, SourceReadStats, StepExecutionException, StepKey}
import com.helio.domain.steps.StepConfigError
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRunGuardRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository.RunState
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.slf4j.LoggerFactory
import spray.json._
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

/** Submit-time run execution: the guard/pre-exec chain, the engine call and the dispatch of its success and
 *  failure outcomes to the terminal collaborators. Split out of `PipelineRunService` (HEL-1371). */
private[pipelines] final class PipelineRunExecutor(
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    dataSourceRepo: DataSourceRepository,
    pipelineRunRepo: PipelineRunRepository,
    pipelineRunGuardRepo: PipelineRunGuardRepository,
    guardConfig: PipelineRunGuardConfig,
    guardClock: Clock,
    backend: PipelineExecutionBackend,
    support: PipelineRunSupport,
    terminal: PipelineRunTerminalWrites,
    succeeded: PipelineRunSucceededWrites,
    liveRunTracker: LiveRunTracker,
    // HEL-1660 (design.md D3): lists the pipeline's Outputs before the walk so their node frames are retained.
    outputRepo: OutputRepository,
    // HEL-1739 (design.md D2): nullable-optional; read once per real run, just before admission.
    autoRunDebounceRepo: PipelineAutoRunDebounceRepository = null
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[PipelineRunService])
  import support.{pagingStopFacts, resolveAllRootDataSourcesInternal, truncationFields}
  import terminal.{executeRunFailure, onBlockedRun, onDryRunSuccess, onWriteBackFailure, publish}
  import succeeded.onUnblockedRunSuccess

  private[pipelines] def runPipeline(
      pipeline: Pipeline,
      pipelineId: PipelineId,
      isDry: Boolean,
      user: AuthenticatedUser,
      triggerSource: String,
      triggeredByTokenId: Option[String],
      triggeredByUserId: Option[UserId] = None
  ): Future[Either[ServiceError, RunResultResponse]] =
    // Privileged: pipeline ACL is the authoritative gate; source is part of the
    // pipeline definition. findByIdInternal is correct here.
    // HEL-913 (design.md R4/R9, task 5.4): every root's source is resolved and loaded -- a run
    // is atomic across roots (R9), never partial.
    resolveAllRootDataSourcesInternal(pipelineId).flatMap {
      case roots if roots.isEmpty =>
        // HEL-1503 (design.md D3): roots cascade with the pipeline, so a pipeline deleted mid-submit also lands here.
        // Privileged existence check (read-only, keyed by the id `submit` just authorized): gone -> 404, a genuinely
        // root-less pipeline -> the 422 below, unchanged.
        pipelineRepo.findByIdInternal(pipelineId).map {
          case None    => Left(pipelineGone(pipelineId))
          case Some(_) => Left(ServiceError.UnprocessableEntity("DataSource not found for pipeline: " + pipelineId.value))
        }
      case roots =>
        // Safe: pipeline ACL confirmed by findByIdShared. Use internal step list
        // so editor grantees (not pipeline owners) are not blocked by V35 RLS.
        // HEL-412 (design.md Decision 3, boundaries i/ii): both full runs and
        // dry runs execute the enabled-only step list — a disabled step is
        // dropped as if it were absent. HEL-758: every source kind (including
        // rest_api/sql) now reaches executeRun uniformly — the engine's own
        // loadRows dispatches per-kind, with a null-connector guard for
        // RestSource (design.md D3).
        // HEL-905 (design.md Decision 7): the FULL step list (trunk + tails, disabled steps
        // included) is passed to the engine now -- dropping a disabled mid-trunk/mid-tail step
        // from the vector would orphan its children under a tree (their parentStepId points at a
        // step no longer present). The tree-walk engine itself skips a disabled node in place.
        pipelineStepRepo
          .listByPipelineInternal(pipelineId)
          .flatMap { allSteps =>
            // HEL-1100 design.md Decision 3: the backend is a deployment choice, not a pipeline
            // property -- step CREATION is unaffected either way (PipelineService's own
            // pre-flight is the create-time gate). Rejected at SUBMIT time, before `executeRun`/
            // `backend.execute` ever runs, so a Spark-backed deployment never silently drops an
            // `upsertsource` step's write.
            if (!backend.supportsWriteBack && allSteps.exists(s => s.enabled && s.kind == PipelineStepKind.UpsertSource))
              Future.successful(Left(ServiceError.UnprocessableEntity(
                "The 'upsertsource' step requires the in-process engine"
              )))
            else executeRun(pipeline, roots, allSteps, isDry, user, triggerSource, triggeredByTokenId, triggeredByUserId)
          }
    }

  private def pipelineGone(pipelineId: PipelineId): ServiceError =
    ServiceError.NotFound("Pipeline not found: " + pipelineId.value)

  /** Pre-execute (insert run record + prune) → load source rows → run engine
   *  → publish SSE events → handle success/failure. Extracted from `submit`
   *  to flatten the nested flatMap chain. Behaviour-preserving. */
  private def executeRun(
      pipeline:           Pipeline,
      roots:              Vector[(String, DataSource)],
      steps:              Vector[PipelineStep],
      isDry:              Boolean,
      user:               AuthenticatedUser,
      triggerSource:      String,
      triggeredByTokenId: Option[String] = None,
      triggeredByUserId:  Option[UserId] = None
  ): Future[Either[ServiceError, RunResultResponse]] = {
    val pipelineId     = pipeline.id
    val runId          = PipelineRunId(UUID.randomUUID().toString)
    val startAt        = Instant.now()
    val pidStr         = pipelineId.value
    // HEL-1492 (design.md D1): the pipeline OWNER is the one persistence principal; the submitter is only an
    // attribution. `submit` admits just the owner or an editor grantee, so `!ownerRun` means an editor: its writes
    // go through the privileged, in-transaction re-authorized paths instead of the owner-scoped ones.
    val ownerRun       = pipeline.ownerId.value == user.id.value
    // HEL-1784: an auto-run is submitted as the owner but records the dataset writer that armed it.
    val submitterId    = Some(triggeredByUserId.getOrElse(user.id).value)
    // HEL-509 (419-B): caller-supplied output parameter every `assert` step's
    // evaluated results are recorded into (design.md Decision 4) — constructed
    // here, before the engine call, so a mid-pipeline failure still leaves
    // `assertionSink.results` populated with whatever was evaluated up to
    // that point.
    val assertionSink = new AssertionSink
    // HEL-861 (design D8): caller-supplied output parameter mirroring assertionSink exactly --
    // constructed here, before the engine call, and merged with the primary read's stats below.
    val truncationSink = new TruncationSink
    // HEL-1100 (design.md Decision 2): caller-supplied output parameter every `upsertsource`
    // step's evaluated write is deferred into. Constructed here (mirrors assertionSink/
    // truncationSink) so it's ready before the engine call; only read back below, in the
    // non-dry, not-blocked branch (design.md Decision 3 -- previews/dry runs evaluate but never
    // apply).
    val writeBackSink = new WriteBackSink

    // HEL-1370: `queued` is published below, once the HEL-505 guard has ADMITTED the run -- a
    // guard-rejected (429) submit publishes nothing, so no subscriber is left holding a `queued`
    // that no terminal event will ever follow.

    // HEL-505 (design.md Decision 2, C7): the pipeline-run rate limit is checked FIRST,
    // unconditionally regardless of `isDry` -- the ONLY guard check dry runs are subject to (the
    // concurrency cap below is real-runs-only). `pipelineRunGuardRepo == null` (fixtures that
    // don't pass one) skips the check entirely, mirroring every other nullable-optional
    // collaborator in `PipelineRunService`'s constructor.
    val rateLimitCheck: Future[Either[ServiceError, Unit]] =
      if (pipelineRunGuardRepo != null)
        pipelineRunGuardRepo.incrementRateIfUnderLimit(user.id, guardConfig.rateLimitPerWindow, guardConfig.rateWindowSeconds, guardClock.now()).map {
          case Right(())            => Right(())
          case Left(retryAfterSecs) => Left(ServiceError.TooManyRequests(retryAfterSecs, "Pipeline-run rate limit exceeded"))
        }
      else Future.successful(Right(()))

    rateLimitCheck.flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(()) =>
        // HEL-505 (design.md Decision 3, C1/C2/C7): `insertRunIfUnderConcurrencyCap` REPLACES the
        // plain `insertRun` call for the non-dry path -- dry runs skip admission (the rate limit above
        // covers them) but are re-verified by `checkRunAuthorizationInternal` (HEL-1503 D4) before they
        // execute. On `false`
        // (cap reached), `executeRun` returns `Left(TooManyRequests(...))` immediately, WITHOUT
        // ever calling `backend.execute` -- hence `preExec`'s short-circuiting
        // `Future[Either[ServiceError, Unit]]` shape (was `Future[Unit]` pre-HEL-505).
        // HEL-1739 (design.md D2): the pending auto-run's write generation, read as its own statement immediately before
        // admission (outside the admission transaction and `submit`). A refused admission discards it; a failed read
        // means "cancel nothing".
        val autoRunSnapshot: Future[Option[Long]] =
          if (!isDry && pipelineRunRepo != null && autoRunDebounceRepo != null)
            autoRunDebounceRepo.pendingWriteGeneration(pipelineId).recover { case NonFatal(ex) =>
              log.warn(s"HEL-1739: reading the pending auto-run generation of pipeline ${pipelineId.value} failed; this run cancels nothing", ex)
              None
            }
          else Future.successful(None)
        val preExec: Future[Either[ServiceError, Option[Long]]] =
          if (!isDry && pipelineRunRepo != null) autoRunSnapshot.flatMap { generation =>
            val admission =
              if (ownerRun)
                pipelineRunRepo.insertRunIfUnderConcurrencyCap(runId, pipelineId, startAt, user, triggerSource, triggeredByTokenId, guardConfig.maxConcurrent, submitterId)
              else
                // HEL-1492: an editor's real run counts against the pipeline OWNER's budget (owner-keyed lock + count).
                pipelineRunRepo.insertGranteeRunIfUnderOwnerCap(runId, pipelineId, startAt, user, triggerSource, triggeredByTokenId, guardConfig.maxConcurrent, submitterId)
            admission.flatMap {
              // The ONLY admitting arm. HEL-1492 retired `NotOwned`, which used to run the pipeline without recording it.
              case PipelineRunRepository.ConcurrencyCapResult.Inserted =>
                val retention =
                  if (ownerRun) pipelineRunRepo.deleteOldRuns(pipelineId, user, keepN = 10)
                  else pipelineRunRepo.deleteOldRunsInternal(pipelineId, keepN = 10)
                retention
                  .recoverWith { case _ => Future.successful(()) }
                  .map(_ => Right(generation))
              case PipelineRunRepository.ConcurrencyCapResult.CapExceeded =>
                Future.successful(Left(ServiceError.TooManyRequests(guardConfig.concurrencyRetryAfterSeconds, "Pipeline-run concurrency limit exceeded")))
              // Not the owner/editor (grant revoked since `submit`'s check): never executed.
              case PipelineRunRepository.ConcurrencyCapResult.NotAuthorized =>
                Future.successful(Left(ServiceError.Forbidden("Forbidden")))
              // HEL-1503: the pipeline was deleted mid-submit -- 404, never executed, nothing written.
              case PipelineRunRepository.ConcurrencyCapResult.PipelineGone =>
                Future.successful(Left(pipelineGone(pipelineId)))
            }
          } else if (isDry && pipelineRunRepo != null) {
            // HEL-1503 (design.md D4): a dry run writes no admission row, so re-verify owner-or-editor right before it
            // executes (the former post-execution check only skipped its row). A revoke after this point is the same
            // accepted race as the real-run window.
            pipelineRunRepo.checkRunAuthorizationInternal(pipelineId, user).map {
              case PipelineRunRepository.RunAuthorization.Authorized    => Right(None)
              case PipelineRunRepository.RunAuthorization.NotAuthorized => Left(ServiceError.Forbidden("Forbidden"))
              case PipelineRunRepository.RunAuthorization.PipelineGone  => Left(pipelineGone(pipelineId))
            }
          } else Future.successful(Right(None))

        preExec.flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(autoRunGeneration) =>
            // HEL-1511 (design.md D1): a real run is tracked from admission to its last terminal write, on every exit
            // path (`Future.delegate` turns a synchronous throw into a failed Future, so the `andThen` still deregisters).
            val tracked = !isDry && pipelineRunRepo != null
            if (tracked) liveRunTracker.register(runId)
            Future.delegate(runAdmitted(pipeline, roots, steps, isDry, user, triggerSource, pipelineId, runId, startAt, pidStr, ownerRun, assertionSink, truncationSink, writeBackSink, autoRunGeneration))
              .andThen { case _ => if (tracked) liveRunTracker.deregister(runId) }
        }
    }
  }

  /** The engine call and the dispatch of its outcome, for a run the HEL-505 guard has admitted. */
  private def runAdmitted(
      pipeline:       Pipeline,
      roots:          Vector[(String, DataSource)],
      steps:          Vector[PipelineStep],
      isDry:          Boolean,
      user:           AuthenticatedUser,
      triggerSource:  String,
      pipelineId:     PipelineId,
      runId:          PipelineRunId,
      startAt:        Instant,
      pidStr:         String,
      ownerRun:       Boolean,
      assertionSink:  AssertionSink,
      truncationSink: TruncationSink,
      writeBackSink:  WriteBackSink,
      autoRunGeneration: Option[Long]
  ): Future[Either[ServiceError, RunResultResponse]] = {
    // HEL-1370: admitted by the guard (and, for a real run, the `queued` row is committed).
    publish(pidStr, RunStatusEvent("queued", runId = Some(runId.value)))
    publish(pidStr, RunStatusEvent("running", runId = Some(runId.value)))

    // HEL-905 (design.md Decision 6): the tree walk invokes this once per node completed;
    // published as a non-terminal "node-progress" SSE event so the stream stays open across it.
    // HEL-913 R15 (now complete): `nodeKind` is the explicit wire discriminator -- "root" or
    // "step" -- so a consumer never has to already know which ids in this pipeline are roots to
    // interpret `nodeId` correctly.
    def onNodeProgress(key: NodeKey, rowCount: Long): Unit = {
      val (nodeId, nodeKind) = key match {
        case RootKey(rootId) => (rootId, "root")
        case StepKey(stepId) => (stepId, "step")
      }
      publish(pidStr, RunStatusEvent("node-progress", nodeId = Some(nodeId), nodeKind = Some(nodeKind), rowCount = Some(rowCount.toInt), runId = Some(runId.value)))
    }

    // HEL-1660 (design.md D3): the walk releases a frame as soon as nothing needs it, so the nodes the success path reads back
    // (every Output's node) are named up front. Privileged: the run is already authorized and the keys leave this method only as
    // node ids. A failed listing fails the run like any pre-walk failure, rather than running with no Outputs retained. A dry run
    // writes no snapshot and reads no Output frame, so it retains none.
    val retainF: Future[Set[NodeKey]] =
      if (isDry) Future.successful(Set.empty)
      else outputRepo.listByPipelineInternal(pipelineId).map(_.flatMap(OutputNodeKeys.of(_)).toSet[NodeKey])
    val runFuture = retainF.flatMap { retain =>
      backend
        .execute(pipeline, roots, steps, dataSourceRepo, assertionSink, truncationSink, retain, onNodeProgress, writeBackSink,
          ownerUserId = Some(pipeline.ownerId.value))
        .map { outcome =>
          if (!isDry) refuseOverPostWalkBudget(outcome.rows, outcome.nodeOutcomes, retain, steps)
          (outcome.rows, outcome.stepCounts, outcome.sourceRowCount, outcome.primaryStats, outcome.nodeOutcomes, retain)
        }
    }

    // HEL-1901: every conclusive REST read of the run sets or clears its source's paging warning, whether the run later
    // succeeds, is blocked or fails. Fire-and-log: a failed write never changes or delays the run's own outcome.
    def applyPagingObservations(): Unit = {
      val observations = truncationSink.paging.observations
      if (observations.nonEmpty)
        dataSourceRepo.applyPagingObservationsInternal(observations).failed.foreach { ex =>
          log.warn(s"HEL-1901: recording the paging warning of run ${runId.value} (pipeline $pidStr) failed; the run outcome is unchanged", ex)
        }
    }

    runFuture.andThen { case _ => applyPagingObservations() }.transformWith {
      case Failure(ex) =>
        executeRunFailure(pipelineId, runId, pidStr, isDry, user, ownerRun, assertionSink, ex)
      case Success((resultRows, stepCounts, sourceCount, primaryStats, nodeOutcomes, retain)) =>
        executeRunSuccess(
          pipeline, roots, pipelineId, runId, startAt, pidStr, isDry, user, ownerRun, triggerSource, assertionSink, truncationSink, writeBackSink,
          resultRows, stepCounts, sourceCount, primaryStats, nodeOutcomes, retain, autoRunGeneration
        )
    }
  }

  /** HEL-1660 (owner ruling 3): the walk's live-cell budget cannot see the JSON copies the success path makes, so a real run whose retained
   *  frames plus those copies pass `RunLimits.MaxPostWalkCells` (or that holds a row wider than `RunLimits.MaxRowRenderChars` as JSON) fails
   *  here, as its terminal step's error, before any write. */
  private def refuseOverPostWalkBudget(terminalRows: Seq[Map[String, Any]], nodeOutcomes: Map[NodeKey, NodeOutcome], retain: Set[NodeKey], steps: Vector[PipelineStep]): Unit = {
    def fail(message: String): Nothing = {
      val terminal = nodeOutcomes.collectFirst { case (StepKey(id), o) if o.rows eq terminalRows => id }.flatMap(id => steps.find(_.id.value == id))
      throw new StepExecutionException(terminal.fold("root")(_.id.value), terminal.fold("root")(_.kind), message, new StepConfigError(message))
    }
    val cells = RunLimits.postWalkCells(nodeOutcomes, retain, terminalRows)
    if (cells > RunLimits.MaxPostWalkCells)
      fail(s"Pipeline run memory limit reached: the finished run would hold about $cells cells (its Outputs' rows and their copies), more than ${RunLimits.MaxPostWalkCells}. Reduce the rows or columns, or keep fewer large Outputs.")
    // HEL-1679 (design.md D3): the snapshot write renders a batch of rows at a time but cannot split a row, so one row's rendered JSON is bounded too.
    val widest = RunLimits.widestRetainedRowChars(nodeOutcomes, retain, terminalRows)
    if (RunLimits.rowTooWide(widest))
      fail(s"Pipeline run memory limit reached: a finished row would be $widest characters wide as JSON, more than ${RunLimits.MaxRowRenderChars}. Shorten the text in the row, or drop its widest columns.")
  }

  /** The `Success(...)` branch of `executeRun`'s original inline `transformWith` (HEL-505:
   *  factored out alongside `executeRunFailure`, unchanged in behavior). */
  private def executeRunSuccess(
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
