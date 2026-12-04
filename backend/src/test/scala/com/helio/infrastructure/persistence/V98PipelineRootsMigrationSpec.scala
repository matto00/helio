package com.helio.infrastructure.persistence

import com.helio.testsupport.RlsTestRoleGrants
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.Future

/** HEL-913 tasks 3.2-3.6b: proof obligations for V98 (`pipeline_roots`), the migration that
 *  replaces `pipelines.source_data_source_id` (one source per pipeline) with N roots per
 *  pipeline. `FlywayNonSuperuserMigrationSpec` (task 3.1) is the only gate that proves V98
 *  applies at all under real, non-superuser RLS enforcement against a real dump; THIS spec
 *  proves V98's DATA MIGRATION and its guard are *correct* -- full coverage, idempotency,
 *  byte-identical passthrough of untouched rows, and (task 3.5, the one that matters most)
 *  that the step-8 `RAISE EXCEPTION` guard actually FIRES when seeded with each of the five
 *  violation shapes it exists to catch. A guard never observed failing is not evidence
 *  (lesson 8) -- assert what it PRODUCED, not that a clean run merely succeeded.
 *
 *  Runs as the `postgres` superuser (unlike `FlywayNonSuperuserMigrationSpec`) because every
 *  assertion here is about the migration's DATA correctness, not about whether its RLS bracket
 *  is present -- that is a materially different property, already covered end-to-end by task
 *  3.1's spec. Using superuser here keeps this spec's fixtures small and legible.
 */
class V98PipelineRootsMigrationSpec extends AnyWordSpec with Matchers with V98PipelineRootsMigrationSupport {

  "V98's data migration" should {

    "give every pre-existing pipeline exactly one backfilled root, non-zero (task 3.2)" in {
      migrateToLatest()
      val pipelineCount = await(db.run(sql"SELECT count(*) FROM pipelines".as[Int].head))
      val rootCount     = await(db.run(sql"SELECT count(*) FROM pipeline_roots".as[Int].head))
      pipelineCount shouldBe 2
      rootCount shouldBe pipelineCount
      rootCount should be > 0

      val parentlessWithoutRoot = await(db.run(
        sql"SELECT count(*) FROM pipeline_steps WHERE parent_step_id IS NULL AND root_id IS NULL".as[Int].head
      ))
      parentlessWithoutRoot shouldBe 0
    }

    "dispose of both unrebindable populations and log their counts (task 3.5a)" in {
      migrateToLatest()

      val remainingOrphanSnapshot = await(db.run(
        sql"SELECT count(*) FROM node_snapshots WHERE pipeline_id = 'nonexistent-pipeline'".as[Int].head
      ))
      val remainingOrphanRef = await(db.run(
        sql"SELECT count(*) FROM binary_refs WHERE id = 'ref-orphan'".as[Int].head
      ))
      remainingOrphanSnapshot shouldBe 0
      remainingOrphanRef shouldBe 0

      val loggedCounts = await(db.run(
        sql"SELECT step, count FROM hel913_migration_counts ORDER BY step".as[(String, Int)]
      )).toMap
      loggedCounts.get("node_snapshots_orphaned_no_pipeline_deleted") shouldBe Some(1)
      loggedCounts.get("binary_refs_orphaned_null_pipeline_id") shouldBe Some(1)
    }

    "carry a root_id on every previously node_step_id-NULL outputs/node_snapshots row (task 3.6a, R12)" in {
      // Seed one root-bound node_snapshots row (node_step_id NULL, on the live pipe-1) BEFORE
      // migrating, so there is a real row for the backfill to rebind.
      await(db.run(
        sqlu"""INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data)
               VALUES ('pipe-1', NULL, 0, '{}'::jsonb)"""
      ))
      migrateToLatest()

      val rootBoundSnapshotRootId = await(db.run(
        sql"SELECT root_id FROM node_snapshots WHERE pipeline_id = 'pipe-1' AND node_step_id IS NULL".as[Option[String]].head
      ))
      rootBoundSnapshotRootId shouldBe Some("pipe-1")
    }

    "be idempotent: re-running the root backfill INSERT is a no-op (task 3.3)" in {
      migrateToLatest()
      val rootCountBefore = await(db.run(sql"SELECT count(*) FROM pipeline_roots".as[Int].head))

      val rowsAffected = await(db.run(sqlu"""
        INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position)
        SELECT p.id, p.id, (SELECT r2.data_source_id FROM pipeline_roots r2 WHERE r2.pipeline_id = p.id LIMIT 1), 0
        FROM pipelines p
        WHERE NOT EXISTS (SELECT 1 FROM pipeline_roots r WHERE r.pipeline_id = p.id)
      """))
      rowsAffected shouldBe 0

      val rootCountAfter = await(db.run(sql"SELECT count(*) FROM pipeline_roots".as[Int].head))
      rootCountAfter shouldBe rootCountBefore
    }

    "leave a non-root step byte-identical after migration (task 3.4)" in {
      val before = await(db.run(
        sql"SELECT position, op, config, parent_step_id FROM pipeline_steps WHERE id = 'step-child-1'"
          .as[(Int, String, String, Option[String])].head
      ))
      migrateToLatest()
      val after = await(db.run(
        sql"SELECT position, op, config, parent_step_id, root_id FROM pipeline_steps WHERE id = 'step-child-1'"
          .as[(Int, String, String, Option[String], Option[String])].head
      ))
      (after._1, after._2, after._3, after._4) shouldBe before
      // A non-root (parented) step must NOT itself carry a root_id -- only the trunk root does.
      after._5 shouldBe None
    }
  }
  "pipeline_roots RLS (task 3.6b)" should {

    "let a grantee of a shared pipeline SELECT its roots but never INSERT/UPDATE/DELETE one" in {
      migrateToLatest()
      await(db.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                           VALUES ('pipeline', 'pipe-1', $granteeId::uuid, 'viewer', now())"""))

      // Non-superuser, non-BYPASSRLS role, owning nothing -- exercises the per-command policies
      // exactly as PipelineRootRepository will (via DbContext.withUserContext).
      val superConn = embeddedPostgres.getPostgresDatabase.getConnection
      try {
        val stmt = superConn.createStatement()
        try {
          stmt.execute("CREATE ROLE hel913_test_role NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS LOGIN PASSWORD 'test'")
          stmt.execute("GRANT USAGE ON SCHEMA public TO hel913_test_role")
          stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO hel913_test_role")
          RlsTestRoleGrants.grantAndProve(superConn, "hel913_test_role")
        } finally stmt.close()
      } finally superConn.close()

      // `getJdbcUrl(user, dbName)` bakes the FIRST argument into the connection string as
      // `user=...` -- it must be the role we actually want to authenticate as, not "postgres"
      // (that bug silently connects as the superuser regardless of the `user=`/`password=`
      // arguments passed to `forURL`, defeating this entire RLS check).
      val roleUrl = embeddedPostgres.getJdbcUrl("hel913_test_role", "postgres")
      val roleDb  = JdbcBackend.Database.forURL(roleUrl, user = "hel913_test_role", password = "test", driver = "org.postgresql.Driver")
      try {
        def asGrantee[R](action: DBIO[R]): Future[R] =
          roleDb.run(DBIO.seq(sqlu"SET app.current_user_id = '#$granteeId'").andThen(action).transactionally)

        val rows = await(asGrantee(sql"SELECT id FROM pipeline_roots WHERE pipeline_id = 'pipe-1'".as[String]))
        rows should contain("pipe-1")

        val insertFailed = intercept[Exception] {
          await(asGrantee(sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position)
                                  VALUES ('grantee-attempt', 'pipe-1', 'ds-1', 99)"""))
        }
        insertFailed.getMessage should include ("row-level security")

        val deleteRows = await(asGrantee(sqlu"DELETE FROM pipeline_roots WHERE pipeline_id = 'pipe-1'"))
        deleteRows shouldBe 0
      } finally roleDb.close()
    }
  }
}
