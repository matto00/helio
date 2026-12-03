package com.helio.api.routes.pipelines

import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.api.routes.pipelines.PipelineRoutes
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.{AnalyzeStepResponse, ErrorResponse, JsonProtocols, PipelineAnalyzeResponse}
import com.helio.api.protocols.pipelines.PipelineAnalyzeConciseResponse
import com.helio.api.protocols.pipelines.{CostVerdictResponse, RootSourceSchemaResponse, SchemaFieldResponse, SourceSchemaDriftResponse, TypeChangedColumnResponse}
import com.helio.domain.model.{AuthenticatedUser, PipelineId, UserId}
import com.helio.domain.{AggregateConfig, AggregateField, Aggregation, CastConfig, ChunkByTokenCountConfig, ExtractHeadingsConfig, GroupByConfig, JoinConfig, PivotConfig, RenameConfig, SelectConfig, SplitTextConfig, StepConfigTypeMismatch, UnionConfig, WindowConfig}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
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
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput

class PipelineAnalyzeRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc                                    = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres    = _
  private var db: JdbcBackend.Database              = _
  private var pipelineRepo: PipelineRepository      = _
  private var pipelineStepRepo: PipelineStepRepository = _
  private var dataSourceRepo: DataSourceRepository  = _

  private val dummyUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))
  private var outputRepo: OutputRepository = _


  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db               = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx          = new DbContext(db, db)(routeEc)
    outputRepo = new OutputRepository(ctx)
    dataSourceRepo   = new DataSourceRepository(ctx)(routeEc)
    pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    pipelineStepRepo = new PipelineStepRepository(ctx)(routeEc)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  // DB helpers

  private def cleanPipelines(): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"DELETE FROM pipeline_steps"))
    await(db.run(sqlu"DELETE FROM pipelines"))
  }

  /** Projects a `DataField`-shaped JSON array (`{name,displayName,dataType,nullable}`, this
   *  spec's existing literal shape) into the `SchemaField`-shaped array (`{name,type}`)
   *  `data_sources.inferred_schema` actually stores (HEL-904) — kept as a translation layer
   *  here rather than rewriting every `sourceFields` literal below. */
  private def toSchemaFieldsJson(dataFieldsJson: String): String =
    dataFieldsJson.parseJson match {
      case JsArray(items) =>
        JsArray(items.map { item =>
          val obj = item.asJsObject
          JsObject("name" -> obj.fields("name"), "type" -> obj.fields("dataType"))
        }).compactPrint
      case other => other.compactPrint
    }

  /** Seeds a DataSource (its own `inferred_schema` populated directly, HEL-904 — there is no
   *  companion DataType anymore) + a Pipeline. Returns (pipelineId, dataSourceId). `fields` is
   *  the legacy `DataField`-shaped JSON this spec's literals already use; translated to
   *  `SchemaField` shape before being written to `inferred_schema`. */
  private def seedPipelineWithSchema(fields: String): (String, String) = {
    import PostgresProfile.api._
    val dsId  = UUID.randomUUID().toString
    val outId = UUID.randomUUID().toString   // output DataType
    val pid   = UUID.randomUUID().toString
    val ownerId = dummyUser.id.value
    val schemaFieldsJson = toSchemaFieldsJson(fields)

    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, inferred_schema, created_at, updated_at)
             VALUES ($dsId, 'test-ds', 'rest_api', '{}', $ownerId::uuid, $schemaFieldsJson::jsonb, now(), now())""",
      
      sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at) VALUES ($pid, 'test-pipeline', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    (pid, dsId)
  }

  private def routes: Route = {
    implicit val ec: ExecutionContext = routeEc
    val service = new PipelineService(pipelineRepo, pipelineStepRepo, dataSourceRepo, outputRepo = outputRepo)
    new PipelineRoutes(service, dummyUser).routes
  }

  // Tests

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
