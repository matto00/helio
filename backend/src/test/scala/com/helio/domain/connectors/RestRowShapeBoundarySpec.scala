package com.helio.domain.connectors

import com.helio.domain.model.RowShape
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.math.{BigDecimal => JavaBigDecimal}

/** Exactly at each header-row bound a read loads (the refusals one step over are in [[RestRowShapeLimitsSpec]]), and a number's text is
 *  what it was before the bounds. */
class RestRowShapeBoundarySpec extends AnyWordSpec with Matchers {

  private val EmptyRow = JsArray.empty

  private def shapedOf(header: Vector[JsValue], rows: Vector[JsValue], maxRows: Int = Int.MaxValue): Either[String, RowsRead] =
    RestRootSelector.bounded(JsObject("values" -> JsArray(JsArray(header) +: rows)), Some("values"), Some(RowShape.HeaderRow), maxRows)

  private def text(name: String): JsValue = JsString(name)

  private def columns(count: Int): Vector[JsValue] = (1 to count).map(i => text(s"c$i")).toVector

  "a header at each bound" should {
    "load with 1000 columns and the most rows the cell budget allows (750)" in {
      val read = shapedOf(columns(1000), Vector.fill(750)(EmptyRow)).toOption.get
      read.rows.size shouldBe 750
      read.available shouldBe 750L
    }

    "load with a 1000-character name, and refuse one more character" in {
      shapedOf(Vector(text("n" * 1000)), Vector(EmptyRow)).isRight shouldBe true
      shapedOf(Vector(text("n" * 1001)), Vector(EmptyRow)).isLeft shouldBe true
    }

    "count a name's length after trimming" in {
      shapedOf(Vector(text(" " * 50 + "n" * 1000 + " " * 50)), Vector(EmptyRow)).isRight shouldBe true
    }

    "load with a number whose plain text is 1000 characters, and refuse 1001" in {
      shapedOf(Vector(JsNumber(BigDecimal("1E+999"))), Vector(EmptyRow)).map(_.rows.head.asJsObject.fields.keys.head.length) shouldBe Right(1000)
      shapedOf(Vector(JsNumber(BigDecimal("1E+1000"))), Vector(EmptyRow)).isLeft shouldBe true
    }

    "load with eight names sharing one hash code, and refuse nine" in {
      val blocks = Vector("Aa", "BB")
      val same   = (for (a <- blocks; b <- blocks; c <- blocks; d <- blocks) yield a + b + c + d).distinct
      shapedOf(same.take(8).map(text), Vector(EmptyRow)).isRight shouldBe true
      shapedOf(same.take(9).map(text), Vector(EmptyRow)).isLeft shouldBe true
    }

    "load at exactly the header text bound (2 names of 512 characters over 16384 rows), and refuse one character more" in {
      def header(second: Int) = Vector(text("a" * 512), text("b" * second))
      shapedOf(header(512), Vector.fill(16384)(EmptyRow)).map(_.rows.size) shouldBe Right(16384)
      shapedOf(header(513), Vector.fill(16384)(EmptyRow)).isLeft shouldBe true
    }

    "build only the rows the limit allows and report the reply's count, so a long reply loads" in {
      val read = shapedOf(columns(700), Vector.fill(2000)(EmptyRow), maxRows = 1000).toOption.get
      read.rows.size shouldBe 1000
      read.available shouldBe 2000L
    }

    "load 900 columns over 500 rows at a row limit of 25000" in {
      val read = shapedOf(columns(900), Vector.fill(500)(EmptyRow), maxRows = 25000).toOption.get
      (read.rows.size, read.available) shouldBe ((500, 500L))
    }
  }

  "a numeric header cell" should {
    def nameOf(n: String): String = shapedOf(Vector(JsNumber(BigDecimal(n))), Vector(EmptyRow)).toOption.get.rows.head.asJsObject.fields.keys.head

    "keep its plain text" in {
      nameOf("2024") shouldBe "2024"
      nameOf("1E+3") shouldBe "1000"
      nameOf("2.50") shouldBe "2.50"
      nameOf("-5") shouldBe "-5"
      nameOf("0.000123") shouldBe "0.000123"
      nameOf("1E-800").length shouldBe 802
    }

    "have a plain length that equals toPlainString's over every sign, scale and zero case" in {
      val values = Seq("0", "0.0", "0.00", "0E+3", "0E-5", "1", "-1", "9", "10", "100", "1E+3", "-1E+3", "12345", "-12345", "1.5", "-1.5", "0.5", "-0.5",
        "0.05", "123.456", "-123.456", "0.000123", "1.5E-7", "-1.5E-7", "12345678901234567890.123", "2.50", "1E-30", "1E+30", "-9.99E+12", "100.00")
      values.foreach { v =>
        val n = new JavaBigDecimal(v)
        withClue(v)(RestRowShape.plainLength(n) shouldBe n.toPlainString.length.toLong)
      }
    }
  }
}
