package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{DataFieldType, InferredField, InferredSchema}
import spray.json._

import java.math.{BigDecimal => JavaBigDecimal}
import java.time.Instant
import scala.collection.immutable.VectorMap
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

  /** The read-limit refusal when more than `MaxSameHashNames` names share one hash code among the columns, or among the sub-fields of any
   *  record at any depth (each record is judged on its own). Checked once per read, before any row is built; no column count is bounded. */
  def sameHashRefusal(fields: Vector[BqField]): Option[String] =
    if (SourceReadLimits.tooManySameHash(fields.map(_.name)) || fields.exists(f => sameHashRefusal(f.fields).isDefined)) Some(SourceReadLimits.HeaderSameHashMessage)
    else None

  def inferredSchema(fields: Vector[BqField], observedRowCount: Option[Long]): InferredSchema =
    InferredSchema(fields.map(f => InferredField(f.name, f.name, dataType(f), f.nullable)), observedRowCount = observedRowCount)

  /** A TIMESTAMP is epoch seconds as a decimal string, often scientific (`1.7E9`): parsed with BigDecimal, rendered ISO-8601 UTC. */
  private def timestamp(raw: String): JsValue =
    micros(raw).fold(JsString(raw): JsValue) { m =>
      JsString(Instant.ofEpochSecond(Math.floorDiv(m, 1000000L), Math.floorMod(m, 1000000L) * 1000L).toString)
    }

  // BigQuery sends numbers as decimal strings that may carry ANY exponent (`1E1000000000`) or any number of digits. Two bounds apply:
  // the raw string's length is checked first (so parsing cost, which grows with the square of the digit count, is capped), then each type
  // is bounded on the parsed value's precision and magnitude, read from the unscaled digits and the scale, so an exponent is never
  // expanded and nothing wraps in a `toLong`. A value outside the bounds gets the fallback an unparseable value gets.

  /** The longest raw string parsed. The longest legal cell is the exact plain expansion of the smallest FLOAT64 (2^-1074): 751 significant
   *  digits and 1074 decimal places, so 1076 characters (1077 with a sign). Its shortest-digits form is about 345 characters, the largest
   *  FLOAT64 is about 330 and a BIGNUMERIC about 80; exponent forms are shorter still. 1200 holds all of them with room for whitespace, and
   *  matches `numeric`'s 800-digit precision bound (751 digits fit). */
  private val MaxRawLength = 1200

  /** The number of integer digits (negative for a value below 0.1): precision minus scale, as a Long so a huge scale cannot overflow. */
  private def magnitude(d: JavaBigDecimal): Long = d.precision.toLong - d.scale.toLong

  /** Every numeric cell is parsed here, and only here: an over-long string is refused before `trim` and before the BigDecimal is built. */
  private def parsed(raw: String): Option[JavaBigDecimal] =
    if (raw.length > MaxRawLength) None else Try(new JavaBigDecimal(raw.trim)).toOption

  /** INT64: a whole number inside the Long range (at most 19 integer digits, checked before any expansion). */
  private[connectors] def int64(raw: String): Option[BigDecimal] =
    parsed(raw).filter(d => d.signum == 0 || (magnitude(d) >= 1 && magnitude(d) <= 19)).flatMap { d =>
      Try(d.longValueExact).toOption.map(l => BigDecimal(l))
    }

  /** FLOAT64 / NUMERIC / BIGNUMERIC: up to 800 significant digits and 400 integer digits either way, which holds every FLOAT64 (about 1.8E308 down
   *  to 4.9E-324) and every BIGNUMERIC (76.76 digits) value. */
  private[connectors] def numeric(raw: String): Option[BigDecimal] =
    parsed(raw).filter(d => d.precision <= 800 && magnitude(d).abs <= 400).map(d => BigDecimal(d))

  /** TIMESTAMP: epoch seconds as microseconds, inside years 0001-9999. Below a microsecond (magnitude under -6) the value truncates to 0 without expanding. */
  private def micros(raw: String): Option[Long] =
    parsed(raw).flatMap { d =>
      val m = magnitude(d)
      if (d.signum == 0 || m < -6) Some(0L)
      else if (m > 13 || d.precision > 60) None
      else Some(d.movePointRight(6).toBigInteger).map(_.longValue).filter(v => v >= MinMicros && v <= MaxMicros)
    }

  private val MinMicros = -62135596800000000L // 0001-01-01T00:00:00Z
  private val MaxMicros = 253402300799999999L // 9999-12-31T23:59:59.999999Z

  private def scalar(tpe: String, raw: String): JsValue = tpe.toUpperCase match {
    case "INT64" | "INTEGER"                            => int64(raw).map(JsNumber(_)).getOrElse(JsString(raw))
    case "FLOAT64" | "FLOAT" | "NUMERIC" | "BIGNUMERIC" => numeric(raw).map(JsNumber(_)).getOrElse(JsNull)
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
    // A VectorMap keeps the result's column order (a plain Map over more than four columns would not) and hashes its keys, so a row of many
    // columns is not built in quadratic time as a ListMap's was.
    JsObject(VectorMap.from(fields.iterator.zipWithIndex.map { case (f, i) =>
      f.name -> cells.lift(i).map(c => cellValue(f, c.asJsObject.fields.getOrElse("v", JsNull))).getOrElse(JsNull)
    }))
  }
}
