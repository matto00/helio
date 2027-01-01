package com.helio.domain.engine

import com.helio.domain.ai.AiStepClient
import com.helio.domain.connectors.{BigQueryConnectorDriver, GcsConnectorDriver, RestApiConnectorDriver, RowsHold, S3ConnectorDriver, SnowflakeConnectorDriver, TwitchConnectorDriver, WeightedReadPool}
import com.helio.domain.model.{PagingSink, AssertionSink, DataSource, PipelineExecutionContext, PipelineStep, TruncatedRead, TruncationSink, WriteBackSink}
import com.helio.domain.steps.{JoinStep, LimitLabel, LookupStep, SecondaryInput, StepConfigError, UnionStep}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.FileSystem
import com.helio.services.sources.ContentSourceSupport
import PipelineRowJson.Row

import java.net.InetAddress
import java.util.concurrent.ExecutionException
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try
import scala.util.control.NonFatal
import scala.collection.mutable

object InProcessPipelineEngine {

  /** HEL-911 (design.md Engine contract item 6): the `stepId` a `lane`-kind
   *  `secondaryInput` on `step` names, if any. `None` for every other step kind and for
   *  a `join`/`union`/`lookup` whose secondary input is `source`-kind. Centralizes the
   *  per-op match so both the write-time check (`PipelineService`, via
   *  `PipelineStepConfigCodec.secondaryLaneStepId`), this engine's run-time walk, and
   *  `RuntimeGraphPath` (HEL-914) read the identical mapping. On the companion object (pure,
   *  no instance state) so `RuntimeGraphPath` — which has no engine instance to call through —
   *  can call it too. */
  def laneDependencyOf(step: PipelineStep): Option[String] = step match {
    case j: JoinStep   => j.config.secondaryInput match { case SecondaryInput.Lane(id) => Some(id); case _ => None }
    case u: UnionStep  => u.config.secondaryInput match { case SecondaryInput.Lane(id) => Some(id); case _ => None }
    case l: LookupStep => l.config.secondaryInput match { case SecondaryInput.Lane(id) => Some(id); case _ => None }
    case _             => None
  }

  /** HEL-1630 (owner ruling C6), HEL-1660 (owner ruling 3): the step error a node gets when holding its output on top of the frames
   *  still retained would pass the live-cell budget of a draft preview (`label` = draft) or of a run. */
  def MemoryLimitMessage(budget: Long, label: LimitLabel = LimitLabel.Draft): String =
    s"${label.sentence} memory limit reached: this step's output, with the frames still needed downstream, would hold more than $budget cells at once. Reduce the rows or columns, or end the branch earlier."

  /** HEL-1660 (design.md D7): a failure that is a boxed FATAL error (Scala 2.13 boxes an `Error` a step returns inside `Future.failed`
   *  into an `ExecutionException`), other than a StackOverflowError, which stays a step error. */
  private[engine] def isBoxedFatal(ex: Throwable): Boolean = ex match {
    case e: ExecutionException =>
      val cause = e.getCause
      cause != null && !NonFatal(cause) && !cause.isInstanceOf[StackOverflowError]
    case _ => false
  }

  /** The StackOverflowError a step returned boxed, so a step error's cause is the overflow itself on either path. */
  private[engine] def unboxStackOverflow(ex: Throwable): Throwable = ex match {
    case e: ExecutionException if e.getCause.isInstanceOf[StackOverflowError] => e.getCause
    case other                                                                  => other
  }

  /** HEL-1630: the ids of every step that depends on one of `seeds` -- through the parent chain (a child) or a lane input
   *  (a rejoin) -- transitively, excluding the seeds themselves. The ONE closure the draft-preview planner and
   *  `executeTree`'s `onNodeError` pruning share, so a step marked unavailable before the walk and a step pruned during it
   *  are the same set by construction. */
  def dependentsClosure(steps: Seq[PipelineStep], seeds: Set[String]): Set[String] = {
    val dependentsOf: Map[String, Vector[String]] = steps.toVector
      .flatMap { s =>
        s.parentStepId.map(p => p.value -> s.id.value).toVector ++ laneDependencyOf(s).map(_ -> s.id.value).toVector
      }
      .groupMap(_._1)(_._2)
    val reached = mutable.LinkedHashSet.empty[String]
    val pending = mutable.Queue.from(seeds)
    while (pending.nonEmpty)
      dependentsOf.getOrElse(pending.dequeue(), Vector.empty).foreach(d => if (!seeds.contains(d) && reached.add(d)) pending.enqueue(d))
    reached.toSet
  }
}

/** In-process pipeline executor.
 *
 *  Cycle 3 reduces this to a thin orchestration shell — `applyStep` becomes
 *  `step.evaluate(rows, ctx)` and per-kind logic lives in
 *  [[com.helio.domain.steps]] modules. The engine's remaining responsibility
 *  is row-source loading (static / csv / rest_api / sql / text / pdf / image)
 *  and assembling the [[PipelineExecutionContext]] every step receives.
 *
 *  `connector` (design.md D3, HEL-758) is a nullable-default `RestApiConnectorDriver`
 *  — mirrors this file's own `binaryRefRepo`/`alertEvaluationService`
 *  `= null` convention elsewhere in the codebase. `RestApiConnectorDriver` requires
 *  an implicit `ActorSystem` to construct, so it's threaded in rather than
 *  constructed here; `SqlConnectorDriver` is a stateless `object` and needs no DI.
 *  A `null` connector attempting a `RestSource` load fails fast with a clear
 *  `IllegalArgumentException` rather than a confusing `NullPointerException`.
 *
 *  `urlFetch` (HEL-862, generalised HEL-881 design.md Decision 2) is the single
 *  injectable seam for re-fetching ANY URL-backed source (`csv`, `text`, `pdf`,
 *  `image`) on a scheduled/manual/preview run — one entry point all four
 *  URL-backed kinds go through, rather than a per-kind copy (HEL-599's drift
 *  lesson). Takes the source's `kind` string alongside the `url` so the single
 *  implementation can apply that kind's own policy (size limit; https-only +
 *  non-CSV-body gate for `csv` only, per design.md Decision 3) without the
 *  engine itself needing to know what that policy is. Defaults to a function
 *  that always returns `Left("not configured")` so tests that omit it keep
 *  compiling and fail loudly (not silently) if they exercise a URL-backed run
 *  without wiring the seam. `PipelineRunService` supplies the real
 *  implementation — a thin closure that dispatches by kind to `CsvUrlFetch.fetch`
 *  (csv) or `ContentSourceSupport.fetchUrlWithLimit` (text/pdf/image), closing
 *  over its `ActorSystem` LAZILY (never dereferenced at construction), because
 *  `InProcessPipelineEngine` is built as an eagerly-initialised field and
 *  `system` is `null` in every fixture that omits it. */
class InProcessPipelineEngine(
    private[engine] val fileSystem: FileSystem,
    private[engine] val connector:  RestApiConnectorDriver = null,
    private[engine] val urlFetch: (String, String) => Future[Either[String, Array[Byte]]] =
      (_: String, _: String) => Future.successful(Left("URL-backed source fetch is not configured")),
    // HEL-952 design.md Decision 4a/task 2a.1a: threaded to `SqlConnectorDriver.fetch` for
    // SqlSource runs — real DNS/denylist in production; an engine-level spec admits its known
    // test host without weakening the guard for any other host.
    private[engine] val sqlResolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    private[engine] val sqlIsBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    // HEL-1106 (design.md D2): nullable-default convention mirrors urlFetch/sqlResolveHost
    // above -- the real AiStepClient PipelineRunService threads through, defaulting to
    // AiStepClient.Unavailable so every existing test fixture that omits it keeps compiling.
    aiStepClient: AiStepClient = AiStepClient.Unavailable,
    // HEL-1987: the rows pool this engine's units claim from; `null` is the instance's shared pool. A spec injects its own (the route specs hold it full).
    private[engine] val rowsPoolOverride: WeightedReadPool = null,
    // HEL-527: the BigQuery driver, null-by-default like `connector` (the draft-preview engine stays without it, as with REST): a
    // BigQuery root then fails fast with a named message instead of silently reading nothing.
    private[engine] val bigQuery: BigQueryConnectorDriver = null,
    // HEL-564: the Cloud Storage driver a run over a `gcs` root reads through; null fails that root fast with a named message.
    private[engine] val gcs: GcsConnectorDriver = null,
    // HEL-568: the S3 driver a run over an `s3` root reads through; null fails that root fast with a named message.
    private[engine] val s3: S3ConnectorDriver = null,
    // HEL-2257: the Twitch driver a run over a `twitch` root reads through; null fails that root fast with a named message.
    private[engine] val twitch: TwitchConnectorDriver = null,
    // HEL-542: the Snowflake driver a run over a `snowflake` root reads through; null fails that root fast with a named message.
    private[engine] val snowflake: SnowflakeConnectorDriver = null
)(implicit private[engine] val ec: ExecutionContext) extends EngineTreeWalkOps with EngineSourceLoadOps with EngineFileParseOps with EnginePreReadOps {

  /** Row bound for a real `rest_api`/`sql` run (design.md D2) — distinct from
   *  `previewStep`'s pre-existing 10-row preview cap (unchanged; preview
   *  truncates via `.take(10)` after `loadRows`/`executeWithStepCounts`, so
   *  this doesn't need a smaller preview-specific bound). Neither connector's
   *  `fetch` streams, so this bounds how much a single run materializes in
   *  memory — larger than `DataSourceService.staticMaxRows` (500) /
   *  `SqlConnectorDriver.inferSchema`'s 100-row sample because a real run is the
   *  one place a REST/SQL pipeline actually produces its panel-bindable
   *  data. */
  private[engine] def withRowCap[A](ds: DataSource)(f: Int => Future[A]): Future[A] =
    SourceReadLimits.readLimits(ds).fold(err => Future.failed(new SourceReadLimitException(err)), f)

  def execute(
      rows: Seq[Row],
      steps: Seq[PipelineStep],
      dataSourceRepo: DataSourceRepository
  ): Future[Seq[Row]] =
    executeWithStepCounts(rows, steps, dataSourceRepo).map(_._1)

  /** Run the pipeline, returning both the final rows and the per-step output
   *  row counts (keyed by step id).
   *
   *  `assertionSink` (HEL-509 / 419-B, design.md Decision 4) is an optional
   *  caller-supplied output parameter every `assert` step's evaluated
   *  [[AssertionResult]]s are recorded into. Defaults to a fresh, discarded
   *  sink so existing callers (`previewStep`, `execute`) are unaffected —
   *  assert steps still evaluate their rules during a preview, the same
   *  computation as before, just unread.
   *
   *  HEL-905 (design.md Decision 9): **test-only as of P1.2.** No production code path calls
   *  this method (or [[execute]], which delegates to it) any longer -- `InProcessExecutionBackend`
   *  (the only production caller of the engine) calls [[executeTree]] exclusively. This flat fold
   *  is deliberately KEPT UNCHANGED and unremoved so it can serve as the tree walk's own parity
   *  oracle (`InProcessPipelineEngineTreeWalkSpec`'s "AC1" cases assert `executeTree` on a
   *  tail-free pipeline is byte-identical to this method's output). Do not delete this as
   *  apparent dead code -- doing so silently destroys the parity proof it backs. If it is ever
   *  genuinely retired, the parity tests must be ported to frozen on-disk fixtures first (see
   *  tasks.md section 1's original red-first-fixture design, superseded by this live comparison
   *  for cycle 1/2 but still the documented fallback). */
  def executeWithStepCounts(
      rows: Seq[Row],
      steps: Seq[PipelineStep],
      dataSourceRepo: DataSourceRepository,
      assertionSink: AssertionSink = new AssertionSink,
      truncationSink: TruncationSink = new TruncationSink
  ): Future[(Seq[Row], Map[String, Long])] = {
    val ctx = makeContext(dataSourceRepo, assertionSink, truncationSink)
    val initial: Future[(Seq[Row], Map[String, Long])] =
      Future.successful((rows, Map.empty[String, Long]))
    steps.foldLeft(initial) { (acc, step) =>
      acc.flatMap { case (currentRows, counts) =>
        evalOneStep(currentRows, step, ctx).map { nextRows =>
          (nextRows, counts.updated(step.id.value, nextRows.size.toLong))
        }
      }
    }
  }

  /** HEL-905 (design.md Decision 9): the exact per-step evaluation body the pre-tree-walk
   *  `executeWithStepCounts` foldLeft used inline -- extracted verbatim (no behavior change) so
   *  both the flat fold above and the tree walk below (`executeTree`'s trunk/tail evaluation)
   *  share the identical config-validate-then-evaluate-then-attribute shape. This is what makes
   *  the tail-free tree walk byte-identical to today's engine (AC1's parity requirement). */
  /** `pathOf` (HEL-913, design.md R5/R11 tasks 6.1/6.3) computes the failing step's runtime
   *  graph path for [[StepExecutionException]]'s message, evaluated lazily (only on the failure
   *  branch, never on the success path) so it costs nothing when nothing fails. Defaulted to
   *  always returning `""` (omitted from the message) -- the flat, test-only
   *  `executeWithStepCounts` oracle has no root/graph context to build a real one from, and
   *  every pre-existing direct `evalOneStep` caller is unaffected. `executeTree` supplies the
   *  real builder. */
  private[engine] def evalOneStep(currentRows: Seq[Row], step: PipelineStep, ctx: PipelineExecutionContext, pathOf: PipelineStep => String = _ => ""): Future[Seq[Row]] = {
    // HEL-859 (design.md Decision 1): many step `evaluate` implementations
    // (e.g. `Future.successful(StringOpsStep.apply(rows, config))`)
    // evaluate eagerly — a config-validation throw happens BEFORE any
    // `Future` is returned, synchronously, which would otherwise bypass
    // `.recoverWith` below entirely (the chain is never attached).
    // Catching here guarantees every step failure — sync or async — is
    // observed and attributed.
    val stepResult: Future[Seq[Row]] =
      try {
        // HEL-814 D3: "legitimate to save" is not "legitimate to run".
        // A draft whose required configuration is still empty is savable
        // (D2 deliberately accepts it — that is the editor's
        // add-then-configure flow, running in production today), but it
        // must not silently produce degraded output: a `compute` with an
        // empty `column` writes a field named "" into the output row schema.
        // The predicate is the step kind's own `requiredConfigProblems`,
        // evaluated against the RAW config text — the same method, over
        // the same representation, that the analyze surface evaluates, so
        // the two cannot disagree. Thrown as an IllegalArgumentException
        // so HEL-859's `StepExecutionException.from` allowlist surfaces
        // the reason verbatim, attributed to this step's id and kind.
        requiredConfigProblems(step) match {
          case problems if problems.nonEmpty =>
            Future.failed(new StepConfigError(problems.mkString("; ")))
          case _ => step.evaluate(currentRows, ctx)
        }
      } catch {
        // HEL-1660 (design.md D7, owner rulings 7-8): only a NonFatal failure and a StackOverflowError (a user regex over long
        // text) become a step error. An OutOfMemoryError or any other fatal error is NOT caught here: the production JVM exits on
        // OOM (`-XX:+ExitOnOutOfMemoryError`), and a damaged instance must not carry on reporting it as an ordinary step failure. The
        // overflow is converted here, from the raw error, because `Future.failed` would otherwise box it in an ExecutionException.
        case so: StackOverflowError => Future.failed(StepExecutionException.from(step.id.value, step.kind, so, pathOf(step)))
        case NonFatal(ex)           => Future.failed(ex)
      }
    stepResult.recoverWith {
      // A step that RETURNS `Future.failed(error)` has the Error boxed by Scala 2.13 into an ExecutionException. A boxed
      // fatal error (anything but a StackOverflowError) passes through unconverted so the walk fails on the generic failure path.
      case ex if InProcessPipelineEngine.isBoxedFatal(ex) => Future.failed(ex)
      case ex =>
        // HEL-859 (design.md Decision 1): attribute the failure to this
        // step, here in the fold, so every step kind is covered uniformly
        // rather than each step self-describing its own failures.
        // HEL-913 (design.md R11, task 6.3): the single throw site the lane path is composed at.
        Future.failed(StepExecutionException.from(step.id.value, step.kind, InProcessPipelineEngine.unboxStackOverflow(ex), pathOf(step)))
    }
  }

  /** Build the execution context handed to every step. `loadSource` closes over
   *  [[loadRowsWithStats]] so each step can re-enter the same source-loading dispatch without
   *  needing the engine reference itself; a truncated secondary-source read (design D8 — `join`,
   *  `union`, `lookup` all re-enter through this one choke point) is appended to `truncationSink`
   *  so the run never asserts completeness it cannot support. */
  /** HEL-1987 D4: the secondary-source loader of one node, with that node's own rows unit (`hold`): claimed by the load, held until the walk closes it
   *  after the consuming step's future completes. */
  private[engine] def secondaryLoader(dataSourceRepo: DataSourceRepository, truncationSink: TruncationSink, pagingSink: PagingSink)(hold: RowsHold): DataSource => Future[Seq[Row]] =
    (ds: DataSource) =>
      loadRowsWithStats(ds, dataSourceRepo, pagingSink, hold).map { case (rows, stats) =>
        truncationSink.observeRows(rows.size.toLong)
        if (stats.partial)
          truncationSink.record(TruncatedRead(ds.name, rows.size.toLong, stats.availableRowCount, stats.pagesFetched, stats.rowCap, stats.objectsRead,
            stats.olderRowsDropped, stats.moreRowsWaiting))
        rows
      }

  private[engine] def makeContext(
      dataSourceRepo: DataSourceRepository,
      assertionSink: AssertionSink,
      truncationSink: TruncationSink,
      resolveLane: String => Option[Seq[Row]] = (_: String) => None,
      writeBackSink: WriteBackSink = new WriteBackSink,
      ownerUserId: Option[String] = None,
      pagingSink: PagingSink = PagingSink.discard
  ): PipelineExecutionContext =
    PipelineExecutionContext(
      dataSourceRepo = dataSourceRepo,
      // A standalone unit per load (null hold); the tree walk replaces this per node with the node's own hold (see `evalNode`).
      loadSource = secondaryLoader(dataSourceRepo, truncationSink, pagingSink)(null),
      assertionSink = assertionSink,
      resolveLane = resolveLane,
      writeBackSink = writeBackSink,
      aiClient = aiStepClient,
      ownerUserId = ownerUserId
    )

}
