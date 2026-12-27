package com.helio.domain.connectors

import com.helio.app.FeatureFlagWiring
import com.helio.domain.features.{FeatureFlagLog, FeatureFlags}
import com.helio.domain.model.UserTier
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2257 task 3.5: the Twitch brand and both sides of the narrowed provider rule. */
class TwitchBrandSpec extends AnyWordSpec with Matchers {

  private val twitch = ConnectorBrandRegistry.all.find(_.id == "twitch")

  "the twitch brand" should {
    "sit directly after webhook and before the later kind brands, behind its flag, with a generic icon and no provider" in {
      val ids = ConnectorBrandRegistry.all.map(_.id)
      // HEL-542: the `snowflake` kind brand follows it; `google_sheets`, the one brand that is not a kind, stays last.
      ids.takeRight(4) shouldBe Vector("webhook", "twitch", "snowflake", "google_sheets")
      val brand = twitch.get
      brand.kind shouldBe "twitch"
      brand.transport shouldBe ConnectorTransport.Http
      brand.authTypes shouldBe Vector(ConnectorAuthType.OAuth2)
      brand.icon shouldBe BrandIcon.Generic("radio")
      brand.logoUsage shouldBe LogoUsage.NoThirdPartyMark
      brand.defaultBaseUrl shouldBe None
      brand.oauthProvider shouldBe None
      brand.feature shouldBe Some(FeatureFlags.TwitchSource)
      ConnectorBrandRegistry.violations(ConnectorBrandRegistry.all) shouldBe empty
    }

    "resolve its flag off while any Twitch or credential-key setting is missing" in {
      val all = Map(
        "TWITCH_CLIENT_ID" -> "a", "TWITCH_CLIENT_SECRET" -> "b", "TWITCH_REDIRECT_URI" -> "c",
        "CONNECTOR_MASTER_KEY" -> "d", "CONNECTOR_MASTER_KEY_ID" -> "e", "HELIO_FEATURE_FLAGS" -> "twitchSource=owner"
      )
      def on(env: Map[String, String]) = FeatureFlagWiring.build(env, FeatureFlagLog.Silent).isOn(FeatureFlags.TwitchSource, UserTier.Owner)
      on(all) shouldBe true
      (all.keySet - "HELIO_FEATURE_FLAGS").foreach(name => withClue(name)(on(all - name) shouldBe false))
      FeatureFlags.TwitchSource.onFor shouldBe empty
    }

    "require a provider only of a rest_api oauth2 brand, and refuse one elsewhere" in {
      val sheets = ConnectorBrandRegistry.all.find(_.id == "google_sheets").get
      ConnectorBrandRegistry.violations(Vector(sheets.copy(oauthProvider = None))) should have size 1
      ConnectorBrandRegistry.violations(Vector(twitch.get.copy(oauthProvider = Some("twitch"), defaultBaseUrl = Some("https://x.test")))) should have size 1
    }
  }
}
