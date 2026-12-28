package com.helio.domain.engine

import com.helio.domain.model.{AssertionSink, RestApiConfig, TruncationSink}
import com.helio.domain.model.{RestSource, SqlSource, UserId}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.steps._
import com.helio.domain.model.{DataSource, DataSourceId, Pipeline, PipelineExecutionContext, PipelineId, PipelineStep, PipelineStepId, SqlSourceConfig, DatasetSource}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.SqlTestTls
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.BeforeAndAfterAll
import spray.json._

import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** loadRows over REST and SQL sources, step-failure wrapping and truncation reporting; owns the EmbeddedPostgres lifecycle (split out of InProcessPipelineEngineSpec). */
class InProcessPipelineEngineConnectorsSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with InProcessPipelineEngineSpecSupport {

  // ScalatestRouteTest provides the classic `system`; RestApiConnectorDriver needs
  // a typed ActorSystem[_] (HEL-758) to construct, mirroring
  // PipelineApplyProposalSpecBase's own `system.toTyped` pattern.
  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  // HEL-758 (design.md D7 pattern, copied from PipelineApplyProposalSpecBase):
  // a stub RestApiConnectorDriver keyed on `config.url` so the same connector
  // instance exercises both a successful and a failing REST fetch.
  private val RestSuccessUrl = "https://rest-engine.test/ok"
  private val RestFailureUrl = "https://rest-engine.test/fail"
  private val stubConnector = new RestApiConnectorDriver(Some { config =>
    if (config.connectorId == RestFailureUrl) Future.successful(Left("connector: endpoint unreachable"))
    else
      Future.successful(Right(JsArray(
        JsObject("name" -> JsString("alice"), "score" -> JsNumber(1)),
        JsObject("name" -> JsString("bob"),   "score" -> JsNumber(2))
      )))
  })
  private val restEngine = new InProcessPipelineEngine(fileSystem, stubConnector)

  // HEL-758: real embedded Postgres for SqlSource loadRows coverage — mirrors
  // SqlConnectorSpec's own `liveConfig` pattern.
  private var embeddedPostgres: EmbeddedPostgres = _
  override def beforeAll(): Unit =
    embeddedPostgres = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
  override def afterAll(): Unit = {
    embeddedPostgres.close()
    super.afterAll()
  }
  private def liveSqlConfig(query: String = "SELECT 1 AS one"): SqlSourceConfig =
    SqlTestTls.insecure(SqlSourceConfig(
      dialect  = "postgresql",
      host     = "localhost",
      port     = embeddedPostgres.getPort,
      database = "postgres",
      user     = "postgres",
      password = "postgres",
      query    = query
    ))

  "InProcessPipelineEngine" should {

    // HEL-758: rest_api/sql loadRows — the engine now dispatches both kinds
    // through their existing connector's fetch(config, maxRows) SPI method
    // (design.md D1), converting each connector-fetched JsValue row into an
    // engine Row via PipelineRowJson.jsRowToRow.

    "loadRows: RestSource fetches via the connector and converts rows with jsRowToRow" in {
      val ds = RestSource(
        id        = DataSourceId("ds-rest-1"),
        name      = "rest-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = RestApiConfig(connectorId = RestSuccessUrl)
      )
      val rows = Await.result(restEngine.loadRows(ds, null), 5.seconds)
      rows should have size 2
      rows.head("name")  shouldBe "alice"
      rows.head("score") shouldBe 1.0
      rows(1)("name")    shouldBe "bob"
    }

    "loadRows: RestSource with a connector fetch failure fails with the connector's own message" in {
      val ds = RestSource(
        id        = DataSourceId("ds-rest-fail"),
        name      = "rest-src-fail",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = RestApiConfig(connectorId = RestFailureUrl)
      )
      val ex = intercept[IllegalArgumentException](
        Await.result(restEngine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage should include ("connector: endpoint unreachable")
    }

    // HEL-599 design.md D1/D5: nested REST rows carry dotted columns (not raw JSON text), and a
    // broken rootSelector fails the run loudly instead of yielding an empty row set.

    "loadRows: RestSource with a nested JSON response materialises dotted columns via jsRowToRow" in {
      val nestedConnector = new RestApiConnectorDriver(Some { _ =>
        Future.successful(Right(JsArray(
          JsObject(
            "player_id" -> JsString("8800"),
            "stats"     -> JsObject("pts_ppr" -> JsNumber(33.7))
          )
        )))
      })
      val nestedEngine = new InProcessPipelineEngine(fileSystem, nestedConnector)
      val ds = RestSource(
        id        = DataSourceId("ds-rest-nested"),
        name      = "rest-src-nested",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = RestApiConfig(connectorId = "https://rest-engine.test/nested")
      )
      val rows = Await.result(nestedEngine.loadRows(ds, null), 5.seconds)
      rows should have size 1
      rows.head("stats.pts_ppr") shouldBe 33.7
      rows.head.keySet should not contain "stats"
    }

    "loadRows: RestSource with a broken rootSelector fails the run rather than yielding zero rows" in {
      val brokenSelectorConnector = new RestApiConnectorDriver(Some { _ =>
        Future.successful(Right(JsObject("data" -> JsArray(JsObject("id" -> JsNumber(1))))))
      })
      val brokenEngine = new InProcessPipelineEngine(fileSystem, brokenSelectorConnector)
      val ds = RestSource(
        id        = DataSourceId("ds-rest-badselector"),
        name      = "rest-src-badselector",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = RestApiConfig(connectorId = "https://rest-engine.test/badselector", rootSelector = Some("nope"))
      )
      val ex = intercept[IllegalArgumentException](
        Await.result(brokenEngine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage should include("nope")
    }

    "loadRows: RestSource with no connector configured (null) fails fast with a diagnostic error, not an NPE" in {
      val ds = RestSource(
        id        = DataSourceId("ds-rest-noconn"),
        name      = "rest-src-noconn",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = RestApiConfig(connectorId = RestSuccessUrl)
      )
      // `engine` (module-level val, above) was constructed with no connector
      // (defaults to null) — this must NOT throw a raw NullPointerException.
      val ex = intercept[IllegalArgumentException](
        Await.result(engine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage should include ("rest-src-noconn")
      ex.getMessage should include ("no RestApiConnectorDriver")
    }

    "loadRows: SqlSource fetches via SqlConnectorDriver and converts rows with jsRowToRow" in {
      val ds = SqlSource(
        id        = DataSourceId("ds-sql-1"),
        name      = "sql-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = liveSqlConfig(query = "SELECT 1 AS one")
      )
      val rows = Await.result(engine.loadRows(ds, null), 5.seconds)
      rows should have size 1
      rows.head("one") shouldBe 1.0
    }

    "loadRows: SqlSource with an unreachable database fails with the connector's own message" in {
      val ds = SqlSource(
        id        = DataSourceId("ds-sql-fail"),
        name      = "sql-src-fail",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = liveSqlConfig().copy(port = 1)
      )
      val ex = intercept[IllegalArgumentException](
        Await.result(engine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage should include ("SQL execution failed")
    }

    // ── HEL-509 (419-B): executeWithStepCounts' assertionSink threading ───────

    "assert: an assert step records its AssertionResults into a caller-supplied AssertionSink" in {
      val sink = new AssertionSink
      val cfg  = """{"rules":[{"kind":"notNull","field":"name","params":{},"severity":"error"}]}"""
      val step = makeStep("assert", cfg)
      Await.result(engine.executeWithStepCounts(sampleRows, Seq(step), null, sink), 5.seconds)
      sink.results should have size 1
      sink.results.head.passed shouldBe true
    }

    "assert: existing callers with no assertionSink argument are unaffected (fresh, discarded sink)" in {
      val cfg  = """{"rules":[{"kind":"rowCountMin","params":{"count":100},"severity":"error"}]}"""
      val step = makeStep("assert", cfg)
      // No assertionSink argument — default applies. The assert step still
      // evaluates (and would fail, 3 < 100) but there's no way to observe
      // the result; the important assertion is that execution completes
      // normally and row output is unaffected.
      val result = run(sampleRows, step)
      result shouldBe sampleRows
    }

    "assert: execute()'s delegation (.map(_._1)) is unaffected by the new optional parameter" in {
      val cfg  = """{"rules":[{"kind":"notNull","field":"name","params":{},"severity":"error"}]}"""
      val step = makeStep("assert", cfg)
      val result = Await.result(engine.execute(sampleRows, Seq(step), null), 5.seconds)
      result shouldBe sampleRows
    }

    // ── HEL-859: step-failure attribution (design.md Decisions 1-3) ─────────

    "executeWithStepCounts: an IllegalArgumentException failure is wrapped in a StepExecutionException naming the step id, kind, and the original message" in {
      val cfg  = """{"operation":"regexExtract","field":"name","outputColumn":"extracted"}"""
      val step = makeStep("stringops", cfg)
      val thrown = intercept[StepExecutionException] {
        Await.result(engine.executeWithStepCounts(sampleRows, Seq(step), null), 5.seconds)
      }
      thrown.stepId shouldBe "step-id"
      thrown.stepKind shouldBe "stringops"
      thrown.reason should include("regexExtract")
      thrown.reason should include("extractRegex")
      thrown.getMessage shouldBe s"Pipeline execution failed at step step-id (stringops): ${thrown.reason}"
    }

    // HEL-859 (design.md Decision 3, tasks.md 5.2): the allowlist forwards
    // ONLY an `IllegalArgumentException`'s own message; a fake step
    // deliberately failing with a `RuntimeException` (not on the allowlist)
    // is still attributed to its step id/kind, but its `reason` is the fixed,
    // non-descriptive string — never the throwable's own message.
    "executeWithStepCounts: a non-IllegalArgumentException failure names the step but not the throwable's own message" in {
      val now = Instant.now()
      val leakyMessage = "leaky internal detail: connection refused at 10.0.0.1:5432"
      val failingStep = new PipelineStep {
        val id: PipelineStepId = PipelineStepId("leaky-step")
        val pipelineId: PipelineId = PipelineId("pipe-id")
        val position: Int = 0
        val kind: String = "leaky"
        val createdAt: Instant = now
        val updatedAt: Instant = now
        val enabled: Boolean = true
        val parentStepId: Option[PipelineStepId] = None
        // HEL-814: this fake step's kind is not in `PipelineStep.Registry`, so
        // the engine's required-config check finds no companion and skips it,
        // leaving this test exercising exactly what it did before.
        def configValue: Any = ()
        def evaluate(rows: Seq[Map[String, Any]], ctx: PipelineExecutionContext)(implicit
            ec: ExecutionContext
        ): Future[Seq[Map[String, Any]]] =
          Future.failed(new RuntimeException(leakyMessage))
      }
      val thrown = intercept[StepExecutionException] {
        Await.result(engine.executeWithStepCounts(sampleRows, Seq(failingStep), null), 5.seconds)
      }
      thrown.stepId shouldBe "leaky-step"
      thrown.stepKind shouldBe "leaky"
      thrown.reason should not include leakyMessage
      thrown.reason should not include "RuntimeException"
      thrown.getMessage should not include leakyMessage
      thrown.getMessage should not include "RuntimeException"
    }

    "executeWithStepCounts: an already-wrapped StepExecutionException is not double-wrapped" in {
      val original = StepExecutionException.from("inner-step", "stringops", new IllegalArgumentException("bad op"))
      val wrapped  = StepExecutionException.from("outer-step", "outer-kind", original)
      wrapped shouldBe theSameInstanceAs(original)
    }

    // ── HEL-861: truncation reporting (design D1-D9, tasks 7.1-7.6b) ─────────

    "DefaultRowCap: the row cap is exactly 1000 (task 7.5 — catches a future change to the bound)" in {
      SourceReadLimits.DefaultRowCap shouldBe 1000
    }

    "loadRowsWithStats: a REST source with more rows than the cap reports truncated with the true total (task 7.1)" in {
      val totalRows = 3303
      val bigRestConnector = new RestApiConnectorDriver(Some { _ =>
        Future.successful(Right(JsArray(
          (1 to totalRows).map(i => JsObject("id" -> JsNumber(i))).toVector
        )))
      })
      val bigRestEngine = new InProcessPipelineEngine(fileSystem, bigRestConnector)
      val ds = RestSource(
        id        = DataSourceId("ds-rest-big"),
        name      = "rest-src-big",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = RestApiConfig(connectorId = "https://rest-engine.test/big")
      )
      val (rows, stats) = Await.result(bigRestEngine.loadRowsWithStats(ds, null), 5.seconds)
      rows should have size 1000
      stats.truncated shouldBe true
      stats.availableRowCount shouldBe Some(totalRows.toLong)
    }

    "loadRowsWithStats: a REST source with exactly 1000 rows is NOT truncated — no false positives (task 7.2)" in {
      val exactRestConnector = new RestApiConnectorDriver(Some { _ =>
        Future.successful(Right(JsArray(
          (1 to 1000).map(i => JsObject("id" -> JsNumber(i))).toVector
        )))
      })
      val exactRestEngine = new InProcessPipelineEngine(fileSystem, exactRestConnector)
      val ds = RestSource(
        id        = DataSourceId("ds-rest-exact"),
        name      = "rest-src-exact",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = RestApiConfig(connectorId = "https://rest-engine.test/exact")
      )
      val (rows, stats) = Await.result(exactRestEngine.loadRowsWithStats(ds, null), 5.seconds)
      rows should have size 1000
      stats.truncated shouldBe false
      stats.availableRowCount shouldBe Some(1000L)
    }

    "loadRowsWithStats: a SQL source with more rows than the cap proves truncation but reports no total (task 7.3)" in {
      val ds = SqlSource(
        id        = DataSourceId("ds-sql-big"),
        name      = "sql-src-big",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = liveSqlConfig(query = "SELECT * FROM generate_series(1, 1001) AS n")
      )
      val (rows, stats) = Await.result(engine.loadRowsWithStats(ds, null), 5.seconds)
      rows should have size 1000
      stats.truncated shouldBe true
      stats.availableRowCount shouldBe None
    }

    "loadRowsWithStats: an uncapped source kind (static) always reports not truncated (task 7.4)" in {
      val ds = DatasetSource(
        id        = DataSourceId("ds-static-uncapped"),
        name      = "static-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
      )
      val staticConfigJson = buildStaticConfig(Seq("a"), Seq(Map[String, Any]("a" -> 1)))
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def readDatasetRows(dsId: DataSourceId): Future[Option[JsObject]] =
          Future.successful(Some(staticConfigJson))
      }
      val (_, stats) = Await.result(engine.loadRowsWithStats(ds, mockRepo), 5.seconds)
      stats shouldBe SourceReadStats(truncated = false, availableRowCount = None)
    }

    "executeWithStepCounts: a union step reading a truncated secondary source records it into the caller's truncationSink, even when the primary is under the cap (task 7.6b)" in {
      val primaryRows = Seq(Map[String, Any]("a" -> 1, "b" -> 2))
      val bigUnionConnector = new RestApiConnectorDriver(Some { _ =>
        Future.successful(Right(JsArray(
          (1 to 1500).map(i => JsObject("a" -> JsNumber(i), "b" -> JsNumber(i * 2))).toVector
        )))
      })
      val bigUnionEngine = new InProcessPipelineEngine(fileSystem, bigUnionConnector)
      val secondaryDs = RestSource(
        id        = DataSourceId("ds-union-truncated"),
        name      = "union-secondary-truncated",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = RestApiConfig(connectorId = "https://rest-engine.test/union-big")
      )
      val mockRepo = new DataSourceRepository(null)(ec) {
        override def findByIdInternal(dsId: DataSourceId): Future[Option[DataSource]] =
          Future.successful(if (dsId.value == "ds-union-truncated") Some(secondaryDs) else None)
      }
      val step = makeStep("union", """{ "secondaryInput": { "kind": "source", "dataSourceId": "ds-union-truncated" }, "mode": "byPosition" }""")
      val truncationSink = new TruncationSink
      val (result, _) = Await.result(
        bigUnionEngine.executeWithStepCounts(primaryRows, Seq(step), mockRepo, truncationSink = truncationSink),
        5.seconds
      )
      result.size shouldBe (1 + 1000)
      truncationSink.reads should have size 1
      truncationSink.reads.head.dataSourceName shouldBe "union-secondary-truncated"
      truncationSink.reads.head.rowsRead shouldBe 1000L
      truncationSink.reads.head.availableRowCount shouldBe Some(1500L)
    }
  }
}
