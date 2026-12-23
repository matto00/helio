package com.helio.domain.engine

import com.helio.domain.model.DataFieldType
import com.helio.infrastructure.persistence.sources.DataSourceRepository.parseStaticPayload
import spray.json._
import spray.json.DefaultJsonProtocol._

/** Cross-cutting helpers for moving pipeline rows between the engine's
 *  `Map[String, Any]` shape, JsValues, and the static-source wire shape.
 *
 *  These used to live on `PipelineStepHandlers` (cycle 1) — cycle 3 distributes
 *  per-kind logic into [[com.helio.domain.steps]] modules and lifts the
 *  shared row utilities here so engine + step modules + the run service can
 *  all import them without re-creating a "common" handlers object. */
object PipelineRowJson {

  type Row = Map[String, Any]

  /** Project a single row into a JsValue map for downstream JSON
   *  serialization (run service result publication, expression-evaluator
   *  inputs). */
  def rowToJsMap(row: Row): Map[String, JsValue] =
    // HEL-2234: `transform` rewrites the values in place (one pass, same field order `map` gave); `row.map` rebuilds a hashed map, quadratic for names with one hash code.
    row.transform((_, v) => anyToJsValue(v))

  /** Convert an engine row's typed value (anything that lands in the
   *  `Map[String, Any]`) to a JsValue. */
  def anyToJsValue(v: Any): JsValue = v match {
    case null                     => JsNull
    case b: Boolean               => JsBoolean(b)
    case i: Int                   => JsNumber(i)
    case l: Long                  => JsNumber(l)
    case f: Float                 => JsNumber(BigDecimal(f.toDouble))
    case d: Double                => JsNumber(d)
    case bd: BigDecimal           => JsNumber(bd)
    case bd: java.math.BigDecimal => JsNumber(BigDecimal(bd))
    case s: String                => JsString(s)
    // HEL-216 (skeptic design-gate round 1, blocking): the first row value
    // this codebase ever nests a `Map[String, Any]` inside a row is the
    // image connector's `content` field (a `BinaryRef` map: `storageKey`,
    // `mimeType`, `filename`, `sizeBytes`). Without this case, the catch-all
    // below would stringify it via `Map#toString` (e.g.
    // "Map(storageKey -> ...)") instead of producing a real JSON object,
    // silently corrupting `data_type_rows.data.content` — the sole row-read
    // path (see PipelineRunExecutor.onRunSuccess / GET /api/types/:id/rows).
    // Must come before the catch-all; recurses so any nested value gets the
    // same treatment. Behaviour for every existing scalar case above is
    // unchanged.
    case m: Map[String, Any] @unchecked => JsObject(m.transform((_, v) => anyToJsValue(v)))
    case _                        => JsString(v.toString)
  }

  /** Inverse of [[anyToJsValue]] — used when the expression evaluator
   *  returns a JsValue and the engine needs to store it back on a row. */
  def jsValueToAny(v: JsValue): Any = v match {
    case JsNull       => null
    case JsBoolean(b) => b
    // HEL-893 design D5 / schema-inference spec "Declared-vs-runtime type divergence on the
    // JSON, REST and SQL paths": every JSON number materializes as a Double here, regardless of
    // whether it was inferred `integer` or `float`. This divergence from the declared type is
    // retained deliberately, not aligned -- see the spec requirement for the full reasoning.
    case JsNumber(n)  => n.toDouble
    case JsString(s)  => s
    case other        => other.compactPrint
  }

  /** Best-effort numeric coercion. Falls back to `None` rather than throwing
   *  so callers can decide on the no-match policy (filter excludes,
   *  aggregate skips, sort delegates to string order). */
  def toDouble(v: Any): Option[Double] = v match {
    case null           => None
    case i: Int         => Some(i.toDouble)
    case l: Long        => Some(l.toDouble)
    case f: Float       => Some(f.toDouble)
    case d: Double      => Some(d)
    case bd: BigDecimal => Some(bd.toDouble)
    case s: String      => s.toDoubleOption
    case _              => None
  }

  /** Convert one connector-fetched JSON row (`RestApiConnectorDriver.fetch`/
   *  `SqlConnectorDriver.fetch`, each `Vector[JsValue]`) into an engine [[Row]].
   *  design.md D1: `jsValueToAny` is a per-scalar-field converter — it must
   *  be applied field-by-field to a `JsObject`'s fields, never to a whole row
   *  value directly (that would throw a `ClassCastException`). Mirrors
   *  `parseStaticRows`'s own per-field mapping loop below, applied to a
   *  `JsObject`'s fields instead of a static row's zipped column list. The
   *  `other` fallback exists because `RestApiConnectorDriver.toRows` can return
   *  non-object elements for a REST endpoint whose JSON root is a bare
   *  scalar/array-of-scalars (`RestApiConnectorDriver.scala:60-64`); `SqlConnectorDriver.
   *  toRows` always produces `JsObject` rows so that branch is unreached on
   *  the SQL path.
   *
   *  HEL-599 design.md D1: the `JsObject` branch is a projection of the shared
   *  `JsonFlattener.leaves` traversal through `jsValueToAny` — a nested `JsObject` value used to
   *  fall into `jsValueToAny`'s `other => other.compactPrint` catch-all and land as a raw JSON
   *  *string* under the top-level key, even though `SchemaInferenceEngine` already advertised
   *  the nested field as a dotted, typed column. Deriving both from the same `leaves` call is
   *  what keeps them from disagreeing again.
   *
   *  HEL-1015 design D1/tasks 3.2: `mapPaths` is a REQUIRED parameter, computed ONCE by the
   *  caller over the full batch it holds (`InProcessPipelineEngine`'s `outcome.rows`) and passed
   *  through unchanged to every row -- this method must NOT compute classification itself.
   *  Per-row classification is impossible in principle (a map is a cross-row property, HEL-1015
   *  Context 1) and would make a row disagree with the schema `SchemaInferenceEngine` inferred
   *  over the same batch, row by row. */
  def jsRowToRow(v: JsValue, mapPaths: Set[String]): Row = v match {
    case obj: JsObject => JsonFlattener.leaves(obj, mapPaths).map { case (k, fv) => k -> jsValueToAny(fv) }.toMap
    case other          => Map("value" -> jsValueToAny(other))
  }

  /** HEL-893 design D2 / tasks.md 2.1: derive a static source column's declared type from the
   *  materialized values in that column's stored cells, using the same conversion
   *  [[jsValueToAny]] applies -- rather than trusting the caller-declared `columns[].type`, which
   *  `parseStaticRows` never consults and can therefore disagree with every stored cell. A
   *  `JsNumber` cell reports `float` (it materializes as a `Double`, whole-number or not); a
   *  `JsString` cell reports `string`; a `JsBoolean` cell reports `boolean`; a column whose
   *  non-null cells span more than one of those kinds reports `string`; a column with no
   *  non-null cells at all (either no rows, or every cell is `JsNull`) falls back to the
   *  declared type, canonicalized, defaulting to `string` when unrecognised. */
  def staticColumnRuntimeType(declaredType: String, cells: Seq[JsValue]): String = {
    val kinds = cells.collect {
      case _: JsNumber  => "float"
      case _: JsString  => "string"
      case _: JsBoolean => "boolean"
      // JsNull / JsArray / JsObject cells contribute nothing -- there is no stored scalar to
      // measure a runtime type from, mirroring "no rows" for this column.
    }.distinct
    kinds match {
      case Seq(single) => single
      case Seq()        =>
        DataFieldType.validateAndCanonicalize(declaredType).getOrElse("string")
      case _            => "string"
    }
  }

  /** Parse a static-source `config` blob (the `{columns, rows}` shape stored
   *  on `data_sources.config`) into engine rows. Lives here because both the
   *  in-process engine's `loadRows` and the join helper consume it. */
  def parseStaticRows(raw: String): Seq[Row] = parseStaticRows(parseStaticPayload(raw))

  /** HEL-1074: same shape as the `raw: String`-taking overload above, but consuming an
   *  already-parsed `{columns, rows}` object directly -- `readDatasetRows` (post-migration)
   *  hands back a `JsObject` it built from `dataset_schema` + `dataset_rows`, not a raw config
   *  string, so there is no longer a JSON string to re-parse at this call site. */
  def parseStaticRows(obj: JsObject): Seq[Row] = {
    val columns  = obj.fields.getOrElse("columns", JsArray.empty).convertTo[Vector[JsObject]]
    val rows     = obj.fields.getOrElse("rows", JsArray.empty).convertTo[Vector[Vector[JsValue]]]
    val colNames = columns.map(_.fields("name").convertTo[String])
    rows.map { row =>
      colNames.zip(row).map { case (name, jsValue) =>
        name -> jsValueToAny(jsValue)
      }.toMap
    }
  }
}
