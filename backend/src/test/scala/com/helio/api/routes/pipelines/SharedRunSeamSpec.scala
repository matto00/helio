package com.helio.api.routes.pipelines

import com.helio.api.{JsonProtocols, LatestRunResponse}
import com.helio.api.protocols.pipelines.{FinishedRunSummary, OutputHistoryRead, OutputInsightRead, OutputMetaRead, PipelineSummaryRead, RowsRead, RunSharingRequests}
import com.helio.domain.model.{AuthenticatedUser, PipelineId, UserId}
import com.helio.infrastructure.persistence.pipelines.FinishedRun
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.nio.file.{Files, Paths}
import java.time.Instant
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** HEL-2276 seam: the server's half of `shared-test-fixtures/run-sharing`, whose page half is `runSharing.seam.test.ts`.
 *  The request bodies the page sends are read by the real parsers, and the frames and lines the page reads are the ones
 *  the server writes, byte for byte. */
class SharedRunSeamSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols {

  private def fixture(name: String): JsObject =
    Files.readString(Paths.get(s"../shared-test-fixtures/run-sharing/$name")).parseJson.asJsObject

  private def strings(name: String, key: String): Vector[String] = fixture(name).fields(key).convertTo[Vector[String]]

  private val first  = "5f0d3a52-1111-4222-8333-000000000001"
  private val second = "5f0d3a52-1111-4222-8333-000000000002"

  "the run stream" should {
    "read the page's request" in {
      RunSharingRequests.events(fixture("run-events-request.json")).map(_.pipelineIds) shouldBe Right(Vector(first, second))
    }

    "write the frames the page reads" in {
      val now    = Instant.parse("2026-01-01T00:00:10Z")
      val latest = DashboardRunFrames.latestRuns(
        Vector(PipelineId(first), PipelineId(second)),
        Map(PipelineId(first) -> Vector(FinishedRun("run-1", "succeeded", now.minusMillis(2000)))),
        now
      )
      val status = DashboardRunFrames.runStatus(second, RunStatusEvent("failed", errorLog = Some("not sent"), runId = Some("run-2")))
      Vector(latest, status, DashboardRunFrames.Reopen).map(_.utf8String) shouldBe strings("run-events-frames.json", "frames")
    }
  }

  "the latest-run read" should {
    "write the answer the page reads" in {
      val answer = LatestRunResponse(
        "run-2", "running", completedAt = None, rowCount = None, errorLog = None,
        finishedRuns = Vector(FinishedRunSummary("run-1", "succeeded", 2000))
      )
      answer.toJson shouldBe fixture("latest-run.json").fields("answer")
    }
  }

  "the joint read" should {
    "read the page's request as the five reads it stands for" in {
      RunSharingRequests.reads(fixture("run-reads-request.json")).map(_.reads) shouldBe Right(Vector(
        RowsRead("out-1", 0, 200, Some("score:desc"), Some("""{"ops":[{"column":"name","op":"eq","value":"b"}]}""")),
        OutputMetaRead("out-1"), OutputHistoryRead("out-1"), OutputInsightRead("out-1"), PipelineSummaryRead("pipe-1")
      ))
    }

    "write the lines the page reads" in {
      val expected = strings("run-reads-lines.json", "lines")
      // Each single route answers the body its line holds; the joint route must put them in exactly these lines.
      val answers = expected.map(line => line.substring(line.indexOf("\"body\":") + 7, line.length - 2))
      val single: HttpRequest => Future[HttpResponse] = request => {
        val (status, body) = if (request.uri.path.toString.endsWith("/rows")) StatusCodes.OK -> answers(0)
        else StatusCodes.NotFound -> answers(1)
        Future.successful(HttpResponse(status, entity = HttpEntity(ContentTypes.`application/json`, body)))
      }
      val handler = Route.toFunction(new JointReadRoutes(
        AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001")), () => single, JointReadLimits(), JointReadSettings(8192),
        asked => Future.successful(asked.size)
      )(executor, materializer).routes)(system.toTyped)
      val body = """{"reads":[{"kind":"rows","outputId":"out-1","offset":0,"limit":200},{"kind":"output","outputId":"gone"}]}"""
      val response = Await.result(handler(HttpRequest(HttpMethods.POST, "/run-reads").withEntity(ContentTypes.`application/json`, body)), 10.seconds)
      val written  = Await.result(response.entity.toStrict(10.seconds), 10.seconds).data.utf8String
      written.split("\n").map(_ + "\n").sorted shouldBe expected.sorted
    }
  }
}
