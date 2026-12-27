package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class TwitchMessagesSpec extends AnyWordSpec with Matchers {

  "a read message that asks for a connection" should {
    val texts = Seq(
      TwitchMessages.Reconnect ->
        "Twitch access was revoked or expired. The source's owner can reconnect Twitch on the source's page, under Sources",
      TwitchMessages.NotConnected ->
        "Twitch is not connected. The source's owner can connect Twitch on the source's page, under Sources",
      TwitchMessages.wrongAccount("streamer_one") ->
        ("This source reads the Twitch channel streamer_one, but another Twitch account is connected. The source's owner can reconnect " +
          "Twitch as streamer_one on the source's page, under Sources")
    )

    "name the source's page and be recognised as a Twitch message" in {
      texts.foreach { case (actual, expected) =>
        actual shouldBe expected
        TwitchMessages.isMessage(actual) shouldBe true
        TwitchMessages.isUpstream(actual) shouldBe false
      }
    }
  }

  "a refused create's message" should {
    "name Add source, since there is no source page yet" in {
      TwitchMessages.ConnectToCreate shouldBe "Twitch is not connected. Connect Twitch in Add source, under Twitch"
      TwitchMessages.ReconnectToCreate shouldBe "Twitch access was revoked or expired. Reconnect Twitch in Add source, under Twitch"
      Seq(TwitchMessages.ConnectToCreate, TwitchMessages.ReconnectToCreate).foreach(TwitchMessages.isMessage(_) shouldBe true)
    }
  }

  "the rate-limit message" should {
    "say one second in the singular" in {
      TwitchMessages.rateLimited(Some(1)) shouldBe "Twitch is limiting how often Helio can read. Try again in about 1 second"
      TwitchMessages.rateLimited(Some(40)) shouldBe "Twitch is limiting how often Helio can read. Try again in about 40 seconds"
      TwitchMessages.rateLimited(None) shouldBe "Twitch is limiting how often Helio can read. Try again shortly"
    }
  }
}
