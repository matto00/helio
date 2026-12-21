package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-527: BigQuery sends every number as a decimal string, and INT64, FLOAT64, NUMERIC, BIGNUMERIC and TIMESTAMP accept any exponent in
 *  that string. A converted cell must never expand the exponent (a huge one would take unbounded time and memory) and must never wrap
 *  silently: a value outside the type's range keeps the fallback an unparseable value already has (INT64 and TIMESTAMP the raw string,
 *  the float types null). Every case runs under a time limit. */
class BigQueryTypesBoundsSpec extends AnyWordSpec with Matchers {

  private def cell(tpe: String, raw: String): JsValue = {
    val start = System.nanoTime()
    val out   = BigQueryTypes.cellValue(BqField("c", tpe, "NULLABLE", Vector.empty), JsString(raw))
    val ms    = (System.nanoTime() - start) / 1000000
    withClue(s"$tpe $raw took $ms ms: ")(ms should be < 1000L)
    out
  }

  private val Huge = "1E2000000"
  private val Tiny = "1E-2000000"

  "INT64" should {
    "accept the whole Long range and nothing else" in {
      cell("INT64", "9223372036854775807") shouldBe JsNumber(BigDecimal("9223372036854775807"))
      cell("INT64", "-9223372036854775808") shouldBe JsNumber(BigDecimal("-9223372036854775808"))
      cell("INT64", "9223372036854775808") shouldBe JsString("9223372036854775808")
      cell("INT64", "-9223372036854775809") shouldBe JsString("-9223372036854775809")
    }
    "refuse a huge exponent without expanding it" in {
      cell("INT64", Huge) shouldBe JsString(Huge)
      cell("INT64", Tiny) shouldBe JsString(Tiny)
    }
    "keep the existing fallback for a value that does not parse" in {
      cell("INT64", "abc") shouldBe JsString("abc")
    }
  }

  "FLOAT64, NUMERIC and BIGNUMERIC" should {
    "accept every legal value, including the extremes" in {
      cell("FLOAT64", "1.7976931348623157E308") shouldBe JsNumber(BigDecimal("1.7976931348623157E308"))
      cell("FLOAT64", "4.9E-324") shouldBe JsNumber(BigDecimal("4.9E-324"))
      cell("FLOAT64", "-0.5") shouldBe JsNumber(BigDecimal("-0.5"))
      val maxBig = "578960446186580977117854925043439539266.34992332820282019728792003956564819967"
      cell("BIGNUMERIC", maxBig) shouldBe JsNumber(BigDecimal(maxBig))
      cell("NUMERIC", "99999999999999999999999999999.999999999") shouldBe JsNumber(BigDecimal("99999999999999999999999999999.999999999"))
    }
    "refuse a huge or tiny exponent with the null an unparseable value already gets" in {
      for (t <- Seq("FLOAT64", "NUMERIC", "BIGNUMERIC")) {
        cell(t, Huge) shouldBe JsNull
        cell(t, Tiny) shouldBe JsNull
      }
    }
    "keep the existing fallback for a value that does not parse" in {
      cell("FLOAT64", "NaN") shouldBe JsNull
      cell("FLOAT64", "Infinity") shouldBe JsNull
    }
  }

  "a raw string longer than any legal number" should {
    // The longest legal cell is the exact expansion of the smallest FLOAT64 (2^-1074): 751 significant digits, 1074 decimal places, 1076
    // characters (1077 with a sign). Its shortest-digits form is about 345 characters. MaxRawLength is 1200.
    val Long1M = "9" * 1000000
    "be refused for every numeric type before it is parsed, and fast" in {
      cell("INT64", Long1M) shouldBe JsString(Long1M)
      cell("FLOAT64", Long1M) shouldBe JsNull
      cell("NUMERIC", Long1M) shouldBe JsNull
      cell("BIGNUMERIC", Long1M) shouldBe JsNull
      cell("TIMESTAMP", Long1M) shouldBe JsString(Long1M)
    }
    "still accept a legal value written at the edge of the limit" in {
      val padded = "0" * 1198 + "42" // 1200 characters
      cell("INT64", padded) shouldBe JsNumber(42)
      cell("FLOAT64", padded) shouldBe JsNumber(42)
      cell("INT64", "0" + padded) shouldBe JsString("0" + padded) // 1201 characters
      // the smallest FLOAT64 in full plain decimal, and the largest
      val minPlain = "0." + "0" * 323 + "49"
      val maxPlain = "17976931348623157" + "0" * 292
      minPlain.length should be < 1200
      cell("FLOAT64", minPlain) shouldBe JsNumber(BigDecimal(minPlain))
      // the exact expansion of the smallest FLOAT64, with and without a sign
      val exact = new java.math.BigDecimal(java.lang.Double.MIN_VALUE).toPlainString
      exact.length shouldBe 1076
      cell("FLOAT64", exact) shouldBe JsNumber(BigDecimal(exact))
      cell("NUMERIC", "-" + exact) shouldBe JsNumber(BigDecimal("-" + exact))
      cell("FLOAT64", maxPlain) shouldBe JsNumber(BigDecimal(maxPlain))
    }
  }

  "TIMESTAMP" should {
    "accept years 0001 to 9999 and nothing else" in {
      cell("TIMESTAMP", "1.7E9") shouldBe JsString("2023-11-14T22:13:20Z")
      cell("TIMESTAMP", "-62135596800") shouldBe JsString("0001-01-01T00:00:00Z")
      cell("TIMESTAMP", "253402300799.999999") shouldBe JsString("9999-12-31T23:59:59.999999Z")
      cell("TIMESTAMP", "253402300800") shouldBe JsString("253402300800")
      cell("TIMESTAMP", "-62135596801") shouldBe JsString("-62135596801")
    }
    "refuse a huge exponent without expanding it or wrapping" in {
      cell("TIMESTAMP", Huge) shouldBe JsString(Huge)
      cell("TIMESTAMP", "1E19") shouldBe JsString("1E19")
    }
    "keep the existing fallback for a value that does not parse" in {
      cell("TIMESTAMP", "not-a-number") shouldBe JsString("not-a-number")
    }
  }
}
