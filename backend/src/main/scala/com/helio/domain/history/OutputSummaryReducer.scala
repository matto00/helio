package com.helio.domain.history

import com.helio.domain.history.JsSemantics.{coerceNumber, isFinite, jsString, jsTrim}
import com.helio.domain.model.OutputKind
import com.helio.domain.panels.ChartTypes
import spray.json._

import java.lang.{Math => JMath}
import java.util.{HashMap => JHashMap}
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters._

/** Pure reducer behind `output_snapshot_history.summary` (version 1): a faithful port of
 *  `frontend/src/utils/aggregate.ts` (`computeAggregate`/`groupAndAggregate`) over the node's
 *  typed rows, plus per-numeric-column stats and the chart x->y series. No I/O.
 *
 *  `columns[c].count` is the number of cells COERCIBLE to a finite number, deliberately not
 *  `computeAggregate`'s `count` (non-null cells) -- consumers must not conflate the two. */
object OutputSummaryReducer {

  val MaxColumns: Int      = 20
  val MaxSeriesPoints: Int = 200
  val MaxXStringChars: Int = 256

  private val Aggs = Set("count", "sum", "avg", "min", "max")

  private def cell(row: JsObject, field: String): Option[JsValue] = row.fields.get(field)

  /** Port of `computeAggregate`; `None` is the TS `null` (also returned for an unknown `agg`). */
  def computeAggregate(rows: Vector[JsObject], field: String, agg: String): Option[Double] = {
    def nums = rows.flatMap(r => cell(r, field).flatMap(coerceNumber))
    agg match {
      case "count" => Some(rows.count(r => cell(r, field).exists(_ != JsNull)).toDouble)
      case "sum"   => Some(nums.foldLeft(0.0)(_ + _))
      case "avg"   => Some(nums).filter(_.nonEmpty).map(ns => ns.foldLeft(0.0)(_ + _) / ns.size)
      case "min"   => Some(nums).filter(_.nonEmpty).map(_.reduce(JMath.min(_, _)))
      case "max"   => Some(nums).filter(_.nonEmpty).map(_.reduce(JMath.max(_, _)))
      case _       => None
    }
  }

  /** Port of `groupAndAggregate`: categories sorted by UTF-16 code units, value `?? 0`. */
  def groupAndAggregate(rows: Vector[JsObject], groupBy: String, agg: String, yField: String): (Vector[String], Vector[Double]) = {
    // HEL-2234: a `java.util` map (a crowded bin becomes a tree), filled in row order so each group holds its rows in input order as `groupBy` did; `Vector.groupBy` is quadratic for
    // cell texts that share one hash code.
    val groups = new JHashMap[String, ArrayBuffer[JsObject]]
    rows.foreach(r => groups.computeIfAbsent(jsString(cell(r, groupBy)), _ => new ArrayBuffer[JsObject]) += r)
    val categories = groups.keySet().asScala.toVector.sorted
    (categories, categories.map(k => computeAggregate(groups.get(k).toVector, yField, agg).getOrElse(0.0)))
  }

  /** `Some(finite)` as a JSON number, anything else (absent, NaN, +-Infinity) as `null`. */
  private def num(d: Option[Double]): JsValue = d.filter(isFinite).fold[JsValue](JsNull)(v => JsNumber(v))

  def summarize(rows: Vector[JsObject], kind: OutputKind, config: JsObject): JsObject = {
    val (columns, truncated) = columnStats(rows)
    JsObject(
      "v"                -> JsNumber(1),
      "rowCount"         -> JsNumber(rows.size),
      "columns"          -> columns,
      "columnsTruncated" -> JsBoolean(truncated),
      "metric"           -> (if (kind == OutputKind.Metric) metricOf(rows, config) else JsNull),
      "series"           -> (if (kind == OutputKind.Chart) series(rows, config) else JsNull)
    )
  }

  /** Candidate columns are the union of keys across ALL rows (never row 0 only). A column is
   *  numeric iff at least one cell coerces and every cell that is not absent/null/blank does. */
  private def columnStats(rows: Vector[JsObject]): (JsObject, Boolean) = {
    // HEL-2212 D8b: ONE pass over the rows, in order, keeping per name what the stats need (never a search of every row for every name); the names sit in a
    // `java.util` map, so names a source chose cannot make it quadratic. Sum, minimum and maximum are taken in row order with the `Double` ordering `min`/`max` use.
    val ord  = implicitly[Ordering[Double]]
    val accs = new JHashMap[String, ColumnAcc]
    rows.foreach(_.fields.foreach { case (name, value) =>
      var acc = accs.get(name)
      if (acc == null) { acc = new ColumnAcc; accs.put(name, acc) }
      val counts = value match {
        case JsNull      => false
        case JsString(s) => jsTrim(s).nonEmpty
        case _           => true
      }
      if (counts) {
        acc.cells += 1
        coerceNumber(value).foreach { d =>
          if (acc.coerced == 0) { acc.min = d; acc.max = d } else { acc.min = ord.min(acc.min, d); acc.max = ord.max(acc.max, d) }
          acc.coerced += 1
          acc.sum += d
        }
      }
    })
    val numeric = accs.keySet().asScala.toVector.sorted.flatMap { name =>
      val a = accs.get(name)
      if (a.coerced == 0 || a.coerced != a.cells) None
      else Some(name -> JsObject(
        "count" -> JsNumber(a.coerced),
        "sum"   -> num(Some(a.sum)),
        "min"   -> num(Some(a.min)),
        "max"   -> num(Some(a.max))
      ))
    }
    (JsObject(numeric.take(MaxColumns).toMap), numeric.size > MaxColumns)
  }

  /** What [[columnStats]] keeps per column name. */
  private final class ColumnAcc {
    var cells   = 0
    var coerced = 0
    var sum     = 0.0
    var min     = 0.0
    var max     = 0.0
  }

  private def stringField(config: JsObject, path: String*): Option[String] =
    path.foldLeft[Option[JsValue]](Some(config))((acc, key) => acc.collect { case o: JsObject => o }.flatMap(_.fields.get(key))).collect {
      case JsString(s) if s.nonEmpty => s
    }

  /** The metric field/aggregation for a config: `fieldMapping.value`, then `aggregation.value`. A
   *  `label`/`unit` mapping is never the metric field; with neither present there is none
   *  (HEL-1326). Mirrored by the client's `resolveServerMetricField` (shared `metricField` fixture). */
  def metricField(config: JsObject): Option[(String, Option[String])] =
    stringField(config, "fieldMapping", "value").orElse(stringField(config, "aggregation", "value")).map { field =>
      (field, stringField(config, "aggregation", "agg"))
    }

  /** The metric summary `{field, agg, value}` over `rows`, or `JsNull` when the config resolves to no field.
   *  Only `config`'s metric field is read from each row, so projected `{field -> cell}` rows give the same result. */
  def metricOf(rows: Vector[JsObject], config: JsObject): JsValue =
    metricField(config) match {
      case None => JsNull
      case Some((field, aggOpt)) =>
        val value = aggOpt match {
          case Some(agg) => computeAggregate(rows, field, agg)
          case None      => rows.headOption.flatMap(cell(_, field)).flatMap(coerceNumber)
        }
        JsObject("field" -> JsString(field), "agg" -> aggOpt.fold[JsValue](JsNull)(JsString(_)), "value" -> num(value))
    }

  private def series(rows: Vector[JsObject], config: JsObject): JsValue = {
    val groupBy   = stringField(config, "aggregation", "groupBy")
    val agg       = stringField(config, "aggregation", "agg").filter(Aggs)
    val yField    = stringField(config, "aggregation", "yField")
    val chartType = stringField(config, "chartType").getOrElse("line")
    val x         = stringField(config, "fieldMapping", "xAxis")
    val y         = stringField(config, "fieldMapping", "yAxis")
    (groupBy, agg, yField, x, y) match {
      case (Some(g), Some(a), Some(yf), _, _) if !ChartTypes.NonAggregating.contains(chartType) =>
        val (cats, vals) = groupAndAggregate(rows, g, a, yf)
        seriesJson("grouped", g, yf, Some(a), cats.zip(vals).map { case (c, v) => JsArray(truncate(JsString(c)), num(Some(v))) })
      case (_, _, _, Some(xf), Some(yf)) =>
        seriesJson("rows", xf, yf, None, rows.map(r => JsArray(truncate(cell(r, xf).getOrElse(JsNull)), num(cell(r, yf).flatMap(coerceNumber)))))
      case _ => JsNull
    }
  }

  private def truncate(v: JsValue): JsValue = v match {
    case JsString(s) if s.length > MaxXStringChars =>
      // Never end on a high surrogate: a lone one is not valid UTF-16 and is corrupted or rejected in JSONB.
      val cut = if (Character.isHighSurrogate(s.charAt(MaxXStringChars - 1))) MaxXStringChars - 1 else MaxXStringChars
      JsString(s.take(cut))
    case other                                     => other
  }

  private def seriesJson(mode: String, x: String, y: String, agg: Option[String], points: Vector[JsValue]): JsObject = {
    val n      = points.size
    val reduced =
      if (n <= MaxSeriesPoints) points
      else (0 until MaxSeriesPoints).map(i => points(math.round(i.toDouble * (n - 1) / (MaxSeriesPoints - 1)).toInt)).toVector
    JsObject(
      "mode"         -> JsString(mode),
      "x"            -> JsString(x),
      "y"            -> JsString(y),
      "agg"          -> agg.fold[JsValue](JsNull)(JsString(_)),
      "points"       -> JsArray(reduced),
      "totalPoints"  -> JsNumber(n),
      "downsampled"  -> JsBoolean(n > MaxSeriesPoints)
    )
  }
}
