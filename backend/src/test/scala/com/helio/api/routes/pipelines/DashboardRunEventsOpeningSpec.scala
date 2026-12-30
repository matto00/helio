package com.helio.api.routes.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId, UserId}
import com.helio.infrastructure.persistence.pipelines.FinishedRun
import com.helio.services.ratelimit.AccountSlots
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Directives.provide
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.scaladsl.{Framing, Sink}
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** HEL-2276 D3/D5 without a database: a stream that cannot be opened keeps nothing, and an idle one keeps speaking. */
class DashboardRunEventsOpeningSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private val user = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))

  private def post(
      registry: PipelineRunRegistry,
      slots: AccountSlots,
      latest: Set[PipelineId] => Future[Map[PipelineId, Vector[FinishedRun]]],
      settings: RunEventsSettings = RunEventsSettings()
  ): HttpResponse = {
    val handler = Route.toFunction(new DashboardRunEventsRoutes(
      user, provide(() => Future.successful(true)), ids => Future.successful(ids), latest, registry, slots, settings
    )(executor, materializer).routes)(system.toTyped)
    Await.result(handler(HttpRequest(HttpMethods.POST, "/run-events")
      .withEntity(ContentTypes.`application/json`, """{"pipelineIds":["p1"]}""")), 5.seconds)
  }

  "a run stream" should {
    "give its place back and leave nothing registered when it cannot be opened" in {
      val registry = new PipelineRunRegistry()(system.toTyped)
      val slots    = new AccountSlots(2)
      (1 to 3).foreach { _ =>
        post(registry, slots, _ => Future.failed(new IllegalStateException("database down"))).status shouldBe StatusCodes.InternalServerError
      }
      slots.inUse(user.id.value) shouldBe 0
      registry.subscriberCountForTest("p1") shouldBe 0
    }

    "send a comment whenever it has been silent for the heartbeat's time" in {
      val registry = new PipelineRunRegistry()(system.toTyped)
      val response = post(registry, new AccountSlots(2), _ => Future.successful(Map.empty), RunEventsSettings(heartbeat = 100.millis))
      val frames = Await.result(
        response.entity.dataBytes.via(Framing.delimiter(ByteString("\n\n"), 1 << 20)).map(_.utf8String)
          .take(4).completionTimeout(3.seconds).runWith(Sink.seq), 5.seconds)
      frames.map(_.take(1)) shouldBe Seq(":", "e", ":", ":")
    }
  }
}
