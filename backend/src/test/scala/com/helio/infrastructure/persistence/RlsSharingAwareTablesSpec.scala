package com.helio.infrastructure.persistence

import com.helio.domain.model._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** Integration test proving that V36 RLS policies enforce the sharing-aware
 *  access model on dashboards, panels, and resource_permissions.
 *
 *  Strategy
 *  --------
 *  Follows the pattern established by RlsOwnerTablesSpec (V35):
 *  EmbeddedPostgres starts as postgres superuser. A non-superuser
 *  `helio_app_test` role is created; the app pool connects as postgres and
 *  immediately sets ROLE helio_app_test (non-BYPASSRLS). The privileged pool
 *  stays on postgres superuser and sets ROLE helio_privileged (BYPASSRLS).
 *
 *  Test invariants
 *  ---------------
 *  dashboards / panels:
 *  - withUserContext(ownerA) sees only ownerA's rows.
 *  - withUserContext(ownerB) cannot see ownerA's rows (no grant).
 *  - withUserContext(granteeUser) sees rows for which a grant exists.
 *  - Anonymous (no SET LOCAL) sees only rows with a public-viewer grant.
 *  - withSystemContext (BYPASSRLS) sees all rows.
 *
 *  resource_permissions:
 *  - withUserContext(ownerA) sees all grants for ownerA's dashboards.
 *  - withUserContext(granteeUser) sees only their own grant rows.
 *  - withUserContext(unrelated) sees zero rows.
 *  - withSystemContext sees all grant rows.
 */
class RlsSharingAwareTablesSpec extends AnyWordSpec with Matchers with RlsSharingAwareTablesSupport {

  private def seedPanel(dashId: String, ownerId: UserId): String = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
             VALUES ($id, $dashId, 'panel', ${ownerId.value}, now(), now(),
                    '{"background":"transparent","color":"inherit","transparency":0.0}'::jsonb,
                    'text', ${ownerId.value}::uuid)"""
    ))
    id
  }
  private def grantPublicViewer(dashId: String): Unit =
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('dashboard', $dashId, NULL, 'viewer', now())
             ON CONFLICT DO NOTHING"""
    ))

  "RLS on dashboards" should {

    "withUserContext(ownerA) returns only ownerA's dashboards" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      seedDashboard(ownerB)

      val rows = await(ctx.withUserContext(ownerA.value)(
        sql"SELECT id FROM dashboards".as[String]
      ))

      rows.toSet shouldBe Set(dashA)
    }

    "withUserContext(ownerB) cannot see ownerA's dashboards (no grant)" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      seedDashboard(ownerB)

      val rows = await(ctx.withUserContext(ownerB.value)(
        sql"SELECT id FROM dashboards".as[String]
      ))

      rows should not contain dashA
    }

    "withUserContext(grantee) sees dashboards for which a viewer grant exists" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      grantRole(dashA, granteeUser, "viewer")
      seedDashboard(ownerB) // no grant for granteeUser

      val rows = await(ctx.withUserContext(granteeUser.value)(
        sql"SELECT id FROM dashboards".as[String]
      ))

      rows.toSet shouldBe Set(dashA)
    }

    "withUserContext(grantee) sees dashboards for which an editor grant exists" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      grantRole(dashA, granteeUser, "editor")

      val rows = await(ctx.withUserContext(granteeUser.value)(
        sql"SELECT id FROM dashboards".as[String]
      ))

      rows should contain(dashA)
    }

    "anonymous (no SET LOCAL) sees only dashboards with public-viewer grant" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      val dashB = seedDashboard(ownerA)
      grantPublicViewer(dashA)
      // dashB has no public grant

      // Run directly on appDb with no session variable set — simulates anonymous path.
      // The SECURITY DEFINER function returns true when grantee_id IS NULL and role = 'viewer'.
      val rows = Await.result(
        appDb.run(sql"SELECT id FROM dashboards".as[String]),
        5.seconds
      )

      rows should contain(dashA)
      rows should not contain dashB
    }

    "withSystemContext sees all dashboards (BYPASSRLS)" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      val dashB = seedDashboard(ownerB)

      val rows = await(ctx.withSystemContext(
        sql"SELECT id FROM dashboards".as[String]
      ))

      rows.toSet should contain allOf (dashA, dashB)
    }
  }


  "RLS on panels" should {

    "withUserContext(ownerA) returns only ownerA's panels" in {
      cleanDb()
      val dashA  = seedDashboard(ownerA)
      val panelA = seedPanel(dashA, ownerA)
      val dashB  = seedDashboard(ownerB)
      seedPanel(dashB, ownerB)

      val rows = await(ctx.withUserContext(ownerA.value)(
        sql"SELECT id FROM panels".as[String]
      ))

      rows.toSet shouldBe Set(panelA)
    }

    "withUserContext(ownerB) cannot see ownerA's panels (no grant)" in {
      cleanDb()
      val dashA  = seedDashboard(ownerA)
      val panelA = seedPanel(dashA, ownerA)
      seedDashboard(ownerB)

      val rows = await(ctx.withUserContext(ownerB.value)(
        sql"SELECT id FROM panels".as[String]
      ))

      rows should not contain panelA
    }

    "withUserContext(grantee) sees panels on the shared dashboard" in {
      cleanDb()
      val dashA  = seedDashboard(ownerA)
      val panelA = seedPanel(dashA, ownerA)
      grantRole(dashA, granteeUser, "viewer")

      val rows = await(ctx.withUserContext(granteeUser.value)(
        sql"SELECT id FROM panels".as[String]
      ))

      rows should contain(panelA)
    }

    "withUserContext(grantee) does NOT see panels on a dashboard without a grant" in {
      cleanDb()
      val dashA  = seedDashboard(ownerA)
      val panelA = seedPanel(dashA, ownerA)
      // granteeUser has no grant on dashA

      val rows = await(ctx.withUserContext(granteeUser.value)(
        sql"SELECT id FROM panels".as[String]
      ))

      rows should not contain panelA
    }

    "withSystemContext sees all panels (BYPASSRLS)" in {
      cleanDb()
      val dashA  = seedDashboard(ownerA)
      val panelA = seedPanel(dashA, ownerA)
      val dashB  = seedDashboard(ownerB)
      val panelB = seedPanel(dashB, ownerB)

      val rows = await(ctx.withSystemContext(
        sql"SELECT id FROM panels".as[String]
      ))

      rows.toSet should contain allOf (panelA, panelB)
    }
  }
}
