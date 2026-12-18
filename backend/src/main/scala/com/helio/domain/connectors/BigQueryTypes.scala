package com.helio.domain.connectors

import com.helio.domain.model.{DataFieldType, InferredField, InferredSchema}
import spray.json._

import java.time.Instant
import scala.collection.immutable.ListMap
import scala.util.Try

/** HEL-527: one column of a BigQuery result schema (`TableFieldSchema`: `name`, `type`, `mode`, nested `fields`). */
final case class BqField(name: String, tpe: String, mode: String, fields: Vector[BqField]) {
  def repeated: Boolean = mode.equalsIgnoreCase("REPEATED")
  def nested: Boolean   = fields.nonEmpty || BigQueryTypes.RecordTypes.contains(tpe.toUpperCase)
  /** A column is nullable when its mode is NULLABLE (or absent, which BigQuery documents as NULLABLE). A REPEATED column is never null. */
  def nullable: Boolean = !repeated && !mode.equalsIgnoreCase("REQUIRED")
}

/** HEL-527: the BigQuery -> helio type mapping and the row decoding of the REST wire shape (`{f:[{v}]}`, every scalar a string). Pure. */
object BigQueryTypes {

  val RecordTypes: Set[String] = Set("RECORD", "STRUCT")

  def parseSchema(schema: JsValue): Vector[BqField] = schema match {
    case o: JsObject =>
      o.fields.get("fields").collect { case JsArray(fs) => fs }.getOrElse(Vector.empty).collect { case f: JsObject => parseField(f) }
    case _ => Vector.empty
  }

  private def parseField(f: JsObject): BqField = {
    def s(n: String) = f.fields.get(n).collect { case JsString(v) => v }
    BqField(s("name").getOrElse(""), s("type").getOrElse("STRING"), s("mode").getOrElse("NULLABLE"), parseSchema(f))
  }

  /** The helio type of a column: scalars by type; every record, struct and repeated column is `string` (JSON text). */
  def dataType(f: BqField): DataFieldType =
    if (f.repeated || f.nested) DataFieldType.StringType
    else
      f.tpe.toUpperCase match {
        case "INT64" | "INTEGER"                                  => DataFieldType.IntegerType
        case "FLOAT64" | "FLOAT" | "NUMERIC" | "BIGNUMERIC"       => DataFieldType.FloatType
        case "BOOL" | "BOOLEAN"                                   => DataFieldType.BooleanType
        case "TIMESTAMP"                                          => DataFieldType.TimestampType
        case _                                                    => DataFieldType.StringType
      }

  def inferredSchema(fields: Vector[BqField], observedRowCount: Option[Long]): InferredSchema =
    InferredSchema(fields.map(f => InferredField(f.name, f.name, dataType(f), f.nullable)), observedRowCount = observedRowCount)

  /** A TIMESTAMP is epoch seconds as a decimal string, often scientific (`1.7E9`): parsed with BigDecimal, rendered ISO-8601 UTC. */
  private def timestamp(raw: String): JsValue =
    Try {
      val micros = (BigDecimal(raw) * 1000000).toBigInt.toLong
      JsString(Instant.ofEpochSecond(Math.floorDiv(micros, 1000000L), Math.floorMod(micros, 1000000L) * 1000L).toString)
    }.getOrElse(JsString(raw))

  private def scalar(tpe: String, raw: String): JsValue = tpe.toUpperCase match {
    case "INT64" | "INTEGER"                            => Try(JsNumber(BigDecimal(raw))).getOrElse(JsString(raw))
    case "FLOAT64" | "FLOAT" | "NUMERIC" | "BIGNUMERIC" => Try(JsNumber(BigDecimal(raw))).getOrElse(JsNull)
    case "BOOL" | "BOOLEAN"                             => JsBoolean(raw.equalsIgnoreCase("true"))
    case "TIMESTAMP"                                    => timestamp(raw)
    case _                                              => JsString(raw)
  }

  /** The natural JSON of a cell, recursing through records (objects keyed by sub-field name) and repeated values (arrays). */
  private def natural(f: BqField, cell: JsValue, ignoreRepeated: Boolean = false): JsValue = cell match {
    case JsNull => JsNull
    case JsArray(items) if f.repeated && !ignoreRepeated => JsArray(items.map(i => natural(f, i.asJsObject.fields.getOrElse("v", JsNull), ignoreRepeated = true)))
    case o: JsObject if f.nested =>
      val cells = o.fields.get("f").collect { case JsArray(c) => c }.getOrElse(Vector.empty)
      JsObject(f.fields.zip(cells).map { case (sub, c) => sub.name -> natural(sub, c.asJsObject.fields.getOrElse("v", JsNull)) }.toMap)
    case JsString(raw) => scalar(f.tpe, raw)
    case other         => other
  }

  /** The helio value of one cell: a scalar by its type; a record or repeated column as JSON text; null as JSON `null`. */
  def cellValue(f: BqField, cell: JsValue): JsValue = natural(f, cell) match {
    case JsNull                      => JsNull
    case v if f.repeated || f.nested => JsString(v.compactPrint)
    case v                           => v
  }

  /** One result row (`{f:[{v}]}`) as a helio row object keyed by column name. */
  def row(fields: Vector[BqField], tableRow: JsValue): JsObject = {
    val cells = tableRow match {
      case o: JsObject => o.fields.get("f").collect { case JsArray(c) => c }.getOrElse(Vector.empty)
      case _           => Vector.empty
    }
    // A ListMap keeps the result's column order (a plain Map over more than four columns would not).
    JsObject(ListMap(fields.zipWithIndex.map { case (f, i) =>
      f.name -> cells.lift(i).map(c => cellValue(f, c.asJsObject.fields.getOrElse("v", JsNull))).getOrElse(JsNull)
    }: _*))
  }
}
