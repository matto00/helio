package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.LocalDate

class ConnectorBrandRegistrySpec extends AnyWordSpec with Matchers {

  "ConnectorBrandRegistry.all" should {

    "hold the 8 generic brands in picker order with their auth types" in {
      ConnectorBrandRegistry.all.map(b => (b.id, b.authTypes.map(_.wire))) shouldBe Vector(
        "rest_api" -> Vector("none", "bearer", "api_key"),
        "csv"      -> Vector("none"),
        "dataset"  -> Vector("none"),
        "sql"      -> Vector("basic"),
        "text"     -> Vector("none"),
        "pdf"      -> Vector("none"),
        "image"    -> Vector("none"),
        "bigquery" -> Vector("service_account")
      )
    }

    "give every shipped brand a generic icon and a no-third-party-mark usage record" in {
      ConnectorBrandRegistry.all.foreach { b =>
        b.icon shouldBe a[BrandIcon.Generic]
        b.logoUsage shouldBe LogoUsage.NoThirdPartyMark
      }
    }

    "have unique ids, each naming a registered kind with the same transport" in {
      ConnectorBrandRegistry.all.map(_.id).distinct should have size ConnectorBrandRegistry.all.size.toLong
      ConnectorBrandRegistry.all.foreach { b =>
        val meta = ConnectorRegistry.all.find(_.kind == b.kind)
        withClue(b.id)(meta.map(_.transport) shouldBe Some(b.transport))
      }
      ConnectorBrandRegistry.violations(ConnectorBrandRegistry.all) shouldBe empty
    }
  }

  "ConnectorBrandRegistry.violations" should {

    val base = ConnectorBrandRegistry.all.head

    "reject a third-party logo with no checked usage record" in {
      val bad = base.copy(id = "acme", icon = BrandIcon.Logo("acme"), logoUsage = LogoUsage.NoThirdPartyMark)
      ConnectorBrandRegistry.violations(Vector(bad)) should not be empty
    }

    "accept a third-party logo with a checked usage record" in {
      val ok = base.copy(
        id = "acme",
        icon = BrandIcon.Logo("acme"),
        logoUsage = LogoUsage.Checked("https://example.test/brand", LocalDate.of(2026, 12, 17), "ok")
      )
      ConnectorBrandRegistry.violations(Vector(ok)) shouldBe empty
    }

    "reject duplicate ids and an unknown kind" in {
      ConnectorBrandRegistry.violations(Vector(base, base)) should not be empty
      ConnectorBrandRegistry.violations(Vector(base.copy(kind = "nope"))) should not be empty
    }

    "reject a transport that differs from the kind's" in {
      ConnectorBrandRegistry.violations(Vector(base.copy(transport = ConnectorTransport.Sql))) should not be empty
    }
  }
}
