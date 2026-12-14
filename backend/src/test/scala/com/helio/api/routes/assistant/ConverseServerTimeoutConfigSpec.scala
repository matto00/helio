package com.helio.api.routes.assistant

import com.typesafe.config.ConfigFactory
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration._

/** HEL-2038 D2: Pekko's reference.conf says a request-timeout longer than the idle-timeout is cut by the idle timeout
 *  "without a response". The production converse timeout is therefore only real if the REAL `application.conf` (as it
 *  loads in production) keeps the server idle-timeout above it, and the converse timeout stays under Cloud Run's 300 s. */
class ConverseServerTimeoutConfigSpec extends AnyWordSpec with Matchers {

  private val CloudRunRequestLimit = 300.seconds

  "the production application.conf" should {
    "keep the server idle-timeout above the converse request timeout" in {
      val idle = ConfigFactory.load().getDuration("pekko.http.server.idle-timeout").toMillis.millis
      idle should be > AssistantConversationRoutes.DefaultConverseRequestTimeout
    }

    "keep the converse request timeout under Cloud Run's 300 s limit" in {
      AssistantConversationRoutes.DefaultConverseRequestTimeout should be < CloudRunRequestLimit
    }

    "leave the general request-timeout at Pekko's default (the raise is converse-only)" in {
      ConfigFactory.load().getDuration("pekko.http.server.request-timeout").toMillis shouldBe 20000L
    }
  }
}
