package com.helio.api.routes.googlesheets

import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.googlesheets.GoogleTokenException
import com.helio.services.pipelines.PipelineSchedulerService
import com.helio.testsupport.FakeRetryTiming
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import scala.concurrent.Future

/** What a Google Sheets read says when it fails, on every surface: the fixed text and its status reach preview, refresh, dry run, step
 *  preview, run, scheduled run and run history. The refusals Google makes of one sheet are in `GoogleSheetsRefusalSpec`. */
class GoogleSheetsReadMessageSpec extends AnyWordSpec with Matchers with GoogleSheetsReadFixture {

  private val Unavailable = "Google Sheets is unavailable right now; try again shortly"
  private val EmptyHeader = "The header cell 2 is empty"
  private val TooMany     = "Google Sheets is getting too many requests right now; try again in a few minutes"

  // ---- causes: each leaves the world so that the NEXT read fails that way ----

  private val revokedAtRefresh: () => Unit = () => { connected(expiresInSeconds = -1); invalidGrant() }
  private val secondReadAfterRevoked: Rig => Unit = r => {
    revokedAtRefresh()
    send(HttpMethods.GET, s"/api/sources/${r.sourceId}/preview").body should include(Reconnect)
    ()
  }
  private val refusedWithFreshToken: () => Unit = () => { connected(); sheetsMode = "401" }
  private val neverConnected: () => Unit        = () => { sql1(sqlu"DELETE FROM google_sheets_grants"); () }
  private val tokenEndpointDown: () => Unit = () => {
    connected(expiresInSeconds = -1)
    stub.onRefresh = _ => Future.failed(GoogleTokenException(500, None))
  }
  private val emptyHeaderCell: () => Unit = () => { connected(); sheetsMode = "emptyHeader" }

  "a Google Sheets read" should {
    "say to reconnect when the refresh is refused" in {
      everySurface(rig(), Reconnect, 422)(_ => revokedAtRefresh())
    }

    "say Google Sheets is not connected on the read after the revocation" in {
      everySurface(rig(), NotConnected, 422)(secondReadAfterRevoked)
    }

    "say to reconnect when Google answers 401 to a token that still looks valid, after one request" in {
      val r = rig()
      everySurface(r, Reconnect, 422)(_ => refusedWithFreshToken())
      refusedWithFreshToken()
      requests.clear()
      val infer = draft("infer", r.connectorId)
      summary("infer", infer, Reconnect) shouldBe "infer: 422 message"
      requests.size shouldBe 1
      requests.clear()
      val test = draft("test", r.connectorId)
      summary("connection test", test, Reconnect) shouldBe "connection test: 200 message"
      test.json.fields("ok") shouldBe JsFalse
      requests.size shouldBe 1
      leaksNothing(infer.body + test.body)
    }

    "say Google Sheets is not connected when the owner never connected" in {
      everySurface(rig(), NotConnected, 422)(_ => neverConnected())
    }

    "answer 503 with Retry-After when Google's token endpoint fails" in {
      val r = rig()
      everySurface(r, Unavailable, 503)(_ => tokenEndpointDown())
      // The sample read, once here rather than on every surface.
      tokenEndpointDown()
      summary("sample", send(HttpMethods.GET, s"/api/data-sources/${r.sourceId}/sample"), Unavailable) shouldBe "sample: 503 retry-after=10 message"
    }

    Seq("500", "503").foreach { status =>
      s"answer 503 with Retry-After when Google answers a read with $status" in {
        everySurface(rig(), Unavailable, 503)(_ => sheetsMode = status)
      }
    }

    "say Google is getting too many requests when it answers 429, after the retries of an engine read" in {
      val r      = rig()
      val timing = new FakeRetryTiming
      serve(readRoutes(retryTiming = Some(timing.timing)))
      val sent = Map("preview" -> 1, "refresh" -> 1, "dry run" -> 4, "step preview" -> 4, "run" -> 4)
      everySurface(r, TooMany, 503, sent = sent)(_ => sheetsMode = "429")
    }

    "name the empty header cell" in {
      everySurface(rig(), EmptyHeader, 422)(_ => emptyHeaderCell())
    }

    "tell an editor of a shared pipeline the same text" in {
      val r = rig()
      shareWithEditorB(r)
      everySurface(r, Reconnect, 422, sessionB)(_ => revokedAtRefresh())
    }

    "store the text of a scheduled run" in {
      val r = rig()
      val put = send(HttpMethods.PUT, s"/api/pipelines/${r.pipelineId}/schedule",
        Some("""{"kind":"cron","expression":"0 * * * *","timezone":"UTC"}"""))
      withClue(put.body)(put.status / 100 shouldBe 2)
      revokedAtRefresh()
      val ec             = typedSystem.executionContext
      val dataSourceRepo = new DataSourceRepository(ctx)(ec)
      val later          = new MutableClock(Instant.now().plusSeconds(86400))
      val scheduler = new PipelineSchedulerService(
        new PipelineScheduleRepository(ctx)(ec), new PipelineRepository(ctx, dataSourceRepo)(ec), new PipelineStepRepository(ctx)(ec),
        new PipelineRunRepository(ctx)(ec), api.pipelineRunService, later
      )(ec)
      // The first pass arms a new schedule's next fire time; the second, two hours on, is past it and runs the pipeline.
      await(scheduler.tickAndAwaitRuns())
      later.set(later.now().plusSeconds(7200))
      await(scheduler.tickAndAwaitRuns())
      storedErrors(r.pipelineId) shouldBe Seq(s"""Source "${r.sourceName}": $Reconnect""")
    }

    "keep a refusal that quotes Google out of a run" in {
      val r = rig()
      // HEL-2331: a 429 and a 5xx have fixed texts now, so this uses a status that still quotes the reply.
      sheetsMode = "409"
      val preview = send(HttpMethods.GET, s"/api/sources/${r.sourceId}/preview")
      preview.status shouldBe 502
      preview.body should include("HTTP 409")
      preview.body should not include StubGoogleTokenClient.AccessToken1
      val run = send(HttpMethods.POST, s"/api/pipelines/${r.pipelineId}/run")
      field(run, "message") shouldBe "Pipeline execution failed"
      storedErrors(r.pipelineId) shouldBe Seq("Pipeline execution failed")
    }
  }
}
