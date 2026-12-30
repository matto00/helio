package com.helio.api.routes.pipelines

import com.helio.api.JsonProtocols
import com.helio.domain.model._
import com.helio.services.pipelines.PipelineRunService
import com.helio.spark.PipelineRunCache
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport}
import com.helio.testsupport.JsonSchemaValidation
import org.apache.pekko.http.scaladsl.model.{StatusCode, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.UUID

/** `finishedRuns` of `GET /api/pipelines/:id/runs/latest`: the newest succeeded and newest finished run, so that a
 *  success is not hidden by whatever follows it. Real database. */
class LatestRunFinishedRunsSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with TempDirectorySupport
    with PipelineRunRoutesSupport {

  private def newRun(): PipelineRunId = PipelineRunId(UUID.randomUUID().toString)

  private def started(pid: PipelineId, at: Instant): PipelineRunId = {
    val id = newRun()
    await(pipelineRunRepo.insertRun(id, pid, at, dummyUser))
    id
  }

  private def finish(id: PipelineRunId, status: String, at: Instant): Unit =
    await(pipelineRunRepo.updateRunTerminal(id, status, at, rowCount = Some(1), errorLog = None, dummyUser,
      truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))

  private def ran(pid: PipelineId, status: String, from: Instant, to: Instant): PipelineRunId = {
    val id = started(pid, from)
    finish(id, status, to)
    id
  }

  private def pipeline(): PipelineId = seedPipeline(seedDs("dataset"))

  private def read(pid: PipelineId, user: AuthenticatedUser = dummyUser): (StatusCode, JsObject) =
    Get(s"/pipelines/${pid.value}/runs/latest") ~> makeRoutes(new PipelineRunCache(), pipelineRunRepo, user = user) ~> check {
      val body = responseAs[String].parseJson.asJsObject
      if (status == StatusCodes.OK) {
        val schema = JsonSchemaValidation.compile("pipelines/latest-run-response.schema.json")
        JsonSchemaValidation.validationErrors(schema, body.compactPrint) shouldBe empty
      }
      status -> body
    }

  /** (runId, status) of each `finishedRuns` entry, after checking its age is not negative. */
  private def finished(body: JsObject): Set[(String, String)] =
    body.fields("finishedRuns") match {
      case JsArray(runs) =>
        runs.map(_.asJsObject.getFields("runId", "status", "ageMs") match {
          case Seq(JsString(id), JsString(status), JsNumber(age)) =>
            age should be >= BigDecimal(0)
            id -> status
          case other => fail(s"unexpected entry $other")
        }).toSet
      case other => fail(s"unexpected finishedRuns $other")
    }

  private def user(): AuthenticatedUser = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO users (id, email, display_name, created_at, updated_at)
                          VALUES ($id::uuid, ${s"$id@test"}, 'Other', now(), now())"""))
    AuthenticatedUser(UserId(id))
  }

  private def t0: Instant = Instant.now().minusSeconds(60)

  "GET /pipelines/:id/runs/latest finishedRuns" should {

    "list a success once when it is also the newest finished run" in {
      val pid = pipeline()
      val ok  = ran(pid, "succeeded", t0, t0.plusSeconds(1))
      val (code, body) = read(pid)
      code shouldBe StatusCodes.OK
      body.fields("finishedRuns").asInstanceOf[JsArray].elements should have size 1
      finished(body) shouldBe Set(ok.value -> "succeeded")
    }

    "keep the success behind a later failed run" in {
      val pid    = pipeline()
      val from   = t0
      val ok     = ran(pid, "succeeded", from, from.plusSeconds(1))
      val failed = ran(pid, "failed", from.plusSeconds(2), from.plusSeconds(3))
      val (_, body) = read(pid)
      body.fields("id") shouldBe JsString(failed.value)
      finished(body) shouldBe Set(ok.value -> "succeeded", failed.value -> "failed")
    }

    "keep the success behind a later dry run" in {
      val pid  = pipeline()
      val from = t0
      val ok   = ran(pid, "succeeded", from, from.plusSeconds(1))
      val dry  = newRun()
      await(pipelineRunRepo.insertDryRun(dry, pid, from.plusSeconds(2), rowCount = 1, dummyUser, PipelineRunService.EmptyTruncationJson))
      val (_, body) = read(pid)
      body.fields("id") shouldBe JsString(dry.value)
      finished(body) shouldBe Set(ok.value -> "succeeded", dry.value -> "dry_run")
    }

    "keep the success behind a run still in progress" in {
      val pid     = pipeline()
      val from    = t0
      val ok      = ran(pid, "succeeded", from, from.plusSeconds(1))
      val running = started(pid, from.plusSeconds(2))
      val (_, body) = read(pid)
      body.fields("id") shouldBe JsString(running.value)
      finished(body) shouldBe Set(ok.value -> "succeeded")
    }

    "name an older-started success that ended after a newer-started run failed" in {
      val pid    = pipeline()
      val from   = t0
      val slow   = started(pid, from)
      val failed = ran(pid, "failed", from.plusSeconds(1), from.plusSeconds(2))
      finish(slow, "succeeded", from.plusSeconds(3))
      val (_, body) = read(pid)
      body.fields("id") shouldBe JsString(failed.value)
      finished(body) shouldBe Set(slow.value -> "succeeded")
    }

    "keep the newer-started success when an older-started run fails after it" in {
      val pid  = pipeline()
      val from = t0
      val slow = started(pid, from)
      val ok   = ran(pid, "succeeded", from.plusSeconds(1), from.plusSeconds(2))
      finish(slow, "failed", from.plusSeconds(3))
      val (_, body) = read(pid)
      finished(body) shouldBe Set(ok.value -> "succeeded", slow.value -> "failed")
    }

    "be empty while the only run is in progress" in {
      val pid     = pipeline()
      val running = started(pid, t0)
      val (code, body) = read(pid)
      code shouldBe StatusCodes.OK
      body.fields("id") shouldBe JsString(running.value)
      body.fields("finishedRuns") shouldBe JsArray()
    }

    "be given to a viewer grantee, and refused to everyone else as before" in {
      val pid = pipeline()
      val ok  = ran(pid, "succeeded", t0, t0.plusSeconds(1))
      val viewer = user()
      await(db.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                            VALUES ('pipeline', ${pid.value}, ${viewer.id.value}::uuid, 'viewer', now())"""))
      finished(read(pid, viewer)._2) shouldBe Set(ok.value -> "succeeded")

      val stranger        = user()
      val unknown         = PipelineId(UUID.randomUUID().toString)
      val (refused, body) = read(pid, stranger)
      val (missing, gone) = read(unknown, stranger)
      refused shouldBe StatusCodes.NotFound
      missing shouldBe StatusCodes.NotFound
      body.compactPrint.replace(pid.value, "ID") shouldBe gone.compactPrint.replace(unknown.value, "ID")
      body.compactPrint should not include ok.value
    }
  }
}
