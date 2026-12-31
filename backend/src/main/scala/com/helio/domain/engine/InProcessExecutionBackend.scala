package com.helio.domain.engine

import com.helio.domain.connectors.SqlQueryGate
import com.helio.domain.model.{AssertionSink, DataSource, Pipeline, PipelineRootId, PipelineStep, PipelineStepId, SqlSource, TruncationSink, WriteBackSink}
import com.helio.domain.engine.PipelineRowJson.Row
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository

import scala.concurrent.{ExecutionContext, Future}

/** HEL-330 (design.md Decision 1); HEL-905 (design.md Decision 2) upgrades this from a flat fold
 *  to [[InProcessPipelineEngine.executeTree]] -- the tree walk, using `stepRepo`'s parent-keyed
 *  `childrenOf` to find each node's trunk continuation and tail roots. `pipeline` is accepted per
 *  the trait's signature but unused here -- the in-process engine's row-source loading dispatches
 *  entirely off each root's own `DataSource`.
 *
 *  HEL-913 (design.md R4/R9/R10, task 5.4): loads N root frames instead of one -- `roots` is
 *  ordered by `position` ascending (R3's tiebreak) by every caller (`PipelineRunService`'s
 *  `resolveAllRootDataSourcesInternal`), so `roots.head` is always the lowest-positioned root,
 *  matching R10's "primary stats come from the lowest-positioned root" rule and the parity
 *  requirement that a single-root pipeline's `primaryStats` is unchanged from before this
 *  ticket. R9: every root's source is loaded via `Future.sequence` -- a failure loading ANY
 *  root's source fails the whole run atomically, naming that root via the failed `Future`. */
final class InProcessExecutionBackend(engine: InProcessPipelineEngine, stepRepo: PipelineStepRepository) extends PipelineExecutionBackend {

  // HEL-1100 (design.md Decision 3): the only backend that actually applies an `upsertsource`
  // step's deferred write (via `PipelineRunExecutor.executeRun`'s post-run apply point).
  override def supportsWriteBack: Boolean = true

  def execute(
      pipeline: Pipeline,
      roots: Vector[(String, DataSource)],
      steps: Vector[PipelineStep],
      dataSourceRepo: DataSourceRepository,
      assertionSink: AssertionSink,
      truncationSink: TruncationSink,
      retain: Set[NodeKey],
      onNodeProgress: (NodeKey, Long) => Unit = (_, _) => (),
      writeBackSink: WriteBackSink = new WriteBackSink,
      ownerUserId: Option[String] = None
  )(implicit ec: ExecutionContext): Future[PipelineExecutionOutcome] = {
    require(roots.nonEmpty, "InProcessExecutionBackend.execute requires at least one root (design.md R1)")
    // With exactly one root (today's overwhelmingly common case, and every fixture that
    // constructs steps directly rather than via a persisted, DB-backed repository), every
    // parentless step trivially belongs to THAT root -- no `rootIdsOf` DB round-trip needed, and
    // no dependency on `stepRepo` actually being backed by a live connection (several existing
    // unit tests construct `PipelineStepRepository(null)` and steps directly). Only a genuine
    // multi-root pipeline needs the real per-step lookup.
    val rootIdOfStepF: Future[Map[PipelineStepId, PipelineRootId]] =
      if (roots.size == 1) {
        val onlyRootId = PipelineRootId(roots.head._1)
        Future.successful(steps.filter(_.parentStepId.isEmpty).map(_.id -> onlyRootId).toMap)
      } else stepRepo.rootIdsOf(pipeline.id)
    // HEL-1987 D4: the run's rows unit. Pre-read the file/dataset roots (holding nothing), take ONE group claim for every root before any root
    // starts, load the file/dataset roots first (charged deterministically), then the SQL/REST roots. Closed before the walk takes the frames
    // over, and on any root failure (a root still in flight then finds its charges refused).
    val hold = engine.newRunHold(truncationSink.claimBudget, group = true)
    // HEL-2122: a SQL root whose stored query the read-only guard refuses fails the run BEFORE any pre-read and the group claim, with the failure its
    // load produces today (`IllegalArgumentException(<message>)`), so the run never waits for the rows pool for a query that can never succeed.
    val refusedSqlRoot: Option[String] = roots.view.collect { case (_, s: SqlSource) => SqlQueryGate.refusalMessage(s.config) }.flatten.headOption
    def loadRoots(): Future[Vector[(String, Seq[Row], SourceReadStats)]] =
      if (refusedSqlRoot.isDefined) { hold.close(); Future.failed(new IllegalArgumentException(refusedSqlRoot.get)) }
      else Future.sequence(roots.map { case (rootId, ds) => engine.preRead(ds, dataSourceRepo).map(pre => (rootId, ds, pre)) }).flatMap { pres =>
        val claims = pres.map { case (_, ds, pre) => engine.rootClaim(ds, pre) }
        hold.claim(engine.groupClaim(claims)).flatMap {
          case false => Future.failed(new SourceReadLimitException(SourceReadLimits.SourceRowsBusyMessage, busy = true))
          case true =>
            def load(rootId: String, ds: DataSource, pre: Option[PreRead]) =
              engine.loadRowsWithStats(ds, dataSourceRepo, truncationSink.paging, hold, pre).map { case (rows, stats) =>
                truncationSink.observeRows(rows.size.toLong)
                (rootId, rows, stats)
              }
            val (fileRoots, remote0) = pres.partition(_._3.isDefined)
            // D4a: the remote roots take their shares LARGEST CLAIM FIRST (ties by root position): the big reads get a share that covers their in-flight
            // peak, and the small ones start when a big one finishes and shrinks. Starting the small ones first would hand the big ones what is left, too
            // little for their peak, on a pool the group fills.
            val remoteRoots = remote0.zipWithIndex.sortBy { case ((_, ds, pre), i) => (-engine.rootClaim(ds, pre), i) }.map(_._1)
            Future.sequence(fileRoots.map { case (id, ds, pre) => load(id, ds, pre) }).flatMap { files =>
              Future.sequence(remoteRoots.map { case (id, ds, pre) => load(id, ds, pre) }).map { remote =>
                val byId = (files ++ remote).map(r => r._1 -> r).toMap
                roots.map(r => byId(r._1)) // the roots' own order (lowest position first)
              }
            }
        }
      }.transform { r => if (r.isFailure) hold.close(); r }
    for {
      rootIdOfStep <- rootIdOfStepF
      loaded       <- loadRoots()
      _             = hold.close() // the walk's tally takes the frames over
      rootFrames    = loaded.map { case (rootId, rows, _) => (rootId, rows) }
      // R10: primaryStats/sourceRowCount are reported from the LOWEST-positioned root (`roots`
      // is position-ordered by the caller) -- the same tiebreak `TreeWalkResult.rows` uses, so a
      // single-root pipeline's behavior is byte-identical to before this ticket.
      (_, primaryRows, primaryStats) = loaded.head
      // HEL-1660 (design.md D1): the ONE place the run limits are applied -- every run trigger, the saved preview and backfill come
      // through here. `runRetention` keeps the trunk terminal and the frames a run holds by another route charged (design.md D3a).
      result       <- engine.executeTree(rootFrames, steps, stepRepo, rootIdOfStep, dataSourceRepo, assertionSink, truncationSink, onNodeProgress, writeBackSink, ownerUserId,
                        contextTransform = RunLimits.contextTransform, retainOnly = Some(retain), runRetention = true)
    } yield PipelineExecutionOutcome(result.rows, result.stepCounts, primaryRows.size.toLong, primaryStats, result.nodeOutcomes)
  }
}
