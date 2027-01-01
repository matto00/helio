package com.helio.services.sources

import com.helio.domain.connectors.{SqlReadCaps, SqlSyncCharge}
import com.helio.domain.engine.{SourceReadLimits, StoredRowsPrice}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2279: what a sync charges for the texts and values it keeps, and that a row it admits can be read back. */
class SqlSyncChargeSpec extends AnyWordSpec with Matchers {

  private val Payload = SqlSyncCharge.PayloadTextBytes

  private def row(fields: (String, JsValue)*): Map[String, JsValue] = Map(fields: _*)

  "the charge of a row's texts" should {
    "count the row as it is written, once for its own text and once for its part of the payload" in {
      val plain = row("a" -> JsString("x\"\n"), "b" -> JsNull, "c" -> JsBoolean(true))
      val chars = JsObject(plain).compactPrint.length.toLong
      // A control character is counted as its longest form, a `null` or `true` as `false`.
      SqlSyncCharge.rowTexts(plain, Payload) should (be >= 3 * chars and be <= 3 * (chars + 12))
    }

    "count two bytes a character once one character, of a name or a text, is outside Latin-1" in {
      val narrow = SqlSyncCharge.rowTexts(row("a" -> JsString("é" * 10)), Payload)
      SqlSyncCharge.rowTexts(row("a" -> JsString("é" * 9 + "’")), Payload) shouldBe narrow / 3 * 4
      SqlSyncCharge.rowTexts(row("’" -> JsString("é" * 10)), Payload) shouldBe narrow / 3 * 4
    }

    "count a number at its longest text, and what it keeps once written" in {
      val one = SqlSyncCharge.rowTexts(row("a" -> JsNumber(1)), Payload)
      one shouldBe 3 * (2 + 3 + 2 + 24) + 64
      SqlSyncCharge.rowTexts(row("a" -> JsNumber(BigDecimal("-1.7976931348623157E+308"))), Payload) shouldBe one
    }

    "count every buffer of a row that is a payload by itself" in {
      val text = row("a" -> JsString("x" * 100)) // 109 characters as counted
      SqlSyncCharge.rowTexts(text, 109) shouldBe 3 * 109
      SqlSyncCharge.rowTexts(text, 108) shouldBe 6 * 109
    }

    "count a cursor value by the bytes of its cell" in {
      SqlSyncCharge.cursorValue(new Array[Byte](300)) shouldBe 500
      SqlSyncCharge.cursorValue(null) shouldBe 200
    }
  }

  "the largest row a sync admits" should {
    // The limits of production, all divided by 1024, so the longest row admitted is a few thousand characters.
    val Scale   = 1024L
    val payload = Payload / Scale
    val budget  = SqlReadCaps.default.budgetBytes / Scale
    val pool    = SourceReadLimits.SourceRowsPoolBytes / Scale

    def longest(make: Int => Map[String, JsValue], reserve: Long): Int = {
      def admitted(n: Int): Boolean = {
        val cells = make(n).values.map {
          case JsString(s) => SourceReadLimits.sqlStringBytes(s.length)
          case _: JsNumber => SourceReadLimits.SqlNumberBytes
          case _           => SourceReadLimits.SqlValueOverheadBytes
        }.sum
        SourceReadLimits.sqlRowBytes(cells) + SqlSyncCharge.rowTexts(make(n), payload) + reserve <= budget
      }
      var (low, high) = (0, 200000)
      while (low < high) { val mid = (low + high + 1) / 2; if (admitted(mid)) low = mid else high = mid - 1 }
      low
    }

    val shapes: Vector[(String, Int => Map[String, JsValue])] = Vector(
      "ASCII"           -> (n => row("t" -> JsString("x" * n))),
      "Latin-1"         -> (n => row("t" -> JsString("é" * n))),
      "two bytes"       -> (n => row("t" -> JsString("ж" * n))),
      "three bytes"     -> (n => row("t" -> JsString("中" * n))),
      "surrogate pairs" -> (n => row("t" -> JsString("😀" * (n / 2)))),
      "quotes"          -> (n => row("t" -> JsString("\"" * n))),
      "controls"        -> (n => row("t" -> JsString("\u0001" * n))),
      "wide controls"   -> (n => row("t" -> JsString("中" + "\u0001" * n))),
      "many columns"    -> (n => row((1 to 20).map(i => s"c$i" -> JsString("é" * (n / 20))): _*))
    )

    Vector("postgresql", "mysql").foreach { dialect =>
      s"be priced below what a later read of it may claim, on $dialect" in shapes.foreach { case (name, make) =>
        val n     = longest(make, SqlReadCaps.default.driverReserve(dialect) / Scale)
        val price = StoredRowsPrice.textClaim(s"[${JsObject(make(n)).compactPrint}]")
        withClue(s"$name, $n characters: ") {
          n should be > 1000
          price should be <= pool
        }
      }
    }
  }
}
