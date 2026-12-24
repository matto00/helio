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

/** HEL-568: the `s3` kind in the registry, the `access_key` auth type, the brand list, the flag and its readiness, and the brand contract. */
class S3RegistrationSpec extends AnyWordSpec with Matchers {

  private val Tiers = List(UserTier.Free, UserTier.Beta, UserTier.Owner)

  "the connector registry" should {
    "list s3 on the object_storage transport with two secret key fields" in {
      val m = ConnectorRegistry.all.find(_.kind == "s3").get
      m.transport shouldBe ConnectorTransport.ObjectStorage
      m.authKind shouldBe "access_key"
      m.requiredFields.map(f => f.name -> f.secret).toSet shouldBe
        Set("bucket" -> false, "objectKey" -> false, "region" -> false, "accessKeyId" -> true, "secretAccessKey" -> true)
      m shouldBe S3ConnectorDriver.metadata
      DataSourceKind.All should contain("s3")
      DataSourceKind.S3 shouldBe "s3"
    }

    "declare the access_key auth type, implemented, used by no other kind" in {
      ConnectorAuthType.AccessKey.wire shouldBe "access_key"
      ConnectorAuthType.AccessKey.implemented shouldBe true
      ConnectorAuthType.all should contain(ConnectorAuthType.AccessKey)
      ConnectorRegistry.all.filter(_.authKind == "access_key").map(_.kind) shouldBe Vector("s3")
    }
  }

  "the brand registry" should {
    "carry a generic-icon s3 brand tied to the s3Source flag, after gcs and before Sheets" in {
      val ids = ConnectorBrandRegistry.all.map(_.id)
      val b   = ConnectorBrandRegistry.all.find(_.id == "s3").get
      b.displayName shouldBe "Amazon S3"
      b.icon shouldBe BrandIcon.Generic("hard-drive")
      b.logoUsage shouldBe LogoUsage.NoThirdPartyMark
      b.feature shouldBe Some(FeatureFlags.S3Source)
      b.transport shouldBe ConnectorTransport.ObjectStorage
      b.authTypes shouldBe Vector(ConnectorAuthType.AccessKey)
      ids.indexOf("s3") shouldBe ids.indexOf("gcs") + 1
      ids.indexOf("s3") should be < ids.indexOf("google_sheets")
      ConnectorBrandRegistry.violations(ConnectorBrandRegistry.all) shouldBe empty
    }

    "hide the s3 brand while the flag is off" in {
      ConnectorBrandRegistry.visible(_ => false).map(_.id) should not contain "s3"
      ConnectorBrandRegistry.visible(_ => true).map(_.id) should contain("s3")
    }

    "keep brands.json valid against the brand response schema (including the access_key auth type)" in {
      val schema  = JsonSchemaValidation.compile("sources/connector-brand-response.schema.json")
      val fixture = JsonParser(Files.readString(Paths.get("../shared-test-fixtures/connector-brands/brands.json"))).asInstanceOf[JsArray]
      fixture.elements.map(_.asJsObject.fields("id").asInstanceOf[JsString].value) should contain("s3")
      fixture.elements.foreach(e => JsonSchemaValidation.validationErrors(schema, e.compactPrint) shouldBe empty)
    }

    "name the checked brand rules in the change's brand-check.md" in {
      val text = Files.readString(Paths.get("../openspec/changes/s3-source-connector/brand-check.md"))
      text should include("aws.amazon.com/trademark-guidelines")
    }
  }

  "the s3Source flag" should {
    "be declared, in all, off for every tier by default, with the curated off message" in {
      FeatureFlags.all should contain(FeatureFlags.S3Source)
      FeatureFlags.S3Source.name shouldBe "s3Source"
      FeatureFlags.S3Source.onFor shouldBe empty
      FeatureFlags.S3SourceOffMessage shouldBe "Amazon S3 is turned off for this account. The source and its data are kept."
    }
  }

  "FeatureFlagWiring for s3Source" should {
    val Ready = Map("CONNECTOR_MASTER_KEY" -> "x", "CONNECTOR_MASTER_KEY_ID" -> "id")

    def build(env: Map[String, String]) = {
      val warns = ArrayBuffer.empty[String]
      (FeatureFlagWiring.build(env + ("HELIO_FEATURE_FLAGS" -> "s3Source=free,beta,owner"), FeatureFlagLog(w => warns += w, _ => ())), warns)
    }

    "turn the flag on when the connector secret settings are present" in {
      val (r, warns) = build(Ready)
      Tiers.foreach(t => r.isOn(FeatureFlags.S3Source, t) shouldBe true)
      warns.filter(_.contains("s3Source")) shouldBe empty
    }

    "resolve it off for every tier with one warning naming the missing setting names, never values" in {
      for (missing <- Seq("CONNECTOR_MASTER_KEY", "CONNECTOR_MASTER_KEY_ID")) {
        val (r, warns) = build(Ready.map { case (k, v) => k -> (if (k == missing) "  " else "value-must-not-print") })
        Tiers.foreach(t => r.isOn(FeatureFlags.S3Source, t) shouldBe false)
        val s3Warns = warns.filter(_.contains("s3Source"))
        s3Warns.size shouldBe 1
        s3Warns.head should include(missing)
        s3Warns.head should not include "value-must-not-print"
      }
    }
  }
}
