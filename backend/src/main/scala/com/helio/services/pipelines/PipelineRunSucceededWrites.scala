package com.helio.services.pipelines

import com.helio.domain.insights.InsightRunTrigger
import com.helio.services.alerts.AlertEvaluationService
import com.helio.domain.model.{BinaryRef, Output, PipelineId, PipelineRunId}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.history.PayloadHistoryConfig
import com.helio.infrastructure.persistence.pipelines.{BinaryRefRepository, NodeSnapshotRepository, NodePayloadHistoryRepository, OutputHistoryRepository, OutputRepository, PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.slf4j.LoggerFactory
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** The unblocked-success materialization chain (node snapshots, history, binary refs, alert evaluation) and its
 *  terminal `succeeded` publish through [[PipelineRunTerminalWrites.publishTerminalAfter]]. Split out of
 *  `PipelineRunService` (HEL-1371). */
private[pipelines] final class PipelineRunSucceededWrites(
    private[pipelines] val pipelineRepo: PipelineRepository,
    private[pipelines] val pipelineStepRepo: PipelineStepRepository,
    private[pipelines] val dataSourceRepo: DataSourceRepository,
    private[pipelines] val pipelineRunRepo: PipelineRunRepository,
    private[pipelines] val binaryRefRepo: BinaryRefRepository,
    private[pipelines] val alertEvaluationService: AlertEvaluationService,
    private[pipelines] val outputRepo: OutputRepository,
    private[pipelines] val nodeSnapshotRepo: NodeSnapshotRepository,
    private[pipelines] val outputHistoryRepo: OutputHistoryRepository,
    private[pipelines] val nodePayloadRepo: NodePayloadHistoryRepository,
    private[pipelines] val payloadConfig: PayloadHistoryConfig,
    private[pipelines] val support: PipelineRunSupport,
    private[pipelines] val terminal: PipelineRunTerminalWrites,
    // HEL-1739: nullable-optional; cancels the pending auto-run of the writes the run read (design.md D3).
    private[pipelines] val autoRunDebounceRepo: PipelineAutoRunDebounceRepository = null,
    // HEL-1743 D1: called AFTER the `succeeded` publish has completed, never inside the writes chain, so a render can neither
    // delay nor fail a run. The no-op default means a fixture with no insights never depends on a model client.
    private[pipelines] val insightTrigger: InsightRunTrigger = InsightRunTrigger.NoOp
)(implicit private[pipelines] val ec: ExecutionContext) extends RunSucceededWritesChain {

  private[pipelines] val log = LoggerFactory.getLogger(classOf[PipelineRunService])
  private[pipelines] val deletedRecovery = new PipelineRunDeletedRecovery(pipelineRepo)
  import support.truncatedReadsToJson
  import terminal.{afterTerminalWin, persistAssertions, publishTerminalAfter, writeLastRun, writeTerminal}

  /** HEL-1271: the run's Output configs in ONE query (privileged read; `outputs` was already
   *  ACL-scoped by `listByPipelineInternal`), needed only by the history summary. Empty when no
   *  history repository is wired, so history-free fixtures pay nothing. */
  private[pipelines] def historyConfigs(outputs: Vector[Output]): Future[Map[String, JsObject]] =
    if (outputHistoryRepo == null) Future.successful(Map.empty)
    else outputRepo.findConfigsByIdsInternal(outputs.map(_.id.value))

  /** HEL-1518 (design.md D7): the run's own `succeeded` terminal write lost (`won = false`) -- the run was reaped, or
   *  deleted with its pipeline BEFORE the write (a delete after a winning write is HEL-1564's success),
   *  outside any node write's guard (e.g. after the last node, or before the Output list was
   *  read, when the cascade had already emptied it). First terminal write wins, so this execution is a late finisher:
   *  fail the chain with the run's actual state, which publishes no `succeeded` and maps to 404 / 409 in the executor.
   *  No-op when this write won, or (fixtures) no run repository is wired. */
  private[pipelines] def failIfLostTerminalWrite(runId: PipelineRunId, won: Boolean): Future[Unit] =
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
  private[pipelines] def extractBinaryRefs(pipelineId: PipelineId, nodeStepId: Option[String], rows: Seq[Map[String, Any]]): Vector[BinaryRef] = {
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
