package com.helio.infrastructure.persistence

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** The post-migration assertions of `FlywayNonSuperuserMigrationSpec`'s test, in the original order. */
private[persistence] object FlywayNonSuperuserAssertions extends FlywayNonSuperuserSupport {

  /** HEL-913 task 3.2/3.6a: holds the LOAD-BEARING pipeline-count-before vs pipeline_roots-after comparison (see the spec's scaladoc). */
  def assertOutputsAndRoots(migratedDb: JdbcBackend.Database, pipelineCountBeforeV98: Int): Unit = {
    // Sanity: the migration actually ran to completion and really populated `outputs`/
    // `node_snapshots` from the seeded data (not a vacuous no-row-touched pass).
    val outputsCount = await(migratedDb.run(sql"SELECT count(*) FROM outputs".as[Int].head))
    val snapshotsCount = await(migratedDb.run(sql"SELECT count(*) FROM node_snapshots".as[Int].head))
    withClue("outputs should be non-empty after V94's panel-backfill DML actually ran: ") { outputsCount should be > 0 }
    withClue("node_snapshots should be non-empty after V94's data_type_rows backfill actually ran: ") {
      snapshotsCount should be > 0
    }

    // HEL-913 task 3.2/3.6a: V98's root backfill actually ran (not a silent zero-row
    // success -- see V98's own header for why an unbracketed `pipelines` read looks exactly
    // like this but with zero rows). pipelines-before (captured above, pre-V94) must equal
    // pipeline_roots-after, non-zero -- 73 from the real dump.
    val rootCount = await(migratedDb.run(sql"SELECT count(*) FROM pipeline_roots".as[Int].head))
    withClue(s"pipeline_roots count ($rootCount) should equal the pre-migration pipeline count ($pipelineCountBeforeV98) and be non-zero: ") {
      rootCount shouldBe pipelineCountBeforeV98
      rootCount should be > 0
    }
    val parentlessStepsWithoutRoot = await(
      migratedDb.run(sql"SELECT count(*) FROM pipeline_steps WHERE parent_step_id IS NULL AND root_id IS NULL".as[Int].head)
    )
    withClue("every parentless pipeline_steps row should carry a non-null root_id after V98: ") {
      parentlessStepsWithoutRoot shouldBe 0
    }
  }

  def assertForceRlsOnEveryTable(migratedDb: JdbcBackend.Database): Unit = {
    // HEL-943: prove the fix's `NO FORCE` / `FORCE` bracket (V94 sections 0/22, plus the
    // deferred-FORCE treatment of `outputs`/`node_snapshots` created in sections 2/3)
    // actually leaves EVERY affected table with FORCE ROW LEVEL SECURITY on at the end --
    // the pre-existing 8 restored, and the 2 new tables getting it for the first time.
    // Migrating as `helio_migration_test` itself (not the `postgres` superuser) is what
    // makes this check meaningful: only a non-superuser reconnecting to these tables would
    // ever observe a bracket left open.
    val forceRlsTables = Seq(
      "pipelines",
      "data_sources",
      "pipeline_steps",
      "panels",
      "binary_refs",
      "alert_rules",
      "alert_events",
      "patch_set_applications",
      "outputs",
      "node_snapshots",
      // HEL-913: pipeline_roots is created (not pre-existing) by V98, mirroring the
      // outputs/node_snapshots treatment above -- FORCE is applied for the first time in
      // V98's own final section, after its backfill has already run as this same
      // non-superuser role.
      "pipeline_roots",
      // HEL-1074: dataset_rows is created (not pre-existing) by V106, same "created and
      // FORCEd by this same migration" shape as outputs/node_snapshots/pipeline_roots above.
      "dataset_rows",
      // HEL-1271: output_snapshot_history is created and FORCEd by V115 as this same
      // non-superuser role; its existence here also proves the migration applied.
      "output_snapshot_history",
      // HEL-1276: node_payload_history is created and FORCEd by V116 as this same
      // non-superuser role (which also ALTERs V115's table to add payload_id).
      "node_payload_history"
    )
    for (tableName <- forceRlsTables) {
      val forced = await(
        migratedDb.run(
          sql"""SELECT relforcerowsecurity FROM pg_class WHERE relname = $tableName AND relkind = 'r'"""
            .as[Boolean]
            .head
        )
      )
      withClue(s"Table '$tableName' should have FORCE ROW LEVEL SECURITY set after V94: ") {
        forced shouldBe true
      }
    }
  }

  def assertLegacySecondaryInputsMigrated(migratedDb: JdbcBackend.Database, embeddedPostgres: EmbeddedPostgres, pre: FlywayPreMigrationState): Unit = {
    import pre._
    // HEL-911 task 2.5/2.6: after-counts for all three legacy field names MUST be zero --
    // "a skipped row is a hard read-time failure, not a graceful degradation" (design.md).
    // This is what actually distinguishes "V97 was on the classpath" from "V97's own UPDATE
    // statements ran, under RLS, as the non-superuser role" -- the round-1 blind spot this
    // whole spec exists to close, applied to this migration specifically.
    val otherLegacyCountAfter = await(migratedDb.run(sql"SELECT count(*) FROM pipeline_steps WHERE jsonb_exists(config::jsonb, 'otherDataSourceId')".as[Int].head))
    val rightLegacyCountAfter = await(migratedDb.run(sql"SELECT count(*) FROM pipeline_steps WHERE jsonb_exists(config::jsonb, 'rightDataSourceId')".as[Int].head))
    val refLegacyCountAfter   = await(migratedDb.run(sql"SELECT count(*) FROM pipeline_steps WHERE jsonb_exists(config::jsonb, 'referenceDataSourceId')".as[Int].head))
    withClue(s"union rows still carrying legacy otherDataSourceId after V97 (before=$otherLegacyCountBefore): ") { otherLegacyCountAfter shouldBe 0 }
    withClue(s"join rows still carrying legacy rightDataSourceId after V97 (before=$rightLegacyCountBefore): ") { rightLegacyCountAfter shouldBe 0 }
    withClue(s"lookup rows still carrying legacy referenceDataSourceId after V97 (before=$refLegacyCountBefore, includes the two empty-id drafts): ") {
      refLegacyCountAfter shouldBe 0
    }

    // HEL-911 task 2.1a: the two known empty-id lookup drafts (hel904-real-dump.sql
    // :10163/:10230) are preserved as a legal Source("") draft, never dropped or errored --
    // both rows must still exist, post-migration, with secondaryInput.dataSourceId == "".
    for (id <- Seq("7a16cc84-826c-45a9-87cf-611f31119c37", "33f0591c-6e2e-4793-a5cb-d5866bb6704d")) {
      val cfg = await(migratedDb.run(sql"SELECT config FROM pipeline_steps WHERE id = $id".as[String].head))
      // Parsed as JSON rather than a literal substring match -- the `- '...' || jsonb_build_object`
      // rewrite in V97 produces valid but not byte-for-byte-predictable jsonb text (key order,
      // internal spacing), which is fine: only NON-matching rows have a byte-identical
      // obligation (task 2.3). What matters here is the DECODED shape.
      val parsed = cfg.parseJson.asJsObject
      withClue(s"empty-id lookup draft '$id' should decode to a Source(\"\") secondaryInput after V97, got: $cfg") {
        parsed.fields.get("secondaryInput") shouldBe Some(
          JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(""))
        )
      }
    }

    // HEL-911 task 2.4/2.6: re-running V97's UPDATE statements is a no-op (idempotence) --
    // after the migration chain, zero rows match any legacy field, so a manual re-run of the
    // exact same statements affects zero rows.
    val idempotentConn = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      val idemStmt = idempotentConn.createStatement()
      try {
        val opsAndFields = Seq("union" -> "otherDataSourceId", "join" -> "rightDataSourceId", "lookup" -> "referenceDataSourceId")
        for ((op, field) <- opsAndFields) {
          val updated = idemStmt.executeUpdate(
            s"""UPDATE pipeline_steps
               |SET config = ((config::jsonb - '$field') || jsonb_build_object('secondaryInput', jsonb_build_object('kind','source','dataSourceId', COALESCE(config::jsonb ->> '$field', ''))))::text
               |WHERE op = '$op' AND config::jsonb ? '$field'""".stripMargin
          )
          withClue(s"Re-running V97's $op UPDATE should be a no-op (idempotent): ") { updated shouldBe 0 }
        }
      } finally idemStmt.close()
    } finally idempotentConn.close()

    // HEL-911 task 2.3: byte-identical passthrough -- a config V97's WHERE clause never
    // matched must come back EXACTLY as it went in (no ::jsonb key-reorder/whitespace drift).
    val untouchedConfigAfter = await(
      migratedDb.run(sql"SELECT config FROM pipeline_steps WHERE id = 'bf7d6301-c5d1-48ea-8d42-0f83cc07c75a'".as[String].head)
    )
    withClue("A config V97 never touches must be byte-identical before/after: ") {
      untouchedConfigAfter shouldBe untouchedConfigBefore
    }
  }

  def assertDatasetBackfill(migratedDb: JdbcBackend.Database): Unit = {
    // HEL-1074 task 4.1: V106's `dataset_rows` backfill actually ran, under this same
    // non-superuser/non-BYPASSRLS `helio_migration_test` role, against the fixture's real
    // `static` sources (`MyManualSource`, `acl-smoke-static`) -- not a silent zero-row
    // success. `source_type` is rewritten `static` -> `dataset`, `config` is cleared, and
    // `dataset_schema` is backfilled from the DECLARED columns (not `inferred_schema`).
    val migratedSourceCount = await(migratedDb.run(sql"SELECT count(*) FROM data_sources WHERE source_type = 'dataset'".as[Int].head))
    val staleStaticCount    = await(migratedDb.run(sql"SELECT count(*) FROM data_sources WHERE source_type = 'static'".as[Int].head))
    val datasetRowCount     = await(migratedDb.run(sql"SELECT count(*) FROM dataset_rows".as[Int].head))
    withClue("data_sources should have rows migrated to 'dataset' after V106: ") { migratedSourceCount should be > 0 }
    withClue("no data_sources row should still carry the legacy 'static' value after V106: ") { staleStaticCount shouldBe 0 }
    withClue("dataset_rows should be non-empty after V106's backfill actually ran: ") { datasetRowCount should be > 0 }

    val myManualSchema = await(
      migratedDb.run(sql"SELECT dataset_schema::text FROM data_sources WHERE id = '18dc0d3b-ad44-48cd-bc1d-f066726fc0f1'".as[String].head)
    )
    withClue("dataset_schema should carry MyManualSource's DECLARED types (test3: float), not inferred_schema's runtime-derived ones: ") {
      myManualSchema.parseJson shouldBe
        """[{"name":"test1","type":"string"},{"name":"test2","type":"integer"},{"name":"test3","type":"float"},{"name":"test4","type":"boolean"}]""".parseJson
    }

    val myManualRows = await(
      migratedDb.run(
        sql"SELECT data::text FROM dataset_rows WHERE data_source_id = '18dc0d3b-ad44-48cd-bc1d-f066726fc0f1' ORDER BY seq".as[String]
      )
    )
    withClue("dataset_rows should carry MyManualSource's rows verbatim, positionally, in original order: ") {
      myManualRows.map(_.parseJson) shouldBe Vector(
        """["a", 1, 1.2, true]""".parseJson,
        """["b", 2, 2.3, false]""".parseJson,
        """["c", 3, 3, true]""".parseJson
      )
    }

    val myManualConfig = await(
      migratedDb.run(sql"SELECT config::text FROM data_sources WHERE id = '18dc0d3b-ad44-48cd-bc1d-f066726fc0f1'".as[String].head)
    )
    withClue("config should be cleared for a migrated dataset-kind source: ") { myManualConfig.parseJson shouldBe JsObject.empty }
  }

  def assertLatestChain(migratedDb: JdbcBackend.Database, migrationUrl: String): Unit = {
    // HEL-1347: the rest of the chain (V119) as the same non-superuser role. The dump has exactly two
    // NULL-owner sources, no FK orphans, and nothing references them, so V119 must delete exactly those two
    // (and their dataset_rows) and leave every owned source and its rows alone.
    val nullOwnerIds = await(migratedDb.run(sql"SELECT id FROM data_sources WHERE owner_id IS NULL ORDER BY id".as[String]))
    withClue("fixture sanity -- the dump's two known NULL-owner sources (MyManualSource and one more): ") {
      nullOwnerIds.size shouldBe 2
      nullOwnerIds should contain("18dc0d3b-ad44-48cd-bc1d-f066726fc0f1")
    }
    val ownedSourcesBefore = await(migratedDb.run(sql"SELECT count(*) FROM data_sources WHERE owner_id IS NOT NULL".as[Int].head))
    val ownedRowsBefore =
      await(migratedDb.run(sql"SELECT count(*) FROM dataset_rows r JOIN data_sources s ON s.id = r.data_source_id WHERE s.owner_id IS NOT NULL".as[Int].head))
    val nullOwnerRowsBefore =
      await(migratedDb.run(sql"SELECT count(*) FROM dataset_rows r JOIN data_sources s ON s.id = r.data_source_id WHERE s.owner_id IS NULL".as[Int].head))
    withClue("fixture sanity -- MyManualSource carries dataset_rows that V119 must cascade away: ") { nullOwnerRowsBefore should be > 0 }

    noException should be thrownBy {
      Flyway.configure().dataSource(migrationUrl, "helio_migration_test", "test").locations("classpath:db/migration").load().migrate()
    }

    await(migratedDb.run(sql"SELECT count(*) FROM data_sources WHERE id IN (#${nullOwnerIds.map("'" + _ + "'").mkString(",")})".as[Int].head)) shouldBe 0
    await(migratedDb.run(sql"SELECT count(*) FROM data_sources".as[Int].head)) shouldBe ownedSourcesBefore
    await(migratedDb.run(sql"SELECT count(*) FROM dataset_rows".as[Int].head)) shouldBe ownedRowsBefore
    await(migratedDb.run(
      sql"SELECT count(*) FROM pg_class WHERE relname IN ('data_sources', 'image_uploads', 'pipeline_roots', 'pipeline_steps', 'panels') AND relforcerowsecurity".as[Int].head
    )) shouldBe 5
    // HEL-2276: V178 creates node_snapshot_versions as this same role: forced, and writable by the privileged role that
    // every write of saved rows runs as.
    await(migratedDb.run(
      sql"SELECT relforcerowsecurity FROM pg_class WHERE relname = 'node_snapshot_versions' AND relkind = 'r'".as[Boolean].head
    )) shouldBe true
    await(migratedDb.run(
      sql"""SELECT count(*) FROM information_schema.role_table_grants
            WHERE table_name = 'node_snapshot_versions' AND grantee = 'helio_privileged'
              AND privilege_type IN ('SELECT', 'INSERT', 'UPDATE', 'DELETE')""".as[Int].head
    )) shouldBe 4
    // HEL-1522: V131 (after the V118 target the list above is checked at) creates and FORCEs
    // patch_set_applied_proposals as this same non-superuser role.
    withClue("Table 'patch_set_applied_proposals' should have FORCE ROW LEVEL SECURITY after the full chain: ") {
      await(migratedDb.run(
        sql"SELECT relforcerowsecurity FROM pg_class WHERE relname = 'patch_set_applied_proposals' AND relkind = 'r'".as[Boolean].head
      )) shouldBe true
    }
  }
}
