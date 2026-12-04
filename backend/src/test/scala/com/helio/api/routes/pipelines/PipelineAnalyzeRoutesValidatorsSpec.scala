package com.helio.api.routes.pipelines

import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.api.routes.pipelines.PipelineRoutes
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.{JsonProtocols, PipelineAnalyzeResponse}
import com.helio.api.protocols.pipelines.PipelineAnalyzeConciseResponse
import com.helio.api.protocols.pipelines.{CostVerdictResponse, RootSourceSchemaResponse, SchemaFieldResponse, SourceSchemaDriftResponse, TypeChangedColumnResponse}
import com.helio.domain.model.PipelineId
import com.helio.domain.{AggregateConfig, AggregateField, Aggregation, CastConfig, GroupByConfig, JoinConfig, PivotConfig, RenameConfig, StepConfigTypeMismatch, UnionConfig, WindowConfig}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.pipelines.PipelineService
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.JsonSchemaValidation
import spray.json._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import java.util.UUID
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput

/** HEL-1977: the unsupported-value validators, cast failure, costVerdict and the response-format schema (same subjects as the original [[PipelineAnalyzeRoutesSpec]]); shared setup in [[PipelineAnalyzeRoutesSupport]]. */
class PipelineAnalyzeRoutesValidatorsSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineAnalyzeRoutesSupport {

  "GET /pipelines/:id/analyze" should {

    // HEL-860 task 1.2: HEL-859's five uncovered analyze validators, exercised
    // at the real route (design Decision 4 — a unit-level test alone does not
    // satisfy AC6). Each asserts the offending value AND the supported list.

    "return 200 with a validationError naming the unsupported aggregate function" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      await(pipelineStepRepo.insertRootStep(
        PipelineId(pid), "aggregate",
        AggregateConfig(Vector(AggregateField("order_id", "string")), Vector(Aggregation("total", "bogus_fn", "amount"))),
        dummyUser
      ))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val step = responseAs[PipelineAnalyzeResponse].steps(0)
        step.validationError shouldBe defined
        step.validationError.get should include("bogus_fn")
        step.validationError.get should include("Unsupported aggregation function")
      }
    }

    "return 200 with a validationError naming the unsupported groupby aggregation function" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      await(pipelineStepRepo.insertRootStep(
        PipelineId(pid), "groupby",
        GroupByConfig(Vector("order_id"), "amount", "bogus_fn"),
        dummyUser
      ))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val step = responseAs[PipelineAnalyzeResponse].steps(0)
        step.validationError shouldBe defined
        step.validationError.get should include("bogus_fn")
        step.validationError.get should include("Unsupported aggregation function")
      }
    }

    "return 200 with a validationError naming the unsupported pivot aggregation function" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      await(pipelineStepRepo.insertRootStep(
        PipelineId(pid), "pivot",
        PivotConfig(Vector("order_id"), "amount", "amount", "bogus_agg"),
        dummyUser
      ))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val step = responseAs[PipelineAnalyzeResponse].steps(0)
        step.validationError shouldBe defined
        step.validationError.get should include("bogus_agg")
        step.validationError.get should include("Unsupported pivot aggregation function")
      }
    }

    "return 200 with a validationError naming the unsupported union mode" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, dsId) = seedPipelineWithSchema(sourceFields)
      await(pipelineStepRepo.insertRootStep(
        PipelineId(pid), "union",
        UnionConfig(SecondaryInput.Source(dsId), "bogus_mode"),
        dummyUser
      ))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val step = responseAs[PipelineAnalyzeResponse].steps(0)
        step.validationError shouldBe defined
        step.validationError.get should include("bogus_mode")
        step.validationError.get should include("Unsupported union mode")
      }
    }

    "return 200 with a validationError naming the unsupported join type" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, dsId) = seedPipelineWithSchema(sourceFields)
      await(pipelineStepRepo.insertRootStep(
        PipelineId(pid), "join",
        JoinConfig(SecondaryInput.Source(dsId), "order_id", "bogus_type"),
        dummyUser
      ))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val step = responseAs[PipelineAnalyzeResponse].steps(0)
        step.validationError shouldBe defined
        step.validationError.get should include("bogus_type")
        step.validationError.get should include("Unsupported join type")
      }
    }

    // HEL-872 (AC5): the HEL-860 comment this test previously carried claimed `groupby`/`join`
    // had no `inferOutputSchema` dispatch case, so their valid-config (no validationError) path
    // could not be checked here. That was already half-false (HEL-911 gave `join` a dispatch
    // case) and is now wholly false -- `groupby` has one too (this ticket). Assert the positive
    // path through the REAL route end to end (validateStepConfig -> dispatch), the route-level
    // counterpart to PipelineAnalyzeServiceGroupByCoverageSpec's direct-invocation AC1 test.
    "return 200 with no validationError for a valid groupby step" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      await(pipelineStepRepo.insertRootStep(
        PipelineId(pid), "groupby",
        GroupByConfig(Vector("order_id"), "amount", "sum"),
        dummyUser
      ))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val step = responseAs[PipelineAnalyzeResponse].steps(0)
        step.validationError shouldBe None
        step.outputSchema.map(_.name) should contain("sum_amount")
      }
    }

    // HEL-860 task 1.3: the multi-failure join at
    // `StepConfigValidation.validateStepConfig` (its
    // `problems.mkString("; ")`) — one step with two independent validator
    // failures must surface both in a single validationError.
    "return 200 with a single validationError joining two independent failures for one step" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      // window: a lag with no `field` AND an empty `outputColumn` -- two independent draft
      // failures that stay analyze-only (HEL-1416: a clearly invalid function/offset is now
      // rejected at write time and analyze reports it alone).
      await(pipelineStepRepo.insertRootStep(
        PipelineId(pid), "window",
        WindowConfig(
          partitionBy = Vector.empty, orderBy = Vector.empty, function = "lag",
          field = None, outputColumn = "", offset = None
        ),
        dummyUser
      ))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val step = responseAs[PipelineAnalyzeResponse].steps(0)
        step.validationError shouldBe defined
        val msg = step.validationError.get
        msg should include("requires 'field'")
        msg should include("outputColumn")
        msg should include(";")
      }
    }

    // HEL-860 task 2.1a: the complementary NEGATIVE proving why the write-path
    // fix (section 3) is necessary — for a PERSISTED step, this surface's
    // raw-config contract does NOT hold (design Decision 5).
    // PipelineService.analyze re-encodes from the tolerantly-decoded typed
    // config (PipelineStepConfigCodec.encode(s)), not from the stored text, so
    // the mistyped shape is destroyed by the read round-trip before inferCast
    // ever runs. Seeding via the typed repository insert would store
    // {"casts":{}} — never mistyped — and this test would assert nothing; the
    // raw sqlu INSERT below is load-bearing, matching the mechanism the
    // pre-assertion below is bound to.
    // HEL-814 task 2.7 (sibling of the PipelineStepRoutesSpec change).
    // PROOF that D1 took effect on the STORED-pipeline analyze surface.
    //
    // Previously this asserted 200 + `validationError` None, because the
    // tolerant read decoder reduced the mistyped `casts` to `Map.empty`
    // before `inferCast` ever saw it — the round-trip destroyed the mistype.
    // Under D1 the mistype is no longer destroyed: the stored row fails to
    // decode, `rowToDomain` raises, and the request is a 500.
    //
    // The shipped `pipeline-step-config-validation` scenario "The
    // stored-pipeline analyze surface cannot report such a key" is what this
    // asserts, in its strongest form: the configuration cannot be decoded for
    // analysis AT ALL. The defect is prevented at write time (section 3) and
    // on read (D1), not reported here. See the same narrowing, with its
    // measurement, in PipelineStepRoutesSpec.
    "a persisted cast step with a raw list-shaped casts config now FAILS the analyze read rather than being silently reduced to an empty cast map (HEL-814 D1)" in {
      cleanPipelines()
      val sourceFields = """[{"name":"amount","displayName":"Amount","dataType":"string","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)

      import PostgresProfile.api._
      val stepId = UUID.randomUUID().toString
      val mistypedConfig = """{"casts":[{"field":"amount","to":"double"}]}"""
      await(db.run(sqlu"""
        INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, root_id)
        VALUES ($stepId, $pid, 0, 'cast', $mistypedConfig, true, $pid)
      """))

      // Pre-assertion (standing requirement 3): the row really is stored as
      // the mistyped shape, not something the typed repository would ever
      // write — without this the negative below is unbound and vacuous.
      val storedConfig = await(db.run(
        sql"SELECT config FROM pipeline_steps WHERE id = $stepId".as[String]
      )).head
      storedConfig shouldBe mistypedConfig

      // Bound to the mechanism rather than to a bare status code: the exact
      // stored text raises, naming the offending key.
      val thrown = intercept[StepConfigTypeMismatch] { CastConfig.decode(mistypedConfig) }
      thrown.getMessage should include("casts")

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.InternalServerError
      }
    }
  }

  // HEL-1092 tasks.md 4.4 (design.md D8): route-level probe through the real persisted-pipeline
  // path -- `PipelineService.analyze` wiring, not the pure estimator (that's
  // `PipelineCostEstimatorSpec`). Covers the allow arm and the `rest_api` deny arm named
  // explicitly by the ticket AC; the AI-op arm is recorded as NOT reachable this way (see the
  // third test below and files-modified.md for the confirmed root cause).
  "GET /pipelines/:id/analyze costVerdict (HEL-1092)" should {

    "allow a small local pipeline with only allowlisted enabled steps" in {
      cleanPipelines()
      import PostgresProfile.api._
      val dsId    = UUID.randomUUID().toString
      val pid     = UUID.randomUUID().toString
      val ownerId = dummyUser.id.value

      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dsId, 'cheap-ds', 'dataset', '{}', $ownerId::uuid, now(), now())""",
        sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at, last_run_row_count)
               VALUES ($pid, 'cheap-pipeline', now(), now(), 5)""",
        sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
      )))
      await(pipelineStepRepo.insertInternal(PipelineId(pid), "rename", RenameConfig(Map.empty), enabled = true, explicitRootId = None))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp: PipelineAnalyzeResponse = responseAs[PipelineAnalyzeResponse]
        resp.costVerdict.autoRunnable shouldBe true
        resp.costVerdict.reasons shouldBe empty
        resp.costVerdict.estimatedRows shouldBe Some(5L)
        resp.costVerdict.stepCount shouldBe 1
      }
    }

    "deny a pipeline rooted at a rest_api source with remote-fetch" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      await(pipelineStepRepo.insertInternal(PipelineId(pid), "rename", RenameConfig(Map.empty), enabled = true, explicitRootId = None))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp: PipelineAnalyzeResponse = responseAs[PipelineAnalyzeResponse]
        resp.costVerdict.autoRunnable shouldBe false
        resp.costVerdict.reasons.map(_.code) should contain("remote-fetch")
      }
    }

    // design.md D8: this probe must be RE-POINTED, not merely renamed, once HEL-1107 registers
    // `generatetext` -- registering it means EVERY V107-legal op string now has a
    // `PipelineStep.Registry` entry, so no V107-legal-but-unregistered op name exists any more
    // for a probe of "an op the CHECK admits but the registry doesn't" to use. Using a fake name
    // instead would fail the CHECK constraint at INSERT time (a distinct, boring Postgres error)
    // rather than reaching `rowToDomain`'s `IllegalStateException` -- the probe would go green
    // for the wrong reason. Fix: DROP `pipeline_steps_op_check` inside this suite's own
    // `EmbeddedPostgres` (never the shared dev DB -- confined per-suite, precedent:
    // `V98PipelineRootsMigrationSpec`/`PipelineStepsOpCheckOwnershipRequiredSpec`'s identical
    // temporary-drop pattern) before inserting a genuinely-unregistered, non-V107-legal op name
    // (`notarealop`), so the insert succeeds and the failure is forced to occur where the AC
    // actually claims it does: at decode, in `rowToDomain`.
    "records that a persisted row with an unregistered op cannot reach the estimator: it 500s at decode, before costVerdict is ever computed" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)

      import PostgresProfile.api._
      val stepId = UUID.randomUUID().toString
      await(db.run(sqlu"ALTER TABLE pipeline_steps DROP CONSTRAINT pipeline_steps_op_check"))
      await(db.run(sqlu"""
        INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, root_id)
        VALUES ($stepId, $pid, 0, 'notarealop', '{}', true, $pid)
      """))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.InternalServerError
      }
    }
  }

  "pipelineAnalyzeResponseFormat output (HEL-462 sourceSchemaDrift)" should {

    "validate cleanly against schemas/pipelines/pipeline-analyze-response.schema.json when sourceSchemaDrift is populated" in {
      val response = PipelineAnalyzeResponse(
        id                = "pipeline-1",
        name              = "Orders",
        sourceSchemas     = Vector(RootSourceSchemaResponse("root-1", "orders-source", Vector(SchemaFieldResponse("order_id", "string")))),
        steps             = Vector.empty,
        sourceSchemaDrift = Some(SourceSchemaDriftResponse(
          addedColumns       = Vector(SchemaFieldResponse("region", "string")),
          removedColumns     = Vector(SchemaFieldResponse("created_at", "string")),
          typeChangedColumns = Vector(TypeChangedColumnResponse("amount", previousType = "float", currentType = "integer"))
        )),
        costVerdict       = CostVerdictResponse(autoRunnable = true, estimatedRows = Some(10L), stepCount = 0, reasons = Vector.empty, canRun = true),
        callerRole        = "owner"
      )

      val schema = JsonSchemaValidation.compile("pipelines/pipeline-analyze-response.schema.json")
      val errors = JsonSchemaValidation.validationErrors(schema, response.toJson.compactPrint)
      errors shouldBe empty
    }

    "omit sourceSchemaDrift entirely from the serialized JSON when None" in {
      val response = PipelineAnalyzeResponse(
        id                = "pipeline-1",
        name              = "Orders",
        sourceSchemas     = Vector.empty,
        steps             = Vector.empty,
        sourceSchemaDrift = None,
        costVerdict       = CostVerdictResponse(autoRunnable = true, estimatedRows = None, stepCount = 0, reasons = Vector.empty, canRun = true),
        callerRole        = "owner"
      )

      val json = response.toJson.compactPrint
      json should not include "sourceSchemaDrift"

      val schema = JsonSchemaValidation.compile("pipelines/pipeline-analyze-response.schema.json")
      val errors = JsonSchemaValidation.validationErrors(schema, json)
      errors shouldBe empty
    }
  }
}
