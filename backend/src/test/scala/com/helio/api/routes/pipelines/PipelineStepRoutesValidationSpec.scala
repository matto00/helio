package com.helio.api.routes.pipelines

import com.helio.testsupport.UserSeeding
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.{CastConfig, StepConfigTypeMismatch}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.api._
import com.helio.api.protocols.pipelines.{CastStepResponse, ComputeStepResponse, PipelineStepResponse, UnionStepResponse}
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

/** HEL-1977: compute/cast validation, legacy stored configs, lane secondaryInput and aggregation validation (same subjects as the original [[PipelineStepRoutesSpec]]); shared setup in [[PipelineStepRoutesSupport]]. */
class PipelineStepRoutesValidationSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineStepRoutesSupport {

  "PipelineStepRoutes" should {

    // PROOF (task 2.6), relabelled up from an initial GUARD claim per
    // evaluation-1.md's non-blocking correction: run against `main`, this
    // 200s the PATCH and stores the unparseable expression — a genuine
    // behavioural red, not a mutation-only one. The update surface
    // (the config branch of `PipelineStepWrites.updateStep`) reaches the same `validateRawConfig` override
    // as create — a valid compute step cannot be edited into an unparseable
    // one.
    "PATCH /pipeline-steps/:id returns 422 when updating a compute step to an unparseable expression, leaving it unchanged" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      Post(s"/pipelines/$pid/steps", computeReq("doubled", "$amount * 2")) ~> routes ~> check {
        stepId = responseAs[PipelineStepResponse].id
      }
      val badPatch = JsObject(
        "config" -> JsObject("column" -> JsString("doubled"), "expression" -> JsString("stats.a - stats.b"))
      )
      Patch(s"/pipeline-steps/$stepId", badPatch) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[ErrorResponse].message should include("expression")
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        responseAs[Vector[PipelineStepResponse]].head.asInstanceOf[ComputeStepResponse].config.expression shouldBe "$amount * 2"
      }
    }

    // GUARD: a legacy bare-identifier compute expression remains creatable
    // through the real route (design.md Decision 1's write-surface guarantee).
    "POST /pipelines/:id/steps still accepts a legacy bare-identifier compute expression" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/$pid/steps", computeReq("revenue", "price * qty")) ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
    }

    "POST /pipelines/:id/steps still accepts a correctly-shaped cast config, storing the supplied mapping, and still accepts {} (4.4)" in {
      cleanSteps(); val pid = seedPipeline()
      val goodReq = JsObject(
        "type"   -> JsString("cast"),
        "config" -> JsObject("casts" -> JsObject("amount" -> JsString("double")))
      )
      Post(s"/pipelines/$pid/steps", goodReq) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse].asInstanceOf[CastStepResponse]
        resp.config.casts shouldBe Map("amount" -> "double")
      }
      Post(s"/pipelines/$pid/steps", castReq()) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse].asInstanceOf[CastStepResponse]
        resp.config.casts shouldBe empty
      }
    }

    "PATCH /pipeline-steps/:id returns 422 for a mistyped config and leaves the stored config unchanged (4.5)" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      val goodReq = JsObject(
        "type"   -> JsString("cast"),
        "config" -> JsObject("casts" -> JsObject("amount" -> JsString("double")))
      )
      Post(s"/pipelines/$pid/steps", goodReq) ~> routes ~> check {
        stepId = responseAs[PipelineStepResponse].id
      }
      val badPatch = JsObject(
        "config" -> JsObject("casts" -> JsArray(JsString("amount")))
      )
      Patch(s"/pipeline-steps/$stepId", badPatch) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val msg = responseAs[ErrorResponse].message
        msg should include("casts")
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        val resp = responseAs[Vector[PipelineStepResponse]].head.asInstanceOf[CastStepResponse]
        resp.config.casts shouldBe Map("amount" -> "double")
      }
    }

    // HEL-814 task 2.6 — PROOF that D1 took effect, not incidental churn.
    //
    // This test previously asserted (as HEL-860's AC3) that a legacy
    // list-shaped stored `casts` row still returned 200 with an EMPTY cast
    // map, "because this change only adds a WRITE-path check". HEL-814
    // knowingly NARROWS that read-tolerance guarantee for the wrong-TYPE half:
    // a stored key present but of a JSON type that cannot represent the
    // field now fails to decode, and `PipelineStepRepository.rowToDomain`
    // turns that decode failure into a 500.
    //
    // Why that narrowing is acceptable, and why it is only the wrong-TYPE
    // half: 0 of 233 configs measured across dev and prod carry a wrong-type
    // value, so no real row is reachable — whereas ABSENT and EMPTY keys have
    // 20 real rows behind them (steps a user added and has not configured
    // yet) and stay fully tolerant, which is why the sibling test below still
    // asserts a 200. Reversing that half instead would have turned a silently
    // degraded run into a failure to open the pipeline editor at all.
    //
    // The residual risk this asserts is real and is stated in the PR: a
    // wrong-type row created between the measurement and the deploy would
    // become a 500 on listing rather than a silently degraded read.
    "GET /pipelines/:id/steps now FAILS to decode a legacy list-shaped stored casts config, instead of returning an empty cast map (HEL-814 D1, narrowing HEL-860 AC3)" in {
      cleanSteps(); val pid = seedPipeline()
      import PostgresProfile.api._
      val stepId = UUID.randomUUID().toString
      await(db.run(sqlu"""
        INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, root_id)
        VALUES ($stepId, $pid, 0, 'cast', '{"casts":[{"field":"amount","to":"double"}]}', true, $pid)
      """))

      // Bound to the mechanism, not just the status: the same raw config the
      // row holds is asserted to raise `StepConfigTypeMismatch` naming the
      // offending key, so this cannot pass for some unrelated 500.
      val thrown = intercept[StepConfigTypeMismatch] {
        CastConfig.decode("""{"casts":[{"field":"amount","to":"double"}]}""")
      }
      thrown.getMessage should include("casts")
      thrown.getMessage should include("got an array")

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.InternalServerError
      }
    }

    // GUARD (HEL-814 task 2.5 / 7.5), sited next to the proof above so the
    // pair is legible in one place: the ABSENT half of HEL-860's read
    // tolerance is untouched. Failable by mutation — make `stringMap` raise
    // on an absent key and this goes red while the proof above stays green.
    "GET /pipelines/:id/steps still returns 200 for a stored cast row that OMITS casts entirely (absence stays tolerant)" in {
      cleanSteps(); val pid = seedPipeline()
      import PostgresProfile.api._
      val stepId = UUID.randomUUID().toString
      await(db.run(sqlu"""
        INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, root_id)
        VALUES ($stepId, $pid, 0, 'cast', '{}', true, $pid)
      """))

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[Vector[PipelineStepResponse]].head.asInstanceOf[CastStepResponse]
        resp.config.casts shouldBe empty
      }
    }
  }

  // HEL-911 evaluation-1.md CR5 (cycle 2): the write-time lane-reference arm -- contract
  // item 6a's security boundary -- was entirely untested at the route layer. Every case
  // here is verified (change record) to have FAILED against the pre-existing code (the
  // `laneCheckF`/`validateLaneReference` wiring added in cycle 1 had no direct test).
  private def laneUnionReq(parentStepId: String, laneStepId: String): JsObject =
    reqWithParentStepId(
      JsObject(
        "type" -> JsString("union"),
        "config" -> JsObject(
          "secondaryInput" -> JsObject("kind" -> JsString("lane"), "stepId" -> JsString(laneStepId)),
          "mode"           -> JsString("byPosition")
        )
      ),
      parentStepId
    )

  "PipelineStepRoutes -- lane-kind secondaryInput write-time validation (evaluation-1.md CR5)" should {

    "POST rejects a lane stepId belonging to ANOTHER user's pipeline, naming it (CR5a)" in {
      cleanSteps(); val pid = seedPipeline()
      val rootId = { val id = seedRootStep(pid, "rename", """{"renames":{}}""", 0); id }

      // A second pipeline, owned by a DIFFERENT user, with its own step.
      import PostgresProfile.api._
      val foreignPid = UUID.randomUUID().toString
      val foreignDs  = UUID.randomUUID().toString
      val foreignStepId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO users (id, email, created_at)
               VALUES ('00000000-0000-0000-0000-000000000002'::uuid, 'viewer@test.local', now())
               ON CONFLICT DO NOTHING""",
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($foreignDs, 'ds', 'rest_api', '{}', '00000000-0000-0000-0000-000000000002', now(), now())""",
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($foreignPid, 'p2', '00000000-0000-0000-0000-000000000002', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($foreignPid, $foreignPid, $foreignDs, 0)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
               VALUES ($foreignStepId, $foreignPid, 0, 'rename', '{"renames":{}}', true, now(), now(), NULL, $foreignPid)"""
      )))

      Post(s"/pipelines/$pid/steps", laneUnionReq(rootId, foreignStepId)) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include (foreignStepId)
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        responseAs[Vector[PipelineStepResponse]].map(_.id) should not contain foreignStepId
        responseAs[Vector[PipelineStepResponse]] should have size 1 // only rootId; the union was NOT persisted
      }
    }

    "POST rejects a lane stepId that does not exist, naming it (CR5a)" in {
      cleanSteps(); val pid = seedPipeline()
      val rootId = seedRootStep(pid, "rename", """{"renames":{}}""", 0)
      Post(s"/pipelines/$pid/steps", laneUnionReq(rootId, "does-not-exist")) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include ("does-not-exist")
      }
    }

    "POST rejects a lane stepId naming the new step's own ancestor, 400 naming the cycle (CR5a)" in {
      cleanSteps(); val pid = seedPipeline()
      val rootId = seedRootStep(pid, "rename", """{"renames":{}}""", 0)
      // The new union step's parent IS rootId -- referencing rootId as its own lane input is
      // a cycle (rootId is its ancestor).
      Post(s"/pipelines/$pid/steps", laneUnionReq(rootId, rootId)) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String].toLowerCase should include ("cycle")
      }
    }

    "POST accepts a lane stepId naming a valid sibling-lane node in THIS pipeline (201) (CR5a)" in {
      cleanSteps(); val pid = seedPipeline()
      val rootId = seedRootStep(pid, "rename", """{"renames":{}}""", 0)
      val laneBId = seedRootStep(pid, "rename", """{"renames":{}}""", 1) // sibling lane, not an ancestor
      Post(s"/pipelines/$pid/steps", laneUnionReq(rootId, laneBId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse].asInstanceOf[UnionStepResponse]
        resp.config.secondaryInput shouldBe SecondaryInput.Lane(laneBId)
      }
    }

    "PATCH rejects a lane stepId naming a nonexistent step, naming it (CR5a, updateStep arm)" in {
      cleanSteps(); val pid = seedPipeline()
      val rootId = seedRootStep(pid, "rename", """{"renames":{}}""", 0)
      var unionId = ""
      val laneBId = seedRootStep(pid, "rename", """{"renames":{}}""", 1)
      Post(s"/pipelines/$pid/steps", laneUnionReq(rootId, laneBId)) ~> routes ~> check {
        unionId = responseAs[PipelineStepResponse].id
      }
      val patchBody = JsObject(
        "config" -> JsObject(
          "secondaryInput" -> JsObject("kind" -> JsString("lane"), "stepId" -> JsString("does-not-exist")),
          "mode"           -> JsString("byPosition")
        )
      )
      Patch(s"/pipeline-steps/$unionId", patchBody) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include ("does-not-exist")
      }
    }

    // HEL-1310: write-time aggregation validation (AggregateStep.companion.validateRawConfig).
    def aggReq(aggs: JsObject*): JsObject = JsObject(
      "type"   -> JsString("aggregate"),
      "config" -> JsObject("groupBy" -> JsArray(), "aggregations" -> JsArray(aggs.toVector))
    )
    def aggItem(fn: String, p: Option[Double] = None): JsObject =
      JsObject(Map("alias" -> JsString("a"), "fn" -> JsString(fn), "field" -> JsString("v")) ++ p.map(x => "p" -> JsNumber(x)))

    "POST accepts median, count_distinct and percentile with p, and rejects invalid aggregations with 422 (HEL-1310)" in {
      cleanSteps(); val pid = seedPipeline()
      for (item <- Seq(aggItem("median"), aggItem("count_distinct"), aggItem("percentile", Some(90)), aggItem("PERCENTILE", Some(0))))
        Post(s"/pipelines/$pid/steps", aggReq(item)) ~> routes ~> check { status shouldBe StatusCodes.Created }
      val rejected = Seq(
        aggItem("percentile")                   -> "requires 'p'",
        aggItem("percentile", Some(101))        -> "between 0 and 100",
        aggItem("median", Some(50))             -> "only valid for percentile",
        aggItem("bogus_fn")                     -> "Unsupported aggregation function"
      )
      for ((item, msg) <- rejected)
        Post(s"/pipelines/$pid/steps", aggReq(item)) ~> routes ~> check {
          status shouldBe StatusCodes.UnprocessableEntity
          responseAs[String] should include(msg)
        }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check { responseAs[Vector[PipelineStepResponse]] should have size 4 }
    }

    "PATCH rejects an invalid aggregation config with 422 and accepts a valid percentile (HEL-1310)" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      Post(s"/pipelines/$pid/steps", aggReq(aggItem("sum"))) ~> routes ~> check { stepId = responseAs[PipelineStepResponse].id }
      Patch(s"/pipeline-steps/$stepId", JsObject("config" -> aggReq(aggItem("percentile")).fields("config"))) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include("requires 'p'")
      }
      Patch(s"/pipeline-steps/$stepId", JsObject("config" -> aggReq(aggItem("percentile", Some(95))).fields("config"))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
    }

    // HEL-1416: write-time enum rejection for fillnull / window / pivot (companion validateRawConfig).
    def enumReq(kind: String, config: JsObject): JsObject = JsObject("type" -> JsString(kind), "config" -> config)
    val enumInvalid: Seq[(String, JsObject, String)] = Seq(
      ("fillnull", JsObject("columns" -> JsArray(JsString("a")), "strategy" -> JsString("average")), "Unsupported fillnull strategy: 'average'"),
      ("window", JsObject("function" -> JsString("ntile"), "outputColumn" -> JsString("o")), "Unsupported window function: 'ntile'"),
      ("window", JsObject("function" -> JsString("lag"), "field" -> JsString("f"), "offset" -> JsNumber(0), "outputColumn" -> JsString("o")),
        "window function 'lag' requires a positive 'offset', got 0"),
      ("pivot", JsObject("column" -> JsString("c"), "values" -> JsString("v"), "agg" -> JsString("median")), "Unsupported pivot aggregation function: 'median'")
    )
    val enumDrafts: Seq[(String, JsObject)] = Seq(
      ("fillnull", JsObject("columns" -> JsArray(), "strategy" -> JsString("constant"))),
      ("window", JsObject("function" -> JsString("lag"), "outputColumn" -> JsString("prev"))),
      ("window", JsObject("function" -> JsString("row_number"), "offset" -> JsNumber(0), "outputColumn" -> JsString("o"))),
      ("pivot", JsObject("column" -> JsString("c"), "values" -> JsString("v")))
    )

    "POST rejects clearly invalid fillnull/window/pivot enum values with 422 and creates nothing (HEL-1416)" in {
      cleanSteps(); val pid = seedPipeline()
      for ((kind, cfg, msg) <- enumInvalid)
        Post(s"/pipelines/$pid/steps", enumReq(kind, cfg)) ~> routes ~> check {
          withClue(s"$kind $msg: ") { status shouldBe StatusCodes.UnprocessableEntity }
          responseAs[String] should include(msg)
        }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check { responseAs[Vector[PipelineStepResponse]] shouldBe empty }
    }

    "POST still accepts incomplete fillnull/window/pivot drafts (HEL-1416, HEL-814 D2)" in {
      cleanSteps(); val pid = seedPipeline()
      for ((kind, cfg) <- enumDrafts)
        Post(s"/pipelines/$pid/steps", enumReq(kind, cfg)) ~> routes ~> check {
          withClue(s"$kind $cfg: ") { status shouldBe StatusCodes.Created }
        }
    }

    "PATCH rejects an invalid fillnull/window/pivot enum value with 422 and leaves the stored config unchanged (HEL-1416)" in {
      cleanSteps(); val pid = seedPipeline()
      val valid = Seq(
        "fillnull" -> JsObject("columns" -> JsArray(JsString("a")), "strategy" -> JsString("mean")),
        "window"   -> JsObject("function" -> JsString("row_number"), "outputColumn" -> JsString("o")),
        "pivot"    -> JsObject("column" -> JsString("c"), "values" -> JsString("v"), "agg" -> JsString("sum"))
      )
      for ((kind, good) <- valid) {
        var stepId = ""
        Post(s"/pipelines/$pid/steps", enumReq(kind, good)) ~> routes ~> check { stepId = responseAs[PipelineStepResponse].id }
        for ((k, bad, msg) <- enumInvalid if k == kind)
          Patch(s"/pipeline-steps/$stepId", JsObject("config" -> bad)) ~> routes ~> check {
            withClue(s"$kind $msg: ") { status shouldBe StatusCodes.UnprocessableEntity }
            responseAs[String] should include(msg)
          }
        Get(s"/pipelines/$pid/steps") ~> routes ~> check {
          val stored = responseAs[JsArray].elements.map(_.asJsObject).find(_.fields("id") == JsString(stepId)).get
          val key    = Map("fillnull" -> "strategy", "window" -> "function", "pivot" -> "agg")(kind)
          stored.fields("config").asJsObject.fields(key) shouldBe good.fields(key)
        }
      }
    }
  }
}
