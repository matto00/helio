package com.helio.domain.steps

import com.helio.domain.model.{PipelineExecutionContext, PipelineId, PipelineStep, PipelineStepId, StepGroup}
import com.helio.domain.engine.{LinkedNameMap, PipelineRowJson, SourceReadLimits}
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import scala.collection.immutable.HashMap
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Typed config for the `pivot` step (HEL-375). `index` names the source
 *  columns to group by (a `null` value at an index field is a valid group
 *  key, mirroring `aggregate`'s `groupBy` semantics); `column` names the
 *  source column whose distinct values become new output columns; `values`
 *  names the source column whose values are aggregated into each new output
 *  column; `agg` selects the aggregation function (`sum`/`count`/`avg`/
 *  `min`/`max`/`first`). */
final case class PivotConfig(index: Vector[String], column: String, values: String, agg: String)

object PivotConfig {
  implicit val format: RootJsonFormat[PivotConfig] = jsonFormat4(PivotConfig.apply)

  def decode(raw: String): PivotConfig = {
    val obj    = StepCodecUtil.asObject(raw)
    val index  = StepCodecUtil.stringArray(obj, "index")
    val column = StepCodecUtil.str(obj, "column", "")
    val values = StepCodecUtil.str(obj, "values", "")
    val agg    = StepCodecUtil.str(obj, "agg", "")
    PivotConfig(index, column, values, agg)
  }
}

/** Pivot step — reshapes long rows into wide rows: groups by `index`, and
 *  for each distinct value `v` of `column` within a group, emits an output
 *  column named `<values>_<v>` whose value is `agg` applied to `values`
 *  across that group+value's rows (design.md decision 1 — the `<values>_<v>`
 *  naming self-documents which metric field the pivoted column holds and
 *  lowers collision odds with `index` field names).
 *
 *  Rows whose `column` value is `null` are excluded from value-column
 *  computation but do not prevent their `index` group from producing an
 *  output row (design.md decision 3 — mirrors `AggregateStep`'s "empty
 *  groupBy collapses to one row" precedent of never dropping a would-be
 *  output row for data reasons alone).
 *
 *  Supported `agg` functions: `sum`/`avg`/`min`/`max` reuse `AggregateStep`'s
 *  numeric-coercion behavior (nulls/non-numeric ignored); `count` counts
 *  non-null `values` cells in the group+value bucket; `first` (new, absent
 *  from `AggregateStep`) returns the raw (un-coerced) `values` cell of the
 *  first row encountered in input row order (design.md decision 4). An
 *  unsupported `agg` throws `IllegalArgumentException`, mirroring
 *  `AggregateStep.apply`'s `case other => throw ...` arm. */
final case class PivotStep(
    id: PipelineStepId,
    pipelineId: PipelineId,
    position: Int,
    config: PivotConfig,
    createdAt: Instant,
    updatedAt: Instant,
    parentStepId: Option[PipelineStepId] = None,
    enabled: Boolean = true
) extends PipelineStep {
  val kind: String = PivotStep.Kind

  def configValue: Any = config

  def evaluate(rows: Seq[Map[String, Any]], ctx: PipelineExecutionContext)(implicit
      ec: ExecutionContext
  ): Future[Seq[Map[String, Any]]] =
    Future.successful(PivotStep.apply(rows, config, ctx.stringBudget))
}

object PivotStep {
  val Kind: String = "pivot"

  // HEL-859 (design.md Decision 5): not `private` — see StringOpsStep.SupportedOperations.
  val SupportedAggs: Vector[String] = Vector("sum", "count", "avg", "min", "max", "first")

  /** The one message for an unsupported agg, shared by write, analyze and run. */
  def unsupportedAggMessage(agg: String): String =
    s"Unsupported pivot aggregation function: '$agg'. Supported: ${SupportedAggs.mkString(", ")}"

  /** HEL-1416: the single agg rule. An empty agg is an unconfigured draft (not a problem here; analyze and
   *  `apply` still refuse it); a non-empty value outside [[SupportedAggs]] is clearly invalid. Shared by
   *  `validateRawConfig`, analyze and `apply`. */
  def aggProblem(cfg: PivotConfig): Option[String] =
    if (cfg.agg.nonEmpty && !SupportedAggs.contains(cfg.agg)) Some(unsupportedAggMessage(cfg.agg)) else None

  def apply(rows: Seq[PipelineRowJson.Row], cfg: PivotConfig): Seq[PipelineRowJson.Row] = apply(rows, cfg, None)

  /** `budget` is the draft preview's cap on the text this step creates (HEL-1630, owner ruling C9); `None` for every run and the
   *  saved preview. Each output column name (`<values>_<pivot value>`) is charged as it is built: it is a fresh copy of the pivot
   *  value's text, so a long text over many groups would otherwise hold one copy per group. */
  def apply(rows: Seq[PipelineRowJson.Row], cfg: PivotConfig, budget: Option[StringBudget]): Seq[PipelineRowJson.Row] = {
    aggProblem(cfg).foreach(msg => throw new StepConfigError(msg))
    if (cfg.agg.isEmpty) // unconfigured draft: the shared rule above only rejects non-empty values
      throw new StepConfigError(unsupportedAggMessage(cfg.agg))

    val indexFields = cfg.index
    val column      = cfg.column
    val values      = cfg.values

    // Stage 1: group all rows by the index tuple — this determines which
    // output rows exist at all (design.md decision 3), including a `null`
    // index value being a valid group key (mirrors AggregateStep.groupBy).
    val grouped = ValueGroups(rows)(row => indexFields.map(name => row.getOrElse(name, null)))

    grouped.inGroupByOrder.map { group =>
      val keyValues = group.key.asInstanceOf[Seq[Any]]
      val groupRows = group.rows
      val indexMap: PipelineRowJson.Row = indexFields.zip(keyValues).toMap

      // Stage 2: within the group, further group by non-null `column` values
      // to compute one agg(values) per distinct value. Rows with a null
      // `column` value are excluded from this stage but the group's output
      // row still emits via indexMap above.
      val byPivotValue = ValueGroups(groupRows.filter(_.getOrElse(column, null) != null))(_.getOrElse(column, null))

      // The class `Map.map` over the `groupBy` result produced: a `HashMap` whatever its size when there is a pivot value (a `toMap` would make a `Map1`..`Map4`
      // that keeps insertion order, and the column order, the JSON field order, would change) and the empty `Map` when there is none. A later step that adds a
      // column builds in insertion order from `Map1`..`Map4` and the empty `Map`, and in hash order from a `HashMap`.
      val pivotGroups = byPivotValue.inGroupByOrder
      val valueColumns: List[(String, Any)] = pivotGroups.map { pivotGroup =>
        val pivotValue = pivotGroup.key
        val valueRows  = pivotGroup.rows
        val colName = s"${values}_$pivotValue"
        budget.foreach(_.chargeValue(colName))
        val value: Any = cfg.agg match {
          case "sum" =>
            valueRows.flatMap(r => PipelineRowJson.toDouble(r.getOrElse(values, null))).sum
          case "avg" =>
            val nums = valueRows.flatMap(r => PipelineRowJson.toDouble(r.getOrElse(values, null)))
            if (nums.isEmpty) null else nums.sum / nums.size
          case "min" =>
            val nums = valueRows.flatMap(r => PipelineRowJson.toDouble(r.getOrElse(values, null)))
            if (nums.isEmpty) null else nums.min
          case "max" =>
            val nums = valueRows.flatMap(r => PipelineRowJson.toDouble(r.getOrElse(values, null)))
            if (nums.isEmpty) null else nums.max
          case "count" =>
            valueRows.count(r => r.getOrElse(values, null) != null).toLong
          case "first" =>
            valueRows.head.getOrElse(values, null)
        }
        colName -> value
      }

      // design.md decision 2: later-computed value columns win on collision
      // with index fields or each other (indexMap ++ valueColumnsMap).
      // HEL-2234: names crowded onto one hash code (more than 8 with one code, which only a pivot can generate) go into one insertion-ordered map built in a single pass; a
      // `HashMap` of them, and the `++` that rebuilds it, are quadratic. Every other pivot keeps the `HashMap`, so its column order is exactly what it was.
      if (SourceReadLimits.tooManySameHash(valueColumns.iterator.map(_._1).toSeq)) LinkedNameMap.from(indexMap.iterator ++ valueColumns.iterator)
      else {
        val valueColumnsMap: PipelineRowJson.Row = if (pivotGroups.isEmpty) Map.empty else HashMap.from(valueColumns)
        indexMap ++ valueColumnsMap
      }
    }.toSeq
  }

  val companion: PipelineStep.Companion = new PipelineStep.Companion {
    val kind: String                      = Kind
    override def group: Option[StepGroup]     = Some(StepGroup.Aggregate)
    override def catalogDescription: String   = "Reshape rows into columns (long to wide), aggregating values per cell."
    def decodeConfig(raw: String): Any    = PivotConfig.decode(raw)
    def encodeConfig(config: Any): String = config.asInstanceOf[PivotConfig].toJson.compactPrint
    def readFromWire(json: JsValue): Any  = json.convertTo[PivotConfig]
    def writeToWire(config: Any): JsValue = config.asInstanceOf[PivotConfig].toJson

    /** HEL-814 D3. An empty `values` makes the `<values>_<v>` output-column
     *  template fabricate columns named `_<v>`; an empty `column` makes every
     *  row's pivot value `null`, so `:21-22` excludes every row and the step
     *  emits index groups carrying NONE of the value columns it was
     *  configured to produce. `index` stays optional (empty = one group,
     *  mirroring `aggregate.groupBy`, which `pipeline-aggregate-op:7` blesses
     *  as "zero or more"); `agg` is already rejected at run by `:28-30`. */
    override def requiredConfigProblems(raw: String): Vector[String] = {
      val cfg = PivotConfig.decode(raw)
      StepCodecUtil.missingRequired(Kind, "column" -> cfg.column, "values" -> cfg.values)
    }

    /** HEL-1416: write-time rejection of a non-empty unknown `agg` (HEL-1310 pattern). Drafts (empty or absent
     *  `agg`) stay accepted (HEL-814 D2). A decode failure is left to the shared shape check. Analyze and the
     *  auto-run gate short-circuit on this result. */
    override def validateRawConfig(raw: String): Option[String] =
      super.validateRawConfig(raw).orElse(Try(PivotConfig.decode(raw)).toOption.flatMap(aggProblem))
  }
}
