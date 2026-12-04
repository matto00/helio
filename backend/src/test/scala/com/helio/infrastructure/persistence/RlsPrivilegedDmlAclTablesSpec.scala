package com.helio.infrastructure.persistence

import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID

/** Part of the split of `RlsPrivilegedDmlSpec`: see RlsPrivilegedDmlSpec for the shared setup and rationale. */
class RlsPrivilegedDmlAclTablesSpec extends AnyWordSpec with Matchers with RlsPrivilegedDmlSupport {

  "withSystemContext DML on dashboards" should {

    "INSERT a row" in {
      cleanDb()
      val id = UUID.randomUUID().toString
      noException should be thrownBy await(ctx.withSystemContext(
        sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($id, 'dash-a', ${ownerA.value}, now(), now(),
                       '{"background":"transparent","gridBackground":"transparent"}'::jsonb,
                       '{"lg":[],"md":[],"sm":[],"xs":[]}'::jsonb,
                       ${ownerA.value}::uuid)"""
      ))
    }

    "UPDATE a field on an inserted row" in {
      cleanDb()
      val id = UUID.randomUUID().toString
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($id, 'dash-before', ${ownerA.value}, now(), now(),
                       '{"background":"transparent","gridBackground":"transparent"}'::jsonb,
                       '{"lg":[],"md":[],"sm":[],"xs":[]}'::jsonb,
                       ${ownerA.value}::uuid)"""
      ))
      val affected = await(ctx.withSystemContext(
        sqlu"UPDATE dashboards SET name = 'dash-after' WHERE id = $id"
      ))
      affected shouldBe 1
    }

    "DELETE an inserted row" in {
      cleanDb()
      val id = UUID.randomUUID().toString
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($id, 'dash-del', ${ownerA.value}, now(), now(),
                       '{"background":"transparent","gridBackground":"transparent"}'::jsonb,
                       '{"lg":[],"md":[],"sm":[],"xs":[]}'::jsonb,
                       ${ownerA.value}::uuid)"""
      ))
      val affected = await(ctx.withSystemContext(
        sqlu"DELETE FROM dashboards WHERE id = $id"
      ))
      affected shouldBe 1
    }
  }

  "withSystemContext DML on panels" should {

    "INSERT a row" in {
      cleanDb()
      val dashId  = UUID.randomUUID().toString
      val panelId = UUID.randomUUID().toString
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($dashId, 'dash-panel', ${ownerA.value}, now(), now(),
                       '{"background":"transparent","gridBackground":"transparent"}'::jsonb,
                       '{"lg":[],"md":[],"sm":[],"xs":[]}'::jsonb,
                       ${ownerA.value}::uuid)"""
      ))
      noException should be thrownBy await(ctx.withSystemContext(
        sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
               VALUES ($panelId, $dashId, 'panel-a', ${ownerA.value}, now(), now(),
                       '{"background":"transparent","color":"inherit","transparency":0.0}'::jsonb,
                       'text', ${ownerA.value}::uuid)"""
      ))
    }
  }

  "withSystemContext DML on resource_permissions" should {

    "INSERT a row" in {
      cleanDb()
      val dashId = UUID.randomUUID().toString
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($dashId, 'dash-perm', ${ownerA.value}, now(), now(),
                       '{"background":"transparent","gridBackground":"transparent"}'::jsonb,
                       '{"lg":[],"md":[],"sm":[],"xs":[]}'::jsonb,
                       ${ownerA.value}::uuid)"""
      ))
      noException should be thrownBy await(ctx.withSystemContext(
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('dashboard', $dashId, ${ownerB.value}::uuid, 'viewer', now())"""
      ))
    }
  }


  "withUserContext on the non-superuser app pool" should {

    "return only ownerA's data_sources row and not ownerB's" in {
      cleanDb()

      // Seed rows for both owners via the privileged pool (bypasses RLS).
      val srcA = UUID.randomUUID().toString
      val srcB = UUID.randomUUID().toString
      await(ctx.withSystemContext(DBIO.seq(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($srcA::uuid, 'src-owner-a', 'csv', '{"path":"csv/a.csv"}'::jsonb,
                       ${ownerA.value}::uuid, now(), now())""",
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($srcB::uuid, 'src-owner-b', 'csv', '{"path":"csv/b.csv"}'::jsonb,
                       ${ownerB.value}::uuid, now(), now())"""
      )))

      val rowsA = await(ctx.withUserContext(ownerA.value)(
        sql"SELECT id::text FROM data_sources".as[String]
      ))
      rowsA.toSet shouldBe Set(srcA)
      rowsA should not contain srcB

      val rowsB = await(ctx.withUserContext(ownerB.value)(
        sql"SELECT id::text FROM data_sources".as[String]
      ))
      rowsB.toSet shouldBe Set(srcB)
      rowsB should not contain srcA
    }
  }
}
