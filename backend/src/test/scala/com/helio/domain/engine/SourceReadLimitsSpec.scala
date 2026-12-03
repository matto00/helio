package com.helio.domain.engine

import com.helio.api.protocols.sources.{DataSourceConfigCodec, RestApiConfigPayload, SqlSourceConfigPayload}
import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant

/** HEL-1012: the one home of the read limits, the split type/range validators, the write-vs-stored decode (R3, R3b) and the effective-limit readers. */
class SourceReadLimitsSpec extends AnyWordSpec with Matchers {

  private def restSource(cfg: RestApiConfig): RestSource =
    RestSource(DataSourceId("d1"), "orders", UserId("u1"), Instant.EPOCH, Instant.EPOCH, cfg)

  "the limits" should {
    "define the default cap once as 1000 and the ceiling as 25000" in {
      SourceReadLimits.DefaultRowCap shouldBe 1000
      SourceReadLimits.RowCapCeiling shouldBe 25000
    }
  }

  "the type-only parsers" should {
    "accept an integer JSON number and reject a string, a float, a boolean and a non-int" in {
      SourceReadLimits.parseRowCap(JsNumber(2000)) shouldBe Right(2000)
      SourceReadLimits.parseRowCap(JsString("2000")) shouldBe a[Left[_, _]]
      SourceReadLimits.parseRowCap(JsNumber(2000.5)) shouldBe a[Left[_, _]]
      SourceReadLimits.parseRowCap(JsBoolean(true)) shouldBe a[Left[_, _]]
      SourceReadLimits.parseRowCap(JsNumber(BigDecimal("1e12"))) shouldBe a[Left[_, _]]
      SourceReadLimits.parseMaxResponseBytes(JsNumber(10485760L)) shouldBe Right(10485760L)
      SourceReadLimits.parseMaxResponseBytes(JsString("1")) shouldBe a[Left[_, _]]
    }

    "NOT range check (a stored 25001 parses)" in {
      SourceReadLimits.parseRowCap(JsNumber(25001)) shouldBe Right(25001)
      SourceReadLimits.parseRowCap(JsNumber(0)) shouldBe Right(0)
    }
  }

  "the range checks" should {
    "reject outside 1..25000 naming the field and never clamp (R3)" in {
      Seq(0, -1, 25001).foreach { n =>
        val left = SourceReadLimits.checkRowCapRange(n)
        left shouldBe a[Left[_, _]]
        left.left.toOption.get should (include("rowCap") and include("1 to 25000"))
      }
      SourceReadLimits.checkRowCapRange(1) shouldBe Right(1)
      SourceReadLimits.checkRowCapRange(25000) shouldBe Right(25000)
    }

    "reject a maxResponseBytes of 0 or over the ceiling, naming the field" in {
      SourceReadLimits.checkMaxResponseBytesRange(0L).left.toOption.get should include("maxResponseBytes")
      SourceReadLimits.checkMaxResponseBytesRange(SourceReadLimits.MaxResponseBytesCeiling + 1).left.toOption.get should include("maxResponseBytes")
      SourceReadLimits.checkMaxResponseBytesRange(SourceReadLimits.MaxResponseBytesCeiling) shouldBe Right(SourceReadLimits.MaxResponseBytesCeiling)
    }
  }

  "the write functions" should {
    val base = RestApiConfigPayload(connectorId = Some("c1"))

    "reject every bad rowCap and maxResponseBytes with a message naming the field (R3)" in {
      Seq[JsValue](JsNumber(0), JsNumber(25001), JsString("2000"), JsNumber(2000.5)).foreach { bad =>
        RestApiConfigPayload.toDomain(base.copy(rowCap = Some(bad))).left.toOption.get should include("rowCap")
        RestApiConfigPayload.validateTuning(base.copy(rowCap = Some(bad))).left.toOption.get should include("rowCap")
      }
      Seq[JsValue](JsNumber(0), JsNumber(SourceReadLimits.MaxResponseBytesCeiling + 1), JsString("x")).foreach { bad =>
        RestApiConfigPayload.toDomain(base.copy(maxResponseBytes = Some(bad))).left.toOption.get should include("maxResponseBytes")
        RestApiConfigPayload.validateTuning(base.copy(maxResponseBytes = Some(bad))).left.toOption.get should include("maxResponseBytes")
      }
    }

    "accept and carry in-range values, and echo them back" in {
      val cfg = RestApiConfigPayload.toDomain(base.copy(rowCap = Some(JsNumber(2000)), maxResponseBytes = Some(JsNumber(10485760L)))).toOption.get
      cfg.rowCap shouldBe Some(2000)
      cfg.maxResponseBytes shouldBe Some(10485760L)
      val echoed = RestApiConfigPayload.fromDomain(cfg)
      echoed.rowCap shouldBe Some(JsNumber(2000))
      echoed.maxResponseBytes shouldBe Some(JsNumber(10485760L))
    }

    "range check a SQL rowCap at write (toDomainChecked) and carry it" in {
      val sql = SqlSourceConfigPayload("postgres", "h", 5432, "d", "u", "p", "select 1")
      SqlSourceConfigPayload.toDomainChecked(sql.copy(rowCap = Some(JsNumber(25001)))).left.toOption.get should include("rowCap")
      SqlSourceConfigPayload.toDomainChecked(sql.copy(rowCap = Some(JsString("x")))).left.toOption.get should include("rowCap")
      SqlSourceConfigPayload.toDomainChecked(sql.copy(rowCap = Some(JsNumber(2000)))).toOption.get.rowCap shouldBe Some(2000)
      SqlSourceConfigPayload.toDomainChecked(sql).toOption.get.rowCap shouldBe None
    }
  }

  "stored decode (R3b)" should {
    "decode a stored REST rowCap of 25001 as Right, keeping the value (type-only)" in {
      val raw = """{"connectorId":"c1","endpoint":"/x","rowCap":25001,"maxResponseBytes":99999999999}"""
      val cfg = DataSourceConfigCodec.decodeRest(raw).toOption.get
      cfg.rowCap shouldBe Some(25001)
      cfg.maxResponseBytes shouldBe Some(99999999999L)
    }

    "fail the READ of such a source, naming the source and the ceiling, never clamping" in {
      val ds   = restSource(RestApiConfig(connectorId = "c1", rowCap = Some(25001)))
      val left = SourceReadLimits.rowCap(ds)
      left.left.toOption.get should (include("orders") and include("25000"))
      SourceReadLimits.bodyLimit(RestApiConfig(connectorId = "c1", maxResponseBytes = Some(99999999999L)), 8388608L).left.toOption.get should include("maxResponseBytes")
    }

    "treat a stored rowCap of the wrong JSON type as a degenerate SQL config" in {
      val raw = """{"dialect":"postgres","host":"h","port":5432,"database":"d","user":"u","password":"p","query":"select 1","rowCap":"x"}"""
      DataSourceConfigCodec.decodeSql(raw).query shouldBe ""
    }

    "decode a stored SQL rowCap of 25001 keeping the value" in {
      val raw = """{"dialect":"postgres","host":"h","port":5432,"database":"d","user":"u","password":"p","query":"select 1","rowCap":25001}"""
      DataSourceConfigCodec.decodeSql(raw).rowCap shouldBe Some(25001)
    }
  }

  "the effective readers" should {
    "default an absent rowCap to 1000 and an absent maxResponseBytes to the system default" in {
      SourceReadLimits.rowCap(restSource(RestApiConfig(connectorId = "c1"))) shouldBe Right(1000)
      SourceReadLimits.rowCap(restSource(RestApiConfig(connectorId = "c1", rowCap = Some(2000)))) shouldBe Right(2000)
      SourceReadLimits.bodyLimit(RestApiConfig(connectorId = "c1"), 8388608L) shouldBe Right(8388608L)
      SourceReadLimits.bodyLimit(RestApiConfig(connectorId = "c1", maxResponseBytes = Some(10485760L)), 8388608L) shouldBe Right(10485760L)
    }
  }
}
