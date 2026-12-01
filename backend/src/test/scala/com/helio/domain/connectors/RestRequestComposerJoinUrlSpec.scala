package com.helio.domain.connectors

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1921: pins every branch of `RestRequestComposer.joinUrl` with an exact expected string. The base URLs carry a
 *  scheme and a path segment so the scheme's own `//` can neither mask nor fake a doubled slash at the seam. */
class RestRequestComposerJoinUrlSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val system = ActorSystem(Behaviors.empty[Any], "rest-request-composer-join-url-spec")
  override protected def afterAll(): Unit = system.terminate()

  private val Base          = "https://api.example.com/v1"
  private val BaseWithSlash = "https://api.example.com/v1/"
  private val Expected      = "https://api.example.com/v1/items"

  "RestRequestComposer.joinUrl" should {
    "insert one slash when neither side has it" in {
      RestRequestComposer.joinUrl(Base, "items") shouldBe Expected
    }
    "concatenate when only the endpoint has the slash" in {
      RestRequestComposer.joinUrl(Base, "/items") shouldBe Expected
    }
    "concatenate when only the base has the slash" in {
      RestRequestComposer.joinUrl(BaseWithSlash, "items") shouldBe Expected
    }
    "collapse the doubled slash when both sides have it" in {
      RestRequestComposer.joinUrl(BaseWithSlash, "/items") shouldBe Expected
    }
    "return a base without a trailing slash unchanged for an empty endpoint" in {
      RestRequestComposer.joinUrl(Base, "") shouldBe Base
    }
    "return a base with a trailing slash unchanged for an empty endpoint" in {
      RestRequestComposer.joinUrl(BaseWithSlash, "") shouldBe BaseWithSlash
    }
    "be re-exported unchanged by RestApiConnectorDriver.joinUrl" in {
      val driver = new RestApiConnectorDriver()(system)
      driver.joinUrl(BaseWithSlash, "/items") shouldBe Expected
      driver.joinUrl(Base, "items") shouldBe Expected
      driver.joinUrl(Base, "") shouldBe Base
    }
  }
}
