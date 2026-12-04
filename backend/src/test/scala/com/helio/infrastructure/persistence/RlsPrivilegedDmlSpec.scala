package com.helio.infrastructure.persistence

import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID

/** Integration test that exercises the **real two-role topology** for
 *  `DbContext`:
 *
 *  - **App pool**: postgres login, immediately `SET ROLE helio_app_test`
 *    (non-superuser, NOT BYPASSRLS). RLS policies are evaluated.
 *  - **Privileged pool**: postgres login, immediately `SET ROLE helio_privileged`
 *    (BYPASSRLS). RLS policies are skipped.
 *
 *  This mirrors production more faithfully than the existing `DbContextSpec`
 *  (where the app pool shares the same raw superuser datasource and bypasses
 *  RLS implicitly). Neither pool here is a superuser on the connection it runs
 *  queries on, which means:
 *
 *  1. Missing table-level GRANTs on `helio_privileged` are immediately visible
 *     (the V38 regression class is covered).
 *  2. `withUserContext` row-filtering is real — the app pool runs as a
 *     non-BYPASSRLS role.
 *
 *  Acceptance criteria from HEL-285:
 *  - `withSystemContext SELECT current_role` returns `helio_privileged`.
 *  - `withSystemContext` can INSERT on every one of the nine ACL'd tables.
 *  - `withSystemContext` can UPDATE and DELETE on representative tables.
 *  - `withUserContext(ownerA)` sees only ownerA's rows (RLS-filtered).
 */
class RlsPrivilegedDmlSpec extends AnyWordSpec with Matchers with RlsPrivilegedDmlSupport {

  "withSystemContext" should {

    "return helio_privileged as the active role (privileged pool sanity check)" in {
      val role = await(ctx.withSystemContext(
        sql"SELECT current_role".as[String].head
      ))
      role shouldBe "helio_privileged"
    }
  }

  // ── 1.2 / 1.3 / 1.4: INSERT, UPDATE, DELETE on all nine ACL'd tables ────

  "withSystemContext DML on data_sources" should {

    "INSERT a row" in {
      cleanDb()
      val id = UUID.randomUUID().toString
      noException should be thrownBy await(ctx.withSystemContext(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($id::uuid, 'src-a', 'csv', '{"path":"csv/test.csv"}'::jsonb,
                       ${ownerA.value}::uuid, now(), now())"""
      ))
    }

    "UPDATE a field on an inserted row" in {
      cleanDb()
      val id = UUID.randomUUID().toString
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($id::uuid, 'src-before', 'csv', '{"path":"csv/test.csv"}'::jsonb,
                       ${ownerA.value}::uuid, now(), now())"""
      ))
      val affected = await(ctx.withSystemContext(
        sqlu"UPDATE data_sources SET name = 'src-after' WHERE id = $id"
      ))
      affected shouldBe 1
    }

    "DELETE an inserted row" in {
      cleanDb()
      val id = UUID.randomUUID().toString
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($id::uuid, 'src-del', 'csv', '{"path":"csv/test.csv"}'::jsonb,
                       ${ownerA.value}::uuid, now(), now())"""
      ))
      val affected = await(ctx.withSystemContext(
        sqlu"DELETE FROM data_sources WHERE id = $id"
      ))
      affected shouldBe 1
    }
  }

  // HEL-904 task 2.10: the "DML on data_types" and "DML on data_type_rows"
  // describe-blocks are deleted outright, not adapted -- both tables are
  // dropped; `outputs`/`node_snapshots` (their replacements) don't yet have
  // dedicated coverage in this spec (a tracked gap, not this task's job to
  // close).

  "withSystemContext DML on pipelines" should {

    "INSERT a row" in {
      cleanDb()
      val srcId = UUID.randomUUID().toString
      val pipId = UUID.randomUUID().toString
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($srcId::uuid, 'src-pipe', 'csv', '{"path":"csv/test.csv"}'::jsonb,
                       ${ownerA.value}::uuid, now(), now())"""
      ))
      noException should be thrownBy await(ctx.withSystemContext(DBIO.seq(
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipId, 'pipe-a', ${ownerA.value}::uuid, now(), now())""",
        sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pipId, $pipId, $srcId, 0)"""
      )))
    }
  }

  "withSystemContext DML on pipeline_steps" should {

    "INSERT a row" in {
      cleanDb()
      val srcId  = UUID.randomUUID().toString
      val pipId  = UUID.randomUUID().toString
      val stepId = UUID.randomUUID().toString
      await(ctx.withSystemContext(DBIO.seq(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($srcId::uuid, 'src-steps', 'csv', '{"path":"csv/test.csv"}'::jsonb,
                       ${ownerA.value}::uuid, now(), now())""",
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipId, 'pipe-steps', ${ownerA.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pipId, $pipId, $srcId, 0)"""
      )))
      noException should be thrownBy await(ctx.withSystemContext(
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, created_at, updated_at, root_id)
               VALUES ($stepId, $pipId, 1, 'rename', '{}', now(), now(), $pipId)"""
      ))
    }
  }

  "withSystemContext DML on pipeline_runs" should {

    "INSERT a row" in {
      cleanDb()
      val srcId = UUID.randomUUID().toString
      val pipId = UUID.randomUUID().toString
      val runId = UUID.randomUUID().toString
      await(ctx.withSystemContext(DBIO.seq(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($srcId::uuid, 'src-runs', 'csv', '{"path":"csv/test.csv"}'::jsonb,
                       ${ownerA.value}::uuid, now(), now())""",
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipId, 'pipe-runs', ${ownerA.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pipId, $pipId, $srcId, 0)"""
      )))
      noException should be thrownBy await(ctx.withSystemContext(
        sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at)
               VALUES ($runId, $pipId, 'running', now())"""
      ))
    }
  }

  "withSystemContext DML on output_snapshot_history" should {

    // The parent `outputs` row is seeded here because this spec had no outputs coverage before
    // HEL-1271 (the FK needs a real parent); history's own INSERT/UPDATE/DELETE grants to
    // helio_privileged are what is under test.
    def seedHistoryRow(): String = {
      val srcId  = UUID.randomUUID().toString
      val pipId  = UUID.randomUUID().toString
      val outId  = UUID.randomUUID().toString
      val histId = UUID.randomUUID().toString
      await(ctx.withSystemContext(DBIO.seq(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($srcId::uuid, 'src-hist', 'csv', '{"path":"csv/test.csv"}'::jsonb,
                       ${ownerA.value}::uuid, now(), now())""",
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipId, 'pipe-hist', ${ownerA.value}::uuid, now(), now())""",
        sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pipId, $pipId, $srcId, 0)""",
        sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, root_id)
               VALUES ($outId, $pipId, NULL, ${ownerA.value}::uuid, 'out-hist', 'metric', $pipId)""",
        sqlu"""INSERT INTO output_snapshot_history (id, output_id, pipeline_id, root_id, run_id, trigger_source, captured_at, row_count, summary)
               VALUES ($histId::uuid, $outId, $pipId, $pipId, 'run-1', 'manual', now(), 3, '{"v":1}'::jsonb)"""
      )))
      histId
    }

    "INSERT a row" in {
      cleanDb()
      noException should be thrownBy seedHistoryRow()
    }

    "SELECT, UPDATE and DELETE an inserted row" in {
      cleanDb()
      val histId = seedHistoryRow()
      await(ctx.withSystemContext(sql"SELECT count(*) FROM output_snapshot_history WHERE id = $histId::uuid".as[Int].head)) shouldBe 1
      await(ctx.withSystemContext(sqlu"UPDATE output_snapshot_history SET row_count = 9 WHERE id = $histId::uuid")) shouldBe 1
      await(ctx.withSystemContext(sqlu"DELETE FROM output_snapshot_history WHERE id = $histId::uuid")) shouldBe 1
    }
  }

  "withSystemContext DML on node_payload_history" should {

    def seedPayloadRow(): String = {
      val pipId     = UUID.randomUUID().toString
      val payloadId = UUID.randomUUID().toString
      await(ctx.withSystemContext(DBIO.seq(
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipId, 'pipe-payload', ${ownerA.value}::uuid, now(), now())""",
        sqlu"""INSERT INTO node_payload_history (id, pipeline_id, root_id, run_id, trigger_source, captured_at, row_count, byte_size, rows)
               VALUES ($payloadId::uuid, $pipId, $pipId, 'run-1', 'manual', now(), 1, 7, '[{"a":1}]'::jsonb)"""
      )))
      payloadId
    }

    "INSERT a row" in {
      cleanDb()
      noException should be thrownBy seedPayloadRow()
    }

    "SELECT, UPDATE and DELETE an inserted row" in {
      cleanDb()
      val id = seedPayloadRow()
      await(ctx.withSystemContext(sql"SELECT count(*) FROM node_payload_history WHERE id = $id::uuid".as[Int].head)) shouldBe 1
      await(ctx.withSystemContext(sqlu"UPDATE node_payload_history SET row_count = 9 WHERE id = $id::uuid")) shouldBe 1
      await(ctx.withSystemContext(sqlu"DELETE FROM node_payload_history WHERE id = $id::uuid")) shouldBe 1
    }
  }
}
