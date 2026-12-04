package com.helio.api.routes.pipelines

import com.helio.testsupport.UserSeeding
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.api._
import com.helio.api.protocols.pipelines.{JoinStepResponse, PipelineStepResponse, SelectStepResponse, UnionStepResponse}
import com.helio.api.routes.pipelines.PipelineStepRoutes
import com.helio.services.pipelines.PipelineService
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile
import spray.json._
import java.util.UUID
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput
import com.helio.testkit.HelioRouteTest

/** HEL-1977: 404s, select/join/union/lookup create and patch ACL and legacy-config rejection (same subjects as the original [[PipelineStepRoutesSpec]]); shared setup in [[PipelineStepRoutesSupport]]. */
class PipelineStepRoutesJoinUnionLookupSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineStepRoutesSupport {

  "PipelineStepRoutes" should {

    "DELETE returns 404 for unknown id" in {
      Delete("/pipeline-steps/nonexistent-id") ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "GET returns 404 for unknown pipeline id" in {
      Get("/pipelines/nonexistent-pipeline/steps") ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "POST returns 404 for unknown pipeline id" in {
      Post("/pipelines/nonexistent-pipeline/steps", renameReq()) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "POST returns 400 for invalid type discriminator" in {
      val pid = seedPipeline()
      val bad = JsObject("type" -> JsString("invalid-op"), "config" -> JsObject())
      Post(s"/pipelines/$pid/steps", bad) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    // 3.2 — select op accepted by the API with the discriminated-union shape
    "POST with type 'select' returns 201 with typed SelectStepResponse" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/$pid/steps", selectReq()) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.`type` shouldBe "select"
        resp.pipelineId shouldBe pid
        resp shouldBe a [SelectStepResponse]
      }
    }

    // HEL-278: cross-user JoinStep right-source must return 404
    "POST with join type and cross-user right-source returns 404" in {
      cleanSteps(); val pid = seedPipeline()
      // Seed a data source owned by a different user (user 2)
      val otherUserDsId = seedDataSource("00000000-0000-0000-0000-000000000002")
      Post(s"/pipelines/${pid}/steps", joinReq(otherUserDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-278: owner JoinStep with own source must return 201
    "POST with join type and own right-source returns 201" in {
      cleanSteps(); val pid = seedPipeline()
      // Seed a data source owned by the request user (user 1)
      val ownDsId = seedDataSource("00000000-0000-0000-0000-000000000001")
      Post(s"/pipelines/${pid}/steps", joinReq(ownDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.pipelineId shouldBe pid
        resp.`type` shouldBe "join"
      }
    }

    // HEL-950 (design.md Decision 6, ticket.md AC4/AC6a): the empty-id join body reaches
    // addStep from the palette (HEL-958) and the agent/MCP surface. This
    // MUST succeed (201) with the right source left unset -- an empty/unselected id is an
    // incomplete draft, not a security violation. Before the fix, joinCheckF unconditionally
    // called findByIdOwned(DataSourceId(""), user) => None => 404 for EVERY join create,
    // including a fully-specified one whose id happened to decode alongside an empty one --
    // this is the primary regression this change closes.
    "POST with join type and the picker's exact empty-default config succeeds (201), right source unset" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/${pid}/steps", joinDefaultReq()) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.pipelineId shouldBe pid
        resp.`type` shouldBe "join"
        val join = resp.asInstanceOf[JoinStepResponse]
        join.config.secondaryInput shouldBe SecondaryInput.Source("")
      }
    }

    // HEL-911 evaluation-1.md CR4a (cycle 2): Decision 1a's headline behaviour, exercised
    // at the ROUTE layer (422, not just a codec-layer Failure) -- a legacy flat
    // secondary-source field is a hard, named error, never a silently-accepted config.
    "POST with join type and a legacy flat rightDataSourceId config returns 422, creating nothing" in {
      cleanSteps(); val pid = seedPipeline()
      val legacyReq = JsObject(
        "type" -> JsString("join"),
        "config" -> JsObject(
          "rightDataSourceId" -> JsString("ds-1"),
          "joinKey"           -> JsString("id"),
          "joinType"          -> JsString("inner")
        )
      )
      Post(s"/pipelines/${pid}/steps", legacyReq) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include ("rightDataSourceId")
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        responseAs[Vector[PipelineStepResponse]] shouldBe empty
      }
    }

    "POST with union type and a legacy flat otherDataSourceId config returns 422, creating nothing" in {
      cleanSteps(); val pid = seedPipeline()
      val legacyReq = JsObject(
        "type" -> JsString("union"),
        "config" -> JsObject(
          "otherDataSourceId" -> JsString("ds-1"),
          "mode"              -> JsString("byPosition")
        )
      )
      Post(s"/pipelines/${pid}/steps", legacyReq) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include ("otherDataSourceId")
      }
    }

    "POST with lookup type and a legacy flat referenceDataSourceId config returns 422, creating nothing" in {
      cleanSteps(); val pid = seedPipeline()
      val legacyReq = JsObject(
        "type" -> JsString("lookup"),
        "config" -> JsObject(
          "referenceDataSourceId" -> JsString("ds-1"),
          "sourceKey"             -> JsString("a"),
          "lookupKey"             -> JsString("b"),
          "columns"               -> JsArray()
        )
      )
      Post(s"/pipelines/${pid}/steps", legacyReq) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include ("referenceDataSourceId")
      }
    }

    // Same regression, PATCH half: clearing an already-set right source back to "" must
    // stay allowed (it's un-setting a draft, not referencing a cross-user source).
    "PATCH join step config to an empty secondaryInput stays allowed (200)" in {
      cleanSteps(); val pid = seedPipeline()
      val ownDsId = seedDataSource("00000000-0000-0000-0000-000000000001")
      var stepId = ""
      Post(s"/pipelines/${pid}/steps", joinReq(ownDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        stepId = responseAs[PipelineStepResponse].id
      }

      val patchBody = JsObject(
        "config" -> JsObject(
          "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")),
          "joinKey"           -> JsString("id"),
          "joinType"          -> JsString("inner")
        )
      )
      Patch(s"/pipeline-steps/$stepId", patchBody) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineStepResponse]
        val join = resp.asInstanceOf[JoinStepResponse]
        join.config.secondaryInput shouldBe SecondaryInput.Source("")
      }
    }

    // HEL-278 (design.md Decision 9): cross-user JoinStep right-source on PATCH must return
    // 404 with the persisted config left unchanged -- the updateStep half of the ACL check,
    // mirroring union's/lookup's equivalent tests. Proves the shared-extractor rewrite did
    // not weaken updateStep's cross-user check for join.
    "PATCH join step config to cross-user right-source returns 404 and leaves config unchanged" in {
      cleanSteps(); val pid = seedPipeline()
      val ownDsId = seedDataSource("00000000-0000-0000-0000-000000000001")
      var stepId = ""
      Post(s"/pipelines/${pid}/steps", joinReq(ownDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        stepId = responseAs[PipelineStepResponse].id
      }

      val otherUserDsId = seedDataSource("00000000-0000-0000-0000-000000000002")
      val patchBody = JsObject(
        "config" -> JsObject(
          "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(otherUserDsId)),
          "joinKey"           -> JsString("id"),
          "joinType"          -> JsString("inner")
        )
      )
      Patch(s"/pipeline-steps/$stepId", patchBody) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        val join = steps.collectFirst { case j: JoinStepResponse => j }
        join should not be empty
        join.get.config.secondaryInput shouldBe SecondaryInput.Source(ownDsId)
      }
    }

    // HEL-384 (design.md Decision 9): cross-user UnionStep other-source must return 404
    "POST with union type and cross-user other-source returns 404" in {
      cleanSteps(); val pid = seedPipeline()
      // Seed a data source owned by a different user (user 2)
      val otherUserDsId = seedDataSource("00000000-0000-0000-0000-000000000002")
      Post(s"/pipelines/${pid}/steps", unionReq(otherUserDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-384 (design.md Decision 9): owner UnionStep with own source must return 201
    "POST with union type and own other-source returns 201" in {
      cleanSteps(); val pid = seedPipeline()
      // Seed a data source owned by the request user (user 1)
      val ownDsId = seedDataSource("00000000-0000-0000-0000-000000000001")
      Post(s"/pipelines/${pid}/steps", unionReq(ownDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.pipelineId shouldBe pid
        resp.`type` shouldBe "union"
      }
    }

    // HEL-384 (design.md Decision 9): cross-user UnionStep other-source on PATCH must return
    // 404 with the persisted config left unchanged — the updateStep half of the ACL check that
    // the POST pair above doesn't reach (no join equivalent exists for this scenario).
    "PATCH union step config to cross-user other-source returns 404 and leaves config unchanged" in {
      cleanSteps(); val pid = seedPipeline()
      val ownDsId = seedDataSource("00000000-0000-0000-0000-000000000001")
      var stepId = ""
      Post(s"/pipelines/${pid}/steps", unionReq(ownDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        stepId = responseAs[PipelineStepResponse].id
      }

      val otherUserDsId = seedDataSource("00000000-0000-0000-0000-000000000002")
      val patchBody = JsObject(
        "config" -> JsObject(
          "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(otherUserDsId)),
          "mode"              -> JsString("byPosition")
        )
      )
      Patch(s"/pipeline-steps/$stepId", patchBody) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        val union = steps.collectFirst { case u: UnionStepResponse => u }
        union should not be empty
        union.get.config.secondaryInput shouldBe SecondaryInput.Source(ownDsId)
      }
    }

    // HEL-620 (mirrors HEL-386 change request 2 regression, design.md Decision 1's "empty is
    // a no-op, not an error" philosophy): the "+ Add transformation step" picker POSTs
    // defaultConfigFor("union") — { secondaryInput: {kind:"source",dataSourceId:""}, mode: "byPosition" }. This MUST
    // succeed (201) with the other source left unset — an empty/unselected id is an
    // incomplete draft, not a security violation (nothing to leak against an unset id).
    // Before the fix, unionCheckF unconditionally called
    // findByIdOwned(DataSourceId(""), user) => None => 404, so a union step could never be
    // created via the primary UI flow.
    "POST with union type and the picker's exact empty-default config succeeds (201), other source unset" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/${pid}/steps", unionDefaultReq()) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.pipelineId shouldBe pid
        resp.`type` shouldBe "union"
        val union = resp.asInstanceOf[UnionStepResponse]
        union.config.secondaryInput shouldBe SecondaryInput.Source("")
      }
    }

    // Same regression, PATCH half: clearing an already-set other source back to "" must stay
    // allowed (it's un-setting a draft, not referencing a cross-user source).
    "PATCH union step config to an empty secondaryInput stays allowed (200)" in {
      cleanSteps(); val pid = seedPipeline()
      val ownDsId = seedDataSource("00000000-0000-0000-0000-000000000001")
      var stepId = ""
      Post(s"/pipelines/${pid}/steps", unionReq(ownDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        stepId = responseAs[PipelineStepResponse].id
      }

      val patchBody = JsObject(
        "config" -> JsObject(
          "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")),
          "mode"              -> JsString("byPosition")
        )
      )
      Patch(s"/pipeline-steps/$stepId", patchBody) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineStepResponse]
        val union = resp.asInstanceOf[UnionStepResponse]
        union.config.secondaryInput shouldBe SecondaryInput.Source("")
      }
    }

    // HEL-386 (design.md Decision 9): cross-user LookupStep reference-source must return 404
    "POST with lookup type and cross-user reference-source returns 404" in {
      cleanSteps(); val pid = seedPipeline()
      val otherUserDsId = seedDataSource("00000000-0000-0000-0000-000000000002")
      Post(s"/pipelines/${pid}/steps", lookupReq(otherUserDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-386 (design.md Decision 9): owner LookupStep with own source must return 201
    "POST with lookup type and own reference-source returns 201" in {
      cleanSteps(); val pid = seedPipeline()
      val ownDsId = seedDataSource("00000000-0000-0000-0000-000000000001")
      Post(s"/pipelines/${pid}/steps", lookupReq(ownDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.pipelineId shouldBe pid
        resp.`type` shouldBe "lookup"
      }
    }
  }
}
