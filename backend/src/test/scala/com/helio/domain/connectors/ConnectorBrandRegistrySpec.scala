package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.LocalDate

class ConnectorBrandRegistrySpec extends AnyWordSpec with Matchers {

  "ConnectorBrandRegistry.all" should {

    "hold the 13 kind brands in picker order with their auth types" in {
      ConnectorBrandRegistry.all.filter(b => b.id == b.kind).map(b => (b.id, b.authTypes.map(_.wire))) shouldBe Vector(
        "rest_api" -> Vector("none", "bearer", "api_key", "oauth2_client_credentials", "oauth2_authorization_code"),
        "csv"      -> Vector("none"),
        "dataset"  -> Vector("none"),
        "sql"      -> Vector("basic"),
        "text"     -> Vector("none"),
        "pdf"      -> Vector("none"),
        "image"    -> Vector("none"),
        "bigquery" -> Vector("service_account"),
        "gcs"      -> Vector("service_account"),
        "s3"       -> Vector("access_key"),
        "webhook"  -> Vector("none"),
        "twitch"   -> Vector("oauth2"),
        "snowflake" -> Vector("key_pair")
      )
    }

    "list the Google Sheets brand after every generic brand (HEL-514), as an OAuth brand over the REST kind" in {
      val ids = ConnectorBrandRegistry.all.map(_.id)
      ids.last shouldBe "google_sheets"
      // Generic brands (id = kind) all come before any other brand.
      val firstNonGeneric = ConnectorBrandRegistry.all.indexWhere(b => b.id != b.kind)
      ConnectorBrandRegistry.all.drop(firstNonGeneric).forall(b => b.id != b.kind) shouldBe true
      val sheets = ConnectorBrandRegistry.all.last
      sheets.displayName shouldBe "Google Sheets"
      sheets.kind shouldBe "rest_api"
      sheets.transport shouldBe ConnectorTransport.Http
      sheets.authTypes.map(_.wire) shouldBe Vector("oauth2")
      sheets.defaultBaseUrl shouldBe Some("https://sheets.googleapis.com/v4")
      sheets.oauthProvider shouldBe Some("google_sheets")
      // No Google logo ships: the brand rules (partnermarketinghub, 2026-12-20) need an approval form we do not have.
      sheets.icon shouldBe BrandIcon.Generic("sheet")
      sheets.logoUsage shouldBe LogoUsage.NoThirdPartyMark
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

    "reject an OAuth provider on a brand that is not oauth2-only with a pinned base URL, and an oauth2 brand with no provider (HEL-514)" in {
      val oauth = ConnectorBrandRegistry.all.last
      ConnectorBrandRegistry.violations(Vector(oauth)) shouldBe empty
      ConnectorBrandRegistry.violations(Vector(oauth.copy(authTypes = Vector(ConnectorAuthType.Bearer)))) should not be empty
      ConnectorBrandRegistry.violations(Vector(oauth.copy(defaultBaseUrl = None))) should not be empty
      ConnectorBrandRegistry.violations(Vector(oauth.copy(oauthProvider = None))) should not be empty
    }

    "reject a transport that differs from the kind's" in {
      ConnectorBrandRegistry.violations(Vector(base.copy(transport = ConnectorTransport.Sql))) should not be empty
    }
  }
}
