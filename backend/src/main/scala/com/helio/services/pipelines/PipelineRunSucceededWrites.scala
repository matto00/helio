package com.helio.services.pipelines

import com.helio.domain.insights.InsightRunTrigger
import com.helio.services.alerts.AlertEvaluationService
import com.helio.api.protocols.pipelines.TruncatedReadResponse
import com.helio.api.routes.pipelines.RunStatusEvent
import com.helio.domain.model.{AssertionResult, AuthenticatedUser, BinaryRef, DataFieldType, DataSourceId, Output, PagingStopFact, OutputId, PipelineId, PipelineRootId, PipelineRunId, UserId}
import com.helio.domain.engine.{NodeKey, NodeOutcome, PipelineRowJson, RootKey, SchemaField, SchemaInferenceEngine, StepKey}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.history.{OutputSummaryReducer, PayloadHistoryConfig, PayloadOptIn}
import com.helio.infrastructure.persistence.pipelines.{BinaryRefRepository, NodeSnapshotRepository, OutputHistoryInsert, NodePayloadHistoryRepository, OutputHistoryRepository, OutputRepository, PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.slf4j.LoggerFactory
import slick.dbio.DBIO
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.CollectionConverters._
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

/** The unblocked-success materialization chain (node snapshots, history, binary refs, alert evaluation) and its
 *  terminal `succeeded` publish through [[PipelineRunTerminalWrites.publishTerminalAfter]]. Split out of
 *  `PipelineRunService` (HEL-1371). */
private[pipelines] final class PipelineRunSucceededWrites(
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    dataSourceRepo: DataSourceRepository,
    pipelineRunRepo: PipelineRunRepository,
    binaryRefRepo: BinaryRefRepository,
    alertEvaluationService: AlertEvaluationService,
    outputRepo: OutputRepository,
    nodeSnapshotRepo: NodeSnapshotRepository,
    outputHistoryRepo: OutputHistoryRepository,
    nodePayloadRepo: NodePayloadHistoryRepository,
    payloadConfig: PayloadHistoryConfig,
    support: PipelineRunSupport,
    terminal: PipelineRunTerminalWrites,
    // HEL-1739: nullable-optional; cancels the pending auto-run of the writes the run read (design.md D3).
    autoRunDebounceRepo: PipelineAutoRunDebounceRepository = null,
    // HEL-1743 D1: called AFTER the `succeeded` publish has completed, never inside the writes chain, so a render can neither
    // delay nor fail a run. The no-op default means a fixture with no insights never depends on a model client.
    insightTrigger: InsightRunTrigger = InsightRunTrigger.NoOp
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[PipelineRunService])
  private val deletedRecovery = new PipelineRunDeletedRecovery(pipelineRepo)
  import support.truncatedReadsToJson
  import terminal.{afterTerminalWin, persistAssertions, publishTerminalAfter, writeLastRun, writeTerminal}

  /** HEL-1271: the run's Output configs in ONE query (privileged read; `outputs` was already
   *  ACL-scoped by `listByPipelineInternal`), needed only by the history summary. Empty when no
   *  history repository is wired, so history-free fixtures pay nothing. */
  private def historyConfigs(outputs: Vector[Output]): Future[Map[String, JsObject]] =
    if (outputHistoryRepo == null) Future.successful(Map.empty)
    else outputRepo.findConfigsByIdsInternal(outputs.map(_.id.value))

  /** The pre-existing succeeded path (all-passing or warn-only), unchanged in
   *  behavior; the assert-fail-policy blocked path lives apart, in
   *  `PipelineRunTerminalWrites.onBlockedRun`. */
  private[pipelines] def onUnblockedRunSuccess(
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
      pipelineOwnerId:    UserId,
      // HEL-1660: the nodes the run kept frames for; an Output outside it was created mid-run (design.md D3).
      retain:             Set[NodeKey],
      // HEL-1739 (design.md D2): the pending auto-run's write generation read just before admission, if any.
      autoRunGeneration:  Option[Long] = None
  ): Future[Option[String]] = {
    def writesChain(): Future[Option[String]] = {
      val now = Instant.now()
      // HEL-1518 (design.md D3): each node's snapshot transaction starts with the run guard, so a run reaped or
      // deleted since the early open-check writes nothing for that node. Only a real run (a wired run repository)
      // has one, matching the executor's early-check fixture rule. Privileged: the guard runs inside the node write's
      // own `withSystemContext` transaction (which already bypasses RLS to write `node_snapshots`/history), and the
      // pipeline and run rows it locks may belong to an owner other than the submitting editor; locking them discloses
      // nothing and writes nothing.
      val guard: Option[DBIO[Unit]] = Option(pipelineRunRepo).map(_.runGuardAction(pipelineId, runId))
      // HEL-1541 (design.md D1): the per-Output schemas (W3) of the nodes whose write COMMITTED, applied only after the run's own
      // `succeeded` write won (below). Appended by the sequential fold, read once after it settled.
      val committedSchemas = new ConcurrentLinkedQueue[(OutputId, Vector[SchemaField])]()
      // HEL-905 (design.md Decisions 3, 4): a materialized node is one carrying >= 1 `outputs`
      // row. For each materialized node, `node_snapshots` is replaced atomically (per-node, via
      // `overwriteRows`'s existing delete-then-insert-in-one-transaction), sequenced only after the
      // whole tree walk has already completed successfully -- cross-node atomicity is explicitly
      // NOT provided (see design.md Decision 3): a mid-sequence failure leaves earlier nodes
      // updated and later ones untouched.
      val materializedWrites: Future[Unit] =
        if (nodeSnapshotRepo != null)
          outputRepo.listByPipelineInternal(pipelineId).flatMap(outputs => historyConfigs(outputs).map(outputs -> _)).flatMap { case (outputs, configsById) =>
            // HEL-913 (design.md R12, task 5.8 runtime half): keyed by NodeKey, not the old
            // `Option[String]`/`None`-means-root encoding -- a root-bound Output (`stepId = None`)
            // keys on `RootKey(output.node.rootId)`, so it only ever matches THAT root's outcome,
            // never silently matching "any root" the way a bare `None` used to under multi-root.
            // An Output somehow missing BOTH `stepId` and `rootId` (pre-V98 legacy shape) is
            // skipped rather than guessed at.
            val outputsByNodeKey: Map[NodeKey, Vector[Output]] =
              outputs.flatMap(o => OutputNodeKeys.of(o).map(k => k -> o)).groupBy(_._1).view.mapValues(_.map(_._2).toVector).toMap
            val materializedNodeKeys = outputsByNodeKey.keySet.intersect(nodeOutcomes.keySet)
            // Sequenced (not parallel) so a later node's failure never races an earlier node's
            // write -- matches design.md's "sequenced only after... completed successfully".
            materializedNodeKeys.foldLeft(Future.successful(())) { (accF, nodeKey) =>
              accF.flatMap { _ =>
                val outcome = nodeOutcomes(nodeKey)
                // The trunk terminal's rows were already converted once for the run's own response (`jsRows`); converting them again
                // for the Output on that node would hold a second full copy while both are alive.
                val nodeJsRows =
                  if (outcome.rows eq resultRows) jsRows
                  else outcome.rows.map { rowMap =>
                    JsObject(rowMap.map { case (k, v) => k -> PipelineRowJson.anyToJsValue(v) })
                  }.toVector
                val (nodeStepIdOpt, explicitRootIdOpt) = nodeKey match {
                  case StepKey(sid) => (Some(sid), None)
                  case RootKey(rid) => (None, Some(rid))
                }
                val nodeOutputs = outputsByNodeKey.getOrElse(nodeKey, Vector.empty)
                val replace: Future[Unit] =
                  if (outputHistoryRepo == null) nodeSnapshotRepo.overwriteRows(pipelineId.value, nodeStepIdOpt, nodeJsRows, explicitRootIdOpt, guard)
                  else {
                    // HEL-1271 (D9): the summary insert shares this node's replace transaction -- NOT
                    // best-effort; a failure here fails the node exactly like a snapshot-insert failure.
                    val entries = nodeOutputs.map { o =>
                      OutputHistoryInsert(
                        outputId      = o.id.value,
                        pipelineId    = pipelineId.value,
                        nodeStepId    = nodeStepIdOpt,
                        rootId        = explicitRootIdOpt,
                        runId         = Some(runId.value),
                        triggerSource = triggerSource,
                        capturedAt    = now,
                        rowCount      = nodeJsRows.size,
                        summary       = OutputSummaryReducer.summarize(nodeJsRows, o.kind, configsById.getOrElse(o.id.value, JsObject.empty))
                      )
                    }
                    // HEL-1276 (D9): when an Output on this node opted in, the payload insert joins the same
                    // transaction and only the opted-in Outputs' points link to it. With no opt-in nothing
                    // is built or measured.
                    val optedIn = nodeOutputs.filter(o => PayloadOptIn.enabled(configsById.getOrElse(o.id.value, JsObject.empty))).map(_.id.value).toSet
                    val historyAction: DBIO[Unit] =
                      if (nodePayloadRepo == null || optedIn.isEmpty) outputHistoryRepo.insertAction(entries)
                      else
                        nodePayloadRepo
                          .writeAction(pipelineId.value, nodeStepIdOpt, explicitRootIdOpt, Some(runId.value), triggerSource, now, nodeJsRows, payloadConfig)
                          .flatMap(pid => outputHistoryRepo.insertAction(entries.map(e => if (optedIn(e.outputId)) e.copy(payloadId = pid) else e)))
                    nodeSnapshotRepo.overwriteRowsWith(pipelineId.value, nodeStepIdOpt, nodeJsRows, explicitRootIdOpt, historyAction, guard)
                  }
                replace.map { _ =>
                  // HEL-905 (design.md Decision 4): per-Output shallow-union schema derivation
                  // over this node's own row set. Two Outputs on the same node get independently
                  // derived (but identical) schemas -- no sharing/caching needed at this scale.
                  // HEL-1541 (design.md D1): derived here, from this node's rows, but WRITTEN only after the run's own
                  // `succeeded` write won, so a run reaped after this node's commit never overwrites an Output schema.
                  val inferredFields = SchemaInferenceEngine.inferShallowFromJsObjects(nodeJsRows)
                  val schema = inferredFields.map(f => SchemaField(f.name, DataFieldType.asString(f.dataType), Some(f.nullable))).toVector
                  nodeOutputs.foreach(o => committedSchemas.add(o.id -> schema))
                }
              }
            }
          }
        else Future.successful(())
      // HEL-216: wire BinaryRefRepository.overwriteForNode into the one real
      // row-write call site, generically over row shape (not gated on source
      // kind) — see design.md Decision "BinaryRefRepository...wired into
      // PipelineRunExecutor.onRunSuccess". Extracted from resultRows (the
      // post-step, final row values — not the pre-step source rows) so the
      // refs match exactly what jsRows/rowsUpsert just wrote. HEL-904 (task
      // 3.4): re-keyed to `(pipelineId, trunkLastStepId)` instead of the
      // retired `dataTypeId`.
      //
      // HEL-905: still scoped to the trunk's last node only (not every
      // materialized node) -- extending binary-ref extraction to tail nodes is
      // deferred; no AC of this ticket requires it (see files-modified.md).
      // HEL-913 (design.md R10): scoped to the LOWEST-positioned root's trunk specifically --
      // the same root `TreeWalkResult.rows` (== `resultRows` here) is derived from, per R10's
      // explicit "rows, trunkOf(...).lastOption, and the binary-ref key must all be derived from
      // the same root and the same node" agreement. `trunkOfRoot` (not the ambiguous whole-
      // pipeline `trunkOf`) is what makes this hold under multi-root.
      def trunkLastStepIdFut(): Future[Option[String]] =
        if (binaryRefRepo != null)
          for {
            steps        <- pipelineStepRepo.listByPipelineInternal(pipelineId)
            rootIdOfStep <- pipelineStepRepo.rootIdsOf(pipelineId)
          } yield pipelineStepRepo.trunkOfRoot(steps, rootIdOfStep, PipelineRootId(lowestRootId)).lastOption.map(_.id.value)
        else Future.successful(None)
      def binaryRefsUpsert(): Future[Unit] =
        if (binaryRefRepo != null)
          trunkLastStepIdFut().flatMap { trunkLastStepId =>
            val explicitRootId = if (trunkLastStepId.isEmpty) Some(lowestRootId) else None
            binaryRefRepo.overwriteForNode(pipelineId.value, trunkLastStepId, extractBinaryRefs(pipelineId, trunkLastStepId, resultRows), explicitRootId)
          }
        else Future.successful(())
      // HEL-466: fire alert-rule evaluation against the rows just written.
      // Wrapped in recoverWith (matching the existing discipline at `PipelineRunExecutor
      // .executeRun`'s preExec/insertRun handling) so an evaluation
      // failure is logged inside AlertEvaluationService and never fails or
      // rolls back this run — see design.md "Per-rule isolation"/"Hook
      // placement".
      // HEL-905 (design.md Decision 2/tasks 4; evaluation-1.md CR3): evaluate per Output of every
      // materialized node, using THAT node's own row set (`nodeOutcomes`) rather than the trunk's
      // final rows -- a tail Output must be evaluated against its own frame, not the trunk's
      // terminal one. A node with NO outcome is skipped explicitly (never silently falls back to a
      // DIFFERENT node's rows -- evaluating an Output's rules against the wrong node's data is
      // worse than not evaluating them at all) and logged, since every node the walk actually
      // materializes always has an outcome; a miss here means a real bug elsewhere.
      def alertEvaluation(): Future[Unit] =
        if (alertEvaluationService != null)
          outputRepo.listByPipelineInternal(pipelineId).flatMap { outputs =>
            Future
              .sequence(outputs.map { output =>
                // HEL-913 (design.md R12): a root-bound Output (`stepId = None`) keys on its OWN
                // `RootKey(rootId)` -- never a bare `None` that would ambiguously match any root.
                val nodeKeyOpt: Option[NodeKey] = OutputNodeKeys.of(output)
                nodeKeyOpt.flatMap(nodeOutcomes.get) match {
                  case None if nodeKeyOpt.exists(retain.contains) =>
                    log.error(
                      s"AlertEvaluationService.evaluateForOutput skipped for output ${output.id.value}, " +
                        s"run ${runId.value}: no NodeOutcome for node key $nodeKeyOpt (never evaluated by the tree walk)"
                    )
                    Future.successful(())
                  case None =>
                    // HEL-1660 (design.md D3): the walk released every frame outside the pre-run `retain` set, so an Output created
                    // after this run listed its Outputs has no frame here. Expected, not a bug: it is evaluated from the next run.
                    log.warn(
                      s"AlertEvaluationService.evaluateForOutput skipped for output ${output.id.value}, " +
                        s"run ${runId.value}: the output was created after this run started and is evaluated from the next run"
                    )
                    Future.successful(())
                  case Some(nodeOutcome) =>
                    alertEvaluationService
                      .evaluateForOutput(output.id, nodeOutcome.rows, Some(runId.value))
                      .recoverWith { case ex =>
                        log.error(s"AlertEvaluationService.evaluateForOutput failed for output ${output.id.value}, run ${runId.value}", ex)
                        Future.successful(())
                      }
                }
              })
              .map(_ => ())
          }
        else Future.successful(())
      // HEL-873 (design.md Decision 2/tasks 2.2/2.3): a successful run always writes a non-null
      // value -- `[]` when nothing was truncated -- written in the SAME statement as `rowCount`/
      // `status` on both tables.
      val truncatedReadsJson = truncatedReadsToJson(primaryAvailableRowCount, truncatedReads, pagingStops)
      // HEL-1511 (design.md D4): `last_run_*` is written only when this run's terminal write won, so a run that was
      // reaped between the executor's open-check and here never overwrites the pipeline's last-run fields.
      // HEL-1579 (design.md D9): the engine's per-step counts go to BOTH tables, each in its sibling count's statement.
      val stepRowCountsJson = Some(PipelineStepRowCounts.toJson(stepCounts))
      val updateRun =
        writeTerminal(runId, "succeeded", now, rowCount = Some(resultRows.size), errorLog = None, user, ownerRun, truncatedReadsJson = Some(truncatedReadsJson), stepRowCountsJson = stepRowCountsJson)
      val updateMeta = updateRun.flatMap { won =>
        afterTerminalWin(runId, "succeeded", won) {
          writeLastRun(pipelineId, "succeeded", now, rowCount = Some(resultRows.size.toLong), user, ownerRun, truncated = Some(truncatedReads.nonEmpty), stepRowCountsJson = stepRowCountsJson)
        }
      }
      // HEL-1739 (design.md D3): a winning `succeeded` write removes the auto-run armed by the writes this run read
      // (compare-and-delete on the snapshotted generation, so a later write keeps its own). Awaited in the chain below, so
      // it completes before `succeeded` is published; a failure only logs (the auto-run then fires redundantly, as before).
      val cancelAutoRun: Future[Unit] =
        updateRun.flatMap { won =>
          afterTerminalWin(runId, "succeeded", won) {
            (autoRunDebounceRepo, autoRunGeneration) match {
              case (repo, Some(generation)) if repo != null =>
                repo.cancelIfGeneration(pipelineId, generation).map(_ => ()).recover { case NonFatal(ex) =>
                  log.warn(s"HEL-1739: cancelling the pending auto-run of pipeline ${pipelineId.value} failed after run ${runId.value}", ex)
                }
              case _ => Future.unit
            }
          }
        }
      // HEL-509 (419-B): insertRun already ran during preExec, so the parent
      // `pipeline_runs` row exists before this real-run success path runs —
      // no ordering constraint here (unlike `PipelineRunTerminalWrites.onDryRunSuccess`).
      val assertionsInsert = updateRun.flatMap(won => afterTerminalWin(runId, "succeeded", won)(persistAssertions(runId, assertionResults)))
      // HEL-462 (design D4): best-effort schema-drift baseline capture — the
      // current source schema (same derivation `PipelineService.analyze` uses)
      // becomes the new `last_source_schema` baseline. Only real, non-dry
      // successes reach this method (`onDryRunSuccess` never calls it), which
      // is exactly "a successful run" in the ticket's sense. `recoverWith`
      // ensures a resolution/write failure here never fails or blocks the run.
      // HEL-904 (task 4.1): derives the baseline from the source's own
      // `inferredSchema` (mirroring `PipelineService.analyze`'s own
      // rewiring, see task 4.3) instead of the retired
      // `dataTypeRepo.findBySourceId` -> `deriveSourceSchema` path.
      // HEL-1503 (design.md D1/D2): the source is read as the PIPELINE OWNER sees it (what the owner's analyze compares
      // against), whoever submitted; the write follows the run's persistence mode -- owner-scoped for the owner's own
      // run, privileged for an editor's admitted run (its owner-scoped write would touch 0 rows).
      def baselineUpsert(): Future[Unit] =
        dataSourceRepo.findByIdOwnedByInternal(sourceDataSourceId, pipelineOwnerId)
          .map(_.map(_.inferredSchema).getOrElse(Vector.empty))
          .flatMap { schema =>
            val json = schema.toJson.compactPrint
            if (ownerRun) pipelineRepo.updateLastSourceSchema(pipelineId, json, user)
            else pipelineRepo.updateLastSourceSchemaInternal(pipelineId, json)
          }
          .recoverWith { case ex =>
            log.warn(s"HEL-462: schema-drift baseline capture failed for pipeline ${pipelineId.value}", ex)
            Future.successful(())
          }
      // HEL-1541 (design.md D1/D3): W3 (the committed nodes' Output schemas), W4 (binary refs), W5 (alert evaluation) and W10
      // (the schema-drift baseline) run only after the run's own `succeeded` write WON, like `last_run_*`: that write is the
      // conditional `completed_at IS NULL` UPDATE, so once it won the run is terminal-succeeded and can no longer be reaped,
      // and a run that lost (reaped, or deleted) writes none of them. They take no new lock. The group starts once the node
      // fold has SETTLED (success or failure) and the terminal write has returned, so a node failure after a won write still
      // runs it, exactly as the former eager siblings did. One `afterTerminalWin` call: a lost write logs one WARN for the
      // group. All four are started together and the group settles only when every one has, so a failing part never leaves a
      // sibling in flight behind the answer (HEL-1594 D2).
      val gatedWrites: Future[Unit] =
        materializedWrites.transform(_ => Success(())).flatMap(_ => updateRun).flatMap { won =>
          afterTerminalWin(runId, "succeeded", won) {
            val schemas = Future.sequence(committedSchemas.asScala.toVector.map { case (outputId, schema) => outputRepo.updateSchemaInternal(outputId, schema) }).map(_ => ())
            val parts   = Seq(schemas, binaryRefsUpsert(), alertEvaluation(), baselineUpsert())
            Future.sequence(parts.map(_.transform(Success(_)))).flatMap(results =>
              results.collectFirst { case Failure(e) => e }.fold(Future.unit)(Future.failed)
            )
          }
        }
        val chain: Future[Option[String]] = for {
          _ <- materializedWrites
          won <- updateRun
          _ <- updateMeta
          _ <- cancelAutoRun
          _ <- assertionsInsert
          _ <- gatedWrites
          _ <- failIfLostTerminalWrite(runId, won)
        } yield None
        // HEL-1564: a failure after the run's own `succeeded` write won, with the pipeline gone, answers success.
        deletedRecovery.recover(
          pipelineId = pipelineId, runId = runId, chain = chain, won = updateRun,
          siblings = Seq(materializedWrites, updateMeta, cancelAutoRun, assertionsInsert, gatedWrites)
        )
    }
    // HEL-1366: `succeeded` is published only after the whole chain (snapshots, run status,
    // last-run metadata, ...) has completed, so a subscriber reading on the event sees this run's
    // results. A failed chain is settled first (HEL-1564: `PipelineRunDeletedRecovery` awaits the eager sibling writes
    // and `updateRun` before the failure or recovery is returned), so the event never fires with a write still in flight.
    // HEL-1518 (design.md D4): a run guard trip (the run was reaped or deleted mid-chain) publishes NOTHING -- the
    // reaper's `failed` event, or the pipeline's deletion, already ended that run's lifecycle.
    // HEL-1564: EXCEPT when the run's own `succeeded` write had already won and the pipeline was deleted after it --
    // `PipelineRunDeletedRecovery` turns that chain into a success, so `succeeded` is published and the caller gets
    // `Right` whatever the timing.
    val published = publishTerminalAfter(
      pidStr, RunStatusEvent("succeeded", rowCount = Some(resultRows.size), runId = Some(runId.value)), writesChain(),
      skipPublishOn = { case _: PipelineRunRepository.RunNoLongerOpen => true; case _ => false }
    )
    // HEL-1743 D1: a side callback on the SUCCESSFUL completion of the very future returned below, which is returned
    // unchanged. A failed chain, a skipped publish (RunNoLongerOpen) and a dry or blocked run never reach it. Whatever the
    // trigger does (including throwing, or never completing) cannot change the run's result or its event timing.
    published.foreach { _ =>
      Future.delegate(insightTrigger.afterRunSucceeded(pipelineId, runId)).failed.foreach(e =>
        log.warn(s"HEL-1743: insight render trigger failed for run ${runId.value} of pipeline ${pipelineId.value}", e)
      )
    }
    published
  }

  /** HEL-1518 (design.md D7): the run's own `succeeded` terminal write lost (`won = false`) -- the run was reaped, or
   *  deleted with its pipeline BEFORE the write (a delete after a winning write is HEL-1564's success),
   *  outside any node write's guard (e.g. after the last node, or before the Output list was
   *  read, when the cascade had already emptied it). First terminal write wins, so this execution is a late finisher:
   *  fail the chain with the run's actual state, which publishes no `succeeded` and maps to 404 / 409 in the executor.
   *  No-op when this write won, or (fixtures) no run repository is wired. */
  private def failIfLostTerminalWrite(runId: PipelineRunId, won: Boolean): Future[Unit] =
    if (won || pipelineRunRepo == null) Future.unit
    else pipelineRunRepo.runStateInternal(runId).flatMap {
      case PipelineRunRepository.RunState.Open => Future.unit
      case state                               => Future.failed(PipelineRunRepository.RunNoLongerOpen(state))
    }

  /** Extract every `binary-ref`-shaped field value from `rows` into
   *  [[BinaryRef]] records for `binaryRefRepo.overwriteForNode` (renamed from
   *  `overwriteForDataType` by HEL-904 task 3.4's re-key to `(pipelineId, nodeStepId)`)
   *  (HEL-217's intended write contract, first wired by HEL-216). Structural,
   *  not schema-driven: a value matches when it's a `Map` carrying all four
   *  required keys with the expected value types — specific enough that a
   *  false-positive match on an unrelated JSON object is very unlikely (see
   *  design.md's Risks/Trade-offs section); a false negative only means a
   *  missing secondary-index entry, non-fatal since `binary_refs` is
   *  explicitly a derived index, never the row read path. */
  private def extractBinaryRefs(pipelineId: PipelineId, nodeStepId: Option[String], rows: Seq[Map[String, Any]]): Vector[BinaryRef] = {
    val now = Instant.now()
    rows.zipWithIndex.flatMap { case (row, rowIndex) =>
      row.collect {
        case (fieldName, value: Map[String, Any] @unchecked) if isBinaryRefShape(value) =>
          BinaryRef(
            id         = UUID.randomUUID().toString,
            pipelineId = pipelineId.value,
            nodeStepId = nodeStepId,
            rowIndex   = rowIndex,
            fieldName  = fieldName,
            storageKey = value("storageKey").asInstanceOf[String],
            mimeType   = value("mimeType").asInstanceOf[String],
            filename   = value("filename").asInstanceOf[String],
            sizeBytes  = value("sizeBytes").asInstanceOf[Long],
            createdAt  = now
          )
      }
    }.toVector
  }

  private def isBinaryRefShape(m: Map[String, Any]): Boolean =
    m.get("storageKey").exists(_.isInstanceOf[String]) &&
      m.get("mimeType").exists(_.isInstanceOf[String]) &&
      m.get("filename").exists(_.isInstanceOf[String]) &&
      m.get("sizeBytes").exists(_.isInstanceOf[Long])
}
