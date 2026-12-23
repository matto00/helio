package com.helio.domain.connectors

import com.helio.app.FeatureFlagWiring
import com.helio.domain.features.{FeatureFlagLog, FeatureFlags}
import com.helio.domain.model.{DataSourceKind, UserTier}
import com.helio.testsupport.JsonSchemaValidation
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}
import scala.collection.mutable.ArrayBuffer

/** HEL-564: the `gcs` kind in the registry, the brand list, the flag and its readiness, and the brand contract. */
class GcsRegistrationSpec extends AnyWordSpec with Matchers {

  private val Tiers = List(UserTier.Free, UserTier.Beta, UserTier.Owner)

  "the connector registry" should {
    "list gcs on the object_storage transport with a secret key field" in {
      val m = ConnectorRegistry.all.find(_.kind == "gcs").get
      m.transport shouldBe ConnectorTransport.ObjectStorage
      m.transport.wire shouldBe "object_storage"
      m.authKind shouldBe "service_account"
      m.requiredFields.map(f => f.name -> f.secret).toSet shouldBe Set("bucket" -> false, "objectKey" -> false, "serviceAccountKey" -> true)
      DataSourceKind.All should contain("gcs")
      DataSourceKind.Gcs shouldBe "gcs"
    }
  }

  "the brand registry" should {
    "carry a generic-icon gcs brand tied to the gcsSource flag, after the kind brands and before Sheets" in {
      val ids = ConnectorBrandRegistry.all.map(_.id)
      val b   = ConnectorBrandRegistry.all.find(_.id == "gcs").get
      b.icon shouldBe BrandIcon.Generic("cloud")
      b.logoUsage shouldBe LogoUsage.NoThirdPartyMark
      b.feature shouldBe Some(FeatureFlags.GcsSource)
      b.transport shouldBe ConnectorTransport.ObjectStorage
      ids.indexOf("gcs") should be < ids.indexOf("google_sheets")
      ids.indexOf("gcs") should be > ids.indexOf("bigquery")
      ConnectorBrandRegistry.violations(ConnectorBrandRegistry.all) shouldBe empty
    }

    "hide the gcs brand while the flag is off" in {
      ConnectorBrandRegistry.visible(_ => false).map(_.id) should not contain "gcs"
      ConnectorBrandRegistry.visible(_ => true).map(_.id) should contain("gcs")
    }

    "keep brands.json valid against the brand response schema (including the new transport)" in {
      val schema  = JsonSchemaValidation.compile("sources/connector-brand-response.schema.json")
      val fixture = JsonParser(Files.readString(Paths.get("../shared-test-fixtures/connector-brands/brands.json"))).asInstanceOf[JsArray]
      fixture.elements.map(_.asJsObject.fields("id").asInstanceOf[JsString].value) should contain("gcs")
      fixture.elements.foreach(e => JsonSchemaValidation.validationErrors(schema, e.compactPrint) shouldBe empty)
    }
  }

  "the gcsSource flag" should {
    "be declared, in all, and off for every tier by default" in {
      FeatureFlags.all should contain(FeatureFlags.GcsSource)
      FeatureFlags.GcsSource.name shouldBe "gcsSource"
      FeatureFlags.GcsSource.onFor shouldBe empty
    }
  }

  "FeatureFlagWiring for gcsSource" should {
    val Ready = Map("CONNECTOR_MASTER_KEY" -> "x", "CONNECTOR_MASTER_KEY_ID" -> "id")

    def build(env: Map[String, String]) = {
      val warns = ArrayBuffer.empty[String]
      (FeatureFlagWiring.build(env + ("HELIO_FEATURE_FLAGS" -> "gcsSource=free,beta,owner"), FeatureFlagLog(w => warns += w, _ => ())), warns)
    }

    "turn the flag on when the connector secret settings are present" in {
      val (r, warns) = build(Ready)
      Tiers.foreach(t => r.isOn(FeatureFlags.GcsSource, t) shouldBe true)
      warns.filter(_.contains("gcsSource")) shouldBe empty
    }

    "resolve it off for every tier with one warning naming the missing setting names, never values" in {
      for (missing <- Seq("CONNECTOR_MASTER_KEY", "CONNECTOR_MASTER_KEY_ID")) {
        val (r, warns) = build(Ready.map { case (k, v) => k -> (if (k == missing) "  " else "value-must-not-print") })
        Tiers.foreach(t => r.isOn(FeatureFlags.GcsSource, t) shouldBe false)
        val gcsWarns = warns.filter(_.contains("gcsSource"))
        gcsWarns.size shouldBe 1
        gcsWarns.head should include(missing)
        gcsWarns.head should not include "value-must-not-print"
      }
    }
  }
}
