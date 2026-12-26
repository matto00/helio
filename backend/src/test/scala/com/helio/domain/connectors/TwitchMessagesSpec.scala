package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class TwitchMessagesSpec extends AnyWordSpec with Matchers {

  "the rate-limit message" should {
    "say one second in the singular" in {
      TwitchMessages.rateLimited(Some(1)) shouldBe "Twitch is limiting how often Helio can read. Try again in about 1 second"
      TwitchMessages.rateLimited(Some(40)) shouldBe "Twitch is limiting how often Helio can read. Try again in about 40 seconds"
      TwitchMessages.rateLimited(None) shouldBe "Twitch is limiting how often Helio can read. Try again shortly"
    }
  }
}
