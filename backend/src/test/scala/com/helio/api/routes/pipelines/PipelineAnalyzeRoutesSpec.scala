package com.helio.api.routes.pipelines

import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.api.routes.pipelines.PipelineRoutes
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.{AnalyzeStepResponse, ErrorResponse, JsonProtocols, PipelineAnalyzeResponse}
import com.helio.api.protocols.pipelines.PipelineAnalyzeConciseResponse
import com.helio.api.protocols.pipelines.{SchemaFieldResponse, TypeChangedColumnResponse}
import com.helio.domain.model.PipelineId
import com.helio.domain.{ChunkByTokenCountConfig, ExtractHeadingsConfig, RenameConfig, SelectConfig, SplitTextConfig}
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
import spray.json._
import java.util.UUID
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput

/** HEL-1977: schemas, concise shape and source-schema drift (same subjects as the original [[PipelineAnalyzeRoutesSpec]]); shared setup in [[PipelineAnalyzeRoutesSupport]]. */
class PipelineAnalyzeRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineAnalyzeRoutesSupport {

  "GET /pipelines/:id/analyze" should {

    "return 404 for a non-existent pipeline id" in {
      cleanPipelines()
      Get("/pipelines/nonexistent-pipeline-id/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[ErrorResponse].message should include("not found")
      }
    }

    "return 200 with empty steps and sourceSchema for a pipeline with no steps" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeResponse]
        resp.id   shouldBe pid
        resp.name shouldBe "test-pipeline"
        resp.steps shouldBe empty
        resp.sourceSchemas.flatMap(_.sourceSchema).map(_.name) should contain allOf ("order_id", "amount")
      }
    }

    // AC7: parsed-JSON field-key-set assertion on the wire, not entityAs[..] and not substring
    // containment -- `dataSourceName` is a substring of `sourceDataSourceName`, so a raw-body
    // `include("dataSourceName")` check would pass even against the pre-rename wire (design D3).
    "serialize sourceSchemas entries with the renamed dataSourceName wire key" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val json           = responseAs[String].parseJson.asJsObject
        val sourceSchemas  = json.fields("sourceSchemas").asInstanceOf[JsArray].elements
        sourceSchemas should not be empty
        val entry          = sourceSchemas.head.asJsObject
        val fieldKeys      = entry.fields.keySet

        fieldKeys should contain("dataSourceName")
        fieldKeys should not contain "sourceDataSourceName"
        entry.fields("dataSourceName") match {
          case JsString(value) => value should not be empty
          case other            => fail(s"expected dataSourceName to be a non-empty JsString, got $other")
        }
      }
    }

    "return 200 with correct schemas for a pipeline with a select step" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"number","nullable":false},{"name":"created_at","displayName":"Created","dataType":"string","nullable":true}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)

      // Insert a select step via the repo (CS2c-3a typed config)
      await(pipelineStepRepo.insertRootStep(PipelineId(pid), "select", SelectConfig(Vector("order_id", "amount")), dummyUser))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp: PipelineAnalyzeResponse = responseAs[PipelineAnalyzeResponse]

        resp.steps should have size 1
        val step: AnalyzeStepResponse = resp.steps(0)
        step.`type` shouldBe "select"
        step.inputSchema.map(_.name)  should contain allOf ("order_id", "amount", "created_at")
        step.outputSchema.map(_.name) shouldBe Vector("order_id", "amount")
        step.validationError shouldBe None
      }
    }

    // HEL-914 task 6.4: `?concise=true` opt-in -- absent/false stays byte-identical to the
    // existing full response (every other test in this file, unchanged, is that proof); this
    // asserts the concise shape's own contract.
    "return 200 with the concise {path, op, validationError} shape when concise=true is given" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      await(pipelineStepRepo.insertRootStep(PipelineId(pid), "select", SelectConfig(Vector("order_id", "amount")), dummyUser))

      Get(s"/pipelines/$pid/analyze?concise=true") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeConciseResponse]
        resp.nodes should have size 1
        resp.nodes.head.op shouldBe "select"
        resp.nodes.head.path should startWith("root:")
        resp.nodes.head.validationError shouldBe None

        val schema = JsonSchemaValidation.compile("pipelines/pipeline-analyze-concise-response.schema.json")
        val errors = JsonSchemaValidation.validationErrors(schema, responseAs[String])
        errors shouldBe empty
      }
    }

    "omit validationError from a concise node's JSON when absent, never emitting null" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      await(pipelineStepRepo.insertRootStep(PipelineId(pid), "select", SelectConfig(Vector("order_id")), dummyUser))

      Get(s"/pipelines/$pid/analyze?concise=true") ~> routes ~> check {
        val json = responseAs[String].parseJson.asJsObject
        val node = json.fields("nodes").asInstanceOf[JsArray].elements.head.asJsObject
        node.fields.keySet should not contain "validationError"
      }
    }

    "return 200 with correct schemas for a pipeline with a splittext step (regression: analyze 500 on splittext)" in {
      cleanPipelines()
      val sourceFields = """[{"name":"content","displayName":"Content","dataType":"string-body","nullable":false},{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)

      await(pipelineStepRepo.insertRootStep(PipelineId(pid), "splittext", SplitTextConfig(field = "content", mode = "paragraph"), dummyUser))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp: PipelineAnalyzeResponse = responseAs[PipelineAnalyzeResponse]

        resp.steps should have size 1
        val step: AnalyzeStepResponse = resp.steps(0)
        step.`type` shouldBe "splittext"
        step.inputSchema.map(_.name)  should contain allOf ("content", "order_id")
        step.outputSchema.map(_.name) should contain allOf ("content", "order_id", "segmentIndex")
        step.validationError shouldBe None
      }
    }

    "return 200 with correct schemas for a pipeline with an extractheadings step (regression: analyze 500 on extractheadings)" in {
      cleanPipelines()
      val sourceFields = """[{"name":"content","displayName":"Content","dataType":"string-body","nullable":false},{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)

      await(pipelineStepRepo.insertRootStep(PipelineId(pid), "extractheadings", ExtractHeadingsConfig(field = "content"), dummyUser))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp: PipelineAnalyzeResponse = responseAs[PipelineAnalyzeResponse]

        resp.steps should have size 1
        val step: AnalyzeStepResponse = resp.steps(0)
        step.`type` shouldBe "extractheadings"
        step.inputSchema.map(_.name)  should contain allOf ("content", "order_id")
        step.outputSchema.map(_.name) should contain allOf ("content", "order_id", "headingIndex", "headingLevel")
        step.validationError shouldBe None
      }
    }

    "return 200 with correct schemas for a pipeline with a chunkbytokencount step (regression: analyze 500 on chunkbytokencount)" in {
      cleanPipelines()
      val sourceFields = """[{"name":"content","displayName":"Content","dataType":"string-body","nullable":false},{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)

      await(pipelineStepRepo.insertRootStep(PipelineId(pid), "chunkbytokencount", ChunkByTokenCountConfig(field = "content"), dummyUser))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp: PipelineAnalyzeResponse = responseAs[PipelineAnalyzeResponse]

        resp.steps should have size 1
        val step: AnalyzeStepResponse = resp.steps(0)
        step.`type` shouldBe "chunkbytokencount"
        step.inputSchema.map(_.name)  should contain allOf ("content", "order_id")
        step.outputSchema.map(_.name) should contain allOf ("content", "order_id", "chunkIndex", "tokenCount")
        step.validationError shouldBe None
      }
    }

    // HEL-412 (design.md Decision 3, boundary iii): the analyze response
    // contains entries for enabled steps only — a disabled step is dropped
    // exactly as if it were absent.
    "return 200 excluding a disabled step from the response entirely" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)

      val renameStep = await(pipelineStepRepo.insertInternal(PipelineId(pid), "rename", RenameConfig(Map("order_id" -> "id")), enabled = false, explicitRootId = None))
      await(pipelineStepRepo.insertInternal(PipelineId(pid), "select", SelectConfig(Vector("order_id", "amount")), enabled = true, parentStepId = Some(renameStep.id), explicitRootId = None))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp: PipelineAnalyzeResponse = responseAs[PipelineAnalyzeResponse]

        resp.steps should have size 1
        val step: AnalyzeStepResponse = resp.steps(0)
        step.`type` shouldBe "select"
        // The disabled rename never ran, so `order_id` (not `id`) is what
        // flows into the surviving select step's input schema.
        step.inputSchema.map(_.name) should contain allOf ("order_id", "amount")
      }
    }

    "return 200 with empty sourceSchema when no DataType is linked to the DataSource" in {
      cleanPipelines()
      // Seed pipeline without a companion source DataType (empty fields)
      val (pid, _) = seedPipelineWithSchema("[]")

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeResponse]
        resp.sourceSchemas.flatMap(_.sourceSchema) shouldBe empty
        resp.steps shouldBe empty
      }
    }


    "(a) omit sourceSchemaDrift when the pipeline has never run successfully (no baseline)" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeResponse]
        resp.sourceSchemaDrift shouldBe None
      }
    }

    "omit sourceSchemaDrift when the current source schema matches the last successful run's baseline" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"number","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      await(pipelineRepo.updateLastSourceSchema(
        PipelineId(pid),
        """[{"name":"order_id","type":"string"},{"name":"amount","type":"number"}]""",
        dummyUser
      ))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeResponse]
        resp.sourceSchemaDrift shouldBe None
      }
    }

    "(b)(c) report removed and type-changed columns against the last successful run's baseline" in {
      cleanPipelines()
      // Current source schema: "order_id" (string), "amount" (integer) — no "created_at".
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false},{"name":"amount","displayName":"Amount","dataType":"integer","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      // Baseline: "order_id" (string), "amount" (number), "created_at" (string).
      await(pipelineRepo.updateLastSourceSchema(
        PipelineId(pid),
        """[{"name":"order_id","type":"string"},{"name":"amount","type":"number"},{"name":"created_at","type":"string"}]""",
        dummyUser
      ))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp  = responseAs[PipelineAnalyzeResponse]
        val drift = resp.sourceSchemaDrift
        drift shouldBe defined
        drift.get.addedColumns shouldBe empty
        drift.get.removedColumns shouldBe Vector(SchemaFieldResponse("created_at", "string"))
        drift.get.typeChangedColumns shouldBe Vector(TypeChangedColumnResponse("amount", previousType = "float", currentType = "integer"))
      }
    }

    "(HEL-462 fold-in) omit sourceSchemaDrift and surface no error when the persisted baseline is syntactically-valid but not schema-array-shaped JSON" in {
      cleanPipelines()
      val sourceFields = """[{"name":"order_id","displayName":"Order ID","dataType":"string","nullable":false}]"""
      val (pid, _) = seedPipelineWithSchema(sourceFields)
      // A bare JSON string — valid JSON (the JSONB column would reject truly
      // invalid JSON at write time), but not the `[{name,type}]` shape
      // `parseBaselineSchema` expects. Exercises design D5's tolerant-parse
      // failure branch via a real DB round-trip, not a mock.
      await(pipelineRepo.updateLastSourceSchema(PipelineId(pid), "\"not-json\"", dummyUser))

      Get(s"/pipelines/$pid/analyze") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineAnalyzeResponse]
        resp.sourceSchemaDrift shouldBe None
      }
    }
  }
}
