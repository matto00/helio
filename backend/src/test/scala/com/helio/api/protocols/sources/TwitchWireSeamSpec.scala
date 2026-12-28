package com.helio.api.protocols.sources

import com.helio.api.JsonProtocols
import com.helio.api.protocols.auth.TwitchGrantStatusResponse
import com.helio.domain.model.TwitchDataset
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}

/** HEL-2257: the backend's half of the seam fixture the frontend's `twitchSeam.test.ts` reads. */
class TwitchWireSeamSpec extends AnyWordSpec with Matchers with JsonProtocols {

  private val wire = new String(Files.readAllBytes(Paths.get("../shared-test-fixtures/twitch/wire.json")), StandardCharsets.UTF_8).parseJson.asJsObject

  "the Twitch wire shapes" should {
    "match the shared fixture" in {
      TwitchGrantStatusResponse(
        true, false, Some("streamer_one"), Some(Vector("moderator:read:followers")), Some("2026-12-25T12:00:00Z"), Some("1001")
      ).toJson shouldBe wire.fields("grantStatusConnected")
      TwitchGrantStatusResponse(false, true, Some("streamer_one"), None, None, Some("1001")).toJson shouldBe wire.fields("grantStatusReconnect")
      wire.fields("createRequest").convertTo[TwitchCreateSourceRequest].config.dataset shouldBe Some("current_stream")
      TwitchSourceConfigPayload(Some("current_stream"), Some("1001"), Some("streamer_one")).toJson shouldBe wire.fields("sourceConfig")
      TwitchDataset.all.map(_.id) shouldBe wire.fields("datasets").convertTo[Vector[String]]
    }
  }
}
