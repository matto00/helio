package com.helio.services.workspace

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.workspace.WorkspaceContextService
import com.helio.api.JsonProtocols
import com.helio.api.protocols.workspace.WorkspaceContextResponse
import com.helio.api.routes.workspace.WorkspaceRoutes
import com.helio.domain._
import com.helio.domain.model._
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json.{JsNumber, JsObject, JsString}
import scala.concurrent.ExecutionContext

/** HEL-1975: the route-level and schema-validity, semantic-role and join-hint tests of [[WorkspaceContextServiceSpec]]; same subjects,
 *  shared setup in [[WorkspaceContextServiceSupport]]. */
class WorkspaceContextServiceSchemaValiditySpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport with WorkspaceContextServiceSupport {

  // ── HEL-372 4.5 Route-level schema validity with non-empty sampleRows ───

  "GET /workspace/context (HEL-372 4.5 sampleRows schema validity)" should {
    "validate against the schema when at least one DataType entry has non-empty sampleRows" in {
      implicit val ec: ExecutionContext = routeEc
      val source   = createSource(userA, "schema-samplerows-source")
      val pipeline = createPipeline(userA, source.id, "schema-samplerows-pipeline", "schema-samplerows-output")
      setDataTypeFields(pipeline.outputId, Vector(DataField("name", "Name", "string", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(JsObject("name" -> JsString("x"))), explicitRootId = None))

      val routes = new WorkspaceRoutes(None, service, userA).routes

      Get("/workspace/context") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val body  = responseAs[WorkspaceContextResponse]
        val entry = body.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))
        entry.sampleRows should not be empty

        schemaValidationErrors(body) shouldBe empty
      }
    }
  }

  // ── 4.6 Route-level: 200 with a schema-valid body ───────────────────────

  "GET /workspace/context (4.6 route-level)" should {
    "return 200 with a body that is BOTH a valid WorkspaceContextResponse round-trip " +
      "AND validates against schemas/workspace/workspace-context.schema.json" in {
      implicit val ec: ExecutionContext = routeEc
      createSource(userA, "route-source") // untagged — every Optional field on this
      createDashboard(userA, "route-dash") // entry is absent-from-wire, not null

      val routes = new WorkspaceRoutes(None, service, userA).routes

      Get("/workspace/context") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[WorkspaceContextResponse]
        body.dataSources.map(_.name) should contain("route-source")
        body.dashboards.map(_.name) should contain("route-dash")
        body.generatedAt should not be empty

        // Real JSON Schema validation, not just the Scala-side deserialization
        // above — this is what actually caught evaluation-1.md's finding
        // (schema `required` listing fields spray-json omits when `None`).
        schemaValidationErrors(body) shouldBe empty
      }
    }
  }

  // ── 4.6b Schema validity — explicit present-field coverage ─────────────
  //
  // 4.6/4.1-4.5's fixtures are mostly untagged/never-run, so every Optional
  // field on those responses is absent (not present-with-a-value) — the
  // schema validator trivially can't distinguish "field correctly omitted"
  // from "field wrongly required but happens to always be absent in tests".
  // This test forces the PRESENT branch for the exact fields
  // evaluation-1.md demonstrated broken live: DataSourceEntry.tag,
  // DataTypeEntry.sourceId/tag, PipelineEntry.stepsError.

  "assemble (4.6b schema validity — present-field coverage)" should {
    "validate against the schema when tag/sourceId are present" in {
      implicit val ec: ExecutionContext = routeEc
      val taggedSource = createSource(userA, "schema-tagged-source", tag = Some("prod"))

      val resp = await(service.assemble(userA))
      val sourceEntry = resp.dataSources.find(_.name == "schema-tagged-source").getOrElse(fail("tagged source missing"))
      sourceEntry.tag shouldBe Some("prod")
      // HEL-904 task 3.12: a source-companion DataType no longer surfaces in `dataTypes` at all
      // (no Output attached to it) -- and `WorkspaceContextOutput.tag`/`sourceId`'s "present"
      // branch has no Output-backed fixture to exercise yet (`toDataTypeEntry` always reports
      // `tag = None`/`sourceId = None` for every Output today -- `tag` isn't read off the domain
      // `Output` case class yet, see `WorkspaceContextService.toDataTypeEntry`'s own doc). This is
      // a genuine, tracked gap, not silently dropped: the schema-validity coverage this test
      // exists for now lives entirely in the `DataSourceEntry.tag` assertion above, until a later
      // cycle wires a real `tag` onto Output.

      schemaValidationErrors(resp) shouldBe empty
    }

    "validate against the schema when stepsError is present (the degraded-pipeline case)" in {
      implicit val ec: ExecutionContext = routeEc
      val baseline = await(service.assemble(userA))

      val brokenSource   = createSource(userA, "schema-broken-source")
      val brokenPipeline = createPipeline(userA, brokenSource.id, "schema-broken-pipeline", "schema-broken-output")
      val brokenSummary = await(pipelineService.listSummaries(userA))
        .find(_.id == brokenPipeline.id).getOrElse(fail("broken pipeline summary missing"))
      await(pipelineRepo.delete(PipelineId(brokenPipeline.id), userA))
      val brokenEntry = await(service.buildPipeline(brokenSummary, userA))
      brokenEntry.stepsError shouldBe defined

      schemaValidationErrors(baseline.copy(pipelines = baseline.pipelines :+ brokenEntry)) shouldBe empty
    }
  }

  // ── HEL-373 5.4 Schema validity — columnStats present/absent min/max/mean ─
  //
  // design.md D7's explicit lesson (HEL-371 cost a full eval cycle on this
  // exact mistake): test BOTH the field-present (numeric column) and
  // field-absent (non-numeric column) branches of min/max/mean, not
  // absent-only — absent-only coverage is exactly the gap that let the
  // original bug through.

  "assemble (HEL-373 5.4 columnStats schema validity)" should {
    "validate against the schema when min/max/mean ARE present (numeric column)" in {
      implicit val ec: ExecutionContext = routeEc
      val source   = createSource(userA, "schema-colstats-numeric-source")
      val pipeline = createPipeline(userA, source.id, "schema-colstats-numeric-pipeline", "schema-colstats-numeric-output")
      setDataTypeFields(pipeline.outputId, Vector(DataField("amount", "Amount", "float", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(JsObject("amount" -> JsNumber(42))), explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))
      entry.columnStats("amount").min shouldBe defined

      schemaValidationErrors(resp) shouldBe empty
    }

    "validate against the schema when min/max/mean are ABSENT (non-numeric column)" in {
      implicit val ec: ExecutionContext = routeEc
      val source   = createSource(userA, "schema-colstats-nonnumeric-source")
      val pipeline = createPipeline(userA, source.id, "schema-colstats-nonnumeric-pipeline", "schema-colstats-nonnumeric-output")
      setDataTypeFields(pipeline.outputId, Vector(DataField("status", "Status", "string", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(JsObject("status" -> JsString("active"))), explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))
      entry.columnStats("status").min shouldBe None

      schemaValidationErrors(resp) shouldBe empty
    }
  }

  // ── HEL-374 6.1 semanticRole via assemble (DB-backed integration, task 5.4) ─
  //
  // Pure-unit precedence coverage lives in WorkspaceContextServiceClassifySemanticRoleSpec
  // (tasks.md 5.1) — this confirms the real assemble() round trip wires
  // classifySemanticRole correctly and the resulting response still validates
  // against the schema with semanticRole present on every column.

  "assemble (HEL-374 6.1 semanticRole)" should {
    "report the correct semanticRole for representative columns, and validate against the schema" in {
      implicit val ec: ExecutionContext = routeEc
      val source   = createSource(userA, "semrole-source")
      val pipeline = createPipeline(userA, source.id, "semrole-pipeline", "semrole-output")

      setDataTypeFields(pipeline.outputId, Vector(
        DataField("user_id", "User Id", "integer", nullable = false),
        DataField("created_at", "Created At", "timestamp", nullable = false),
        DataField("status", "Status", "string", nullable = true),
        DataField("amount", "Amount", "float", nullable = false)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(
        JsObject("user_id" -> JsNumber(1), "created_at" -> JsString("2024-01-01T00:00:00Z"), "status" -> JsString("active"), "amount" -> JsNumber(10)),
        JsObject("user_id" -> JsNumber(2), "created_at" -> JsString("2024-01-02T00:00:00Z"), "status" -> JsString("inactive"), "amount" -> JsNumber(20))
      ), explicitRootId = None))

      val resp  = await(service.assemble(userA))
      val entry = resp.dataTypes.find(_.id == pipeline.outputId).getOrElse(fail("output DataType missing"))
      def role(name: String): String = entry.columns.find(_.name == name).getOrElse(fail(s"$name column missing")).semanticRole

      role("user_id") shouldBe "identifier"
      role("created_at") shouldBe "temporal"
      role("status") shouldBe "dimension"
      role("amount") shouldBe "measure"

      schemaValidationErrors(resp) shouldBe empty
    }
  }

  // ── HEL-374 6.2 joinHints via assemble (DB-backed integration) ───────────

  "assemble (HEL-374 6.2 joinHints)" should {
    "report a join hint for two of the caller's own pipeline-output DataTypes sharing an overlapping " +
      "identifier column, and validate against the schema" in {
      implicit val ec: ExecutionContext = routeEc
      val sourceOne   = createSource(userA, "joinhint-source-one")
      val pipelineOne = createPipeline(userA, sourceOne.id, "joinhint-pipeline-one", "joinhint-output-one")
      setDataTypeFields(pipelineOne.outputId, Vector(DataField("customer_id", "Customer Id", "integer", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(pipelineOne.id, None, Seq(
        JsObject("customer_id" -> JsNumber(1)),
        JsObject("customer_id" -> JsNumber(2)),
        JsObject("customer_id" -> JsNumber(3))
      ), explicitRootId = None))

      val sourceTwo   = createSource(userA, "joinhint-source-two")
      val pipelineTwo = createPipeline(userA, sourceTwo.id, "joinhint-pipeline-two", "joinhint-output-two")
      setDataTypeFields(pipelineTwo.outputId, Vector(DataField("customer_id", "Customer Id", "integer", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(pipelineTwo.id, None, Seq(
        JsObject("customer_id" -> JsNumber(2)),
        JsObject("customer_id" -> JsNumber(3)),
        JsObject("customer_id" -> JsNumber(4))
      ), explicitRootId = None))

      val resp = await(service.assemble(userA))
      val hint = resp.joinHints.find(h =>
        Set(h.leftOutputId, h.rightOutputId) == Set(pipelineOne.outputId, pipelineTwo.outputId)
      )

      hint shouldBe defined
      hint.get.leftColumn shouldBe "customer_id"
      hint.get.rightColumn shouldBe "customer_id"
      hint.get.confidence should be > 0.5

      schemaValidationErrors(resp) shouldBe empty
    }
  }

  // ── HEL-374 6.3 joinHints owner-scoping (DB-backed integration) ──────────
  //
  // computeJoinHints itself is DB-free and pure-unit-tested directly
  // (WorkspaceContextServiceComputeJoinHintsSpec) — design.md D3's argument is
  // that assemble() never holds more than one caller's dataTypes in scope, so
  // cross-tenant comparison is structurally impossible. This test verifies
  // that argument empirically against the real assemble() path (ticket.md's
  // "Design-gate attention" explicitly flags RLS/ownership tracing as a
  // required final-gate verification item, not something to accept on
  // documentation alone once code exists) — userB's own single order_id
  // DataType has no sibling of userB's own to pair against, so if a bug ever
  // let computeJoinHints see userA's DataTypes too, this would catch the
  // resulting spurious cross-tenant hint.

  "assemble (HEL-374 6.3 joinHints owner-scoping)" should {
    "never surface a join hint referencing another caller's DataType" in {
      implicit val ec: ExecutionContext = routeEc
      val aSource   = createSource(userA, "joinhint-scoped-a-source")
      val aPipeline = createPipeline(userA, aSource.id, "joinhint-scoped-a-pipeline", "joinhint-scoped-a-output")
      setDataTypeFields(aPipeline.outputId, Vector(DataField("order_id", "Order Id", "integer", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(aPipeline.id, None, Seq(JsObject("order_id" -> JsNumber(1)), JsObject("order_id" -> JsNumber(2))), explicitRootId = None))

      val bSource   = createSource(userB, "joinhint-scoped-b-source")
      val bPipeline = createPipeline(userB, bSource.id, "joinhint-scoped-b-pipeline", "joinhint-scoped-b-output")
      setDataTypeFields(bPipeline.outputId, Vector(DataField("order_id", "Order Id", "integer", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(bPipeline.id, None, Seq(JsObject("order_id" -> JsNumber(1)), JsObject("order_id" -> JsNumber(2))), explicitRootId = None))

      val respB = await(service.assemble(userB))

      respB.joinHints.exists(h => h.leftOutputId == aPipeline.outputId || h.rightOutputId == aPipeline.outputId) shouldBe false
      // B alone has no second order_id-named pipeline-output DataType to pair
      // against — an empty joinHints here (rather than a hint against A's
      // DataType) is the whole point of the assertion above; this line just
      // pins the exact shape so the test isn't vacuously true.
      respB.joinHints shouldBe empty
    }
  }
}
