package com.helio.domain.steps

import com.helio.domain.model.{PipelineExecutionContext, PipelineId, PipelineStep, PipelineStepId, StepGroup}
import com.helio.domain.engine.PipelineRowJson
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import java.util.{HashMap => JHashMap}
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Typed config for the `fillnull` step (HEL-388) — the sixth leaf of the
 *  HEL-336 Pipeline Op Expansion epic. `columns` names the fields to fill;
 *  `strategy` selects one of `constant`/`forwardFill`/`mean`/`median`/`mode`
 *  (shared by every column in `columns` — per-column strategy mixing is
 *  achieved by chaining multiple `fillnull` steps, design.md decision 1).
 *  `value` is the raw fill string, required only by `constant`. */
final case class FillNullConfig(columns: Vector[String], strategy: String, value: Option[String])

object FillNullConfig {
  implicit val format: RootJsonFormat[FillNullConfig] = jsonFormat3(FillNullConfig.apply)

  /** Tolerant decode: missing `columns` defaults to empty, missing/malformed
   *  `strategy` defaults to `""` (fails at execute time with a descriptive
   *  error, mirroring `WindowConfig.decode`'s missing-`function` handling),
   *  missing `value` defaults to `None`. */
  def decode(raw: String): FillNullConfig = {
    val obj      = StepCodecUtil.asObject(raw)
    val columns  = StepCodecUtil.stringArray(obj, "columns")
    val strategy = StepCodecUtil.str(obj, "strategy", "")
    val value    = StepCodecUtil.strOpt(obj, "value")
    FillNullConfig(columns, strategy, value)
  }
}

/** FillNull step — replaces only null cells (a missing key or an explicit
 *  `null` value; both unify via `row.getOrElse(field, null)`, design.md
 *  decision 2) in `columns` per `strategy`. Schema-preserving: no column is
 *  added or removed, same shape as `CastStep`. Semantics (design.md):
 *
 *    - `constant`: every null cell in `columns` becomes `cfg.value` (raw
 *      string, no coercion). Fails at execute time if `value` is absent.
 *    - `forwardFill`: per column, a single left-to-right pass carries the
 *      last non-null value seen in original row order; a leading null run
 *      (no prior non-null value yet) stays null.
 *    - `mean`/`median`: one value computed per column over the batch's
 *      non-null values, coerced via `PipelineRowJson.toDouble` (numeric-only,
 *      matches `AggregateStep.avg`'s coercion), then used to fill every null
 *      cell in that column. An all-null (or all-non-numeric) column stays
 *      null — never a hard failure.
 *    - `mode`: one value computed per column — the most frequent raw
 *      (un-coerced) non-null value, ties broken by first-encountered order
 *      for determinism. An all-null column stays null.
 *
 *  An unsupported `strategy` fails at execute time with a descriptive error
 *  naming the invalid value and the five supported strategies (mirrors
 *  `WindowStep`/`AggregateStep`/`PivotStep`'s unsupported-function shape). */
final case class FillNullStep(
    id: PipelineStepId,
    pipelineId: PipelineId,
    position: Int,
    config: FillNullConfig,
    createdAt: Instant,
    updatedAt: Instant,
    parentStepId: Option[PipelineStepId] = None,
    enabled: Boolean = true
) extends PipelineStep {
  val kind: String = FillNullStep.Kind

  def configValue: Any = config

  def evaluate(rows: Seq[Map[String, Any]], ctx: PipelineExecutionContext)(implicit
      ec: ExecutionContext
  ): Future[Seq[Map[String, Any]]] =
    Future.successful(FillNullStep.apply(rows, config))
}

object FillNullStep {
  val Kind: String = "fillnull"

  // HEL-859 (design.md Decision 5): not `private` — see StringOpsStep.SupportedOperations.
  val SupportedStrategies: Vector[String] = Vector("constant", "forwardFill", "mean", "median", "mode")

  /** The one message for an unsupported strategy, shared by write, analyze and run. */
  def unsupportedStrategyMessage(strategy: String): String =
    s"Unsupported fillnull strategy: '$strategy'. Supported: ${SupportedStrategies.mkString(", ")}"

  /** HEL-1416: the single strategy rule. An empty strategy is an unconfigured draft (an omitted key decodes
   *  to `""`) and is NOT a problem here — analyze and `apply` still refuse it; a non-empty value outside
   *  [[SupportedStrategies]] is clearly invalid. Shared by `validateRawConfig`, analyze and `apply`. */
  def strategyProblem(cfg: FillNullConfig): Option[String] =
    if (cfg.strategy.nonEmpty && !SupportedStrategies.contains(cfg.strategy))
      Some(unsupportedStrategyMessage(cfg.strategy))
    else None

  /** HEL-1491: strategies whose fill value is computed numerically (`PipelineRowJson.toDouble`), so they
   *  write a number into every null cell regardless of the column's projected type. */
  val NumericFillStrategies: Set[String] = Set("mean", "median")

  /** HEL-1491: the one analyze-time message for a numeric fill over timestamp column(s). The run is
   *  untyped and unchanged; this only flags the disagreement with the `timestamp` projection. */
  def timestampNumericFillMessage(strategy: String, columns: Seq[String]): String =
    s"fillnull strategy '$strategy' cannot fill timestamp column(s) ${columns.map(c => s"'$c'").mkString(", ")}: " +
      "the run would write a number into a timestamp column. Use forwardFill, mode or constant, or cast the column to a number first."

  def apply(rows: Seq[PipelineRowJson.Row], cfg: FillNullConfig): Seq[PipelineRowJson.Row] = {
    strategyProblem(cfg).foreach(msg => throw new StepConfigError(msg))
    if (cfg.strategy.isEmpty) // unconfigured draft: the shared rule above only rejects non-empty values
      throw new StepConfigError(unsupportedStrategyMessage(cfg.strategy))

    cfg.strategy match {
      case "constant" =>
        val fillValue = cfg.value.getOrElse(
          throw new StepConfigError("fillnull strategy 'constant' requires 'value'")
        )
        fillConstant(rows, cfg.columns, fillValue)
      case "forwardFill" => fillForward(rows, cfg.columns)
      case "mean"         => fillWithStat(rows, cfg.columns, computeMean)
      case "median"       => fillWithStat(rows, cfg.columns, computeMedian)
      case "mode"         => fillWithStat(rows, cfg.columns, computeMode)
    }
  }

  /** Whether a row's `column` value counts as null for fill purposes: absent
   *  key or an explicit `null`, both surfaced by `getOrElse(column, null)`
   *  (design.md decision 2). */
  private def isNull(row: PipelineRowJson.Row, column: String): Boolean =
    row.getOrElse(column, null) == null

  private def fillConstant(rows: Seq[PipelineRowJson.Row], columns: Vector[String], value: String): Seq[PipelineRowJson.Row] =
    rows.map { row =>
      columns.foldLeft(row) { (r, col) =>
        if (isNull(r, col)) r + (col -> value) else r
      }
    }

  /** Single left-to-right pass per column: a mutable "last seen non-null
   *  value" tracker seeded to `null` carries forward across rows; a leading
   *  null run (tracker still `null`) leaves the cell untouched (design.md
   *  decision 4). */
  private def fillForward(rows: Seq[PipelineRowJson.Row], columns: Vector[String]): Seq[PipelineRowJson.Row] = {
    // HEL-2221: a `java.util` map (the columns are caller-chosen; a Scala `mutable.Map` is quadratic for names that crowd one bucket); an absent column reads as `null`, the seed.
    val lastSeen = new JHashMap[String, Any]
    rows.map { row =>
      columns.foldLeft(row) { (r, col) =>
        val current = r.getOrElse(col, null)
        if (current != null) {
          lastSeen.put(col, current)
          r
        } else {
          val carried = lastSeen.get(col)
          if (carried != null) r + (col -> carried) else r
        }
      }
    }
  }

  /** Fill every null cell in each of `columns` with one value per column,
   *  computed by `stat` over that column's non-null values across the whole
   *  batch (single pass, design.md decision 5). `stat` returns `None` when
   *  the statistic is undefined (no non-null / no numeric-coercing values),
   *  in which case the column's null cells stay null. */
  private def fillWithStat(
      rows: Seq[PipelineRowJson.Row],
      columns: Vector[String],
      stat: (Seq[PipelineRowJson.Row], String) => Option[Any]
  ): Seq[PipelineRowJson.Row] = {
    val statByColumn = columns.map(col => col -> stat(rows, col)).toMap
    rows.map { row =>
      columns.foldLeft(row) { (r, col) =>
        if (isNull(r, col)) {
          statByColumn(col) match {
            case Some(v) => r + (col -> v)
            case None    => r
          }
        } else r
      }
    }
  }

  /** Arithmetic mean of `column`'s non-null values, coerced via
   *  `PipelineRowJson.toDouble` (non-numeric values excluded, matching
   *  `AggregateStep.avg`'s `nums.flatMap(toDouble)` pattern). `None` if no
   *  value coerces. */
  private def computeMean(rows: Seq[PipelineRowJson.Row], column: String): Option[Any] = {
    val nums = rows.flatMap(r => PipelineRowJson.toDouble(r.getOrElse(column, null)))
    if (nums.isEmpty) None else Some(nums.sum / nums.size)
  }

  /** Median of `column`'s non-null numeric-coerced values (sorted midpoint;
   *  average of the two middle values for an even count). `None` if no value
   *  coerces. */
  private def computeMedian(rows: Seq[PipelineRowJson.Row], column: String): Option[Any] = {
    val nums = rows.flatMap(r => PipelineRowJson.toDouble(r.getOrElse(column, null))).sorted
    if (nums.isEmpty) None
    else {
      val n = nums.size
      if (n % 2 == 1) Some(nums(n / 2))
      else Some((nums(n / 2 - 1) + nums(n / 2)) / 2.0)
    }
  }

  /** Most frequent raw (un-coerced) non-null value of `column`, ties broken
   *  by first-encountered order — an explicit ordered count (not a plain
   *  `groupBy`, whose iteration order is not guaranteed) so the winner is
   *  deterministic across runs (design.md decision 5 / risk 3). `None` if
   *  every value is null. */
  private def computeMode(rows: Seq[PipelineRowJson.Row], column: String): Option[Any] = {
    val counts = ValueGroups.counted(rows)(_.getOrElse(column, null))
    if (counts.size == 0) None
    else Some(counts.inFirstSeenOrder.maxBy(_.count).key)
  }

  val companion: PipelineStep.Companion = new PipelineStep.Companion {
    val kind: String                      = Kind
    override def group: Option[StepGroup]     = Some(StepGroup.FilterShape)
    override def catalogDescription: String   = "Fill or impute missing values in one or more columns."
    def decodeConfig(raw: String): Any    = FillNullConfig.decode(raw)
    def encodeConfig(config: Any): String = config.asInstanceOf[FillNullConfig].toJson.compactPrint
    def readFromWire(json: JsValue): Any  = json.convertTo[FillNullConfig]
    def writeToWire(config: Any): JsValue = config.asInstanceOf[FillNullConfig].toJson

    /** HEL-1416: write-time rejection of a non-empty unknown `strategy` (HEL-1310 pattern). Drafts (empty
     *  strategy, `constant` with no `value`) stay accepted (HEL-814 D2). A decode failure is left to the
     *  shared shape check. Analyze and the auto-run gate short-circuit on this result. */
    override def validateRawConfig(raw: String): Option[String] =
      super.validateRawConfig(raw).orElse(Try(FillNullConfig.decode(raw)).toOption.flatMap(strategyProblem))
  }
}
