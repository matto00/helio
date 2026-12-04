package com.helio.api.routes.pipelines

import com.helio.infrastructure.persistence.pipelines.OutputRepository
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.concat
import com.helio.api.{JsonProtocols, PipelineRunRecord, PipelineSummaryResponse}
import com.helio.api.protocols.pipelines.PipelineStepResponse
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.testkit.HelioRouteTest
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import java.nio.file.Paths
import java.util.UUID
import scala.concurrent.duration.DurationInt

/** HEL-265 CS2 — cross-user pipeline ACL coverage.
 *
 *  Seeds pipelines owned by user A, and asserts that every read / write
 *  endpoint returns 404 when user B (a different authenticated user) tries
 *  to reach them — `pipelines`, `pipeline_steps`, `pipeline_runs`,
 *  `/run`, `/run-history`, `/run-events`, `/steps/:id/preview`, the
 *  pipeline-create source-binding check.
 *
 *  Also asserts that user A's own operations succeed (regression guard
 *  for owner read paths). */
class PipelineAclSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineAclSupport {

  "GET /pipelines" should {
    "return only the caller's pipelines (owner filter; cross-user not leaked)" in {
      val pidA = seedOwnedPipeline(userAId)
      val pidB = seedOwnedPipeline(userBId)

      Get("/pipelines") ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.OK
        val ids = responseAs[Vector[PipelineSummaryResponse]].map(_.id)
        ids should contain(pidA.value)
        ids should not contain (pidB.value)
      }
    }
  }


  "GET /pipelines/:id" should {
    "return 200 for the owner" in {
      val pid = seedOwnedPipeline(userAId)
      Get(s"/pipelines/${pid.value}") ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.OK
      }
    }
    "return 404 for a cross-user caller" in {
      val pid = seedOwnedPipeline(userAId)
      Get(s"/pipelines/${pid.value}") ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
    // HEL-1579 (design.md D9): `lastRunStepRowCounts` crosses the wire as an object; absent when not recorded.
    "omit lastRunStepRowCounts for a never-run pipeline" in {
      val pid = seedOwnedPipeline(userAId)
      Get(s"/pipelines/${pid.value}") ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsObject].fields should not contain key("lastRunStepRowCounts")
        responseAs[PipelineSummaryResponse].lastRunStepRowCounts shouldBe None
      }
    }
    "return the stored latest-run per-step counts as an object, in the single and list responses" in {
      import PostgresProfile.api._
      val pid = seedOwnedPipeline(userAId)
      await(db.run(sqlu"""UPDATE pipelines SET last_run_step_row_counts = '{"s1": 10, "s2": 4}'::jsonb WHERE id = ${pid.value}"""))
      Get(s"/pipelines/${pid.value}") ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsObject].fields("lastRunStepRowCounts") shouldBe JsObject("s1" -> JsNumber(10), "s2" -> JsNumber(4))
        responseAs[PipelineSummaryResponse].lastRunStepRowCounts shouldBe Some(Map("s1" -> 10L, "s2" -> 4L))
      }
      Get("/pipelines") ~> routesFor(userA) ~> check {
        responseAs[Vector[PipelineSummaryResponse]].find(_.id == pid.value).flatMap(_.lastRunStepRowCounts) shouldBe Some(Map("s1" -> 10L, "s2" -> 4L))
      }
    }
  }

  "PATCH /pipelines/:id" should {
    "update the name for the owner" in {
      val pid = seedOwnedPipeline(userAId)
      val body = JsObject("name" -> JsString("renamed"))
      Patch(s"/pipelines/${pid.value}", body) ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PipelineSummaryResponse].name shouldBe "renamed"
      }
    }
    "return 404 for a cross-user caller" in {
      val pid = seedOwnedPipeline(userAId)
      val body = JsObject("name" -> JsString("hijack"))
      Patch(s"/pipelines/${pid.value}", body) ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
      Get(s"/pipelines/${pid.value}") ~> routesFor(userA) ~> check {
        responseAs[PipelineSummaryResponse].name shouldBe "pipe"
      }
    }
  }

  "DELETE /pipelines/:id" should {
    "return 204 and remove the row for the owner" in {
      val pid = seedOwnedPipeline(userAId)
      Delete(s"/pipelines/${pid.value}") ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.NoContent
      }
      Get(s"/pipelines/${pid.value}") ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
    "return 404 for a cross-user caller and leave the row in place" in {
      val pid = seedOwnedPipeline(userAId)
      Delete(s"/pipelines/${pid.value}") ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
      Get(s"/pipelines/${pid.value}") ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.OK
      }
    }
  }


  "GET /pipelines/:id/analyze" should {
    "return 404 for a cross-user caller" in {
      val pid = seedOwnedPipeline(userAId)
      Get(s"/pipelines/${pid.value}/analyze") ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }


  "Pipeline step CRUD" should {

    val renameReq: JsObject = JsObject(
      "type"   -> JsString("rename"),
      "config" -> JsObject("renames" -> JsObject())
    )

    "GET /pipelines/:id/steps returns 404 for a cross-user caller" in {
      val pid = seedOwnedPipeline(userAId)
      Get(s"/pipelines/${pid.value}/steps") ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "POST /pipelines/:id/steps returns 404 for a cross-user caller" in {
      val pid = seedOwnedPipeline(userAId)
      Post(s"/pipelines/${pid.value}/steps", renameReq) ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
      // Confirm no step was created — owner-side count is zero.
      Get(s"/pipelines/${pid.value}/steps") ~> routesFor(userA) ~> check {
        responseAs[Vector[PipelineStepResponse]] shouldBe empty
      }
    }

    "PATCH /pipeline-steps/:id returns 404 for a cross-user caller" in {
      val pid = seedOwnedPipeline(userAId)
      var stepId = ""
      Post(s"/pipelines/${pid.value}/steps", renameReq) ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.Created
        stepId = responseAs[PipelineStepResponse].id
      }
      val patchBody = JsObject(
        "config" -> JsObject("renames" -> JsObject("hijacked" -> JsString("yes")))
      )
      Patch(s"/pipeline-steps/$stepId", patchBody) ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "DELETE /pipeline-steps/:id returns 404 for a cross-user caller and leaves the row" in {
      val pid = seedOwnedPipeline(userAId)
      var stepId = ""
      Post(s"/pipelines/${pid.value}/steps", renameReq) ~> routesFor(userA) ~> check {
        stepId = responseAs[PipelineStepResponse].id
      }
      Delete(s"/pipeline-steps/$stepId") ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
      // Owner can still see + delete the step.
      Delete(s"/pipeline-steps/$stepId") ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.OK
      }
    }
  }


  "POST /pipelines/:id/run" should {
    "return 404 for a cross-user caller" in {
      val pid = seedOwnedPipeline(userAId)
      Post(s"/pipelines/${pid.value}/run") ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "GET /pipelines/:id/steps/:stepId/preview" should {
    "return 404 for a cross-user caller" in {
      val pid = seedOwnedPipeline(userAId)
      Get(s"/pipelines/${pid.value}/steps/anything/preview") ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "GET /pipelines/:id/run-history" should {
    "return only the owner's run records" in {
      val pid = seedOwnedPipeline(userAId)
      Get(s"/pipelines/${pid.value}/run-history") ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[Vector[PipelineRunRecord]] shouldBe empty
      }
    }
    "return 404 for a cross-user caller" in {
      val pid = seedOwnedPipeline(userAId)
      Get(s"/pipelines/${pid.value}/run-history") ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "GET /pipelines/:id/run-events (SSE)" should {
    "return 404 for a cross-user caller" in {
      val pid = seedOwnedPipeline(userAId)
      Get(s"/pipelines/${pid.value}/run-events") ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }


  "POST /pipelines" should {
    "reject a sourceDataSourceId the caller does not own with 404 (not 400)" in {
      // userA owns the data source; userB attempts to bind their new pipeline
      // to it. Should be indistinguishable from the source not existing.
      val dsIdOwnedByA = seedOwnedDataSource(userAId)
      val body = JsObject(
        "name"               -> JsString("hijacked-pipeline"),
        "roots"              -> JsArray(JsObject("sourceId" -> JsString(dsIdOwnedByA))),
        "outputDataTypeName" -> JsString("hijacked-dt")
      )
      Post("/pipelines", body) ~> routesFor(userB) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "accept a sourceDataSourceId the caller owns and create the pipeline" in {
      val dsIdOwnedByA = seedOwnedDataSource(userAId)
      val body = JsObject(
        "name"               -> JsString("owned-pipeline"),
        "roots"              -> JsArray(JsObject("sourceId" -> JsString(dsIdOwnedByA))),
        "outputDataTypeName" -> JsString("owned-dt")
      )
      Post("/pipelines", body) ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.Created
        responseAs[PipelineSummaryResponse].name shouldBe "owned-pipeline"
      }
    }

    // HEL-913 task 7.1 (design.md decision 11, "no deprecation"; specs/pipeline-create-api
    // /spec.md's "A legacy scalar sourceDataSourceId body is rejected" scenario): the OLD scalar
    // field is not a tolerated alias -- a body naming it (and omitting `roots`) 400s exactly like
    // any other body missing `roots`, with no separate legacy-detection branch to bypass.
    "reject a legacy scalar sourceDataSourceId body with 400 (no roots key at all)" in {
      val dsIdOwnedByA = seedOwnedDataSource(userAId)
      val body = JsObject(
        "name"               -> JsString("legacy-shape-pipeline"),
        "sourceDataSourceId" -> JsString(dsIdOwnedByA)
      )
      Post("/pipelines", body) ~> Route.seal(routesFor(userA)) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    // HEL-913 task 7.1/R8: an empty `roots` array is a 400, never a silently-empty pipeline.
    "reject an empty roots array with 400" in {
      val body = JsObject("name" -> JsString("no-roots-pipeline"), "roots" -> JsArray())
      Post("/pipelines", body) ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    // HEL-1480 (coverage gap found by HEL-1463's mutation run): no route-layer check rejects a blank
    // pipeline name; the 400 comes from the service's own `name is required` guard. The roots are
    // valid, so a different 400 cannot satisfy this.
    "reject a blank name with 400 and the curated message, creating nothing (HEL-1480)" in {
      val dsIdOwnedByA = seedOwnedDataSource(userAId)
      val body = JsObject("name" -> JsString("   "), "roots" -> JsArray(JsObject("sourceId" -> JsString(dsIdOwnedByA))))
      Post("/pipelines", body) ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("name is required")
      }
    }

    // HEL-913 R8: a blank/whitespace root sourceId is a 400 -- explicitly with NO ownership
    // lookup performed for that root (the HEL-950 empty-seed-id guard does not extend to roots).
    "reject a root with a blank sourceId with 400" in {
      val body = JsObject(
        "name"  -> JsString("blank-root-pipeline"),
        "roots" -> JsArray(JsObject("sourceId" -> JsString("   ")))
      )
      Post("/pipelines", body) ~> routesFor(userA) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }
}
