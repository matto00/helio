package com.helio.infrastructure.persistence.pipelines

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.domain._
import com.helio.domain.model._
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt
import scala.io.Source

trait V94OutputsMigrationFixture extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>


  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var superDb: JdbcBackend.Database      = _
  protected var appDb: JdbcBackend.Database        = _
  protected var privilegedDb: JdbcBackend.Database = _

  // ── Real ids, resolved by hand against the shared dev DB (2026-08-30) via
  //    `psql -d helio -U matt`, not invented. Each is annotated with the
  //    query used to find it so a future reader can re-derive it against a
  //    fresher dump. ──────────────────────────────────────────────────────

  // `select id, owner_id from users where id not in (...) limit 1` (any real
  // user distinct from the two below) -- used only as the RLS grantee.
  protected val granteeId = "1ac099f7-4465-4a6d-acff-f52cf753dc3b"

  // A real user distinct from every other named id above -- used purely as
  // an "unrelated tenant" for the cross-tenant RLS denial assertions (`select
  // id from users where id not in (...) limit 1`).
  protected val unrelatedUserId = "23925216-407a-47d7-8b62-848de81ec221"

  // A real pipeline whose `output_data_type_id` has real bound panels
  // (`select p.id, p.output_data_type_id, p.owner_id from pipelines p where
  // exists (select 1 from panels pnl where pnl.type_id = p.output_data_type_id
  // and pnl.type in (...)) limit 1`).
  protected val alertPipelineId       = "0bc3b4af-403d-4147-92e3-66c23afb89fc"
  protected val alertPipelineTypeId   = "b1730647-ab3e-40a6-8793-d87d8196ed79"
  protected val alertPipelineOwnerId  = "d5710fad-da06-4d64-848d-433f3fb9e96e"

  // A real "orphan pipeline-output type" (task 2.9(d)'s actual meaning: a
  // pipeline DOES still claim this type as its `output_data_type_id`, but no
  // panel is bound to it) -- `select dt.id, p.id, p.owner_id from data_types
  // dt join pipelines p on p.output_data_type_id = dt.id where not exists
  // (select 1 from panels pnl where pnl.type_id = dt.id and (visual-kind or
  // data-bound text/markdown))`. Distinct from a data_type with NO owning
  // pipeline at all (that shape only feeds the stranded-panel-deletion path
  // and `orphan_data_types_no_pipeline_skipped`, never an orphan Output --
  // confirmed empirically this cycle after an initial wrong pick).
  protected val orphanTypeId       = "e01eb9c6-ad56-48fc-8ac4-f9b09c62e496"
  protected val orphanPipelineId   = "531e0c3c-9bb7-4720-82d9-3682d9f38382" // documents which pipeline claims orphanTypeId
  protected val orphanOwnerId      = "9532cfcf-9882-45ba-8247-23706bc00113"

  // A real pipeline with many (20) steps -- used both for the RLS smoke test
  // (an arbitrary pipeline node is sufficient there) and the step-order-
  // preservation test (`select pipeline_id, count(*) from pipeline_steps
  // group by pipeline_id having count(*) >= 3 order by count(*) desc limit 3`).
  protected val manyStepsPipelineId = "6ba5075b-2291-4508-881b-a517b1f300cf"
  protected def pipelineOwner(pipelineId: String): AuthenticatedUser =
    AuthenticatedUser(UserId(await(superDb.run(sql"SELECT owner_id::text FROM pipelines WHERE id = $pipelineId".as[String].head))))

  // A real data-bound `markdown` panel whose `type_id` DOES resolve to a real
  // pipeline -- the exact shape evaluation-2.md found silently stripped of
  // its binding (`select pnl.id, pnl.type_id, (select p.id from pipelines p
  // where p.output_data_type_id = pnl.type_id) from panels pnl where
  // pnl.type = 'markdown' and pnl.type_id is not null`).
  protected val markdownBoundPanelId = "2664cda2-43d6-46b8-9113-7e5ad7fa9e35"

  // A real chart panel whose fieldMapping carries slots outside chart's valid
  // set (`xAxis`/`yAxis`/`series`/`annotation`) -- `category` and `value` are
  // not chart slots (`select id, field_mapping from panels where type =
  // 'chart' and (field_mapping::jsonb ? 'category' or field_mapping::jsonb ?
  // 'value')`).
  protected val invalidSlotChartPanelId = "0da8ed3a-2d6e-41f6-8aa5-c9a242b9fee4"

  // A real source with exactly ONE companion type bound to it (so the
  // 2.9(a) fold-into-inferred_schema assertion doesn't need to merge
  // multiple companion types' fields) -- `select dt.source_id, count(*) from
  // data_types dt where dt.source_id is not null and not exists (pipeline)
  // group by dt.source_id having count(*) = 1 limit 1`.
  protected val singleCompanionSourceId = "18dc0d3b-ad44-48cd-bc1d-f066726fc0f1"

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    // ── Migrate only up to V93 (pre-V94) ────────────────────────────────────
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .target(MigrationVersion.fromVersion("93"))
      .load()
      .migrate()

    superDb = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(5))

    // Several earlier migrations (V10/V32/V41) seed a fixed-id baseline
    // system user (`00000000-...-0001`) into a fresh V93 schema -- the same
    // row also exists, real, in the dump (it IS the real dev DB's system
    // user). Truncate every table the dump is about to fully repopulate so
    // the dump becomes the sole source of truth for them, rather than
    // colliding with a migration-seeded duplicate PK.
    await(superDb.run(sqlu"""
      TRUNCATE TABLE users, data_sources, data_types, pipelines, pipeline_steps, panels,
        dashboards, metrics, binary_refs, data_type_rows, patch_set_applications
        RESTART IDENTITY CASCADE
    """))

    // ── Load the REAL pg_dump fixture verbatim via a raw JDBC connection.
    //    `--disable-triggers` in the dump wraps each table's INSERT block in
    //    ALTER TABLE ... DISABLE/ENABLE TRIGGER ALL, which also suspends FK
    //    enforcement (Postgres implements FKs via system triggers) -- so
    //    table load order within the dump doesn't need to be a topological
    //    sort. Executed as one big multi-statement batch via the pgjdbc
    //    simple-query protocol (no PL/pgSQL function bodies in this dump, so
    //    a bare `;`-split is safe for the driver to execute in one call). ──
    val dumpSql = {
      val src = Source.fromResource("db/fixtures/hel904-real-dump.sql")
      try src.mkString finally src.close()
    }
    val rawConn = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      val stmt = rawConn.createStatement()
      try stmt.execute(dumpSql) finally stmt.close()
    } finally rawConn.close()

    // ── Seed ON TOP of the dump (never a substitute for it): the dev DB
    //    carries zero `alert_rules` rows, so task 2.9(f) has nothing real to
    //    exercise without this. ──────────────────────────────────────────
    await(superDb.run(DBIO.seq(
      sqlu"""INSERT INTO alert_rules (id, owner_id, target_data_type_id, metric, condition, name, severity)
             VALUES ('hel904-rule-real-bound', $alertPipelineOwnerId::uuid, $alertPipelineTypeId, 'value', '{}', 'real-bound', 'info')""",
      sqlu"""INSERT INTO alert_rules (id, owner_id, target_data_type_id, metric, condition, name, severity)
             VALUES ('hel904-rule-real-orphan', $orphanOwnerId::uuid, $orphanTypeId, 'value', '{}', 'real-orphan', 'info')"""
    )))

    // ── Capture pre-migration state needed by post-migration assertions --
    //    several source tables (data_types, data_type_rows, metrics,
    //    pipelines.output_data_type_id, panels' old columns) are DROPPED by
    //    this same migration file, so anything compared against them must be
    //    captured into Scala values now, before V94 runs. ─────────────────

    val panelsBefore: Vector[PanelBefore] = await(superDb.run(
      sql"""SELECT id, type, type_id, aggregation, metric_id, field_mapping FROM panels"""
        .as[(String, String, Option[String], Option[String], Option[String], Option[String])]
    )).map { case (id, t, tid, agg, mid, fm) => PanelBefore(id, t, tid, agg, mid, fm) }

    val totalPanelsBefore = panelsBefore.size

    val pipelineByOutputTypeId: Map[String, String] = await(superDb.run(
      sql"SELECT output_data_type_id, id FROM pipelines".as[(String, String)]
    )).toMap
    val pipelineOutputTypeIds: Set[String] = pipelineByOutputTypeId.keySet

    val visualKinds = Set("metric", "chart", "table", "collection", "timeline")
    def isBoundCandidate(p: PanelBefore): Boolean =
      visualKinds.contains(p.typ) || ((p.typ == "text" || p.typ == "markdown") && p.typeId.isDefined)
    val strandedCandidates: Vector[PanelBefore] =
      panelsBefore.filter(p => isBoundCandidate(p) && (p.typeId.isEmpty || !pipelineOutputTypeIds.contains(p.typeId.get)))
    val expectedStrandedCount = strandedCandidates.size

    // Per-pipeline "trunk-last step" as of the ORIGINAL (pre-V94) linear
    // `position` ordering -- mirrors `hel904_original_trunk_last` exactly,
    // since every pre-migration pipeline is a pure position-ordered chain.
    val stepsBefore: Vector[(String, String, Int)] = await(superDb.run(
      sql"SELECT id, pipeline_id, position FROM pipeline_steps".as[(String, String, Int)]
    ))
    val trunkLastByPipeline: Map[String, Option[String]] =
      stepsBefore.groupBy(_._2).map { case (pid, steps) => pid -> Some(steps.maxBy(_._3)._1) }

    val dataTypeRowsBefore: Vector[(String, Int, String)] = await(superDb.run(
      sql"SELECT data_type_id, row_index, data::text FROM data_type_rows".as[(String, Int, String)]
    ))

    val metricsBefore: Map[String, (String, String, Option[String])] = await(superDb.run(
      sql"SELECT id, measure_field, aggregation, format::text FROM metrics".as[(String, String, String, Option[String])]
    )).map { case (id, mf, agg, fmt) => id -> (mf, agg, fmt) }.toMap

    val companionFieldsBefore: String = await(superDb.run(
      sql"""SELECT fields::text FROM data_types WHERE source_id = $singleCompanionSourceId
            AND NOT EXISTS (SELECT 1 FROM pipelines p WHERE p.output_data_type_id = data_types.id)"""
        .as[String].head
    ))

    // Migration-correctness CR 5: captured so the compute-step migration
    // (section 12, `computed_fields` -> `compute` pipeline steps) has real
    // pre-migration data to assert against -- this path previously had zero
    // direct test coverage.
    val computedFieldsBefore: Vector[(String, String, String)] = await(superDb.run(
      sql"""SELECT dt.id, p.id, dt.computed_fields::text
            FROM data_types dt
            JOIN pipelines p ON p.output_data_type_id = dt.id
            WHERE dt.computed_fields <> '[]'"""
        .as[(String, String, String)]
    ))

    // ── Now migrate (applies V94) ───────────────────────────────────────────
    // HEL-1347: pinned to 118 -- this spec tests V94, and V119 deletes the dump's NULL-owner data sources.
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .target(MigrationVersion.fromVersion("118"))
      .load()
      .migrate()

    // Stash captured pre-migration data on the class for use inside `it`
    // blocks (ScalaTest instantiates the spec once; `beforeAll` runs before
    // any test body).
    this.panelsBeforeCapture = panelsBefore
    this.totalPanelsBeforeCapture = totalPanelsBefore
    this.expectedStrandedCountCapture = expectedStrandedCount
    this.trunkLastByPipelineCapture = trunkLastByPipeline
    this.dataTypeRowsBeforeCapture = dataTypeRowsBefore
    this.metricsBeforeCapture = metricsBefore
    this.companionFieldsBeforeCapture = companionFieldsBefore
    this.pipelineOutputTypeIdsCapture = pipelineOutputTypeIds
    this.pipelineByOutputTypeIdCapture = pipelineByOutputTypeId
    this.stepsBeforeCapture = stepsBefore
    this.computedFieldsBeforeCapture = computedFieldsBefore

    // ── Non-superuser role for the RLS smoke test (task 2.13) -- a
    //    superuser connection would make the assertions vacuous. ───────────
    val superConn = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      val stmt = superConn.createStatement()
      stmt.execute("CREATE ROLE helio_app_test_v94 NOSUPERUSER NOCREATEDB NOCREATEROLE NOLOGIN")
      stmt.execute("GRANT helio_app_test_v94 TO postgres")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_app_test_v94")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_app_test_v94")
      // Migrated to V118 only (V150 does not exist yet), so grant without the V150 probe.
      RlsTestRoleGrants.grantFunctionExecute(superConn, "helio_app_test_v94")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_privileged")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public TO helio_privileged")
      stmt.execute("GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO helio_privileged")
      stmt.close()
    } finally {
      superConn.close()
    }

    val appCfg = new HikariConfig()
    appCfg.setDataSource(embeddedPostgres.getPostgresDatabase)
    appCfg.setMaximumPoolSize(5)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test_v94")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(5))

    val privCfg = new HikariConfig()
    privCfg.setDataSource(embeddedPostgres.getPostgresDatabase)
    privCfg.setMaximumPoolSize(5)
    privCfg.setConnectionInitSql("SET ROLE helio_privileged")
    privilegedDb = JdbcBackend.Database.forDataSource(new HikariDataSource(privCfg), Some(5))
  }

  // Populated by `beforeAll`; read-only from every `it` block.
  protected var panelsBeforeCapture: Vector[_] = _
  protected var totalPanelsBeforeCapture: Int = _
  protected var expectedStrandedCountCapture: Int = _
  protected var trunkLastByPipelineCapture: Map[String, Option[String]] = _
  protected var dataTypeRowsBeforeCapture: Vector[(String, Int, String)] = _
  protected var metricsBeforeCapture: Map[String, (String, String, Option[String])] = _
  protected var companionFieldsBeforeCapture: String = _
  protected var pipelineOutputTypeIdsCapture: Set[String] = _
  protected var pipelineByOutputTypeIdCapture: Map[String, String] = _
  protected var stepsBeforeCapture: Vector[(String, String, Int)] = _
  protected var computedFieldsBeforeCapture: Vector[(String, String, String)] = _

  case class PanelBefore(
    id: String, typ: String, typeId: Option[String], aggregation: Option[String],
    metricId: Option[String], fieldMapping: Option[String]
  )
  protected def panelsBefore: Vector[PanelBefore] = panelsBeforeCapture.asInstanceOf[Vector[PanelBefore]]

  override def afterAll(): Unit = {
    appDb.close(); privilegedDb.close(); superDb.close(); embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 60.seconds)
}
