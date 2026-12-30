package com.helio.api.routes.pipelines

import com.helio.domain.model.{AuthenticatedUser, UserId}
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

/** HEL-2276 D3: the subscriber is registered BEFORE the latest runs are read, so a run that ends during the read (too late
 *  for the snapshot) is on the stream. No database: the two lookups are stubs. */
class DashboardRunEventsOrderSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  "an opening run stream" should {
    "deliver a run that finishes while the latest runs are being read" in {
      val registry = new PipelineRunRegistry()(system.toTyped)
      val handler = Route.toFunction(new DashboardRunEventsRoutes(
        AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001")),
        provide(() => Future.successful(true)),
        ids => Future.successful(ids),
        _ => {
          // The read does not see the run; it ends before the read answers.
          registry.publish("p1", RunStatusEvent("succeeded", runId = Some("during")))
          Future.successful(Map.empty)
        },
        registry, new AccountSlots(20)
      )(executor, materializer).routes)(system.toTyped)

      val response = Await.result(handler(HttpRequest(HttpMethods.POST, "/run-events")
        .withEntity(ContentTypes.`application/json`, """{"pipelineIds":["p1"]}""")), 5.seconds)
      val frames = Await.result(
        response.entity.dataBytes.via(Framing.delimiter(ByteString("\n\n"), 1 << 20)).map(_.utf8String)
          .filterNot(_.startsWith(":")).take(2).completionTimeout(3.seconds).runWith(Sink.seq), 5.seconds)

      frames(0) should startWith("event: latest-runs")
      frames(0) should not include "during"
      frames(1) should startWith("event: run-status")
      frames(1) should include("during")
    }
  }
}
