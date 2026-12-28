package com.helio.domain.connectors

import com.helio.domain.model.{DataFieldType, InferredField, InferredSchema}
import spray.json._

import java.time.format.{DateTimeFormatter, ResolverStyle}
import java.time.{LocalDateTime, OffsetDateTime, ZoneOffset}
import java.util.Locale
import scala.util.Try

/** HEL-542 D9: one column of a result's `rowType`. */
private[connectors] final case class SfColumn(name: String, tpe: String, nullable: Boolean, scale: Int) {
  val kind: String = tpe.toLowerCase(Locale.ROOT)
}

/** The Snowflake -> helio type mapping and the reading of the wire text of a cell. The request names the text format of dates, times and
 *  timestamps (`SnowflakeStatements`), and only that form is converted: any other text stays as it is, never a guessed date. */
private[connectors] object SnowflakeTypes {

  private val TimestampKinds = Set("timestamp_ltz", "timestamp_ntz", "timestamp_tz")
  private val FloatKinds     = Set("real", "decfloat")

  def dataType(c: SfColumn): DataFieldType = c.kind match {
    case "fixed" if c.scale == 0         => DataFieldType.IntegerType
    case "fixed"                         => DataFieldType.FloatType
    case k if FloatKinds.contains(k)     => DataFieldType.FloatType
    case "boolean"                       => DataFieldType.BooleanType
    case k if TimestampKinds.contains(k) => DataFieldType.TimestampType
    case _                               => DataFieldType.StringType
  }

  def inferredSchema(columns: Vector[SfColumn]): InferredSchema =
    InferredSchema(columns.map(c => InferredField(c.name, c.name, dataType(c), c.nullable)), observedRowCount = None)

  private val LocalPattern = "uuuu-MM-dd'T'HH:mm:ss.SSSSSSSSS"
  private val Zoned        = DateTimeFormatter.ofPattern(LocalPattern + "XXX", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
  private val Zoneless     = DateTimeFormatter.ofPattern(LocalPattern, Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
  private val TimeText     = "([01][0-9]|2[0-3]):([0-5][0-9]):([0-5][0-9])\\.([0-9]{9})".r

  private def time(raw: String): JsValue = raw match {
    case TimeText(h, m, s, fraction) =>
      val kept = fraction.reverse.dropWhile(_ == '0').reverse
      JsString(if (kept.isEmpty) s"$h:$m:$s" else s"$h:$m:$s.$kept")
    case _ => JsString(raw)
  }

  private def boolean(raw: String): JsValue =
    if (raw == "1" || raw.equalsIgnoreCase("true")) JsTrue
    else if (raw == "0" || raw.equalsIgnoreCase("false")) JsFalse
    else JsString(raw)

  /** The helio value of one cell's text; `null` is a SQL null. Number bounds are `BigQueryTypes`'. */
  def value(c: SfColumn, raw: String): JsValue =
    if (raw == null) JsNull
    else
      dataType(c) match {
        case DataFieldType.IntegerType => BigQueryTypes.int64(raw).map(JsNumber(_)).getOrElse(JsString(raw))
        case DataFieldType.FloatType   => BigQueryTypes.numeric(raw).map(JsNumber(_)).getOrElse(JsNull)
        case DataFieldType.BooleanType => boolean(raw)
        case DataFieldType.TimestampType =>
          val parsed =
            if (c.kind == "timestamp_ntz") Try(LocalDateTime.parse(raw, Zoneless).toInstant(ZoneOffset.UTC))
            else Try(OffsetDateTime.parse(raw, Zoned).toInstant)
          JsString(parsed.map(_.toString).getOrElse(raw))
        case _ => if (c.kind == "time") time(raw) else JsString(raw)
      }
}
