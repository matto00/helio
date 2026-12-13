package com.helio.api.routes.pipelines

import com.helio.services.ratelimit.RateLimitConfig
import com.helio.testsupport.{JsonSchemaValidation, SharedPipelineSeeds => Seeds, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-2096, the server half of the shared schedule list wire seam: the body the REAL
 *  `GET /api/pipeline-schedules?include=shared` writes for an owner item, a viewer grant and an editor grant (generated
 *  ids to placeholders) must equal `shared-test-fixtures/pipeline-schedules/shared-schedule-list-response.json` and
 *  validate against `schemas/pipelines/pipeline-schedule-list-response.schema.json`. The client half
 *  (`pipelineScheduleListService.test.ts`) reads the same file. Regenerate with
 *  `HEL2096_WRITE_FIXTURE=1 sbt "testOnly *PipelineScheduleSharedListSeamSpec"`. */
class PipelineScheduleSharedListSeamSpec extends TwoUserRlsApiFixture {

  override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(100000, 60)

  private val path = Paths.get("../shared-test-fixtures/pipeline-schedules/shared-schedule-list-response.json")

  "the shared schedule list wire (server half)" should {
    "write the committed fixture and validate against the schedule list schema" in {
      await(privilegedDb.run(sqlu"TRUNCATE pipelines, data_sources, resource_permissions CASCADE"))
      val own    = Seeds.pipeline(privilegedDb, userB, "Mine")
      val viewer = Seeds.pipeline(privilegedDb, userA, "Shared as viewer")
      val editor = Seeds.pipeline(privilegedDb, userA, "Shared as editor")
      Seeds.schedule(privilegedDb, own, Some("2030-01-01T08:00:00Z"))
      Seeds.schedule(privilegedDb, viewer, Some("2030-01-01T09:00:00Z"))
      Seeds.schedule(privilegedDb, editor, None)
      Seeds.grant(privilegedDb, viewer, Some(userB), "viewer")
      Seeds.grant(privilegedDb, editor, Some(userB), "editor")
      val sources = await(privilegedDb.run(sql"SELECT id, name FROM data_sources WHERE owner_id = $userB::uuid".as[(String, String)]))
      val ids = Map(own -> "{{PIPELINE_OWN}}", viewer -> "{{PIPELINE_VIEWER}}", editor -> "{{PIPELINE_EDITOR}}") ++
        sources.map { case (id, n) => id -> s"{{SOURCE:$n}}" }

      val raw = req(HttpMethods.GET, "/api/pipeline-schedules?include=shared", userB) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String]
      }
      val schema = JsonSchemaValidation.compile("pipelines/pipeline-schedule-list-response.schema.json")
      withClue(s"$raw: ")(JsonSchemaValidation.validationErrors(schema, raw) shouldBe empty)
      def str(s: String): String = ids.foldLeft(s) { case (a, (id, ph)) => a.replace(id, ph) }
      def walk(v: JsValue): JsValue = v match {
        case JsString(s) => JsString(str(s))
        case JsObject(f) => JsObject(f.map { case (k, x) => k -> walk(x) })
        case JsArray(e)  => JsArray(e.map(walk))
        case other       => other
      }
      val produced = walk(raw.parseJson)
      if (sys.env.contains("HEL2096_WRITE_FIXTURE")) {
        Files.createDirectories(path.getParent); Files.writeString(path, produced.prettyPrint + "\n")
      }
      withClue("fixture differs from what the real route writes: ")(Files.readString(path).parseJson shouldBe produced)
      produced.asJsObject.fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("accessRole")) shouldBe
        Vector(JsString("owner"), JsString("viewer"), JsString("editor"))
    }
  }
}
