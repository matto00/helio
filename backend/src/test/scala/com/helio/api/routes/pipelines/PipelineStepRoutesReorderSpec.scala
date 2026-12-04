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
import com.helio.api.protocols.pipelines.{LookupStepResponse, PipelineStepResponse}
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

/** HEL-1977: lookup patch, accepted ops and the steps/order reorder (same subjects as the original [[PipelineStepRoutesSpec]]); shared setup in [[PipelineStepRoutesSupport]]. */
class PipelineStepRoutesReorderSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineStepRoutesSupport {

  "PipelineStepRoutes" should {

    // HEL-386 (design.md Decision 9): cross-user LookupStep reference-source on PATCH must
    // return 404 with the persisted config left unchanged — the updateStep half of the ACL
    // check, mirroring union's task 6.8 (no join equivalent exists for this scenario).
    "PATCH lookup step config to cross-user reference-source returns 404 and leaves config unchanged" in {
      cleanSteps(); val pid = seedPipeline()
      val ownDsId = seedDataSource("00000000-0000-0000-0000-000000000001")
      var stepId = ""
      Post(s"/pipelines/${pid}/steps", lookupReq(ownDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        stepId = responseAs[PipelineStepResponse].id
      }

      val otherUserDsId = seedDataSource("00000000-0000-0000-0000-000000000002")
      val patchBody = JsObject(
        "config" -> JsObject(
          "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(otherUserDsId)),
          "sourceKey"             -> JsString("code"),
          "lookupKey"             -> JsString("code"),
          "columns"               -> JsArray(JsString("label"))
        )
      )
      Patch(s"/pipeline-steps/$stepId", patchBody) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        val lookup = steps.collectFirst { case l: LookupStepResponse => l }
        lookup should not be empty
        lookup.get.config.secondaryInput shouldBe SecondaryInput.Source(ownDsId)
      }
    }

    // HEL-386 evaluation-1.md change request 1+2 (regression): the "+ Add transformation
    // step" picker POSTs defaultConfigFor("lookup") — an entirely empty config, including
    // secondaryInput: {kind:"source",dataSourceId:""}. This MUST succeed (201) with the reference source left
    // unset — an empty/unselected reference id is an incomplete draft, not a security
    // violation (nothing to leak against an unset id), matching design.md Decision 1's
    // "empty is a no-op, not an error" philosophy and Decision 6's execute-time-only
    // failure scoping. Before the fix, lookupCheckF unconditionally called
    // findByIdOwned(DataSourceId(""), user) => None => 404, so a lookup step could never
    // be created via the primary UI flow.
    "POST with lookup type and the picker's exact empty-default config succeeds (201), reference source unset" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/${pid}/steps", lookupDefaultReq()) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.pipelineId shouldBe pid
        resp.`type` shouldBe "lookup"
        val lookup = resp.asInstanceOf[LookupStepResponse]
        lookup.config.secondaryInput shouldBe SecondaryInput.Source("")
      }
    }

    // Same regression, PATCH half: clearing an already-set reference source back to "" must
    // stay allowed (it's un-setting a draft, not referencing a cross-user source).
    "PATCH lookup step config to an empty secondaryInput stays allowed (200)" in {
      cleanSteps(); val pid = seedPipeline()
      val ownDsId = seedDataSource("00000000-0000-0000-0000-000000000001")
      var stepId = ""
      Post(s"/pipelines/${pid}/steps", lookupReq(ownDsId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        stepId = responseAs[PipelineStepResponse].id
      }

      val patchBody = JsObject(
        "config" -> JsObject(
          "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")),
          "sourceKey"             -> JsString("code"),
          "lookupKey"             -> JsString("code"),
          "columns"               -> JsArray(JsString("label"))
        )
      )
      Patch(s"/pipeline-steps/$stepId", patchBody) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineStepResponse]
        val lookup = resp.asInstanceOf[LookupStepResponse]
        lookup.config.secondaryInput shouldBe SecondaryInput.Source("")
      }
    }

    // CS2c-3a -- aggregate was previously absent from PipelineService.AllowedOps
    "POST with type 'aggregate' is accepted (regression: AllowedOps drift)" in {
      cleanSteps(); val pid = seedPipeline()
      val body = JsObject(
        "type" -> JsString("aggregate"),
        "config" -> JsObject(
          "groupBy"      -> JsArray(),
          "aggregations" -> JsArray()
        )
      )
      Post(s"/pipelines/$pid/steps", body) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[PipelineStepResponse].`type` shouldBe "aggregate"
      }
    }

    // HEL-219 -- splittext is the 11th step kind; regression coverage for the
    // same AllowedOps/CHECK-constraint drift class the aggregate test above guards.
    "POST with type 'splittext' is accepted" in {
      cleanSteps(); val pid = seedPipeline()
      val body = JsObject(
        "type" -> JsString("splittext"),
        "config" -> JsObject(
          "field"      -> JsString("content"),
          "mode"       -> JsString("paragraph"),
          "indexField" -> JsString("segmentIndex")
        )
      )
      Post(s"/pipelines/$pid/steps", body) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[PipelineStepResponse].`type` shouldBe "splittext"
      }
    }

    // HEL-220 -- extractheadings is the 12th step kind; regression coverage for the
    // same AllowedOps/CHECK-constraint drift class the splittext test above guards.
    "POST with type 'extractheadings' is accepted" in {
      cleanSteps(); val pid = seedPipeline()
      val body = JsObject(
        "type" -> JsString("extractheadings"),
        "config" -> JsObject(
          "field"      -> JsString("content"),
          "indexField" -> JsString("headingIndex"),
          "levelField" -> JsString("headingLevel")
        )
      )
      Post(s"/pipelines/$pid/steps", body) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[PipelineStepResponse].`type` shouldBe "extractheadings"
      }
    }

    // HEL-221 -- chunkbytokencount is the 13th and final "text op" step kind;
    // regression coverage for the same AllowedOps/CHECK-constraint drift class
    // the splittext/extractheadings tests above guard.
    "POST with type 'chunkbytokencount' is accepted" in {
      cleanSteps(); val pid = seedPipeline()
      val body = JsObject(
        "type" -> JsString("chunkbytokencount"),
        "config" -> JsObject(
          "field"            -> JsString("content"),
          "targetTokenCount" -> JsNumber(500),
          "encoding"         -> JsString("o200k_base"),
          "indexField"       -> JsString("chunkIndex"),
          "tokenCountField"  -> JsString("tokenCount")
        )
      )
      Post(s"/pipelines/$pid/steps", body) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[PipelineStepResponse].`type` shouldBe "chunkbytokencount"
      }
    }


    // HEL-908 (design.md decision 15, cycle 9): `PUT /pipelines/:id/steps/order`'s
    // request-shape contract is now TRUNK-ONLY -- `reorderSteps` is repointed
    // at `reorderTrunkInternal`, which relinks the trunk's `parentStepId`
    // chain (not `reorderInternal`'s sibling-scoped position renumber, which
    // is a no-op for a pure trunk since every trunk step has a distinct
    // parent). This test used to seed 3 flat ROOT SIBLINGS and exercise the
    // old sibling-scoped renumber -- superseded: 3 root siblings are not a
    // valid trunk permutation under the new contract (only the position-0
    // root sibling is trunk; the other two are root-level tails), so it is
    // rewritten here to seed a genuine parent-chained trunk and assert the
    // real relink + persistence, end to end through the live route.
    // HEL-973: HEL-913's fail-closed 400 for a multi-root pipeline is removed -- a whole-
    // pipeline reorder is now real, specified behaviour (design.md Decision 1, owner ruling).
    // This restates the old 400 test as a genuine end-to-end multi-root success: the union of
    // both roots' trunks is accepted, and each root's own order is applied within that root.
    "PUT /pipelines/:id/steps/order reorders a two-root pipeline end to end, applying each root's order within that root" in {
      cleanSteps(); val pid = seedPipeline()
      var idA, idY = ""
      // Both root-1 steps are created via the live route WHILE the pipeline is still
      // single-root -- `POST` with neither `parentStepId` nor `rootId` 400s once a pipeline
      // has more than one root (see the sibling test above), so root 2 is added via raw SQL
      // only AFTER root 1's own trunk is fully built.
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check { idA = responseAs[PipelineStepResponse].id }
      Post(s"/pipelines/$pid/steps", filterReq()) ~> routes ~> check { idY = responseAs[PipelineStepResponse].id }
      val rootId2 = addSecondRoot(pid)
      val idX = seedRootStepForRoot(pid, rootId2, "rename", """{"renames":{}}""", 0)
      // `idA -> idY` is root 1's trunk; root 2's own trunk is just `idX`. Requested order
      // interleaves both roots.

      val body = JsObject("stepIds" -> JsArray(JsString(idY), JsString(idX), JsString(idA)))
      Put(s"/pipelines/$pid/steps/order", body) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        val byId  = steps.map(s => s.id -> s).toMap
        // Root 1's requested relative order (idY before idA) is applied within root 1.
        byId(idY).parentStepId shouldBe None
        byId(idY).rootId shouldBe Some(pid)
        byId(idA).parentStepId shouldBe Some(idY)
        byId(idA).rootId shouldBe None
        // Root 2's trunk is unaffected in membership: idX stays root 2's own head.
        byId(idX).parentStepId shouldBe None
        byId(idX).rootId shouldBe Some(rootId2)
      }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        val byId  = steps.map(s => s.id -> s).toMap
        byId(idA).parentStepId shouldBe Some(idY)
      }
    }

    "PUT /pipelines/:id/steps/order reorders a genuine trunk, relinking parentStepId end to end" in {
      cleanSteps(); val pid = seedPipeline()
      var idA, idB, idC = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check { idA = responseAs[PipelineStepResponse].id }
      Post(s"/pipelines/$pid/steps", filterReq()) ~> routes ~> check { idB = responseAs[PipelineStepResponse].id }
      Post(s"/pipelines/$pid/steps", castReq())   ~> routes ~> check { idC = responseAs[PipelineStepResponse].id }

      val body = JsObject("stepIds" -> JsArray(JsString(idC), JsString(idA), JsString(idB)))
      Put(s"/pipelines/$pid/steps/order", body) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        // executionOrder-shaped response: the NEW trunk, c -> a -> b.
        steps.map(_.id) shouldBe Vector(idC, idA, idB)
        steps.map(_.parentStepId) shouldBe Vector(None, Some(idC), Some(idA))
        steps.foreach(_.position shouldBe 0)
      }

      // Persists and survives reload — a subsequent GET reflects the new order.
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        steps.map(_.id) shouldBe Vector(idC, idA, idB)
      }
    }

    "PUT /pipelines/:id/steps/order returns 404 for unknown pipeline id" in {
      val body = JsObject("stepIds" -> JsArray())
      Put("/pipelines/nonexistent-pipeline/steps/order", body) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "PUT /pipelines/:id/steps/order returns 403 for a viewer grantee" in {
      cleanSteps(); val pid = seedPipeline()
      var idA = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check { idA = responseAs[PipelineStepResponse].id }
      grantViewer(pid)

      val body = JsObject("stepIds" -> JsArray(JsString(idA)))
      Put(s"/pipelines/$pid/steps/order", body) ~> routesFor(viewerUser) ~> check {
        status shouldBe StatusCodes.Forbidden
      }
    }

    "PUT /pipelines/:id/steps/order returns 422 when stepIds omits an existing step" in {
      cleanSteps(); val pid = seedPipeline()
      var idA, idB = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check { idA = responseAs[PipelineStepResponse].id }
      Post(s"/pipelines/$pid/steps", filterReq()) ~> routes ~> check { idB = responseAs[PipelineStepResponse].id }

      val body = JsObject("stepIds" -> JsArray(JsString(idA)))
      Put(s"/pipelines/$pid/steps/order", body) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }
    }

    "PUT /pipelines/:id/steps/order returns 422 when stepIds contains an unknown id" in {
      cleanSteps(); val pid = seedPipeline()
      var idA = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check { idA = responseAs[PipelineStepResponse].id }

      val body = JsObject("stepIds" -> JsArray(JsString(idA), JsString("nonexistent-step-id")))
      Put(s"/pipelines/$pid/steps/order", body) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }
    }

    "PUT /pipelines/:id/steps/order returns 422 when stepIds repeats an id" in {
      cleanSteps(); val pid = seedPipeline()
      var idA, idB = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check { idA = responseAs[PipelineStepResponse].id }
      Post(s"/pipelines/$pid/steps", filterReq()) ~> routes ~> check { idB = responseAs[PipelineStepResponse].id }

      val body = JsObject("stepIds" -> JsArray(JsString(idA), JsString(idA)))
      Put(s"/pipelines/$pid/steps/order", body) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }
    }

    "PUT /pipelines/:id/steps/order failed reorder (422) leaves positions unchanged" in {
      cleanSteps(); val pid = seedPipeline()
      // HEL-904 cycle-9: flat ROOT siblings seeded directly via SQL (see the
      // "reindexes positions" test above for why).
      val idA = seedRootStep(pid, "rename", """{"renames":{}}""", 0)
      val idB = seedRootStep(pid, "filter", """{"combinator":"AND","conditions":[]}""", 1)

      val body = JsObject("stepIds" -> JsArray(JsString(idB), JsString("nonexistent-step-id")))
      Put(s"/pipelines/$pid/steps/order", body) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        steps.find(_.id == idA).map(_.position) shouldBe Some(0)
        steps.find(_.id == idB).map(_.position) shouldBe Some(1)
      }
    }
  }
}
