package com.helio.api.routes.pipelines

import com.helio.services.ratelimit.RateLimitConfig
import com.helio.testsupport.{JsonSchemaValidation, SharedPipelineSeeds => Seeds, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-2077, the server half of the shared-pipeline-list wire seam: the body the REAL `GET /api/pipelines?include=shared`
 *  writes for an owner, a viewer grant and an editor grant (generated ids to placeholders, instants to one fixed
 *  instant) must equal `shared-test-fixtures/pipeline-list/shared-list-response.json` and every item must validate
 *  against `schemas/pipelines/pipeline-summary.schema.json`. The client half (`pipelineService.sharedList.test.ts`) reads
 *  the same file. Each root has its own id, distinct from its pipeline's, so a client that confuses them fails there. Regenerate with `HEL2077_WRITE_FIXTURE=1 sbt "testOnly *PipelineSharedListSeamSpec"`. */
class PipelineSharedListSeamSpec extends TwoUserRlsApiFixture {

  override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(100000, 60)

  private val path    = Paths.get("../shared-test-fixtures/pipeline-list/shared-list-response.json")
  private val instant = "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z".r

  "the shared pipeline list wire (server half)" should {
    "write the committed fixture and validate against the pipeline summary schema" in {
      await(privilegedDb.run(sqlu"TRUNCATE pipelines, data_sources, resource_permissions CASCADE"))
      val own    = Seeds.pipeline(privilegedDb, userB, "Mine", 30)
      val viewer = Seeds.pipeline(privilegedDb, userA, "Shared as viewer", 20)
      val editor = Seeds.pipeline(privilegedDb, userA, "Shared as editor", 10)
      Seeds.grant(privilegedDb, viewer, Some(userB), "viewer")
      Seeds.grant(privilegedDb, editor, Some(userB), "editor")
      val sources = await(privilegedDb.run(sql"SELECT id, name FROM data_sources".as[(String, String)]))
      val roots = Map(Seeds.rootOf(privilegedDb, own) -> "{{ROOT_OWN}}", Seeds.rootOf(privilegedDb, viewer) -> "{{ROOT_VIEWER}}",
        Seeds.rootOf(privilegedDb, editor) -> "{{ROOT_EDITOR}}")
      val ids = roots ++ Map(own -> "{{PIPELINE_OWN}}", viewer -> "{{PIPELINE_VIEWER}}", editor -> "{{PIPELINE_EDITOR}}",
        userA -> "{{USER_OWNER}}", userB -> "{{USER_GRANTEE}}") ++ sources.map { case (id, n) => id -> s"{{SOURCE:$n}}" }

      val raw = req(HttpMethods.GET, "/api/pipelines?include=shared", userB) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String]
      }
      val schema = JsonSchemaValidation.compile("pipelines/pipeline-summary.schema.json")
      raw.parseJson.asInstanceOf[JsArray].elements.foreach { item =>
        withClue(s"${item.compactPrint}: ")(JsonSchemaValidation.validationErrors(schema, item.compactPrint) shouldBe empty)
      }
      def str(s: String): String = instant.replaceAllIn(ids.foldLeft(s) { case (a, (id, ph)) => a.replace(id, ph) }, "2026-01-01T00:00:00Z")
      def walk(v: JsValue): JsValue = v match {
        case JsString(s) => JsString(str(s))
        case JsObject(f) => JsObject(f.map { case (k, x) => k -> walk(x) })
        case JsArray(e)  => JsArray(e.map(walk))
        case other       => other
      }
      val produced = walk(raw.parseJson)
      if (sys.env.contains("HEL2077_WRITE_FIXTURE")) {
        Files.createDirectories(path.getParent); Files.writeString(path, produced.prettyPrint + "\n")
      }
      withClue("fixture differs from what the real route writes: ")(Files.readString(path).parseJson shouldBe produced)
      produced.asInstanceOf[JsArray].elements.map(_.asJsObject.fields("accessRole")) shouldBe
        Vector(JsString("editor"), JsString("viewer"), JsString("owner"))
    }
  }
}
