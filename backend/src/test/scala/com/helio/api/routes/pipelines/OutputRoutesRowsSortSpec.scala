package com.helio.api.routes.pipelines

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.api.JsonProtocols
import com.helio.api.ErrorResponse
import com.helio.api.protocols.pipelines.CreateOutputRequest
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.domain.steps.RenameConfig
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.NodeSnapshotRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.auth.AccessChecker
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.PanelService
import com.helio.services.pipelines.{OutputService, PipelineRunService}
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
import slick.jdbc.PostgresProfile
import spray.json._
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.collection.concurrent.TrieMap
import scala.concurrent.{Await, Future}

/** HEL-1977: rows paging and backfill, safe_numeric, sort casts, listRowsPaged and hostile column names (same subjects as the original [[OutputRoutesSpec]]); shared setup in [[OutputRoutesSupport]]. */
class OutputRoutesRowsSortSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with Eventually with TempDirectorySupport
    with OutputRoutesSupport {

  "GET /outputs/:id/rows" should {

    "respects offset/limit" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "rows-out-2", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, (1 to 5).map(i => JsObject("i" -> JsNumber(i))), explicitRootId = None))

      Get(s"/outputs/${output.id.value}/rows?offset=2&limit=2") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(5)
        paged.fields("offset") shouldBe JsNumber(2)
        paged.fields("limit") shouldBe JsNumber(2)
        val items = paged.fields("items").convertTo[Vector[JsObject]]
        items should have size 2
        items.map(_.fields("i")) shouldBe Vector(JsNumber(3), JsNumber(4))
      }
    }

    "400 a negative offset" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "rows-out-3", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      Get(s"/outputs/${output.id.value}/rows?offset=-1") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    // HEL-946 Bug C(2): a node with NO successful run at all since the
    // Output was added has never been materialized -- this is the
    // "no data available, but the panel is actionable" case, distinct from
    // a node that ran and legitimately returned zero rows (next test).
    "200 with an empty page and materialized=false for an Output that has never had a successful run" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "rows-out-4", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      Get(s"/outputs/${output.id.value}/rows") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(0)
        paged.fields("items").convertTo[Vector[JsValue]] shouldBe empty
        paged.fields("materialized") shouldBe JsBoolean(false)
      }
    }

    // HEL-946 Bug C(2): a successful run AFTER the Output was created means
    // `onUnblockedRunSuccess` DID process this node (writing an empty
    // snapshot is still a write) -- an empty result here is genuine, not a
    // "never run" state, so `materialized` must be `true` and no misleading
    // "run the pipeline" prompt should render.
    "200 with an empty page and materialized=true when a successful run completed after the Output was created" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "rows-out-5", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRunInternal(runId, pipelineId, Instant.now()))
      await(pipelineRunRepo.updateRunTerminalInternal(runId, "succeeded", Instant.now().plusSeconds(1), Some(0), errorLog = None, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))

      Get(s"/outputs/${output.id.value}/rows") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(0)
        paged.fields("materialized") shouldBe JsBoolean(true)
      }
    }

    // HEL-947 (backfill for an Output added to an already-run node): the pipeline's only node
    // (its raw source) runs successfully with NO Output attached yet, then an Output is created
    // against it afterwards through the real HTTP create route -- with no second run in between.
    // Regression guard for the ticket; observed RED before `OutputService.create` was wired to
    // fire `PipelineRunService.backfillOutputNode`. The create response itself does not carry
    // the backfilled rows (`backfillOutputNode` runs off the request path, per the write-
    // amplification measurement in PipelineRunService's own doc -- see PR #525), so this polls
    // `GET .../rows` with `eventually` rather than asserting on the create response.
    "200 with real rows and materialized=true for an Output created AFTER its node already ran successfully, with no re-run" in {
      import PostgresProfile.api._
      val dsId = UUID.randomUUID().toString
      val dsConfig = """{"columns":[{"name":"name","type":"string"}],"rows":[["alice"],["bob"]]}"""
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO data_sources
          (id, name, source_type, config, owner_id, created_at, updated_at)
          VALUES ($dsId, 'ds-backfill', 'dataset', '{}', $ownerId::uuid, now(), now())""",
        DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
      )))
      val pipeline = await(pipelineRepo.create("backfill-pipe", Vector(DataSourceId(dsId)), owner)).getOrElse(
        throw new IllegalStateException("backfill fixture: pipeline create failed")
      )
      val pipelineId = PipelineId(pipeline.id)

      // Run the pipeline BEFORE any Output exists on its (only) node.
      val runResult = await(sharedRunService.submit(pipelineId, isDry = false, owner))
      runResult shouldBe a[Right[_, _]]

      // Only now attach an Output to the trunk root (the pipeline has a source but no steps, so
      // the trunk root is the source node itself -- `nodeStepId = None`) via the REAL create
      // route, so `OutputService.create`'s `triggerBackfill` actually fires.
      var outputId = ""
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "table", "backfilled-output", None)) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.Created
        outputId = responseAs[JsObject].fields("id").convertTo[String]
      }

      // No second run. The backfill fires off the request path -- poll until it lands. HEL-1341 D9:
      // an explicit state wait with a NAMED give-up deadline (the bare `eventually` used
      // ScalaTest's 150 ms default patience, which a slow backfill + HTTP/DB round trip overran).
      eventually(timeout(BackfillMaterializedStateWaitDeadline), interval(50.millis)) {
        Get(s"/outputs/$outputId/rows") ~> routesFor(owner) ~> check {
          status shouldBe StatusCodes.OK
          val paged = responseAs[JsObject]
          paged.fields("materialized") shouldBe JsBoolean(true)
          paged.fields("items").convertTo[Vector[JsValue]] should not be empty
        }
      }
    }

    // HEL-947: an Output created on a node that has NEVER had a successful run must NOT be
    // backfilled -- `backfillOutputNode` must see no `latestSuccessfulCompletedAtInternal` and
    // no-op, leaving the HEL-946 "not run yet" (`materialized: false`) state exactly as it was
    // pre-HEL-947. Guards against a regression where the fire-and-forget trigger fires
    // unconditionally regardless of run history.
    "does not backfill and stays materialized=false for an Output created on a node that has never run" in {
      import PostgresProfile.api._
      // Real dataset rows are seeded (as in the positive test above) so that a forbidden
      // backfill WOULD write snapshot rows and flip materialized -- on an empty source it
      // writes nothing and the negative check could never fail. The pipeline is never run.
      val dsId = UUID.randomUUID().toString
      val dsConfig = """{"columns":[{"name":"name","type":"string"}],"rows":[["alice"],["bob"]]}"""
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO data_sources
          (id, name, source_type, config, owner_id, created_at, updated_at)
          VALUES ($dsId, 'ds-never-run', 'dataset', '{}', $ownerId::uuid, now(), now())""",
        DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
      )))
      val pipeline = await(pipelineRepo.create("never-run-pipe", Vector(DataSourceId(dsId)), owner)).getOrElse(
        throw new IllegalStateException("never-run fixture: pipeline create failed")
      )
      val pipelineId = PipelineId(pipeline.id)
      var outputId = ""
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "table", "never-run-output", None)) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.Created
        outputId = responseAs[JsObject].fields("id").convertTo[String]
      }

      // HEL-1356: wait on the production completion hook, not a sleep. Fail loudly if the hook
      // never recorded a Future, so a broken hook cannot make this negative check vacuous.
      val backfillDone = backfillFutures.getOrElse(
        OutputId(outputId),
        fail("no backfill Future recorded for the created Output: completion hook not invoked")
      )
      Await.result(backfillDone, BackfillCompletionDeadline)

      Get(s"/outputs/$outputId/rows") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("materialized") shouldBe JsBoolean(false)
        paged.fields("items").convertTo[Vector[JsValue]] shouldBe empty
      }
    }
  }

  // HEL-1027 task 1.1 -- V111's two cast functions, re-verified against THIS environment's own
  // Postgres version (embedded-postgres 14.10.1, NOT design-time's live Postgres 18 probe --
  // design.md D2's citation-correction round explicitly calls out this gap).
  "safe_numeric / safe_timestamptz (V111, HEL-1027 task 1.1)" should {
    "safe_numeric parses every well-formed numeric shape and returns NULL for a malformed one" in {
      import PostgresProfile.api._
      def numeric(v: String): Option[String] = await(db.run(sql"SELECT safe_numeric($v)::text".as[Option[String]].head))
      BigDecimal(numeric("42").get) shouldBe BigDecimal(42)
      BigDecimal(numeric("-3.14").get) shouldBe BigDecimal("-3.14")
      BigDecimal(numeric("1e10").get) shouldBe BigDecimal("1e10")
      numeric("not-a-number") shouldBe None
      numeric("") shouldBe None
    }

    "safe_timestamptz parses every recognized format and returns NULL (never throws) for a malformed OR calendar-invalid shape" in {
      import PostgresProfile.api._
      def ts(v: String): Option[String] = await(db.run(sql"SELECT safe_timestamptz($v)::text".as[Option[String]].head))
      // The six original round-1/round-2 cases -- all parse successfully.
      ts("2024-01-01T10:15") shouldBe defined
      ts("2024-01-01T10:15+01:00") shouldBe defined
      ts("2024-01-01T10:15:30+01:00[Europe/Paris]") shouldBe defined
      ts("01/31/2026").get should startWith("2026-01-31")
      ts("2024-01-01") shouldBe defined
      ts("garbage") shouldBe None
      // The four round-3 calendar-invalid cases -- digit-shaped like a recognized format, but
      // semantically invalid; the regex alone would let these through to the cast, which is
      // exactly why `safe_timestamptz` reverted to `plpgsql`/`EXCEPTION` (D2 round 3).
      ts("2024-02-30") shouldBe None
      ts("2024-13-45") shouldBe None
      ts("9999-99-99") shouldBe None
      ts("13/45/2024") shouldBe None
    }
  }

  "NodeSnapshotRepository.sortCastFor (HEL-1027 task 1.2)" should {
    "maps every DataFieldType to its D2 cast category" in {
      import NodeSnapshotRepository.SortCast._
      NodeSnapshotRepository.sortCastFor(DataFieldType.IntegerType) shouldBe Some(AsNumeric)
      NodeSnapshotRepository.sortCastFor(DataFieldType.FloatType) shouldBe Some(AsNumeric)
      NodeSnapshotRepository.sortCastFor(DataFieldType.TimestampType) shouldBe Some(AsTimestamp)
      NodeSnapshotRepository.sortCastFor(DataFieldType.StringType) shouldBe Some(AsText)
      NodeSnapshotRepository.sortCastFor(DataFieldType.BooleanType) shouldBe Some(AsText)
      NodeSnapshotRepository.sortCastFor(DataFieldType.StringBodyType) shouldBe None
      NodeSnapshotRepository.sortCastFor(DataFieldType.BinaryRefType) shouldBe None
    }
  }

  "NodeSnapshotRepository.listRowsPaged sort/filter (HEL-1027 tasks 2.1/2.2)" should {
    "sorts the WHOLE node's rows (not just one page) and is stable across two offset calls (task 2.1)" in {
      val pipelineId = newSharedPipeline()
      val rows = (1 to 25).map(i => JsObject("amount" -> JsNumber(i)))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, rows, explicitRootId = None))
      val sortSpec = NodeSnapshotRepository.SortSpec("amount", NodeSnapshotRepository.SortDirection.Desc, NodeSnapshotRepository.SortCast.AsNumeric)

      val page0 = await(nodeSnapshotRepo.listRowsPaged(pipelineId.value, None, Page(0, 10), explicitRootId = None, sort = Some(sortSpec)))
      val page1 = await(nodeSnapshotRepo.listRowsPaged(pipelineId.value, None, Page(10, 10), explicitRootId = None, sort = Some(sortSpec)))

      page0.total shouldBe 25
      page0.items.map(_.fields("amount").convertTo[Int]) shouldBe (25 to 16 by -1).toVector
      page1.items.map(_.fields("amount").convertTo[Int]) shouldBe (15 to 6 by -1).toVector
      // Stable pagination -- no row duplicated or dropped across the two offset calls.
      (page0.items ++ page1.items).map(_.fields("amount").convertTo[Int]).toSet shouldBe (6 to 25).toSet
    }

    "a malformed numeric value sorts last rather than 500ing the request (D2)" in {
      val pipelineId = newSharedPipeline()
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("amount" -> JsNumber(5)),
        JsObject("amount" -> JsString("not-a-number")),
        JsObject("amount" -> JsNumber(1))
      ), explicitRootId = None))
      val sortSpec = NodeSnapshotRepository.SortSpec("amount", NodeSnapshotRepository.SortDirection.Asc, NodeSnapshotRepository.SortCast.AsNumeric)

      val result = await(nodeSnapshotRepo.listRowsPaged(pipelineId.value, None, Page(0, 10), explicitRootId = None, sort = Some(sortSpec)))
      result.items.map(_.fields("amount")) shouldBe Vector(JsNumber(1), JsNumber(5), JsString("not-a-number"))
    }

    "total reflects the FILTERED row count, not the raw count, when a filter narrows the set (D5, task 2.2)" in {
      val pipelineId = newSharedPipeline()
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("name" -> JsString("alice")),
        JsObject("name" -> JsString("bob")),
        JsObject("name" -> JsString("alicia"))
      ), explicitRootId = None))
      val filterSpec = NodeSnapshotRepository.FilterSpec(quickTerm = Some("ali"), quickColumns = Vector("name"), columnTerms = Map.empty)

      val result = await(nodeSnapshotRepo.listRowsPaged(pipelineId.value, None, Page(0, 10), explicitRootId = None, filter = Some(filterSpec)))
      result.total shouldBe 2
      result.items.map(_.fields("name")) should contain theSameElementsAs Vector(JsString("alice"), JsString("alicia"))
    }

    "a filter term containing LIKE metacharacters (%, _) matches only the literal characters (D6 escaping)" in {
      val pipelineId = newSharedPipeline()
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("label" -> JsString("50% off")),
        JsObject("label" -> JsString("full price"))
      ), explicitRootId = None))
      val filterSpec = NodeSnapshotRepository.FilterSpec(quickTerm = Some("50%"), quickColumns = Vector("label"), columnTerms = Map.empty)

      val result = await(nodeSnapshotRepo.listRowsPaged(pipelineId.value, None, Page(0, 10), explicitRootId = None, filter = Some(filterSpec)))
      result.total shouldBe 1
      result.items.map(_.fields("label")) shouldBe Vector(JsString("50% off"))
    }
  }

  // HEL-1027 task 2.3 -- the required RED-FIRST security probe (Iron Law: systematic-debugging.md).
  "Hostile column name handling (HEL-1027 D6/task 2.3)" should {
    // Independent of every production code path in this ticket -- exists ONLY to prove the
    // vulnerability CLASS this ticket's design (D6: bound parameters, never string-interpolated
    // SQL) defends against is real on THIS environment's live embedded Postgres, not
    // hypothetical. A naive first draft might build its ORDER BY/WHERE text via raw string
    // concatenation instead of a bind parameter -- this probe reproduces exactly that shape
    // (a `java.sql.Statement.execute` call, the same "simple query protocol" mode the pgjdbc
    // driver uses, which -- unlike a `PreparedStatement` -- executes multiple semicolon-separated
    // statements from one string) and confirms it actually executes an injected `DROP TABLE`.
    "RED: a naive string-interpolated SQL statement executes an injected DROP TABLE (probe, not the shipped code path)" in {
      val probeTable = s"hel1027_probe_${UUID.randomUUID().toString.replace("-", "")}"
      val conn = embeddedPostgres.getPostgresDatabase.getConnection
      try {
        val setup = conn.createStatement()
        setup.execute(s"CREATE TABLE $probeTable (id int)")
        setup.execute(s"INSERT INTO $probeTable VALUES (1)")

        // Mirrors the shape of a naive `s"...'$hostileValue'..."` query builder -- the hostile
        // value closes the string literal early, then appends a second statement.
        val hostileValue = s"x'; DROP TABLE $probeTable; --"
        val naiveSql = s"SELECT '$hostileValue'"
        val naiveStmt = conn.createStatement()
        try naiveStmt.execute(naiveSql) catch { case _: SQLException => () }

        val checkStmt = conn.createStatement()
        val rs = checkStmt.executeQuery(
          s"SELECT EXISTS (SELECT FROM information_schema.tables WHERE table_name = '$probeTable')"
        )
        rs.next()
        // RED: the naive statement executed the injected DROP -- the probe table is gone.
        rs.getBoolean(1) shouldBe false
      } finally conn.close()
    }

    "GREEN: NodeSnapshotRepository binds a hostile column name as a harmless literal, never executes it" in {
      val pipelineId = newSharedPipeline()
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("amount" -> JsNumber(1))), explicitRootId = None))
      val hostileColumn = "'; DROP TABLE node_snapshots; --"
      val sortSpec = NodeSnapshotRepository.SortSpec(hostileColumn, NodeSnapshotRepository.SortDirection.Asc, NodeSnapshotRepository.SortCast.AsText)

      // No exception -- the hostile string is just a JSON key that doesn't exist on any row, so
      // every row's sort key is NULL and the rows come back in their tiebreaker (row_index) order.
      val result = await(nodeSnapshotRepo.listRowsPaged(pipelineId.value, None, Page(0, 10), explicitRootId = None, sort = Some(sortSpec)))
      result.total shouldBe 1

      // `node_snapshots` itself -- the real table a naive implementation could have dropped --
      // is untouched: a later, unrelated read against it still works.
      val stillThere = await(nodeSnapshotRepo.listRows(pipelineId.value, None, explicitRootId = None))
      stillThere should have size 1
    }

    "GREEN: a hostile sort column name is rejected as 400 at the route, before it ever reaches SQL (D3)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "hostile-sort-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("amount" -> JsNumber(1))), explicitRootId = None))
      val hostile = java.net.URLEncoder.encode("'; DROP TABLE node_snapshots; --", "UTF-8")

      Get(s"/outputs/${output.id.value}/rows?sort=$hostile:asc") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      val stillThere = await(nodeSnapshotRepo.listRows(pipelineId.value, None, explicitRootId = None))
      stillThere should have size 1
    }
  }
}
