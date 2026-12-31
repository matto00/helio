package com.helio.domain.connectors

import java.math.{BigDecimal => JBigDecimal}
import java.time.format.DateTimeFormatter.{ISO_LOCAL_DATE, ISO_LOCAL_DATE_TIME, ISO_OFFSET_DATE_TIME}
import java.time.{LocalDate, LocalDateTime, OffsetDateTime, ZoneOffset}
import scala.util.Try

/** HEL-2279 D4: the kinds of column that can show which rows are new. `wire` is what `source_row_state.cursor_class` holds. */
sealed abstract class SqlCursorClass(val wire: String)

object SqlCursorClass {
  case object Number      extends SqlCursorClass("number")
  case object Date        extends SqlCursorClass("date")
  case object Timestamp   extends SqlCursorClass("timestamp")
  case object TimestampTz extends SqlCursorClass("timestamptz")

  def parse(wire: String): Option[SqlCursorClass] = Vector(Number, Date, Timestamp, TimestampTz).find(_.wire == wire)
}

/** A cursor column's class, and what decides how a value of it is bound: `integer` for a whole-number column, `utcLocal` for a
 *  mysql `TIMESTAMP`, which is a moment in time but takes the local date and time of it in the sync's UTC session. */
final case class SqlCursorColumn(cursorClass: SqlCursorClass, integer: Boolean, utcLocal: Boolean = false)

object SqlCursorColumn {
  import SqlCursorClass._

  private val Whole   = SqlCursorColumn(Number, integer = true)
  private val Decimal = SqlCursorColumn(Number, integer = false)

  private val postgres: Map[String, SqlCursorColumn] =
    Vector("int2", "int4", "int8", "smallserial", "serial", "bigserial").map(_ -> Whole).toMap ++ Map(
      "numeric"     -> Decimal,
      "date"        -> SqlCursorColumn(Date, integer = false),
      "timestamp"   -> SqlCursorColumn(Timestamp, integer = false),
      "timestamptz" -> SqlCursorColumn(TimestampTz, integer = false))

  // mysql `TIMESTAMP` is a moment in time and `DATETIME` a local one: two classes, so that a column changed from one to the other is
  // refused instead of its stored value being read as the other.
  private val mysql: Map[String, SqlCursorColumn] =
    Vector("TINYINT", "SMALLINT", "MEDIUMINT", "INT", "BIGINT").map(_ -> Whole).toMap ++ Map(
      "DECIMAL"   -> Decimal,
      "DATE"      -> SqlCursorColumn(Date, integer = false),
      "DATETIME"  -> SqlCursorColumn(Timestamp, integer = false),
      "TIMESTAMP" -> SqlCursorColumn(TimestampTz, integer = false, utcLocal = true))

  /** `typeName` is the driver's `getColumnTypeName`. `None`: a column of this type cannot be a cursor. */
  def of(dialect: String, typeName: String): Option[SqlCursorColumn] =
    if (dialect == "mysql") mysql.get(typeName.stripSuffix(" ZEROFILL").stripSuffix(" UNSIGNED"))
    else postgres.get(typeName)
}

/** One value of a cursor column. Equal values are equal objects. */
sealed trait SqlCursorValue {
  def cursorClass: SqlCursorClass

  /** The canonical text `source_row_state.cursor_value` holds; no digit and no microsecond is lost. */
  def text: String

  /** Both values must be of one class. */
  def compare(other: SqlCursorValue): Int

  /** What is bound to the query's parameter: the column's own type, so that an index on it is used. */
  def parameter(column: SqlCursorColumn): AnyRef
}

object SqlCursorValue {

  private final case class NumberValue(value: JBigDecimal) extends SqlCursorValue {
    def cursorClass: SqlCursorClass = SqlCursorClass.Number
    def text: String                = value.toPlainString
    def compare(other: SqlCursorValue): Int = other match {
      case NumberValue(o) => value.compareTo(o)
      case o              => mixed(this, o)
    }
    def parameter(column: SqlCursorColumn): AnyRef =
      if (!column.integer) value else Try(java.lang.Long.valueOf(value.longValueExact)).getOrElse(value)
  }

  private final case class DateValue(value: LocalDate) extends SqlCursorValue {
    def cursorClass: SqlCursorClass = SqlCursorClass.Date
    def text: String                = ISO_LOCAL_DATE.format(value)
    def compare(other: SqlCursorValue): Int = other match {
      case DateValue(o) => value.compareTo(o)
      case o            => mixed(this, o)
    }
    def parameter(column: SqlCursorColumn): AnyRef = value
  }

  private final case class TimestampValue(value: LocalDateTime) extends SqlCursorValue {
    def cursorClass: SqlCursorClass = SqlCursorClass.Timestamp
    def text: String                = ISO_LOCAL_DATE_TIME.format(value)
    def compare(other: SqlCursorValue): Int = other match {
      case TimestampValue(o) => value.compareTo(o)
      case o                 => mixed(this, o)
    }
    def parameter(column: SqlCursorColumn): AnyRef = value
  }

  /** Held in UTC, so that equal instants are equal. */
  private final case class TimestampTzValue(value: OffsetDateTime) extends SqlCursorValue {
    def cursorClass: SqlCursorClass = SqlCursorClass.TimestampTz
    def text: String                = ISO_OFFSET_DATE_TIME.format(value)
    def compare(other: SqlCursorValue): Int = other match {
      case TimestampTzValue(o) => value.compareTo(o)
      case o                   => mixed(this, o)
    }
    def parameter(column: SqlCursorColumn): AnyRef = if (column.utcLocal) value.toLocalDateTime else value
  }

  private def mixed(a: SqlCursorValue, b: SqlCursorValue): Nothing =
    throw new IllegalArgumentException(s"cannot compare a ${a.cursorClass.wire} with a ${b.cursorClass.wire}")

  def number(value: JBigDecimal): SqlCursorValue = {
    val stripped = value.stripTrailingZeros
    NumberValue(if (stripped.scale < 0) stripped.setScale(0) else stripped)
  }

  // `None` for the values the PostgreSQL driver hands out for `infinity` and `-infinity`.
  def date(value: LocalDate): Option[SqlCursorValue] =
    Option.when(value != LocalDate.MAX && value != LocalDate.MIN)(DateValue(value))

  def timestamp(value: LocalDateTime): Option[SqlCursorValue] =
    Option.when(value != LocalDateTime.MAX && value != LocalDateTime.MIN)(TimestampValue(value))

  def timestampTz(value: OffsetDateTime): Option[SqlCursorValue] =
    Option.when(value != OffsetDateTime.MAX && value != OffsetDateTime.MIN)(
      TimestampTzValue(value.withOffsetSameInstant(ZoneOffset.UTC)))

  /** Reads a stored [[SqlCursorValue.text]]. `None` also for `NaN` and infinity, which are no value to read on from. */
  def parse(cursorClass: SqlCursorClass, text: String): Option[SqlCursorValue] = cursorClass match {
    case SqlCursorClass.Number      => Try(number(new JBigDecimal(text))).toOption
    case SqlCursorClass.Date        => Try(LocalDate.parse(text)).toOption.flatMap(date)
    case SqlCursorClass.Timestamp   => Try(LocalDateTime.parse(text)).toOption.flatMap(timestamp)
    case SqlCursorClass.TimestampTz => Try(OffsetDateTime.parse(text)).toOption.flatMap(timestampTz)
  }
}
