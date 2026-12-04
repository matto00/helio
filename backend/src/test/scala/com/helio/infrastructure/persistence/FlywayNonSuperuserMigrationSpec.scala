package com.helio.infrastructure.persistence

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend

/** HEL-943 regression gate: proves the ENTIRE Flyway migration chain applies cleanly, against
 *  REALISTIC pre-migration data, when run as the same kind of role the production deploy
 *  actually uses to run it.
 *
 *  HEL-913 task 3.2a -- why the pipeline-count comparison below is LOAD-BEARING, not
 *  belt-and-braces: `V98PipelineRootsGuardSpec`'s mutation test (removing V98's `pipelines`
 *  bracket and running the mutated script as a genuine non-superuser role) proved that V98's
 *  own in-migration `RAISE EXCEPTION` guard is BLIND to a missing bracket on a fail-SILENT
 *  table (`pipelines`, `outputs`, `node_snapshots`, `binary_refs` -- `helio_can_access_pipeline`
 *  fails closed-to-false, not to an error, on an unset context). The guard's own `SELECT ...
 *  FROM pipelines` shares the IDENTICAL RLS state as the backfill it is meant to police, so if
 *  the bracket is missing, the guard's count computes over zero VISIBLE rows and never raises --
 *  the migration reports SUCCESS having silently dropped real data. This is NOT the
 *  `pipeline_steps` case: that table's policy fails LOUD (raises 42704) before the guard ever
 *  runs, so a missing bracket there is already caught elsewhere. For the fail-silent set, THIS
 *  spec's pipeline-count-before (captured over `superDbPreV94`, a plain superuser connection
 *  that bypasses RLS entirely and is therefore immune to whatever RLS state the migration under
 *  test leaves `pipelines` in) versus `pipeline_roots`-count-after comparison is the ONLY check
 *  in this codebase that cannot go vacuous the same way the in-migration guard can. Do not
 *  remove, reorder after, or "simplify away" this comparison as redundant with V98's own guard
 *  in any future refactor (Stage 2/3 of this ticket included) -- it is not redundant; it is the
 *  actual backstop.
 *
 *  Round 1 (empty-database) blind spot
 *  ------------------------------------
 *  Every other RLS spec in this package (`RlsPolicyGuardSpec`, `RlsOwnerTablesSpec`,
 *  `RlsSharingAwareTablesSpec`, `PublicPathRlsSmokeSpec`, ...) runs `Flyway.migrate()` as the
 *  `postgres` EmbeddedPostgres superuser, then only uses a second, non-superuser role
 *  (`helio_app_test`) to exercise READS/WRITES against an already-migrated schema. That can never
 *  catch a migration STATEMENT itself failing under RLS -- a superuser always bypasses RLS
 *  unconditionally, so `Flyway.migrate()` under `postgres` evaluates zero policies, exactly like
 *  CI's `helio` Postgres-image initdb superuser and exactly like the local-superuser replay that
 *  passed cleanly against a real prod dump the night before the v0.7.9 deploy failed.
 *
 *  This spec's FIRST version fixed that half of the gap (migrating as a genuine non-superuser,
 *  non-BYPASSRLS role) but ran the chain against an EMPTY database. V94's data-migration DO
 *  blocks all loop over query results -- zero pre-existing `pipelines`/`panels`/`data_types` rows
 *  means zero loop iterations, so the `INSERT INTO outputs` / `INSERT INTO node_snapshots`
 *  statements that actually trip RLS were never reached. That gate went green on the v0.7.10
 *  regression (`ERROR: new row violates row-level security policy for table "outputs"`,
 *  Cloud Run revision helio-backend-00068-hb5) despite exercising the DDL and skipping all the
 *  DML that matters. A guard never observed failing against the bug it claims to catch is not
 *  evidence -- exercising the DDL path is not the same as exercising the DML path.
 *
 *  Round 2 fix: seed with `db/fixtures/hel904-real-dump.sql`, a real (scrubbed) `pg_dump` of the
 *  shared dev DB used by `V94OutputsMigrationSpec` -- reused here rather than hand-built, per the
 *  archived HEL-904 evaluation notes: hand-built fixtures, no matter how many rows are added after
 *  each review round, only ever cover the exact instance a reviewer already named, never the class
 *  of defect nobody thought to check for yet (that is literally how this gate's own round-1 gap
 *  went unnoticed). On top of the dump this spec supplements exactly what `V94OutputsMigrationSpec`
 *  already documented as absent from the dump: `alert_rules` (the dev DB carries zero rows) and,
 *  new here, a matching `alert_events` row (task 2.9(f) touches both tables).
 *
 *  What's actually new relative to `V94OutputsMigrationSpec`: that spec proves the DATA migration
 *  is *correct* (right rows land in the right places) but migrates as the `postgres` superuser
 *  throughout, so it cannot see an RLS-context failure either. This spec proves the migration
 *  *applies at all* under real RLS enforcement -- V1 through the newest migration, including the
 *  fixture load itself, run as a role with the same non-superuser, non-BYPASSRLS, table-owner
 *  shape as production's `helio`. The two specs are complementary, not redundant.
 *
 *  The single test body is cut at its section comments into helper methods (same statements, same order):
 *  `FlywayNonSuperuserSetup` (role, V93, dump seed), `FlywayNonSuperuserCapture` (the pre-migration
 *  counts) and `FlywayNonSuperuserAssertions`; the pipeline-count comparison described above is
 *  `FlywayNonSuperuserAssertions.assertOutputsAndRoots`, and it still runs first after the migration.
 */
class FlywayNonSuperuserMigrationSpec extends AnyWordSpec with Matchers {

  "the full Flyway migration chain, run as a non-superuser role that owns its own schema (mirrors prod DB_USER), against realistic pre-V94 data" should {

    "apply cleanly with real RLS policies enforced on Flyway's own connection" in {
      val embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
      try {
        val superDs = embeddedPostgres.getPostgresDatabase

        FlywayNonSuperuserSetup.createMigrationRole(superDs)

        val migrationUrl = embeddedPostgres.getJdbcUrl("helio_migration_test", "postgres")

        FlywayNonSuperuserSetup.migrateToV93(migrationUrl)

        FlywayNonSuperuserSetup.seedRealDump(superDs)

        val pre = FlywayNonSuperuserCapture.capture(superDs)

        // ── Migrate to latest (applies V94) as the SAME non-superuser role. This is the
        // load-bearing step: with realistic data now in place, every DO block's loop actually
        // executes, reaching the INSERT/UPDATE/DELETE statements against FORCE-RLS tables that
        // round 1 of this gate never reached. ─────────────────────────────────────────────────
        // HEL-1347: pinned to V118 first -- V119 deletes the dump's two NULL-owner sources, which the V106
        // assertions below read by id. The chain is then taken to latest at the end of this test.
        noException should be thrownBy {
          Flyway
            .configure()
            .dataSource(migrationUrl, "helio_migration_test", "test")
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("118"))
            .load()
            .migrate()
        }

        val migratedDb = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(2))
        try {
          FlywayNonSuperuserAssertions.assertOutputsAndRoots(migratedDb, pre.pipelineCountBeforeV98)
          FlywayNonSuperuserAssertions.assertForceRlsOnEveryTable(migratedDb)
          FlywayNonSuperuserAssertions.assertLegacySecondaryInputsMigrated(migratedDb, embeddedPostgres, pre)
          FlywayNonSuperuserAssertions.assertDatasetBackfill(migratedDb)
          FlywayNonSuperuserAssertions.assertLatestChain(migratedDb, migrationUrl)
        } finally migratedDb.close()
      } finally embeddedPostgres.close()
    }
  }
}
