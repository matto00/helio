package com.helio.domain.engine

import com.helio.testsupport.AllocationProbe
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** A client's `rowCap` / `maxResponseBytes` is range-checked without expanding the number, whatever its exponent. */
class SourceReadLimitsHugeExponentSpec extends AnyWordSpec with Matchers {

  private val Huge = JsNumber(BigDecimal("1E+10000000"))

  "parseRowCap and parseMaxResponseBytes" should {
    "refuse a number with a huge exponent without allocating its digits" in {
      val ((rowCap, bytesCap), allocated) = AllocationProbe.onThisThread((SourceReadLimits.parseRowCap(Huge), SourceReadLimits.parseMaxResponseBytes(Huge)))
      rowCap.isLeft shouldBe true
      bytesCap.isLeft shouldBe true
      withClue(s"allocated $allocated bytes: ") { allocated should be < 1024L * 1024L }
    }

    "refuse a tiny fraction and a negative exponent the same way, cheaply (guard: passes today)" in {
      val tiny = JsNumber(BigDecimal("1E-10000000"))
      val (results, allocated) = AllocationProbe.onThisThread((SourceReadLimits.parseRowCap(tiny), SourceReadLimits.parseMaxResponseBytes(tiny)))
      results._1.isLeft shouldBe true
      results._2.isLeft shouldBe true
      withClue(s"allocated $allocated bytes: ") { allocated should be < 1024L * 1024L }
    }

    "keep reading ordinary whole numbers, including ones written with an exponent (guard: passes today)" in {
      SourceReadLimits.parseRowCap(JsNumber(25)) shouldBe Right(25)
      SourceReadLimits.parseRowCap(JsNumber(BigDecimal("1E+3"))) shouldBe Right(1000)
      SourceReadLimits.parseRowCap(JsNumber(BigDecimal("2.0"))) shouldBe Right(2)
      SourceReadLimits.parseRowCap(JsNumber(BigDecimal("2.5"))).isLeft shouldBe true
      SourceReadLimits.parseRowCap(JsNumber(BigDecimal("3000000000"))).isLeft shouldBe true
      SourceReadLimits.parseMaxResponseBytes(JsNumber(BigDecimal("3000000000"))) shouldBe Right(3000000000L)
      SourceReadLimits.parseMaxResponseBytes(JsNumber(BigDecimal("1E+19"))).isLeft shouldBe true
      SourceReadLimits.parseMaxResponseBytes(JsString("5")).isLeft shouldBe true
    }
  }
}
