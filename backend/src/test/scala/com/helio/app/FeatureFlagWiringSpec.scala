package com.helio.app

import com.helio.domain.features.{FeatureFlagLog, FeatureFlags}
import com.helio.domain.model.UserTier
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.collection.mutable.ArrayBuffer

/** HEL-2216 D2/D2a: how `Main` builds the one resolver from the process environment. */
class FeatureFlagWiringSpec extends AnyWordSpec with Matchers {

  private val Setup = Map(
    "GOOGLE_SHEETS_REDIRECT_URI" -> "https://api.helio.test/api/google-sheets/oauth/callback",
    "GOOGLE_CLIENT_ID"           -> "id",
    "GOOGLE_CLIENT_SECRET"       -> "secret",
    "HELIO_APP_URL"              -> "https://app.helio.test"
  )

  private final class Captured {
    val warns = ArrayBuffer.empty[String]
    val log   = FeatureFlagLog(w => warns += w, _ => ())
  }

  "FeatureFlagWiring.build" should {
    "leave Google Sheets off for every tier when the override says none, with no warning" in {
      val c = new Captured
      val r = FeatureFlagWiring.build(Map("HELIO_FEATURE_FLAGS" -> "googleSheets=none"), c.log)
      List(UserTier.Free, UserTier.Beta, UserTier.Owner).foreach(t => r.isOn(FeatureFlags.GoogleSheets, t) shouldBe false)
      c.warns shouldBe empty
    }

    "apply HELIO_FEATURE_FLAGS when the Sheets setup is present" in {
      val c = new Captured
      val r = FeatureFlagWiring.build(Setup + ("HELIO_FEATURE_FLAGS" -> "googleSheets=owner"), c.log)
      r.isOn(FeatureFlags.GoogleSheets, UserTier.Owner) shouldBe true
      r.isOn(FeatureFlags.GoogleSheets, UserTier.Free) shouldBe false
      c.warns shouldBe empty
    }

    "resolve Sheets off for everyone, with one warning naming the missing setting, when the redirect URI is missing" in {
      val c = new Captured
      val r = FeatureFlagWiring.build((Setup - "GOOGLE_SHEETS_REDIRECT_URI") + ("HELIO_FEATURE_FLAGS" -> "googleSheets=free,beta,owner"), c.log)
      List(UserTier.Free, UserTier.Beta, UserTier.Owner).foreach(t => r.isOn(FeatureFlags.GoogleSheets, t) shouldBe false)
      c.warns.size shouldBe 1
      c.warns.head should include("googleSheets")
      c.warns.head should include("GOOGLE_SHEETS_REDIRECT_URI")
      c.warns.head should not include "secret"
    }

    "treat a blank redirect URI or client secret as missing" in {
      val c = new Captured
      val r = FeatureFlagWiring.build(Setup ++ Map("GOOGLE_SHEETS_REDIRECT_URI" -> "  ", "GOOGLE_CLIENT_SECRET" -> "", "HELIO_FEATURE_FLAGS" -> "googleSheets=owner"), c.log)
      r.isOn(FeatureFlags.GoogleSheets, UserTier.Owner) shouldBe false
      c.warns.head should include("GOOGLE_SHEETS_REDIRECT_URI")
      c.warns.head should include("GOOGLE_CLIENT_SECRET")
    }

    // D2a: the deliberate deviation. HEL-1715 blanks HELIO_APP_URL on every e2e backend, so it is NOT part of readiness: the flag stays on.
    "keep Sheets on, with one warning naming HELIO_APP_URL, when it is on and HELIO_APP_URL is missing" in {
      val c = new Captured
      val r = FeatureFlagWiring.build((Setup - "HELIO_APP_URL") + ("HELIO_FEATURE_FLAGS" -> "googleSheets=owner"), c.log)
      r.isOn(FeatureFlags.GoogleSheets, UserTier.Owner) shouldBe true
      c.warns.size shouldBe 1
      c.warns.head should include("googleSheets")
      c.warns.head should include("HELIO_APP_URL")
    }

    "not warn about HELIO_APP_URL while Sheets is off for everyone" in {
      val c = new Captured
      FeatureFlagWiring.build((Setup - "HELIO_APP_URL") + ("HELIO_FEATURE_FLAGS" -> "googleSheets=none"), c.log)
      c.warns shouldBe empty
    }
  }
}
