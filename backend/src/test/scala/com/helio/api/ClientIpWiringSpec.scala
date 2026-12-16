package com.helio.api

import com.helio.services.ratelimit.IpLimitPolicy
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{CapturingLog, MutableClock}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.server.Directives._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory

import java.time.Duration
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-837 D4: addresses leave the store on a scheduler of the actor system, with no traffic, and the scheduler ends
 *  with that system (a spec builds `ApiRoutes` many times and must not keep systems alive). */
class ClientIpWiringSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private val Policy = IpLimitPolicy("sweep_test", limit = 5, windowSeconds = 3600, "Too many test attempts from your network.")
  private val Log    = LoggerFactory.getLogger("client-ip-wiring-spec")

  private def waitUntil(what: String)(condition: => Boolean): Unit = {
    val deadline = System.nanoTime() + 10.seconds.toNanos
    while (!condition && System.nanoTime() < deadline) Thread.sleep(20)
    withClue(what)(condition shouldBe true)
  }

  "the wiring" should {
    "drop an address once its window has ended, with no request arriving, and end with its actor system" in {
      val system: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "client-ip-wiring-spec-system")
      val clock                         = new MutableClock
      val wiring = new ClientIpWiring(
        Map("RATE_LIMIT_TRUSTED_PROXY_HOPS" -> "1"), 60, clock, new CapturingLog, Log, sweepInterval = 100.millis
      )(system)
      val route = wiring.limiter.limit(Policy) { complete(StatusCodes.OK, "ok") }
      Get("/").addHeader(RawHeader("X-Forwarded-For", "203.0.113.7")) ~> route ~> check { status shouldBe StatusCodes.OK }
      wiring.limiter.storedKeys shouldBe 1

      Thread.sleep(400) // several sweeps, window still open: the key stays
      wiring.limiter.storedKeys shouldBe 1
      clock.advance(Duration.ofSeconds(3600))
      waitUntil("the sweep drops the expired key")(wiring.limiter.storedKeys == 0)

      system.terminate()
      Await.result(system.whenTerminated, 10.seconds) // a live scheduled task would not stop this; a hung one fails here
      ()
    }
    "limit nothing on Cloud Run without a count" in {
      val system: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "client-ip-wiring-spec-cloud")
      try {
        val wiring = new ClientIpWiring(Map("K_SERVICE" -> "helio"), 60, new MutableClock, new CapturingLog, Log)(system)
        val route  = wiring.limiter.limit(Policy.copy(limit = 1)) { complete(StatusCodes.OK, "ok") }
        for (_ <- 1 to 4) Get("/").addHeader(RawHeader("X-Forwarded-For", "203.0.113.7")) ~> route ~> check { status shouldBe StatusCodes.OK }
      } finally {
        system.terminate()
        Await.result(system.whenTerminated, 10.seconds)
      }
    }
  }
}
