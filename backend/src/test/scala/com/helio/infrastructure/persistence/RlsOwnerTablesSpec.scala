package com.helio.infrastructure.persistence

import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** Integration test proving that V35 RLS policies enforce per-owner row isolation
 *  across all six protected tables (data_sources, data_types, pipelines,
 *  pipeline_steps, pipeline_runs, data_type_rows).
 *
 *  Strategy
 *  --------
 *  EmbeddedPostgres starts as the `postgres` superuser (BYPASSRLS).  To
 *  observe real RLS filtering we create a non-superuser `helio_app_test` role
 *  and connect a second JDBC pool with that role as the login user.  The
 *  app-pool `DbContext` uses this non-privileged pool, while the privileged
 *  pool stays on the `postgres` superuser and carries the
 *  `helio_privileged` BYPASSRLS role.
 *
 *  Test invariants
 *  ---------------
 *  - `withUserContext(ownerA)` on the app pool sees only ownerA's rows.
 *  - `withUserContext(ownerB)` sees only ownerB's rows; cannot see ownerA's.
 *  - `withSystemContext` (privileged pool, BYPASSRLS) sees all rows.
 *  - `withUserContext` with no SET LOCAL (simulated by omitting the variable)
 *    sees zero rows because `current_setting('app.current_user_id')::uuid`
 *    raises an error — the fail-closed property.
 */
class RlsOwnerTablesSpec extends AnyWordSpec with Matchers with RlsOwnerTablesSupport {

  "RLS on data_sources" should {

    "withUserContext(ownerA) returns only ownerA's sources" in {
      cleanDb()
      val srcA = seedSource(ownerA)
      val srcB = seedSource(ownerB)

      val rows = await(ctx.withUserContext(ownerA.value)(
        sql"SELECT id::text FROM data_sources".as[String]
      ))

      rows.toSet shouldBe Set(srcA)
      rows should not contain srcB
    }

    "withUserContext(ownerB) cannot see ownerA's sources" in {
      cleanDb()
      val srcA = seedSource(ownerA)
      seedSource(ownerB)

      val rows = await(ctx.withUserContext(ownerB.value)(
        sql"SELECT id::text FROM data_sources".as[String]
      ))

      rows should not contain srcA
    }

    "withSystemContext sees all sources (BYPASSRLS)" in {
      cleanDb()
      val srcA = seedSource(ownerA)
      val srcB = seedSource(ownerB)

      val rows = await(ctx.withSystemContext(
        sql"SELECT id::text FROM data_sources".as[String]
      ))

      rows.toSet should contain allOf (srcA, srcB)
    }
  }

  // HEL-1074 tasks.md 4.2: `dataset_rows` has no `owner_id` of its own -- its policy
  // (`dataset_rows_owner`) joins through the owning `data_sources.owner_id`, so these tests
  // seed a "dataset"-kind `data_sources` row plus its `dataset_rows` via the privileged pool,
  // exactly like `seedSource` above.

  /** Seed a "dataset"-kind `data_sources` row (owned by `ownerId`, or ownerless when `None` --
   *  design.md Decision 8) plus one `dataset_rows` row, via the privileged pool. Returns
   *  `(dataSourceId, datasetRowId)`. */
  private def seedDatasetSource(ownerId: Option[UserId]): (String, String) = {
    val dsId  = UUID.randomUUID().toString
    val rowId = UUID.randomUUID().toString
    await(ctx.withSystemContext(DBIO.seq(
      ownerId match {
        case Some(o) =>
          sqlu"""INSERT INTO data_sources (id, name, source_type, config, dataset_schema, owner_id, created_at, updated_at)
                 VALUES ($dsId, 'dataset-src', 'dataset', '{}'::jsonb, '[{"name":"a","type":"string"}]'::jsonb,
                         ${o.value}::uuid, now(), now())"""
        case None =>
          sqlu"""INSERT INTO data_sources (id, name, source_type, config, dataset_schema, owner_id, created_at, updated_at)
                 VALUES ($dsId, 'dataset-src-ownerless', 'dataset', '{}'::jsonb, '[{"name":"a","type":"string"}]'::jsonb,
                         NULL, now(), now())"""
      },
      sqlu"""INSERT INTO dataset_rows (id, data_source_id, seq, data, created_at, updated_at)
             VALUES ($rowId, $dsId, 0, '["x"]'::jsonb, now(), now())"""
    )))
    (dsId, rowId)
  }

  "RLS on dataset_rows" should {

    "withUserContext(ownerA) returns only ownerA's dataset_rows" in {
      cleanDb()
      val (_, rowA) = seedDatasetSource(Some(ownerA))
      val (_, rowB) = seedDatasetSource(Some(ownerB))

      val rows = await(ctx.withUserContext(ownerA.value)(
        sql"SELECT id FROM dataset_rows".as[String]
      ))

      rows.toSet shouldBe Set(rowA)
      rows should not contain rowB
    }

    "withUserContext(ownerB) cannot see ownerA's dataset_rows" in {
      cleanDb()
      val (_, rowA) = seedDatasetSource(Some(ownerA))
      seedDatasetSource(Some(ownerB))

      val rows = await(ctx.withUserContext(ownerB.value)(
        sql"SELECT id FROM dataset_rows".as[String]
      ))

      rows should not contain rowA
    }

    "withSystemContext sees all dataset_rows (BYPASSRLS)" in {
      cleanDb()
      val (_, rowA) = seedDatasetSource(Some(ownerA))
      val (_, rowB) = seedDatasetSource(Some(ownerB))

      val rows = await(ctx.withSystemContext(
        sql"SELECT id FROM dataset_rows".as[String]
      ))

      rows.toSet should contain allOf (rowA, rowB)
    }

    // HEL-1347: the "owner_id IS NULL source's dataset_rows are invisible" case was removed -- V119 makes
    // data_sources.owner_id NOT NULL with a FK to users, so that state cannot exist. V119OwnerFkMigrationSpec
    // covers the replacement ground (NULL owner -> 23502, owner id with no user -> 23503).

    "SELECT on dataset_rows without app.current_user_id set raises an error (fail-closed, not missing_ok)" in {
      cleanDb()
      seedDatasetSource(Some(ownerA))

      val future = appDb.run(sql"SELECT id FROM dataset_rows".as[String])
      val thrown = intercept[Exception] {
        Await.result(future, 5.seconds)
      }
      thrown should not be null
    }
  }

  // HEL-904 task 2.10: the "RLS on data_types" describe-block is deleted
  // outright, not adapted -- `data_types` is dropped; `outputs`
  // (its RLS replacement) doesn't yet have dedicated coverage in this spec
  // (a tracked gap, not this task's job to close).

  "RLS on pipelines" should {

    "withUserContext(ownerA) returns only ownerA's pipelines" in {
      cleanDb()
      val srcA = seedSource(ownerA)
      val srcB = seedSource(ownerB)
      val pidA = UUID.randomUUID().toString
      val pidB = UUID.randomUUID().toString
      await(ctx.withSystemContext(DBIO.seq(
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pidA::uuid, 'pipe-a', ${ownerA.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pidA::uuid, $pidA::uuid, $srcA::uuid, 0)""",
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pidB::uuid, 'pipe-b', ${ownerB.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pidB::uuid, $pidB::uuid, $srcB::uuid, 0)"""
      )))

      val rows = await(ctx.withUserContext(ownerA.value)(
        sql"SELECT id::text FROM pipelines".as[String]
      ))

      rows.toSet shouldBe Set(pidA)
      rows should not contain pidB
    }

    "withSystemContext sees all pipelines (BYPASSRLS)" in {
      cleanDb()
      val srcA = seedSource(ownerA)
      val srcB = seedSource(ownerB)
      val pidA = UUID.randomUUID().toString
      val pidB = UUID.randomUUID().toString
      await(ctx.withSystemContext(DBIO.seq(
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pidA::uuid, 'pipe-a', ${ownerA.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pidA::uuid, $pidA::uuid, $srcA::uuid, 0)""",
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pidB::uuid, 'pipe-b', ${ownerB.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pidB::uuid, $pidB::uuid, $srcB::uuid, 0)"""
      )))

      val rows = await(ctx.withSystemContext(
        sql"SELECT id::text FROM pipelines".as[String]
      ))

      rows.toSet should contain allOf (pidA, pidB)
    }
  }
}
