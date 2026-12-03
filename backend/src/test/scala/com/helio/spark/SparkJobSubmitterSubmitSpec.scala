package com.helio.spark

import com.helio.domain._
import com.helio.domain.model._
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.concurrent.Eventually.{eventually, interval, timeout}
import org.scalatest.time.{Millis, Span}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** `SparkJobSubmitter.submit` against an embedded Postgres (split out of SparkJobSubmitterSpec). Each case builds and
 *  stops its own submitter, so this class keeps no shared Spark session or lifecycle hook. */
class SparkJobSubmitterSubmitSpec extends AnyWordSpec with Matchers with SparkStaticDatasetSupport {

  "submit" when {

    var embeddedPostgres: EmbeddedPostgres              = null
    var db: JdbcBackend.Database                        = null
    var pipelineRepoForSubmit: PipelineRepository       = null
    var pipelineRunRepoForSubmit: PipelineRunRepository = null
    var dsRepoForSubmit: DataSourceRepository           = null

    def startDb(): Unit = {
      embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
      Flyway.configure()
        .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
        .locations("classpath:db/migration")
        .load()
        .migrate()
      db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
      val ctx                  = new DbContext(db, db)
      dsRepoForSubmit          = new DataSourceRepository(ctx)
      pipelineRepoForSubmit    = new PipelineRepository(ctx, dsRepoForSubmit)
      pipelineRunRepoForSubmit = new PipelineRunRepository(ctx)
    }

    def stopDb(): Unit = { db.close(); embeddedPostgres.close() }

    def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

    // HEL-1325: wait for the background Spark job's persisted terminal state instead of a fixed sleep.
    // `SparkJobSubmitter` issues the `pipelines` and `pipeline_runs` terminal writes un-awaited, so
    // commit order is not guaranteed: poll BOTH (run row terminal AND lastRunStatus defined). The poll
    // checks "defined", never the expected value, so a wrong value still fails the test's own assertion.
    def awaitRunPersisted(pid: String): Unit = {
      val owner = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))
      eventually(timeout(Span(30000, Millis)), interval(Span(50, Millis))) {
        val runTerminal = await(pipelineRunRepoForSubmit.listByPipeline(PipelineId(pid), owner))
          .exists(r => r.status == RunStatus.Succeeded || r.status == RunStatus.Failed)
        val lastRunSet  = await(pipelineRepoForSubmit.findByIdInternal(PipelineId(pid))).flatMap(_.lastRunStatus).isDefined
        (runTerminal && lastRunSet) shouldBe true
      }
    }

    def seedPipeline(dsId: String): String = {
      import PostgresProfile.api._
      val ownerId = "00000000-0000-0000-0000-000000000001"
      val dtId    = UUID.randomUUID().toString
      val pid     = UUID.randomUUID().toString
      // HEL-1074: row content lives in `dataset_rows`/`dataset_schema`, not `config`
      // (unused/cleared for "dataset"-kind sources post-migration) -- seeded via the shared
      // helper so `SparkJobSubmitter.loadDataFrame`'s `readDatasetRows` call has real data to
      // read for the `submit` (real-DB, not mock-repo) tests below.
      val payload = JsObject("columns" -> JsArray(JsObject("name" -> JsString("x"), "type" -> JsString("string"))), "rows" -> JsArray(JsArray(JsString("a"))))
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO data_sources
                 (id, name, source_type, config, owner_id, created_at, updated_at)
                 VALUES ($dsId, 'ds', 'dataset', '{}', $ownerId::uuid, now(), now())""",
        DatasetRowsTestSupport.seedActions(dsId, payload),
        sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at) VALUES ($pid, 'pipe', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
      )))
      pid
    }

    def makePipeline(pid: String, dsId: String): Pipeline =
      Pipeline(
        id                 = PipelineId(pid),
        name               = "pipe",
        lastRunStatus      = None,
        lastRunAt          = None,
        createdAt          = Instant.now(),
        updatedAt          = Instant.now(),
        ownerId            = UserId("00000000-0000-0000-0000-000000000001")
      )

    "the Spark job succeeds" should {
      "call updateLastRun with 'succeeded' and persist a succeeded run record" in {
        startDb()
        try {
          val dsId = UUID.randomUUID().toString
          val pid  = seedPipeline(dsId)
          val submitterWithRepo = new SparkJobSubmitter("local[*]", dsRepoForSubmit, pipelineRepoForSubmit, pipelineRunRepoForSubmit)
          val ds  = staticDs(Seq("x" -> "string"), Seq(Seq(JsString("a"))), Some(dsId))
          val pip = makePipeline(pid, dsId)
          val cache = new PipelineRunCache()
          await(submitterWithRepo.submit(pip, ds, Seq.empty, cache))
          awaitRunPersisted(pid)
          val found = await(pipelineRepoForSubmit.findByIdInternal(PipelineId(pid)))
          found.get.lastRunStatus shouldBe Some(RunStatus.Succeeded)
          val runs = await(pipelineRunRepoForSubmit.listByPipeline(PipelineId(pid), AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))))
          runs should have size 1
          runs.head.status   shouldBe RunStatus.Succeeded
          runs.head.rowCount shouldBe Some(1)
          runs.head.errorLog shouldBe None
          submitterWithRepo.spark.stop()
        } finally stopDb()
      }
    }

    "the Spark job fails" should {
      // HEL-311: the persisted errorLog and the cache's `error` field (which
      // `RunStatusResponse.error` surfaces via `GET /pipelines/:id/runs/:runId`)
      // must be a generic, curated message — never the raw Spark analysis
      // exception text (e.g. column/table names, query plan detail).
      "call updateLastRun with 'failed' and persist a generic errorLog (no raw exception text)" in {
        startDb()
        try {
          val dsId = UUID.randomUUID().toString
          val pid  = seedPipeline(dsId)
          val submitterWithRepo = new SparkJobSubmitter("local[*]", dsRepoForSubmit, pipelineRepoForSubmit, pipelineRunRepoForSubmit)
          // A filter step that references a nonexistent column will fail at Spark analysis.
          val ds  = staticDs(Seq("x" -> "string"), Seq(Seq(JsString("a"))), Some(dsId))
          val badStep = FilterStep(
            id         = PipelineStepId("s1"),
            pipelineId = PipelineId(pid),
            position   = 0,
            config     = FilterConfig("AND", Vector(FilterCondition("nonexistent_column", ">", Some("0")))),
            createdAt  = Instant.now(),
            updatedAt  = Instant.now()
          )
          val pip   = makePipeline(pid, dsId)
          val cache = new PipelineRunCache()
          await(submitterWithRepo.submit(pip, ds, Seq(badStep), cache))
          awaitRunPersisted(pid)
          val found = await(pipelineRepoForSubmit.findByIdInternal(PipelineId(pid)))
          found.get.lastRunStatus shouldBe Some(RunStatus.Failed)
          // Verify run record was persisted with a generic error — the raw
          // Spark exception (which would include "nonexistent_column") must
          // not appear in the persisted errorLog.
          val runs = await(pipelineRunRepoForSubmit.listByPipeline(PipelineId(pid), AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))))
          runs should have size 1
          runs.head.status   shouldBe RunStatus.Failed
          runs.head.errorLog shouldBe Some("Pipeline execution failed")
          runs.head.errorLog.get should not include "nonexistent_column"
          runs.head.rowCount shouldBe None
          // Verify the run cache — the surface `RunStatusResponse.error`
          // (GET /pipelines/:id/runs/:runId) reads from — is equally generic.
          val cached = cache.get(runs.head.id)
          cached shouldBe defined
          cached.get.error shouldBe Some("Pipeline execution failed")
          cached.get.error.get should not include "nonexistent_column"
          submitterWithRepo.spark.stop()
        } finally stopDb()
      }
    }
  }
}
