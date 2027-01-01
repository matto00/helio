package com.helio.domain.connectors

import com.helio.domain.connectors.SqlCursorClass.{Date, Number, Timestamp, TimestampTz}
import org.scalatest.OptionValues
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.math.{BigDecimal => JBigDecimal}
import java.time.{LocalDate, LocalDateTime, OffsetDateTime, ZoneOffset}
import scala.util.Try

class SqlCursorValueSpec extends AnyWordSpec with Matchers with OptionValues {

  private def number(text: String): SqlCursorValue = SqlCursorValue.number(new JBigDecimal(text)).value

  private val whole = SqlCursorColumn(Number, integer = true)

  private def roundTrip(v: SqlCursorValue): SqlCursorValue = SqlCursorValue.parse(v.cursorClass, v.text).value

  "a column's type" should {
    "be accepted for whole and decimal numbers, dates and time stamps" in {
      Vector("int2", "int4", "int8", "serial", "bigserial", "smallserial").foreach(t =>
        SqlCursorColumn.of("postgresql", t).value shouldBe SqlCursorColumn(Number, integer = true))
      SqlCursorColumn.of("postgresql", "numeric").value shouldBe SqlCursorColumn(Number, integer = false)
      SqlCursorColumn.of("postgresql", "date").value shouldBe SqlCursorColumn(Date, integer = false)
      SqlCursorColumn.of("postgresql", "timestamp").value shouldBe SqlCursorColumn(Timestamp, integer = false)
      SqlCursorColumn.of("postgresql", "timestamptz").value shouldBe SqlCursorColumn(TimestampTz, integer = false)
      Vector("TINYINT", "SMALLINT", "MEDIUMINT", "INT", "BIGINT", "BIGINT UNSIGNED", "INT UNSIGNED ZEROFILL").foreach(t =>
        SqlCursorColumn.of("mysql", t).value shouldBe SqlCursorColumn(Number, integer = true))
      SqlCursorColumn.of("mysql", "DECIMAL UNSIGNED").value shouldBe SqlCursorColumn(Number, integer = false)
      SqlCursorColumn.of("mysql", "DATE").value shouldBe SqlCursorColumn(Date, integer = false)
      SqlCursorColumn.of("mysql", "DATETIME").value shouldBe SqlCursorColumn(Timestamp, integer = false)
      // A moment in time, unlike DATETIME: a column changed from one to the other changes its class.
      SqlCursorColumn.of("mysql", "TIMESTAMP").value shouldBe SqlCursorColumn(TimestampTz, integer = false, utcLocal = true)
    }

    "be refused for every other type" in {
      Vector("text", "varchar", "bpchar", "uuid", "float4", "float8", "money", "oid", "bool", "time", "timetz", "interval", "json", "jsonb", "bytea",
        "_int4", "bit", "").foreach(t => withClue(s"$t: ")(SqlCursorColumn.of("postgresql", t) shouldBe None))
      Vector("VARCHAR", "CHAR", "TEXT", "FLOAT", "DOUBLE", "BIT", "BOOLEAN", "TIME", "YEAR", "JSON", "BLOB", "VARBINARY", "ENUM", "").foreach(t =>
        withClue(s"$t: ")(SqlCursorColumn.of("mysql", t) shouldBe None))
    }

    "be stored as its class" in {
      Vector(Number, Date, Timestamp, TimestampTz).map(_.wire) shouldBe Vector("number", "date", "timestamp", "timestamptz")
      Vector(Number, Date, Timestamp, TimestampTz).foreach(c => SqlCursorClass.parse(c.wire).value shouldBe c)
      SqlCursorClass.parse("text") shouldBe None
    }
  }

  "a number" should {
    "have one canonical text that keeps every digit" in {
      number("100").text shouldBe "100"
      number("1.50").text shouldBe "1.5"
      number("0.000").text shouldBe "0"
      number("123456789012345678901234567890.000000000000000001").text shouldBe "123456789012345678901234567890.000000000000000001"
      number("9223372036854775808").text shouldBe "9223372036854775808"
      number("1.50") shouldBe number("1.5")
      number("1E+2") shouldBe number("100.0")
      roundTrip(number("-9223372036854775809.25")) shouldBe number("-9223372036854775809.25")
    }

    "compare by value" in {
      number("9").compare(number("10")) should be < 0
      number("9007199254740993").compare(number("9007199254740992")) should be > 0
      number("2.0").compare(number("2")) shouldBe 0
    }

    "be bound as a Long to a whole-number column when it fits, else as a decimal" in {
      number("100").parameter(whole) shouldBe java.lang.Long.valueOf(100L)
      number("9223372036854775807").parameter(whole) shouldBe java.lang.Long.valueOf(Long.MaxValue)
      number("18446744073709551615").parameter(whole) shouldBe new JBigDecimal("18446744073709551615")
      number("1.5").parameter(whole) shouldBe new JBigDecimal("1.5")
      number("100").parameter(whole.copy(integer = false)) shouldBe new JBigDecimal("100")
    }

    "be one value with one text and one parameter, however it was written" in {
      val short = number("1E+2")
      short shouldBe number("100")
      short.## shouldBe number("100.0").##
      short.compare(number("100")) shouldBe 0
      short.text shouldBe "100"
      short.parameter(whole) shouldBe java.lang.Long.valueOf(100L)
      val decimal = whole.copy(integer = false)
      // `equals` of a BigDecimal also compares the scale.
      short.parameter(decimal) shouldBe new JBigDecimal("100")
      number("0.10").parameter(decimal) shouldBe new JBigDecimal("0.1")
      number("0.000").parameter(decimal) shouldBe new JBigDecimal("0")
      number("0.000").parameter(whole) shouldBe java.lang.Long.valueOf(0L)
      number("18446744073709551610").parameter(whole) shouldBe new JBigDecimal("18446744073709551610")
      roundTrip(short) shouldBe short
    }

    "hold a large number by its few digits, however many it is written out with" in {
      val held = SqlCursorValue.parse(Number, "1E+131071").value.asInstanceOf[Product].productElement(0).asInstanceOf[JBigDecimal]
      held.precision shouldBe 1
    }

    "be read from a text as the same object as from its decimal, and refused alike" in {
      def fromDecimal(text: String) = Try(new JBigDecimal(text)).toOption.flatMap(SqlCursorValue.number)
      val accepted = Vector("100", "1E+2", "1e2", "100.00", "1.500", "-0.0010", "-1200", "0.10", "0", "-0", "0.000", "0E+5", "10E-1",
        "100000E-5", "+5", "+1.50E+3", "5.", ".50", "00100", "1E-7", "-9223372036854775809.2500")
      accepted.foreach { text =>
        withClue(s"$text: ") {
          fromDecimal(text) should not be empty
          SqlCursorValue.parse(Number, text) shouldBe fromDecimal(text)
        }
      }
      Vector("", ".", "-", "E5", "1E", "1.2.3", "1 ", "NaN").foreach { text =>
        withClue(s"$text: ")(SqlCursorValue.parse(Number, text) shouldBe None)
      }
      // Compared as booleans: a failure must not print the digits.
      val largest = Vector("9" * 131072, "-1" + "0" * 131071, "1" + "0" * 131071 + "." + "0" * 16383, "0." + "0" * 16383,
        "0." + "0" * 16382 + "1", "1E+131071", "100E+131069")
      largest.map(t => fromDecimal(t).isDefined && SqlCursorValue.parse(Number, t) == fromDecimal(t)) shouldBe largest.map(_ => true)
      // Decimals are counted as written, before any zero is taken off.
      read("1." + "0" * 16384) shouldBe None
      read("1" + "0" * 131072) shouldBe None
    }

    "be read quickly from its widest texts" in {
      val wide = Vector(
        "zeros" -> ("1" + "0" * 131071),
        "zeros and decimals" -> ("1" + "0" * 131071 + "." + "0" * 16383),
        "zeros and an exponent" -> ("1" + "0" * 100000 + "E+31071"),
        "a zero" -> ("0." + "0" * 16383),
        "different digits" -> ("123456789" * 14564).take(131072))
      wide.foreach { case (name, text) =>
        val started = System.nanoTime()
        SqlCursorValue.parse(Number, text).isDefined shouldBe true
        withClue(s"$name: ")((System.nanoTime() - started) / 1000000 should be < 1000L)
      }
    }

    // Lengths, not texts, are compared: a failure must not print the digits.
    def read(text: String): Option[Int] = SqlCursorValue.parse(Number, text).map(_.text.length)

    "be read up to the largest PostgreSQL numeric on both sides" in {
      val largest = "-" + "9" * 131072 + "." + "9" * 16383
      SqlCursorValue.parse(Number, largest).map(_.text == largest) shouldBe Some(true)
      read("1E+131071") shouldBe Some(131072)
      read("1E-16383") shouldBe Some(16385)
      read("0." + "0" * 16383) shouldBe Some(1)
    }

    "not be read with more digits before the point than a database holds" in {
      read("1E+131072") shouldBe None
    }

    "not be read with more decimals than a database holds" in {
      read("1E-16384") shouldBe None
      read("0E-16384") shouldBe None
    }

    "not be read from a longer text than the largest value has" in {
      read("0" * 147457 + "1") shouldBe None
    }

    "not be read from NaN or infinity" in {
      Vector("NaN", "Infinity", "-Infinity", "infinity", "-infinity").foreach(t => SqlCursorValue.parse(Number, t) shouldBe None)
    }
  }

  "a date or a time stamp" should {
    "keep microseconds through its text" in {
      val at     = LocalDateTime.of(2026, 1, 1, 10, 0, 0, 123456000)
      val value  = SqlCursorValue.timestamp(at).value
      val after  = SqlCursorValue.timestamp(at.plusNanos(1000)).value
      value.text shouldBe "2026-01-01T10:00:00.123456"
      roundTrip(value) shouldBe value
      value.compare(after) should be < 0
      value.parameter(SqlCursorColumn(Timestamp, integer = false)) shouldBe at
      SqlCursorValue.timestamp(LocalDateTime.of(2026, 1, 1, 10, 0)).value.text shouldBe "2026-01-01T10:00:00"
    }

    "compare a time stamp with a zone as an instant, whatever offset it came with" in {
      val inBerlin = OffsetDateTime.of(2026, 3, 29, 3, 0, 0, 5000, ZoneOffset.ofHours(2))
      val inUtc    = OffsetDateTime.of(2026, 3, 29, 1, 0, 0, 5000, ZoneOffset.UTC)
      val a        = SqlCursorValue.timestampTz(inBerlin).value
      a shouldBe SqlCursorValue.timestampTz(inUtc).value
      a.text shouldBe "2026-03-29T01:00:00.000005Z"
      roundTrip(a) shouldBe a
      a.parameter(SqlCursorColumn(TimestampTz, integer = false)) shouldBe inUtc
      a.parameter(SqlCursorColumn(TimestampTz, integer = false, utcLocal = true)) shouldBe inUtc.toLocalDateTime
      a.compare(SqlCursorValue.timestampTz(inUtc.plusNanos(1000)).value) should be < 0
    }

    "hold dates of any year" in {
      val value = SqlCursorValue.date(LocalDate.of(12000, 2, 3)).value
      roundTrip(value) shouldBe value
      value.compare(SqlCursorValue.date(LocalDate.of(2026, 1, 1)).value) should be > 0
      value.parameter(SqlCursorColumn(Date, integer = false)) shouldBe LocalDate.of(12000, 2, 3)
    }

    "not hold the values a driver gives for infinity" in {
      Vector(LocalDate.MAX, LocalDate.MIN).foreach(SqlCursorValue.date(_) shouldBe None)
      Vector(LocalDateTime.MAX, LocalDateTime.MIN).foreach(SqlCursorValue.timestamp(_) shouldBe None)
      Vector(OffsetDateTime.MAX, OffsetDateTime.MIN).foreach(SqlCursorValue.timestampTz(_) shouldBe None)
      Vector(Date, Timestamp, TimestampTz).foreach(c => SqlCursorValue.parse(c, "infinity") shouldBe None)
    }
  }
}
