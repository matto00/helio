package com.helio.api.routes.pipelines

import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.services.ratelimit.ReadBudget
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** HEL-2276 D6/D7: two bounds of `POST /api/run-reads` that hold however a caller behaves. */
class JointReadBoundsSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  "the read budget" should {
    "hold no more than its burst after a long rest" in {
      val clock  = new AtomicLong(0L)
      val budget = new ReadBudget(nanoTime = () => clock.get)
      budget.tryTake("account", 200) shouldBe Right(())
      clock.addAndGet(TimeUnit.HOURS.toNanos(1))
      budget.tryTake("account", 200) shouldBe Right(())
      budget.tryTake("account", 1) shouldBe Left(1L)
    }
  }

  "a request body" should {
    "be refused past its limit also when it names no length" in {
      val handler = Route.toFunction(new JointReadRoutes(
        AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001")),
        () => _ => Future.successful(HttpResponse()), JointReadLimits(), JointReadSettings(8192), reads => Future.successful(reads.size)
      )(executor, materializer).routes)(system.toTyped)
      val body = HttpEntity.Chunked.fromData(ContentTypes.`application/json`,
        Source(Vector(ByteString("""{"reads":[""")) ++ Vector.fill(30)(ByteString(" " * 10000)) :+ ByteString("]}")))
      Await.result(handler(HttpRequest(HttpMethods.POST, "/run-reads", entity = body)), 5.seconds).status shouldBe
        StatusCodes.RequestEntityTooLarge
    }
  }
}
