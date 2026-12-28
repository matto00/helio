package com.helio.infrastructure.persistence

import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion

import javax.sql.DataSource
import scala.io.Source

/** Sections 1-3 of `FlywayNonSuperuserMigrationSpec`'s test: the non-superuser role, the V93 migration, the real-dump seed. */
private[persistence] object FlywayNonSuperuserSetup extends FlywayNonSuperuserSupport {

  // Same two real ids `V94OutputsMigrationFixture` uses to seed the alert-rules gap in the dump
  // (`select p.id, p.output_data_type_id, p.owner_id from pipelines p where exists (select 1
  // from panels pnl where pnl.type_id = p.output_data_type_id and pnl.type in (...)) limit 1`).
  private val alertPipelineTypeId  = "b1730647-ab3e-40a6-8793-d87d8196ed79"
  private val alertPipelineOwnerId = "d5710fad-da06-4d64-848d-433f3fb9e96e"

  def createMigrationRole(superDs: DataSource): Unit = {
    // ── Non-superuser migration role, shaped exactly like production's DB_USER (`helio`):
    // LOGIN, NOSUPERUSER, NOBYPASSRLS, and OWNER of the `public` schema so every `CREATE
    // TABLE` it issues makes it the table owner -- exactly what makes FORCE ROW LEVEL
    // SECURITY apply to Flyway's own connection in production. `helio_privileged` is
    // pre-seeded (as a real superuser would provision it once, out-of-band) and ADMIN-OPTION
    // granted, so V34's `CREATE ROLE ... BYPASSRLS` (which only a BYPASSRLS-carrying role may
    // ever issue -- verified empirically against a local Postgres) is a no-op under this role,
    // exactly as it is in production, and V34's trailing `GRANT helio_privileged TO
    // current_user` succeeds. ──────────────────────────────────────────────────────────────
    val superConn = superDs.getConnection
    try {
      val stmt = superConn.createStatement()
      stmt.execute("CREATE ROLE helio_migration_test LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'test'")
      stmt.execute("ALTER SCHEMA public OWNER TO helio_migration_test")
      stmt.execute("GRANT CREATE, USAGE ON SCHEMA public TO helio_migration_test")
      stmt.execute("CREATE ROLE helio_privileged BYPASSRLS NOLOGIN")
      stmt.execute("GRANT helio_privileged TO helio_migration_test WITH ADMIN OPTION")
      stmt.close()
    } finally superConn.close()
  }

  def migrateToV93(migrationUrl: String): Unit = {
    // ── Migrate ONLY to V93 (pre-outputs-model) as the non-superuser role -- every table
    // V94 will touch is already owned by `helio_migration_test`, matching production, where
    // the same DB_USER has run every migration since V1. ──────────────────────────────────
    Flyway
      .configure()
      .dataSource(migrationUrl, "helio_migration_test", "test")
      .locations("classpath:db/migration")
      .target(MigrationVersion.fromVersion("93"))
      .load()
      .migrate()
  }

  def seedRealDump(superDs: DataSource): Unit = {
    // ── Seed realistic pre-V94 data: the real (scrubbed) pg_dump from the shared dev DB,
    // loaded verbatim via a raw superuser connection (a superuser bypasses RLS/ownership
    // checks unconditionally, so the LOAD itself -- as opposed to the migration under test --
    // does not need to run as `helio_migration_test`). This is what round 1 of this gate
    // omitted: without it, V94's backfill DO blocks loop zero times and never reach the
    // INSERTs that actually trip RLS. Mirrors `V94OutputsMigrationFixture`'s exact fixture-load
    // recipe (truncate the dump's target tables first, since V1-V93's own seed migrations
    // already populated a fixed-id baseline user). ────────────────────────────────────────
    val rawConn = superDs.getConnection
    try {
      val truncStmt = rawConn.createStatement()
      try
        truncStmt.execute(
          """TRUNCATE TABLE users, data_sources, data_types, pipelines, pipeline_steps, panels,
            |dashboards, metrics, binary_refs, data_type_rows, patch_set_applications
            |RESTART IDENTITY CASCADE""".stripMargin
        )
      finally truncStmt.close()

      val dumpSql = {
        val src = Source.fromResource("db/fixtures/hel904-real-dump.sql")
        try src.mkString
        finally src.close()
      }
      val dumpStmt = rawConn.createStatement()
      try dumpStmt.execute(dumpSql)
      finally dumpStmt.close()

      // The dump's own header resets `search_path` to '' (newer pg_dump's search-path-
      // injection hardening -- `SELECT pg_catalog.set_config('search_path', '', false)`,
      // which is why every statement inside the dump is schema-qualified as
      // `public.<table>`). That `SET` is session-scoped, not local to the dump's own
      // statements, so without restoring it here every UNQUALIFIED reference on this SAME
      // connection for the rest of its life fails with a spurious "relation ... does not
      // exist" -- caught empirically while wiring up the seed inserts below.
      val resetSearchPathStmt = rawConn.createStatement()
      try resetSearchPathStmt.execute("SET search_path TO public")
      finally resetSearchPathStmt.close()

      // Supplement exactly what `V94OutputsMigrationFixture` documents as absent from the dump:
      // the dev DB carries zero `alert_rules` rows, so task 2.9(f)'s `UPDATE alert_rules` /
      // `UPDATE alert_events` backfill (the other DML this migration performs against a
      // FORCE-RLS table) has nothing real to exercise otherwise. One rule + one matching
      // event, bound to a real pipeline/type pair the dump already contains.
      val seedStmt = rawConn.createStatement()
      try {
        seedStmt.execute(
          s"""INSERT INTO alert_rules (id, owner_id, target_data_type_id, metric, condition, name, severity)
             |VALUES ('hel943-gate-rule', '$alertPipelineOwnerId'::uuid, '$alertPipelineTypeId', 'value', '{}', 'hel943-gate-rule', 'info')""".stripMargin
        )
        seedStmt.execute(
          s"""INSERT INTO alert_events (id, alert_rule_id, owner_id, target_data_type_id, value, severity, state, first_fired_at, last_evaluated_at)
             |VALUES ('hel943-gate-event', 'hel943-gate-rule', '$alertPipelineOwnerId'::uuid, '$alertPipelineTypeId', '{}', 'info', 'firing', now(), now())""".stripMargin
        )
        // HEL-911 task 2.6/2.7: the dump carries six legacy `secondaryInput` rows across
        // `union`/`lookup` (enumerated in design.md's change record, and asserted against
        // directly below via the two known empty-id lookup drafts) but ZERO `join` rows --
        // `rightDataSourceId` never appears in `hel904-real-dump.sql`.
        // Seeded here (attached to the same pipeline an existing `union` row already uses,
        // `96c98ec8-...`, so the FK is real dump data, not invented) so ALL THREE legacy field
        // names are exercised by this non-superuser gate, per design.md's "all three field
        // names, not one" requirement -- not merely the two the dump happens to carry.
        seedStmt.execute(
          """INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, created_at, updated_at, enabled)
            |VALUES ('hel911-gate-join-legacy', '96c98ec8-bb6c-44d2-bc04-69891091b5a6', 50, 'join',
            |        '{"rightDataSourceId":"5d78ec26-b623-419a-bb9e-a71f821d7063","joinKey":"id","joinType":"inner"}',
            |        now(), now(), true)""".stripMargin
        )
      } finally seedStmt.close()
    } finally rawConn.close()
  }
}
