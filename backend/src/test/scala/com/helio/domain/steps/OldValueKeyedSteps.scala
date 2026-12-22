package com.helio.domain.steps

import com.helio.domain.engine.PipelineRowJson

import scala.collection.mutable

/** HEL-2222: the value-keyed part of each step exactly as it was on 92412ad1e (Scala `groupBy`, `distinct`, `mutable` collections keyed by the cell value),
 *  copied here as the oracle of [[ValueKeyedDifferentialSpec]]. Only what the differential compares is kept: no config validation, no `PipelineExecutionContext`. */
object OldValueKeyedSteps {
  type Row = PipelineRowJson.Row

  def aggregate(rows: Seq[Row], cfg: AggregateConfig): Seq[Row] = {
    val groupByFields = cfg.groupBy.map(_.name)
    val aggregations  = cfg.aggregations
    if (rows.isEmpty && groupByFields.isEmpty) {
      Seq(aggregations.map { agg =>
        val value: Any = agg.fn.toLowerCase match { case "count" | "count_distinct" => 0L; case _ => null }
        agg.alias -> value
      }.toMap)
    } else {
      val grouped: Map[Seq[Any], Seq[Row]] = rows.groupBy(row => groupByFields.map(name => row.getOrElse(name, null)))
      grouped.map { case (keyValues, groupRows) =>
        val keyMap: Row = groupByFields.zip(keyValues).toMap
        val aggMap: Row = aggregations.map { agg =>
          val nums = groupRows.flatMap(r => PipelineRowJson.toDouble(r.getOrElse(agg.field, null)))
          val value: Any = agg.fn.toLowerCase match {
            case "sum"   => nums.sum
            case "avg"   => if (nums.isEmpty) null else nums.sum / nums.size
            case "min"   => if (nums.isEmpty) null else nums.min
            case "max"   => if (nums.isEmpty) null else nums.max
            case "count" => groupRows.count(r => r.getOrElse(agg.field, null) != null).toLong
            case "count_distinct" =>
              groupRows.iterator.map(r => r.getOrElse(agg.field, null)).filter(_ != null).toSet.size.toLong
          }
          agg.alias -> value
        }.toMap
        keyMap ++ aggMap
      }.toSeq
    }
  }

  def groupBy(rows: Seq[Row], cfg: GroupByConfig): Seq[Row] = {
    val groupCols = cfg.groupBy
    val aggCol    = cfg.aggColumn
    val aggFn     = cfg.aggFunction.toLowerCase
    val outputCol = GroupByStep.outputColumnName(cfg)
    val grouped   = rows.groupBy(row => groupCols.map(c => row.getOrElse(c, null)))
    grouped.map { case (keyValues, groupRows) =>
      val keyMap: Row = groupCols.zip(keyValues).toMap
      val aggValue: Any = aggFn match {
        case "sum"   => groupRows.flatMap(r => PipelineRowJson.toDouble(r.getOrElse(aggCol, null))).sum
        case "count" => groupRows.count(r => r.getOrElse(aggCol, null) != null).toLong
      }
      keyMap + (outputCol -> aggValue)
    }.toSeq
  }

  def pivot(rows: Seq[Row], cfg: PivotConfig): Seq[Row] = {
    val indexFields = cfg.index
    val column      = cfg.column
    val values      = cfg.values
    val grouped: Map[Seq[Any], Seq[Row]] = rows.groupBy(row => indexFields.map(name => row.getOrElse(name, null)))
    grouped.map { case (keyValues, groupRows) =>
      val indexMap: Row = indexFields.zip(keyValues).toMap
      val byPivotValue: Map[Any, Seq[Row]] =
        groupRows.filter(_.getOrElse(column, null) != null).groupBy(_.getOrElse(column, null))
      val valueColumnsMap: Row = byPivotValue.map { case (pivotValue, valueRows) =>
        val colName = s"${values}_$pivotValue"
        val value: Any = cfg.agg match {
          case "sum"   => valueRows.flatMap(r => PipelineRowJson.toDouble(r.getOrElse(values, null))).sum
          case "count" => valueRows.count(r => r.getOrElse(values, null) != null).toLong
          case "first" => valueRows.head.getOrElse(values, null)
        }
        colName -> value
      }.toMap
      indexMap ++ valueColumnsMap
    }.toSeq
  }

  private def dedupeKey(row: Row, keys: Vector[String]): Any =
    if (keys.nonEmpty) keys.map(k => row.getOrElse(k, null)) else row.toVector.sortBy(_._1)

  def dedupe(rows: Seq[Row], cfg: DedupeConfig): Seq[Row] =
    if (cfg.keep == "last") {
      val lastIndexByKey = mutable.Map.empty[Any, Int]
      rows.zipWithIndex.foreach { case (row, idx) => lastIndexByKey(dedupeKey(row, cfg.keys)) = idx }
      rows.zipWithIndex.collect { case (row, idx) if lastIndexByKey(dedupeKey(row, cfg.keys)) == idx => row }
    } else {
      val seen = mutable.Set.empty[Any]
      rows.filter { row =>
        val key = dedupeKey(row, cfg.keys)
        if (seen.contains(key)) false
        else { seen += key; true }
      }
    }

  /** `row_number` over `partitionBy`, ordered by `orderField` ascending then input position, as the step computes it. */
  def windowRowNumber(rows: Seq[Row], partitionBy: Vector[String], orderField: String, outputColumn: String): Seq[Row] = {
    val partitioned = rows.zipWithIndex.groupBy { case (row, _) => partitionBy.map(name => row.getOrElse(name, null)) }
    val computed: Map[Int, Any] = partitioned.values.flatMap { groupRows =>
      val sorted = groupRows.sorted(WindowStep.rowOrdering(Vector(SortKey(orderField, "asc"))))
      sorted.zipWithIndex.map { case ((_, origIdx), pos) => origIdx -> (pos + 1) }
    }.toMap
    rows.zipWithIndex.map { case (row, idx) => row + (outputColumn -> computed.getOrElse(idx, null)) }
  }

  def fillMode(rows: Seq[Row], column: String): Seq[Row] = {
    val counts = mutable.LinkedHashMap.empty[Any, Int]
    rows.foreach { r =>
      val v = r.getOrElse(column, null)
      if (v != null) counts(v) = counts.getOrElse(v, 0) + 1
    }
    val mode: Option[Any] = if (counts.isEmpty) None else Some(counts.maxBy { case (_, count) => count }._1)
    rows.map(row => if (row.getOrElse(column, null) == null) mode.fold(row)(v => row + (column -> v)) else row)
  }

  def duplicateCount(rows: Seq[Row], field: String): Int = {
    val nonNull = rows.flatMap(row => Option(row.getOrElse(field, null)))
    nonNull.size - nonNull.distinct.size
  }

  def join(left: Seq[Row], right: Seq[Row], joinKey: String, inner: Boolean, merge: (Row, Row) => Row): Seq[Row] = {
    val index: Map[Any, Seq[Row]] = right.groupBy(_.getOrElse(joinKey, null))
    left.flatMap { leftRow =>
      val matches = index.getOrElse(leftRow.getOrElse(joinKey, null), Seq.empty)
      if (!inner && matches.isEmpty) Seq(leftRow) else matches.map(merge(leftRow, _))
    }
  }

  def lookup(left: Seq[Row], ref: Seq[Row], sourceKey: String, lookupKey: String, bring: (Row, Row) => Row, none: Row => Row): Seq[Row] = {
    val index: Map[Any, Seq[Row]] = ref.groupBy(_.getOrElse(lookupKey, null))
    left.map { leftRow =>
      index.get(leftRow.getOrElse(sourceKey, null)) match {
        case Some(matches) if matches.nonEmpty => bring(leftRow, matches.head)
        case _                                 => none(leftRow)
      }
    }
  }
}
