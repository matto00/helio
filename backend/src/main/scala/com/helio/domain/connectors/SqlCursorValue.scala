package com.helio.domain.connectors

import java.math.{BigInteger, BigDecimal => JBigDecimal}
import java.sql.{ResultSetMetaData, Types}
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

  /** `typeName` is the database's name of the type. `None`: a column of this type cannot be a cursor. */
  def of(dialect: String, typeName: String): Option[SqlCursorColumn] =
    if (dialect == "mysql") mysql.get(typeName.stripSuffix(" ZEROFILL").stripSuffix(" UNSIGNED"))
    else postgres.get(typeName)

  /** The column at `index` of a result, told from what its driver holds already. */
  def at(dialect: String, meta: ResultSetMetaData, index: Int): Option[SqlCursorColumn] =
    of(dialect, if (dialect == "mysql") meta.getColumnTypeName(index) else postgresTypeName(meta, index))

  /** A time stamp's display size less its scale is 22 to 24 without a zone, and 6 more with one. */
  private val ZonedWidth = 26

  /** The PostgreSQL driver's `getColumnTypeName` sends a catalogue query of its own, so the name is told from the JDBC type, which
   *  these types share with no other, but for `int8` with `oid` (told by precision) and the two time stamps (told by width). A
   *  `serial` is its integer type here, and a domain arrives as its base type. */
  private def postgresTypeName(meta: ResultSetMetaData, index: Int): String = meta.getColumnType(index) match {
    case Types.SMALLINT                               => "int2"
    case Types.INTEGER                                => "int4"
    case Types.BIGINT if meta.getPrecision(index) == 19 => "int8"
    case Types.NUMERIC                                => "numeric"
    case Types.DATE                                   => "date"
    case Types.TIMESTAMP =>
      if (meta.getColumnDisplaySize(index) - meta.getScale(index) < ZonedWidth) "timestamp" else "timestamptz"
    case _ => ""
  }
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
    def parameter(column: SqlCursorColumn): AnyRef = {
      // Bound with no exponent: `100`, never `1E+2`.
      def written = if (value.scale < 0) value.setScale(0) else value
      if (!column.integer) written else Try(java.lang.Long.valueOf(value.longValueExact)).getOrElse(written)
    }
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

  // HEL-2279 D4: the digits before and after the point of a PostgreSQL `numeric`, the widest column allowed.
  private val MaxWholeDigits = 131072
  private val MaxDecimals    = 16383
  private val MaxNumberText  = MaxWholeDigits + MaxDecimals + 2 // the sign and the point

  private def holds(wholeDigits: Long, decimals: Long): Boolean = wholeDigits <= MaxWholeDigits && decimals <= MaxDecimals

  /** `None` for more digits than a database holds. Size is judged before any digit is written out. Stripped is the one form of a
   *  number, so equal values are equal objects, and it is held without writing its zeros out. */
  def number(value: JBigDecimal): Option[SqlCursorValue] = {
    val scale = value.scale.toLong
    val whole = if (value.signum == 0) 1L else value.precision.toLong - scale
    Option.when(holds(whole, scale))(NumberValue(value.stripTrailingZeros))
  }

  /** Sign, digits before the point, digits after it, exponent. */
  private val NumberText = """([+-]?)(\d*)(?:\.(\d*))?(?:[eE]([+-]?\d+))?""".r

  /** As [[number]] of the text's decimal, with the trailing zeros taken off the text first: `stripTrailingZeros` divides once for
   *  each zero, which is slow for long runs of zeros. */
  private def parseNumber(text: String): Option[SqlCursorValue] = text match {
    case NumberText(sign, whole, after, power) =>
      val fraction = Option(after).getOrElse("")
      val digits   = whole + fraction
      Option(power).fold(Option(0))(_.toIntOption).filter(_ => digits.nonEmpty).flatMap { exponent =>
        val scale = fraction.length.toLong - exponent // of the number as written
        val first = digits.indexWhere(_ != '0')
        if (first < 0) Option.when(holds(1L, scale))(NumberValue(JBigDecimal.ZERO))
        else
          Option.when(holds(digits.length - first - scale, scale)) {
            val end = digits.lastIndexWhere(_ != '0') + 1
            NumberValue(new JBigDecimal(new BigInteger(sign + digits.substring(first, end)), (scale - (digits.length - end)).toInt))
          }
      }
    case _ => None
  }

  // `None` for the values the PostgreSQL driver hands out for `infinity` and `-infinity`.
  def date(value: LocalDate): Option[SqlCursorValue] =
    Option.when(value != LocalDate.MAX && value != LocalDate.MIN)(DateValue(value))

  def timestamp(value: LocalDateTime): Option[SqlCursorValue] =
    Option.when(value != LocalDateTime.MAX && value != LocalDateTime.MIN)(TimestampValue(value))

  def timestampTz(value: OffsetDateTime): Option[SqlCursorValue] =
    Option.when(value != OffsetDateTime.MAX && value != OffsetDateTime.MIN)(
      TimestampTzValue(value.withOffsetSameInstant(ZoneOffset.UTC)))

  /** Reads a stored [[SqlCursorValue.text]] or a driver's text of a number. `None` also for `NaN` and infinity, which are no value
   *  to read on from, and for a number with more digits than a database holds. */
  def parse(cursorClass: SqlCursorClass, text: String): Option[SqlCursorValue] = cursorClass match {
    case SqlCursorClass.Number =>
      Option.when(text.length <= MaxNumberText)(text).flatMap(parseNumber)
    case SqlCursorClass.Date        => Try(LocalDate.parse(text)).toOption.flatMap(date)
    case SqlCursorClass.Timestamp   => Try(LocalDateTime.parse(text)).toOption.flatMap(timestamp)
    case SqlCursorClass.TimestampTz => Try(OffsetDateTime.parse(text)).toOption.flatMap(timestampTz)
  }
}
