package com.helio.domain.connectors

import com.helio.app.FeatureFlagWiring
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.features.{FeatureFlagLog, FeatureFlags}
import com.helio.domain.model.UserTier
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.collection.mutable.ArrayBuffer

/** HEL-2252: the `bigquerySource` flag, its brand, its readiness and the limit class of its off message. */
class BigQueryRegistrationSpec extends AnyWordSpec with Matchers {

  private val Tiers = List(UserTier.Free, UserTier.Beta, UserTier.Owner)

  "the bigquerySource flag" should {
    "be declared, in all, and off for every tier by default" in {
      FeatureFlags.all should contain(FeatureFlags.BigQuerySource)
      FeatureFlags.BigQuerySource.name shouldBe "bigquerySource"
      FeatureFlags.BigQuerySource.onFor shouldBe empty
    }
  }

  "the brand registry" should {
    "tie the bigquery brand to the flag, in its old place after image" in {
      val ids = ConnectorBrandRegistry.all.map(_.id)
      ConnectorBrandRegistry.all.find(_.id == "bigquery").get.feature shouldBe Some(FeatureFlags.BigQuerySource)
      ids.indexOf("bigquery") shouldBe ids.indexOf("image") + 1
      ConnectorBrandRegistry.violations(ConnectorBrandRegistry.all) shouldBe empty
    }

    "hide the bigquery brand while the flag is off" in {
      ConnectorBrandRegistry.visible(_ => false).map(_.id) should not contain "bigquery"
      ConnectorBrandRegistry.visible(_ == FeatureFlags.BigQuerySource).map(_.id) should contain("bigquery")
    }
  }

  "FeatureFlagWiring for bigquerySource" should {
    val Ready = Map("CONNECTOR_MASTER_KEY" -> "x", "CONNECTOR_MASTER_KEY_ID" -> "id")

    def build(env: Map[String, String]) = {
      val warns = ArrayBuffer.empty[String]
      (FeatureFlagWiring.build(env + ("HELIO_FEATURE_FLAGS" -> "bigquerySource=free,beta,owner"), FeatureFlagLog(w => warns += w, _ => ())), warns)
    }

    "turn the flag on when the connector secret settings are present" in {
      val (r, warns) = build(Ready)
      Tiers.foreach(t => r.isOn(FeatureFlags.BigQuerySource, t) shouldBe true)
      warns.filter(_.contains("bigquerySource")) shouldBe empty
    }

    "resolve it off for every tier with one warning naming the missing setting names, never values" in {
      for (missing <- Seq("CONNECTOR_MASTER_KEY", "CONNECTOR_MASTER_KEY_ID")) {
        val (r, warns) = build(Ready.map { case (k, _) => k -> (if (k == missing) "  " else "value-must-not-print") })
        Tiers.foreach(t => r.isOn(FeatureFlags.BigQuerySource, t) shouldBe false)
        val bqWarns = warns.filter(_.contains("bigquerySource"))
        bqWarns.size shouldBe 1
        bqWarns.head should include(missing)
        bqWarns.head should not include "value-must-not-print"
      }
    }
  }

  "the turned-off message" should {
    "be a limit error, so a run reports it as is and preview, refresh and sample answer 422" in {
      SourceReadLimits.isLimitError(FeatureFlags.BigQuerySourceOffMessage) shouldBe true
      SourceReadLimits.forSource("events", FeatureFlags.BigQuerySourceOffMessage) shouldBe s"""Source "events": ${FeatureFlags.BigQuerySourceOffMessage}"""
    }
  }
}
