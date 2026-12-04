package com.helio.api.routes.pipelines

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.api.JsonProtocols
import com.helio.api.ErrorResponse
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.domain.steps.RenameConfig
import com.helio.services.pipelines.OutputFilterCapability
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.NodeSnapshotRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.auth.AccessChecker
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.PanelService
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.api.protocols.panels.CreatePanelRequest
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.concat
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.collection.concurrent.TrieMap

/** HEL-1977: ops[] filter fragments, filter capabilities, distinct values, parity and hostile or malformed ops (same subjects as the original [[OutputRoutesSpec]]); shared setup in [[OutputRoutesSupport]]. */
class OutputRoutesCapabilitiesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with Eventually with TempDirectorySupport
    with OutputRoutesSupport {

  "NodeSnapshotRepository ops[] filter fragments (HEL-1188 task 2.3)" should {
    "a gte+lte pair on the same column expresses a range" in {
      val pipelineId = newSharedPipeline()
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, (1 to 10).map(i => JsObject("amount" -> JsNumber(i))), explicitRootId = None))
      val filterSpec = NodeSnapshotRepository.FilterSpec(None, Vector.empty, Map.empty, ops = Vector(
        NodeSnapshotRepository.OpSpec.Gte("amount", NodeSnapshotRepository.SortCast.AsNumeric, "3"),
        NodeSnapshotRepository.OpSpec.Lte("amount", NodeSnapshotRepository.SortCast.AsNumeric, "7")
      ))
      val result = await(nodeSnapshotRepo.listRowsPaged(pipelineId.value, None, Page(0, 20), explicitRootId = None, filter = Some(filterSpec)))
      result.total shouldBe 5
      result.items.map(_.fields("amount").convertTo[Int]) shouldBe Vector(3, 4, 5, 6, 7)
    }

    "in matches a numeric column via the cast form, not text comparison (\"1000\" matches a stored 1000.0-equivalent value)" in {
      val pipelineId = newSharedPipeline()
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("amount" -> JsNumber(BigDecimal("1000.0"))),
        JsObject("amount" -> JsNumber(2000))
      ), explicitRootId = None))
      val filterSpec = NodeSnapshotRepository.FilterSpec(None, Vector.empty, Map.empty, ops = Vector(
        NodeSnapshotRepository.OpSpec.In("amount", NodeSnapshotRepository.SortCast.AsNumeric, Vector("1000"))
      ))
      val result = await(nodeSnapshotRepo.listRowsPaged(pipelineId.value, None, Page(0, 20), explicitRootId = None, filter = Some(filterSpec)))
      result.total shouldBe 1
    }
  }

  "OutputFilterCapability.buildContract / eqInEligibleColumn (HEL-1188 task 1.3)" should {
    def capabilityFixture(): Output = {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "capability-out", OutputKind.Table,
        schema = Vector(
          SchemaField("region", "string"),
          SchemaField("notes", "string"),
          SchemaField("body", "string-body")
        ),
        explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      val rows = (0 until 60).map { i =>
        JsObject(
          "region" -> JsString(if (i % 3 == 0) "US" else if (i % 3 == 1) "EU" else "APAC"),
          "notes"  -> JsString(s"note-$i"), // 60 distinct values -- over the 50 cardinality cap
          "body"   -> JsString("ignored")
        )
      }
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, rows, explicitRootId = None))
      output
    }

    "grants eq/in for a low-cardinality column, withholds it for a high-cardinality column of the SAME declared type, and omits Content-category columns entirely" in {
      val output = capabilityFixture()
      val contract = await(OutputFilterCapability.buildContract(output, nodeSnapshotRepo))
      val byColumn = contract.columns.map(c => c.column -> c.operators).toMap

      byColumn("region") shouldBe Set(OutputFilterCapability.Operator.Contains, OutputFilterCapability.Operator.Eq, OutputFilterCapability.Operator.In)
      byColumn("notes") shouldBe Set(OutputFilterCapability.Operator.Contains)
      byColumn.keySet should not contain "body"
    }

    "eqInEligibleColumn: Right for the low-cardinality column, Left for high-cardinality/Content/absent columns" in {
      val output = capabilityFixture()
      await(OutputFilterCapability.eqInEligibleColumn(output, nodeSnapshotRepo, "region")) shouldBe Right(())
      await(OutputFilterCapability.eqInEligibleColumn(output, nodeSnapshotRepo, "notes")) shouldBe a[Left[_, _]]
      await(OutputFilterCapability.eqInEligibleColumn(output, nodeSnapshotRepo, "body")) shouldBe a[Left[_, _]]
      await(OutputFilterCapability.eqInEligibleColumn(output, nodeSnapshotRepo, "nonexistent")) shouldBe a[Left[_, _]]
    }
  }

  "GET /outputs/:id/filter-capabilities (HEL-1188 task 3.1)" should {
    "reports operators derived from the Output's own schema+data, 404 for an unrelated caller" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "fc-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer"), SchemaField("region", "string"), SchemaField("notes", "string-body")),
        explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("amount" -> JsNumber(1), "region" -> JsString("US"), "notes" -> JsString("x")),
        JsObject("amount" -> JsNumber(2), "region" -> JsString("EU"), "notes" -> JsString("y"))
      ), explicitRootId = None))

      Get(s"/outputs/${output.id.value}/filter-capabilities") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val columns = responseAs[JsObject].fields("columns").convertTo[Vector[JsObject]]
        val byName = columns.map(c => c.fields("column").convertTo[String] -> c.fields("operators").convertTo[Vector[String]]).toMap
        byName("amount") shouldBe Vector("contains", "gte", "lte", "eq", "in")
        byName("region") shouldBe Vector("contains", "eq", "in")
        byName.keySet should not contain "notes"
      }
      Get(s"/outputs/${output.id.value}/filter-capabilities") ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "lists each column's controlKinds from OutputControlEligibility.kindsFor (date-range only on a timestamp column)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "fc-kinds-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer"), SchemaField("created_at", "timestamp"), SchemaField("region", "string")),
        explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("amount" -> JsNumber(1), "created_at" -> JsString("2026-01-01T00:00:00Z"), "region" -> JsString("US")),
        JsObject("amount" -> JsNumber(2), "created_at" -> JsString("2026-01-02T00:00:00Z"), "region" -> JsString("EU"))
      ), explicitRootId = None))

      Get(s"/outputs/${output.id.value}/filter-capabilities") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val columns = responseAs[JsObject].fields("columns").convertTo[Vector[JsObject]]
        val kinds = columns.map(c => c.fields("column").convertTo[String] -> c.fields("controlKinds").convertTo[Vector[String]]).toMap
        kinds("created_at") should contain("date-range")
        kinds("amount") should contain("numeric-range")
        kinds("amount") should not contain "date-range"
        kinds("region") shouldBe Vector("dropdown", "text")
      }
    }
  }

  "GET /outputs/:id/distinct-values (HEL-1188 tasks 3.2/7.3)" should {
    "returns capped frequency-ordered values for an eligible column, 400 for an ineligible one, 404 for an unrelated caller" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "dv-out", OutputKind.Table,
        schema = Vector(SchemaField("region", "string"), SchemaField("notes", "string")),
        explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      val regionRows = Seq("US", "US", "US", "EU", "APAC").map(r => JsObject("region" -> JsString(r), "notes" -> JsString(UUID.randomUUID().toString)))
      // Pad with enough distinct `notes` values to push it over the eq/in cardinality cap, while
      // keeping every one of these rows' `region` at "US" (so `region`'s own cardinality stays low).
      val extraNotes = (0 until 55).map(i => JsObject("region" -> JsString("US"), "notes" -> JsString(s"note-$i")))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, regionRows ++ extraNotes, explicitRootId = None))

      Get(s"/outputs/${output.id.value}/distinct-values?column=region") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("column") shouldBe JsString("region")
        val values = paged.fields("values").convertTo[Vector[JsObject]]
        values should have size 3
        // Frequency-descending: US (3 + 55 = 58) strictly outranks EU/APAC (1 each) -- their
        // relative order between themselves is not asserted (a legitimate tie, not part of the AC).
        values.head.fields("value") shouldBe JsString("US")
        values.head.fields("count") shouldBe JsNumber(58)
        values.map(_.fields("value").convertTo[String]).toSet shouldBe Set("US", "EU", "APAC")
      }
      Get(s"/outputs/${output.id.value}/distinct-values?column=notes") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("notes")
      }
      Get(s"/outputs/${output.id.value}/distinct-values?column=region") ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  // HEL-1188 task 7.2 -- both directions, per column x per op, against a real seeded Output. The
  // required MUTATION PROOF (verify step): temporarily changed `OutputFilterCapability.buildContract`'s
  // `cardinalityEligible(distinctCount)` call to `cardinalityEligible(distinctCount, cap = 10)` --
  // a divergent bound applied ONLY at the contract-build call site, leaving `eqInEligibleColumn`
  // (the rows endpoint's own shared call) at the real `MaxDropdownCardinality = 50`. Re-ran this
  // exact test: it went RED -- `column=region op=eq listed=false` (region's 20 distinct values
  // exceed the mutated cap of 10) while the (unmutated) rows endpoint still returned `200 OK` for
  // that same request (20 <= the real 50), so the `listed=false => expect BadRequest` branch failed
  // against the actual `200`. Reverted immediately after -- re-ran and confirmed GREEN again. See
  // the executor's handoff for the exact `sbt testOnly` transcript of both runs.
  "Capability contract <-> rows-endpoint parity, both directions (HEL-1188 task 7.2)" should {
    "every operator the contract lists for a column is accepted by /rows; every operator not listed is rejected" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "drift-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer"), SchemaField("region", "string"), SchemaField("notes", "string")),
        explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      // amount: 3 distinct values -> eq/in eligible, plus gte/lte/contains (numeric).
      // region: 20 distinct values -> eq/in eligible (under the 50 cap); contains only otherwise (string, no gte/lte).
      // notes: 60 distinct values -> NOT eq/in eligible; contains only.
      val rows = (0 until 60).map { i =>
        JsObject(
          "amount" -> JsNumber(i % 3),
          "region" -> JsString(s"r${i % 20}"),
          "notes"  -> JsString(s"n-$i")
        )
      }
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, rows, explicitRootId = None))

      val contract = await(outputService.filterCapabilities(output.id, owner)).getOrElse(fail("expected Right"))
      val byColumn = contract.columns.map(c => c.column -> c.operators).toMap

      def opsFilterFor(column: String, op: String): String =
        if (op == "in") s"""{"ops":[{"column":"$column","op":"in","values":["placeholder"]}]}"""
        else s"""{"ops":[{"column":"$column","op":"$op","value":"placeholder"}]}"""

      // `contains` uses the pre-existing `columns` shape, not `ops` -- out of scope for this matrix.
      val allOps = Vector("gte", "lte", "eq", "in")
      for {
        column <- Vector("amount", "region", "notes")
        opName <- allOps
      } {
        val op     = OutputFilterCapability.Operator.fromString(opName).get
        val listed = byColumn.getOrElse(column, Set.empty).contains(op)
        val filter = java.net.URLEncoder.encode(opsFilterFor(column, opName), "UTF-8")
        Get(s"/outputs/${output.id.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
          withClue(s"column=$column op=$opName listed=$listed status=$status ") {
            if (listed) status shouldBe StatusCodes.OK
            else status shouldBe StatusCodes.BadRequest
          }
        }
      }
    }
  }

  "GET /outputs/:id/rows ops[] hostile input (HEL-1188 task 7.4)" should {
    "a hostile column name in ops[].column is rejected as 400 before ever reaching SQL" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "hostile-ops-col-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("amount" -> JsNumber(1))), explicitRootId = None))
      val hostileColumn = "'; DROP TABLE node_snapshots; --"
      val filterJson    = s"""{"ops":[{"column":${JsString(hostileColumn).compactPrint},"op":"gte","value":"1"}]}"""
      val filter        = java.net.URLEncoder.encode(filterJson, "UTF-8")

      Get(s"/outputs/${output.id.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      val stillThere = await(nodeSnapshotRepo.listRows(pipelineId.value, None, explicitRootId = None))
      stillThere should have size 1
    }

    "a hostile column name in distinct-values' column param is rejected as 400, no SQL error, no data leakage" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "hostile-dv-col-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("amount" -> JsNumber(1))), explicitRootId = None))
      val hostile = java.net.URLEncoder.encode("'; DROP TABLE node_snapshots; --", "UTF-8")

      Get(s"/outputs/${output.id.value}/distinct-values?column=$hostile") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      val stillThere = await(nodeSnapshotRepo.listRows(pipelineId.value, None, explicitRootId = None))
      stillThere should have size 1
    }

    // MUTATION PROOF (verify step): temporarily changed `opValueCastExpr`'s `AsNumeric` case from
    // the bound `sql"safe_numeric($value)"` to the raw-spliced `sql"safe_numeric(#$value)"` (Slick's
    // `#$x` -- literal, unescaped SQL text, vs. `$x`'s bind parameter) -- exactly the "reintroduces a
    // one-bad-row-500 / injection surface" shape design.md D3 warns against. Re-ran the two tests
    // below: both went RED -- the hostile value's embedded `'` unbalanced the raw SQL text, and the
    // request failed with a 500 (`PSQLException: syntax error`) instead of the expected `200 OK`
    // zero/partial-match response. Reverted immediately after -- re-ran and confirmed GREEN again.
    // See the executor's handoff for the exact `sbt testOnly` transcript of both runs.
    "a hostile value in ops[].value never alters SQL -- degrades to a no-match 200, table intact" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "hostile-ops-val-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("amount" -> JsNumber(1)), JsObject("amount" -> JsNumber(2))), explicitRootId = None))
      val hostileValue = "'; DROP TABLE node_snapshots; --"
      val filterJson    = s"""{"ops":[{"column":"amount","op":"eq","value":${JsString(hostileValue).compactPrint}}]}"""
      val filter        = java.net.URLEncoder.encode(filterJson, "UTF-8")

      Get(s"/outputs/${output.id.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsObject].fields("total") shouldBe JsNumber(0)
      }
      val stillThere = await(nodeSnapshotRepo.listRows(pipelineId.value, None, explicitRootId = None))
      stillThere should have size 2
    }

    "a hostile element inside ops[].values never alters SQL -- the hostile element matches nothing, valid elements are unaffected" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "hostile-ops-values-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("amount" -> JsNumber(1)), JsObject("amount" -> JsNumber(2))), explicitRootId = None))
      val hostileValue = "'; DROP TABLE node_snapshots; --"
      val filterJson    = s"""{"ops":[{"column":"amount","op":"in","values":[${JsString(hostileValue).compactPrint},"1"]}]}"""
      val filter        = java.net.URLEncoder.encode(filterJson, "UTF-8")

      Get(s"/outputs/${output.id.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(1)
        paged.fields("items").convertTo[Vector[JsObject]].map(_.fields("amount")) shouldBe Vector(JsNumber(1))
      }
      val stillThere = await(nodeSnapshotRepo.listRows(pipelineId.value, None, explicitRootId = None))
      stillThere should have size 2
    }
  }

  "GET /outputs/:id/rows ops[] malformed-value handling (HEL-1188 task 7.5)" should {
    "a malformed eq value returns 200 with zero matches for that clause, never 500" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "malformed-val-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("amount" -> JsNumber(1)), JsObject("amount" -> JsNumber(2))), explicitRootId = None))
      val filter = java.net.URLEncoder.encode("""{"ops":[{"column":"amount","op":"eq","value":"not-a-number"}]}""", "UTF-8")

      Get(s"/outputs/${output.id.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsObject].fields("total") shouldBe JsNumber(0)
      }
    }

    "a malformed element inside an in-list matches no row, while the other valid elements are unaffected" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "malformed-in-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("amount" -> JsNumber(1)),
        JsObject("amount" -> JsNumber(2)),
        JsObject("amount" -> JsNumber(3))
      ), explicitRootId = None))
      val filter = java.net.URLEncoder.encode("""{"ops":[{"column":"amount","op":"in","values":["1","not-a-number","3"]}]}""", "UTF-8")

      Get(s"/outputs/${output.id.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(2)
        paged.fields("items").convertTo[Vector[JsObject]].map(_.fields("amount").convertTo[Int]) should contain theSameElementsAs Vector(1, 3)
      }
    }
  }
}
