package com.helio.infrastructure.persistence

import com.helio.testkit.HelioRouteTest

import com.helio.services.sources.DataSourceService
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.postgresql.util.PSQLException
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.Connection
import java.util.UUID

/** HEL-974 design.md D4/D5/D9/D10 -- the permanent non-superuser gate proving the zero-root
 *  guard (V99 + V100) is RLS-independent, plus the D9 divergence gates for the companion
 *  privileged pre-check in `DataSourceService.delete`.
 *
 *  Deliberately NOT an extension of `FlywayNonSuperuserMigrationSpec` (design D4): that spec's
 *  own header warns against reordering/"simplifying away" its load-bearing comparison, and this
 *  spec's delete-and-expect-raise sequences would have to run inside its transaction-less body.
 *  This spec skips `FlywayNonSuperuserMigrationSpec`'s expensive 10k-line dump load -- it needs
 *  only the schema, not realistic data.
 *
 *  Role shape copied verbatim from `FlywayNonSuperuserMigrationSpec`: `helio_migration_test`
 *  (`LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS`, owner of `public`), with
 *  `helio_privileged` pre-seeded and granted `WITH ADMIN OPTION` -- the shape that makes FORCE
 *  ROW LEVEL SECURITY apply to the migrating connection at all, exactly like production's
 *  `DB_USER`.
 *
 *  Design D10: the D9 gates below run over TWO GENUINELY DISTINCT pools -- an app connection as
 *  `helio_migration_test` and a SEPARATE `helio_privileged` connection (`connectionInitSql = "SET
 *  ROLE helio_privileged"`, mirroring `Database.initPrivileged`'s own mechanism) -- NOT
 *  `DataSourceRoutesSpec`'s `new DbContext(db, db)` shape, which shares one BYPASSRLS superuser
 *  connection across both "pools" and would make every gate below pass vacuously.
 */
class V100ZeroRootGuardNonSuperuserSpec extends AnyWordSpec with Matchers with HelioRouteTest with V100ZeroRootGuardSupport {

  private def scalarInt(conn: Connection, sql: String): Int = {
    val s = conn.createStatement()
    try {
      val rs = s.executeQuery(sql)
      rs.next(); rs.getInt(1)
    } finally s.close()
  }

  /** Seed one user + one sole-root pipeline (owned by `ownerId`), via a privileged connection so
   *  the insert itself is never gated by RLS regardless of GUC state. Returns (pipelineId, dsId). */
  private def seedSoleRootFixture(ownerId: String): (String, String) = {
    val pid  = UUID.randomUUID().toString
    val dsId = UUID.randomUUID().toString
    val conn = freshConn()
    try {
      asPrivileged(conn)
      exec(conn, s"INSERT INTO users (id, email, created_at) VALUES ('$ownerId'::uuid, 'v100-$ownerId@test.local', now()) ON CONFLICT (id) DO NOTHING")
      exec(
        conn,
        s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
           |VALUES ('$dsId', 'v100-ds', 'dataset', '{"columns":[],"rows":[]}', '$ownerId'::uuid, now(), now())""".stripMargin
      )
      exec(conn, s"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ('$pid', 'v100-pipeline', '$ownerId'::uuid, now(), now())")
      exec(conn, s"INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ('${UUID.randomUUID()}', '$pid', '$dsId', 0)")
    } finally conn.close()
    (pid, dsId)
  }

  /** Delete `data_sources` row `dsId`, on a connection either escalated to `helio_privileged`
   *  (GUC never touched -- the D1/D2 defect shape) or on the plain app role with `app.current_user_id`
   *  set to `guc` (D5 step 3's parity check). Returns (raisedMessage, sqlState). */
  private def attemptDelete(dsId: String, privileged: Boolean, guc: Option[String]): (Option[String], Option[String]) = {
    val conn = freshConn()
    try {
      if (privileged) asPrivileged(conn)
      guc.foreach(uid => exec(conn, s"SELECT set_config('app.current_user_id', '$uid', false)"))
      try {
        exec(conn, s"DELETE FROM data_sources WHERE id = '$dsId'")
        (None, None)
      } catch {
        case e: PSQLException => (Option(e.getMessage), Option(e.getSQLState))
      }
    } finally conn.close()
  }

  private val originalFunctionBody =
    """CREATE OR REPLACE FUNCTION hel913_prevent_zero_root_pipelines() RETURNS TRIGGER
      |  LANGUAGE plpgsql
      |  SECURITY DEFINER
      |  SET search_path = pg_catalog, public
      |AS $BODY$
      |DECLARE
      |  orphaned_pipeline_ids TEXT;
      |BEGIN
      |  SELECT string_agg(p.id, ', ') INTO orphaned_pipeline_ids
      |  FROM (SELECT DISTINCT pipeline_id FROM deleted_roots) AS d
      |  JOIN pipelines p ON p.id = d.pipeline_id
      |  WHERE NOT EXISTS (SELECT 1 FROM pipeline_roots pr WHERE pr.pipeline_id = p.id);
      |
      |  IF orphaned_pipeline_ids IS NOT NULL THEN
      |    RAISE EXCEPTION
      |      'HEL-913: this delete would leave pipeline(s) [%] with zero roots (R1 violation) -- remove the pipeline itself instead of its last root, or add another root first',
      |      orphaned_pipeline_ids;
      |  END IF;
      |  RETURN NULL;
      |END;
      |$BODY$;""".stripMargin

  private val fixedFunctionBody =
    """CREATE OR REPLACE FUNCTION hel913_prevent_zero_root_pipelines() RETURNS TRIGGER
      |  LANGUAGE plpgsql
      |  SECURITY DEFINER
      |  SET search_path = pg_catalog, public
      |  SET row_security = off
      |AS $BODY$
      |DECLARE
      |  orphaned_pipeline_ids TEXT;
      |BEGIN
      |  SELECT string_agg(p.id, ', ') INTO orphaned_pipeline_ids
      |  FROM (SELECT DISTINCT pipeline_id FROM deleted_roots) AS d
      |  JOIN pipelines p ON p.id = d.pipeline_id
      |  WHERE NOT EXISTS (SELECT 1 FROM pipeline_roots pr WHERE pr.pipeline_id = p.id);
      |
      |  IF orphaned_pipeline_ids IS NOT NULL THEN
      |    RAISE EXCEPTION
      |      'HEL-913: this delete would leave pipeline(s) [%] with zero roots (R1 violation) -- remove the pipeline itself instead of its last root, or add another root first',
      |      orphaned_pipeline_ids;
      |  END IF;
      |  RETURN NULL;
      |END;
      |$BODY$;""".stripMargin

  /** Mutation control: uses the EmbeddedPostgres `postgres` SUPERUSER connection, which can
   *  `CREATE OR REPLACE`/`ALTER ... OWNER TO` regardless of current ownership -- sidesteps the
   *  transient `GRANT CREATE` bracket V100 itself needs, entirely in-memory, never touching
   *  `V100__zero_root_guard_rls_independent.sql` on disk (design D8: mutation work is
   *  EmbeddedPostgres-only, and per the ticket's non-negotiables, an applied migration file is
   *  NEVER edited). */
  private def mutateFunction(body: String, owner: String): Unit = {
    val superConn = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      val s = superConn.createStatement()
      try {
        s.execute(body)
        s.execute(s"ALTER FUNCTION hel913_prevent_zero_root_pipelines() OWNER TO $owner")
      } finally s.close()
    } finally superConn.close()
  }

  private def restoreV100State(): Unit = mutateFunction(fixedFunctionBody, "helio_privileged")

  // ── Tests ────────────────────────────────────────────────────────────────

  "the V100-fixed hel913_prevent_zero_root_pipelines guard, exercised as a genuine non-superuser role" should {

    "3.2 positive gate: with app.current_user_id UNSET (privileged-pool delete), the guard raises P0001 and rolls back" in {
      val owner       = UUID.randomUUID().toString
      val (pid, dsId) = seedSoleRootFixture(owner)

      val (msg, state) = attemptDelete(dsId, privileged = true, guc = None)

      msg shouldBe defined
      msg.get should include("HEL-913")
      msg.get should include("zero roots")
      state shouldBe Some("P0001")

      // Rollback proof -- a raise alone does not establish this.
      val conn = freshConn()
      try {
        asPrivileged(conn)
        scalarInt(conn, s"SELECT count(*) FROM pipelines WHERE id = '$pid'") shouldBe 1
        scalarInt(conn, s"SELECT count(*) FROM pipeline_roots WHERE pipeline_id = '$pid'") shouldBe 1
        scalarInt(conn, s"SELECT count(*) FROM data_sources WHERE id = '$dsId'") shouldBe 1
      } finally conn.close()
    }

    "3.3 parity gate: the identical delete WITH the GUC set to the owner raises identically (HEL-987's mapping is unaffected)" in {
      val owner       = UUID.randomUUID().toString
      val (_, dsId)   = seedSoleRootFixture(owner)

      val (msg, state) = attemptDelete(dsId, privileged = false, guc = Some(owner))

      msg shouldBe defined
      msg.get should include("HEL-913")
      state shouldBe Some("P0001")
    }

    "3.4 negative gate, GUC UNSET: deleting one of two roots succeeds, the other root survives" in {
      val owner = UUID.randomUUID().toString
      val pid   = UUID.randomUUID().toString
      val ds1   = UUID.randomUUID().toString
      val ds2   = UUID.randomUUID().toString
      val conn  = freshConn()
      try {
        asPrivileged(conn)
        exec(conn, s"INSERT INTO users (id, email, created_at) VALUES ('$owner'::uuid, 'v100-$owner@test.local', now()) ON CONFLICT (id) DO NOTHING")
        for ((ds, idx) <- Seq(ds1, ds2).zipWithIndex)
          exec(
            conn,
            s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               |VALUES ('$ds', 'v100-ds-$idx', 'dataset', '{"columns":[],"rows":[]}', '$owner'::uuid, now(), now())""".stripMargin
          )
        exec(conn, s"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ('$pid', 'v100-pipeline', '$owner'::uuid, now(), now())")
        exec(conn, s"INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ('${UUID.randomUUID()}', '$pid', '$ds1', 0)")
        exec(conn, s"INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ('${UUID.randomUUID()}', '$pid', '$ds2', 1)")
      } finally conn.close()

      val (msg, _) = attemptDelete(ds1, privileged = true, guc = None)
      msg shouldBe None

      val checkConn = freshConn()
      try {
        asPrivileged(checkConn)
        scalarInt(checkConn, s"SELECT count(*) FROM pipelines WHERE id = '$pid'") shouldBe 1
        scalarInt(checkConn, s"SELECT count(*) FROM pipeline_roots WHERE pipeline_id = '$pid'") shouldBe 1
      } finally checkConn.close()
    }

    "3.5 negative gate, GUC UNSET: deleting the whole pipeline succeeds and raises nothing" in {
      val owner       = UUID.randomUUID().toString
      val (pid, _)    = seedSoleRootFixture(owner)

      val conn = freshConn()
      try {
        asPrivileged(conn)
        noException should be thrownBy exec(conn, s"DELETE FROM pipelines WHERE id = '$pid'")
        scalarInt(conn, s"SELECT count(*) FROM pipelines WHERE id = '$pid'") shouldBe 0
        scalarInt(conn, s"SELECT count(*) FROM pipeline_roots WHERE pipeline_id = '$pid'") shouldBe 0
      } finally conn.close()
    }

    "3.6 guard-liveness: the trigger function is owned by helio_privileged" in {
      val conn = freshConn()
      try {
        val s = conn.createStatement()
        try {
          val rs = s.executeQuery(
            "SELECT r.rolname FROM pg_proc p JOIN pg_roles r ON r.oid = p.proowner WHERE p.proname = 'hel913_prevent_zero_root_pipelines'"
          )
          rs.next()
          rs.getString(1) shouldBe "helio_privileged"
        } finally s.close()
      } finally conn.close()
    }

    "3.7 MUTATION STATE A (revert OWNER TO + remove SET row_security=off): the guard goes SILENTLY red" in {
      val owner       = UUID.randomUUID().toString
      val (pid, dsId) = seedSoleRootFixture(owner)

      mutateFunction(originalFunctionBody, "helio_migration_test")
      try {
        val (msg, state) = attemptDelete(dsId, privileged = true, guc = None)

        // Right-reason red: SILENT non-firing, not an error of any kind.
        msg shouldBe None
        state shouldBe None

        val conn = freshConn()
        try {
          asPrivileged(conn)
          withClue("STATE A right-reason red -- silent orphan, pipelines=1: ") {
            scalarInt(conn, s"SELECT count(*) FROM pipelines WHERE id = '$pid'") shouldBe 1
          }
          withClue("STATE A right-reason red -- silent orphan, pipeline_roots=0: ") {
            scalarInt(conn, s"SELECT count(*) FROM pipeline_roots WHERE pipeline_id = '$pid'") shouldBe 0
          }
        } finally conn.close()
      } finally restoreV100State()
    }

    "3.7a MUTATION STATE B (revert OWNER TO, KEEP SET row_security=off): the tripwire goes LOUDLY red with 42501" in {
      val owner       = UUID.randomUUID().toString
      val (_, dsId)   = seedSoleRootFixture(owner)

      mutateFunction(fixedFunctionBody, "helio_migration_test")
      try {
        val (msg, state) = attemptDelete(dsId, privileged = true, guc = None)

        // Right-reason red: LOUD, 42501, NOT the "permission denied on pipelines/pipeline_roots"
        // wrong-reason of 3.7 and NOT a silent non-raise (that would mean the tripwire is dead).
        msg shouldBe defined
        msg.get should include("row-level security policy")
        state shouldBe Some("42501")
      } finally restoreV100State()
    }

    "post-mutation sanity: the guard is back in its correct V100 state (owner + tripwire) after both mutation tests" in {
      val owner       = UUID.randomUUID().toString
      val (_, dsId)   = seedSoleRootFixture(owner)

      val (msg, state) = attemptDelete(dsId, privileged = true, guc = None)
      msg shouldBe defined
      msg.get should include("HEL-913")
      state shouldBe Some("P0001")

      val conn = freshConn()
      try {
        val s = conn.createStatement()
        try {
          val rs = s.executeQuery(
            "SELECT r.rolname FROM pg_proc p JOIN pg_roles r ON r.oid = p.proowner WHERE p.proname = 'hel913_prevent_zero_root_pipelines'"
          )
          rs.next()
          rs.getString(1) shouldBe "helio_privileged"
        } finally s.close()
      } finally conn.close()
    }
  }
}
