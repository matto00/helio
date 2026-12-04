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
import com.helio.services.pipelines.OutputService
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

/** HEL-1977: rows sort/filter query params, materialized derivation, end-to-end sort/filter and distinct-value capability (same subjects as the original [[OutputRoutesSpec]]); shared setup in [[OutputRoutesSupport]]. */
class OutputRoutesSortFilterSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with Eventually with TempDirectorySupport
    with OutputRoutesSupport {

  "GET /outputs/:id/rows sort/filter query params (HEL-1027 tasks 3.1/3.2/3.3)" should {
    val amountSchema = Vector(SchemaField("amount", "integer"), SchemaField("notes", "string-body"))

    def seededOutput(): (PipelineId, OutputId) = {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "sort-filter-out", OutputKind.Table, schema = amountSchema, explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("amount" -> JsNumber(3), "notes" -> JsString("c")),
        JsObject("amount" -> JsNumber(1), "notes" -> JsString("a")),
        JsObject("amount" -> JsNumber(2), "notes" -> JsString("b"))
      ), explicitRootId = None))
      (pipelineId, output.id)
    }

    "sorts by a declared Structured column, ranking the whole node (task 3.1/3.2)" in {
      val (_, outputId) = seededOutput()
      Get(s"/outputs/${outputId.value}/rows?sort=amount:desc") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[JsObject]]
        items.map(_.fields("amount")) shouldBe Vector(JsNumber(3), JsNumber(2), JsNumber(1))
      }
    }

    "400s sort on a column absent from schema, naming it (task 3.1, D3)" in {
      val (_, outputId) = seededOutput()
      Get(s"/outputs/${outputId.value}/rows?sort=bogus:asc") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("bogus")
      }
    }

    "400s sort on a Content-category column, naming it (task 3.1, D3)" in {
      val (_, outputId) = seededOutput()
      Get(s"/outputs/${outputId.value}/rows?sort=notes:asc") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("notes")
      }
    }

    "400s a malformed sort shape (no direction) before ever resolving the Output (task 3.2)" in {
      val (_, outputId) = seededOutput()
      Get(s"/outputs/${outputId.value}/rows?sort=amount") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "400s an unrecognized sort direction (task 3.2)" in {
      val (_, outputId) = seededOutput()
      Get(s"/outputs/${outputId.value}/rows?sort=amount:sideways") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "400s malformed filter JSON (task 3.2)" in {
      val (_, outputId) = seededOutput()
      Get(s"/outputs/${outputId.value}/rows?filter=not-json") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "filters by a declared Structured column via quick term, narrowing the whole node (task 3.1)" in {
      val (_, outputId) = seededOutput()
      val filter = java.net.URLEncoder.encode("""{"quick":"2"}""", "UTF-8")
      Get(s"/outputs/${outputId.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(1)
        paged.fields("items").convertTo[Vector[JsObject]].map(_.fields("amount")) shouldBe Vector(JsNumber(2))
      }
    }

    "400s a filter.columns entry naming a Content-category column (task 3.1, D3)" in {
      val (_, outputId) = seededOutput()
      val filter = java.net.URLEncoder.encode("""{"columns":{"notes":"x"}}""", "UTF-8")
      Get(s"/outputs/${outputId.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("notes")
      }
    }

    "404s (not 400) for a caller with no ACL relationship, even with sort/filter present (task 3.3)" in {
      val (_, outputId) = seededOutput()
      Get(s"/outputs/${outputId.value}/rows?sort=amount:asc&filter=%7B%22quick%22%3A%221%22%7D") ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "OutputService.rows materialized derivation under a filter (HEL-1027 D5 amendment, task 3.4)" should {
    "RED-FIRST: reports materialized=true for a zero-match filter on an Output with real data" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "zero-match-out", OutputKind.Table,
        schema = Vector(SchemaField("name", "string")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("name" -> JsString("alice")),
        JsObject("name" -> JsString("bob"))
      ), explicitRootId = None))

      // Sanity: the naive `paged.total > 0` proxy this fix replaces WOULD have reported
      // `materialized: false` here, since a zero-match filtered `total` is legitimately 0 --
      // confirmed directly against the now-decoupled existence check below.
      val naiveWouldReportFalse = await(nodeSnapshotRepo.listRowsPaged(
        pipelineId.value, None, Page(0, 10), explicitRootId = None,
        filter = Some(NodeSnapshotRepository.FilterSpec(Some("nonexistent-term"), Vector("name"), Map.empty))
      )).total == 0
      naiveWouldReportFalse shouldBe true

      val filter = java.net.URLEncoder.encode("""{"quick":"nonexistent-term"}""", "UTF-8")
      Get(s"/outputs/${output.id.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(0)
        paged.fields("items").convertTo[Vector[JsValue]] shouldBe empty
        // GREEN (post-fix): distinguishable from a genuinely never-materialized Output.
        paged.fields("materialized") shouldBe JsBoolean(true)
      }
    }

    "the genuinely-never-materialized case is unaffected (no rows, no filter)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "never-materialized-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      Get(s"/outputs/${output.id.value}/rows") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[JsObject].fields("materialized") shouldBe JsBoolean(false)
      }
    }
  }

  "GET /outputs/:id/rows sort/filter end-to-end (HEL-1027 tasks 7.1/7.2)" should {
    "task 7.1: sort ranks the WHOLE Output across pages, not the fetched window -- RED-FIRST against current main's client-side-only sort" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "e2e-sort-out", OutputKind.Table,
        schema = Vector(SchemaField("revenue", "integer")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      // 60 rows, revenue ASCENDING by row_index (row_index 0 has revenue 0, ..., row_index 59
      // has revenue 59) -- and one malformed value planted mid-set. Under current main (no
      // `sort` param support at all -- an unrecognized query param is silently ignored by
      // Pekko's `parameters` directive), the FIRST page (limit=20) is simply the first 20 rows
      // BY row_index (revenue 0..19), which is NOT the 20 highest-revenue rows across the whole
      // Output (40..59) -- exactly HEL-448's own "ranks only the fetched window" defect this
      // ticket fixes. This same request, run against this worktree's OWN (fixed) code below,
      // must return the TRUE top 20 by revenue.
      val rows = (0 until 60).map { i =>
        if (i == 30) JsObject("revenue" -> JsString("not-a-number")) else JsObject("revenue" -> JsNumber(i))
      }
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, rows, explicitRootId = None))

      Get(s"/outputs/${output.id.value}/rows?sort=revenue:desc&limit=20") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[JsObject]]
        items should have size 20
        // The true top 20 by revenue across the WHOLE 60-row Output (40..59), not the top 20
        // among the first-fetched window -- this is the assertion that would have FAILED against
        // current main's row_index-only ordering (which would have returned 0..19, i.e. the
        // LOWEST revenue values, since no `sort` param existed to rank by revenue at all).
        items.map(_.fields("revenue").convertTo[Int]) shouldBe (59 to 40 by -1).toVector
      }

      // Pagination is stable across two page fetches at the same sort.
      val page0 = await(nodeSnapshotRepo.listRowsPaged(
        pipelineId.value, None, Page(0, 20), explicitRootId = None,
        sort = Some(NodeSnapshotRepository.SortSpec("revenue", NodeSnapshotRepository.SortDirection.Desc, NodeSnapshotRepository.SortCast.AsNumeric))
      ))
      val page1 = await(nodeSnapshotRepo.listRowsPaged(
        pipelineId.value, None, Page(20, 20), explicitRootId = None,
        sort = Some(NodeSnapshotRepository.SortSpec("revenue", NodeSnapshotRepository.SortDirection.Desc, NodeSnapshotRepository.SortCast.AsNumeric))
      ))
      val seen = (page0.items ++ page1.items).flatMap(_.fields.get("revenue")).collect { case JsNumber(n) => n.toInt }
      seen.distinct should have size seen.size // no duplicates across pages
    }

    "task 7.2: a filter matching fewer than one page's worth across the WHOLE Output drives total/hasMore -- RED-FIRST against current main's raw total" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "e2e-filter-out", OutputKind.Table,
        schema = Vector(SchemaField("label", "string")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      // 60 rows; only 3 (spread beyond the first page) match "target". Current main's
      // `total` is always the RAW row count (60) regardless of any filter (no `filter` param
      // support exists at all) -- so `hasMore` (`offset + limit < total`) would incorrectly stay
      // `true` after the client received all 3 real matches, implying more matches remain when
      // none do. This is the assertion that fails against current main's raw-total behavior.
      val rows = (0 until 60).map { i =>
        val label = if (i % 20 == 5) "target" else s"row-$i"
        JsObject("label" -> JsString(label))
      }
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, rows, explicitRootId = None))

      val filter = java.net.URLEncoder.encode("""{"quick":"target"}""", "UTF-8")
      Get(s"/outputs/${output.id.value}/rows?filter=$filter&limit=50") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(3)
        val hasMore = paged.fields("offset").convertTo[Int] + paged.fields("limit").convertTo[Int] < paged.fields("total").convertTo[Int]
        hasMore shouldBe false
        paged.fields("items").convertTo[Vector[JsObject]].map(_.fields("label")) shouldBe Vector.fill(3)(JsString("target"))
      }
    }
  }

  // HEL-1188 task 7.1 -- the required RED-FIRST test (Iron Law: systematic-debugging.md). Run
  // against the pre-implementation codebase (no `ops` support at all), this fails: `parseFilterParam`
  // silently ignores the unrecognized `ops` key (spray-json tolerates unknown object fields), so
  // `filter` resolves as if only `quick`/`columns` were given (both empty here) -- i.e. NO filter at
  // all. The route then returns the RAW, unfiltered Output (`total` = 60, `items` = the first `limit`
  // rows by `row_index`, most of which violate the requested range/in-list predicate). Captured RED
  // output (this exact test, run via `sbt "testOnly *OutputRoutesSpec -- -z \"task 7.1\""` on the
  // pre-fix tree): `total` was `60` (expected the filtered count) and `items` included out-of-range
  // dates/regions -- both assertions failed. GREEN after implementing `ops` end-to-end below.
  "GET /outputs/:id/rows ops[] range + in-list filter (HEL-1188 task 7.1)" should {
    "narrows the WHOLE Output on a date-range AND an in-list column together, not just the fetched page" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "ops-filter-out", OutputKind.Table,
        schema = Vector(SchemaField("signup_date", "timestamp"), SchemaField("region", "string")),
        explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      val fixtureRows = (0 until 60).map { i =>
        val date   = LocalDate.of(2026, 1, 1).plusDays(i.toLong).toString
        val region = i % 3 match { case 0 => "US"; case 1 => "EU"; case _ => "APAC" }
        (date, region)
      }
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, fixtureRows.map { case (date, region) =>
        JsObject("signup_date" -> JsString(date), "region" -> JsString(region))
      }, explicitRootId = None))

      val rangeStart = "2026-01-11"
      val rangeEnd   = "2026-02-19"
      val expectedMatches = fixtureRows.filter { case (date, region) =>
        date >= rangeStart && date <= rangeEnd && Set("US", "EU").contains(region)
      }
      expectedMatches should not be empty
      expectedMatches.size should be > 10 // enough to span beyond a small page

      val filterJson =
        s"""{"ops":[{"column":"signup_date","op":"gte","value":"$rangeStart"},
           |{"column":"signup_date","op":"lte","value":"$rangeEnd"},
           |{"column":"region","op":"in","values":["US","EU"]}]}""".stripMargin
      val filter = java.net.URLEncoder.encode(filterJson, "UTF-8")

      // Large enough limit to fetch every match in one page -- proves the WHOLE Output was
      // filtered, not merely the first page by row_index (most matches sit beyond row_index 20).
      Get(s"/outputs/${output.id.value}/rows?filter=$filter&limit=100") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(expectedMatches.size)
        val items = paged.fields("items").convertTo[Vector[JsObject]]
        items.map(i => (i.fields("signup_date").convertTo[String], i.fields("region").convertTo[String])) should contain theSameElementsAs expectedMatches
      }

      // A small page proves the SAME filtered total holds regardless of page size (pagination is
      // over the filtered set, not applied after truncating to one page).
      Get(s"/outputs/${output.id.value}/rows?filter=$filter&limit=5") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(expectedMatches.size)
        val items = paged.fields("items").convertTo[Vector[JsObject]]
        items should have size 5
        items.foreach { item =>
          val date   = item.fields("signup_date").convertTo[String]
          val region = item.fields("region").convertTo[String]
          (date >= rangeStart && date <= rangeEnd && Set("US", "EU").contains(region)) shouldBe true
        }
      }
    }
  }

  "OutputFilterCapability.distinctValueCountCapped / topDistinctValues (HEL-1188 task 1.2)" should {
    "distinctValueCountCapped counts distinct non-null values, and topDistinctValues orders by frequency" in {
      val pipelineId = newSharedPipeline()
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("region" -> JsString("US")),
        JsObject("region" -> JsString("US")),
        JsObject("region" -> JsString("US")),
        JsObject("region" -> JsString("EU")),
        JsObject("region" -> JsString("EU")),
        JsObject("region" -> JsString("APAC")),
        JsObject("region" -> JsNull) // NULLs are excluded from both the count and the values read
      ), explicitRootId = None))

      val count = await(nodeSnapshotRepo.distinctValueCountCapped(pipelineId.value, None, None, "region", capPlusOne = 51))
      count shouldBe 3

      val top = await(nodeSnapshotRepo.topDistinctValues(pipelineId.value, None, None, "region", cap = 50))
      top shouldBe Vector(("US", 3), ("EU", 2), ("APAC", 1))
    }

    "distinctValueCountCapped is capped at capPlusOne even when more distinct values exist (D2's own corrected cost model: the CAP is on the count returned, not the scan)" in {
      val pipelineId = newSharedPipeline()
      val rows = (0 until 10).map(i => JsObject("v" -> JsString(s"val-$i")))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, rows, explicitRootId = None))
      val count = await(nodeSnapshotRepo.distinctValueCountCapped(pipelineId.value, None, None, "v", capPlusOne = 5))
      count shouldBe 5
    }
  }
}
