package com.helio.domain.connectors

import com.helio.api.protocols.sources.SnowflakeConfigCodec
import com.helio.app.FeatureFlagWiring
import com.helio.domain.engine.{PipelineCostEstimator, SourceReadLimits}
import com.helio.domain.features.{FeatureFlagLog, FeatureFlags}
import com.helio.domain.model.{ConnectorCredentialId, DataSourceKind, SnowflakeSourceConfig, UserTier}
import com.helio.testsupport.JsonSchemaValidation
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}
import scala.collection.mutable.ArrayBuffer

/** HEL-542: the `snowflake` kind in the registry, the `key_pair` auth type, the brand, the flag and its readiness, and the limit texts. */
class SnowflakeRegistrationSpec extends AnyWordSpec with Matchers {

  private val Tiers = List(UserTier.Free, UserTier.Beta, UserTier.Owner)

  "the connector registry" should {
    "list snowflake on the http transport with a key_pair auth and a secret private key" in {
      val m = ConnectorRegistry.all.find(_.kind == "snowflake").get
      m.transport shouldBe ConnectorTransport.Http
      m.authKind shouldBe "key_pair"
      m.requiredFields.map(f => f.name -> f.secret).toSet shouldBe
        Set("account" -> false, "user" -> false, "warehouse" -> false, "role" -> false, "query" -> false, "privateKey" -> true)
      m shouldBe SnowflakeConnectorDriver.metadata
      DataSourceKind.All should contain("snowflake")
      DataSourceKind.Snowflake shouldBe "snowflake"
    }

    "declare the key_pair auth type, implemented, used by no other kind" in {
      ConnectorAuthType.KeyPair.wire shouldBe "key_pair"
      ConnectorAuthType.KeyPair.implemented shouldBe true
      ConnectorAuthType.all should contain(ConnectorAuthType.KeyPair)
      ConnectorRegistry.all.filter(_.authKind == "key_pair").map(_.kind) shouldBe Vector("snowflake")
    }
  }

  "the brand registry" should {
    "carry a generic-icon snowflake brand tied to the flag, after webhook and before Sheets" in {
      val ids = ConnectorBrandRegistry.all.map(_.id)
      val b   = ConnectorBrandRegistry.all.find(_.id == "snowflake").get
      b.displayName shouldBe "Snowflake"
      b.kind shouldBe "snowflake"
      b.icon shouldBe a[BrandIcon.Generic]
      b.logoUsage shouldBe LogoUsage.NoThirdPartyMark
      b.feature shouldBe Some(FeatureFlags.SnowflakeSource)
      b.transport shouldBe ConnectorTransport.Http
      b.authTypes shouldBe Vector(ConnectorAuthType.KeyPair)
      b.defaultBaseUrl shouldBe None
      ids.indexOf("snowflake") shouldBe ids.indexOf("webhook") + 1
      ids.indexOf("snowflake") shouldBe ids.indexOf("google_sheets") - 1
      ConnectorBrandRegistry.violations(ConnectorBrandRegistry.all) shouldBe empty
      ConnectorBrandRegistry.visible(_ => false).map(_.id) should not contain "snowflake"
      ConnectorBrandRegistry.visible(_ => true).map(_.id) should contain("snowflake")
    }

    "keep brands.json valid against the brand response schema" in {
      val schema  = JsonSchemaValidation.compile("sources/connector-brand-response.schema.json")
      val fixture = JsonParser(Files.readString(Paths.get("../shared-test-fixtures/connector-brands/brands.json"))).asInstanceOf[JsArray]
      fixture.elements.map(_.asJsObject.fields("id").asInstanceOf[JsString].value) should contain("snowflake")
      fixture.elements.foreach(e => JsonSchemaValidation.validationErrors(schema, e.compactPrint) shouldBe empty)
    }
  }

  "the snowflakeSource flag" should {
    "be declared, in all, and off for every tier" in {
      FeatureFlags.all should contain(FeatureFlags.SnowflakeSource)
      FeatureFlags.SnowflakeSource.name shouldBe "snowflakeSource"
      FeatureFlags.SnowflakeSource.onFor shouldBe empty
      FeatureFlags.SnowflakeSourceOffMessage shouldBe "Snowflake is turned off for this account. The source and its data are kept."
    }

    "resolve off without the connector master key, naming the missing setting and no value" in {
      val ready = Map("CONNECTOR_MASTER_KEY" -> "x", "CONNECTOR_MASTER_KEY_ID" -> "id")
      def build(env: Map[String, String]) = {
        val warns = ArrayBuffer.empty[String]
        (FeatureFlagWiring.build(env + ("HELIO_FEATURE_FLAGS" -> "snowflakeSource=free,beta,owner"), FeatureFlagLog(w => warns += w, _ => ())), warns)
      }
      val (on, none) = build(ready)
      Tiers.foreach(t => on.isOn(FeatureFlags.SnowflakeSource, t) shouldBe true)
      none.filter(_.contains("snowflakeSource")) shouldBe empty
      for (missing <- ready.keys) {
        val (r, warns) = build(ready.map { case (k, v) => k -> (if (k == missing) " " else "value-must-not-print") })
        Tiers.foreach(t => r.isOn(FeatureFlags.SnowflakeSource, t) shouldBe false)
        val mine = warns.filter(_.contains("snowflakeSource"))
        mine.size shouldBe 1
        mine.head should include(missing)
        mine.head should not include "value-must-not-print"
      }
    }
  }

  "the Snowflake refusals" should {
    "be read limits, so a run keeps their own status" in {
      import SnowflakeMessages._
      for (m <- Seq(TotalMessage, ValueMessage, ReplyMessage, IncompleteMessage, EarlyRowsMessage, FeatureFlags.SnowflakeSourceOffMessage))
        withClue(m)(SourceReadLimits.isLimitError(m) shouldBe true)
      SourceReadLimits.isLimitError(SnowflakeConnectorDriver.AuthMessage) shouldBe false
    }
  }

  "the stored config" should {
    "read back a query that holds U+FFFF, which jsonb keeps raw and a plain parse takes for the end of the text" in {
      val config = SnowflakeSourceConfig(
        "org-acct", "svc", "WH", "R", s"SELECT '${0xffff.toChar}'", Some("DB"), None, Some(5), "SHA256:x", ConnectorCredentialId("cred-1")
      )
      SnowflakeConfigCodec.decode(SnowflakeConfigCodec.encode(config)) shouldBe config
    }
  }

  "the cost estimator" should {
    "count a snowflake source as a remote read" in {
      val root = PipelineCostEstimator.RootCost("r", Some("snowflake"), hasSourceUrl = false, datasetRowCount = None)
      val out  = PipelineCostEstimator.estimate(PipelineCostEstimator.CostInput(Vector.empty, Vector(root), Some(1L)))
      out.reasons.map(_.code) shouldBe Vector("remote-fetch")
    }
  }
}
