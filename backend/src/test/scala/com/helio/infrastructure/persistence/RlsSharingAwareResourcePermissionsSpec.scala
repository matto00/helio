package com.helio.infrastructure.persistence

import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

/** Part of the split of `RlsSharingAwareTablesSpec`: see RlsSharingAwareTablesSpec for the shared setup and rationale. */
class RlsSharingAwareResourcePermissionsSpec extends AnyWordSpec with Matchers with RlsSharingAwareTablesSupport {

  "RLS on resource_permissions" should {

    "withUserContext(ownerA) sees all grant rows for ownerA's dashboard" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      grantRole(dashA, granteeUser, "viewer")

      val rows = await(ctx.withUserContext(ownerA.value)(
        sql"SELECT resource_id FROM resource_permissions".as[String]
      ))

      rows should contain(dashA)
    }

    "withUserContext(grantee) sees only their own grant row" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      grantRole(dashA, granteeUser, "viewer")
      // Also add a second grantee to confirm granteeUser only sees their own row.
      grantRole(dashA, ownerB, "editor")

      val rows = await(ctx.withUserContext(granteeUser.value)(
        sql"""SELECT grantee_id::text FROM resource_permissions
              WHERE grantee_id IS NOT NULL""".as[String]
      ))

      rows.toSet shouldBe Set(granteeUser.value)
      rows should not contain ownerB.value
    }

    "withUserContext(unrelated) sees zero resource_permissions rows" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      grantRole(dashA, granteeUser, "viewer")

      // ownerB is neither the owner of dashA nor a grantee.
      val rows = await(ctx.withUserContext(ownerB.value)(
        sql"SELECT resource_id FROM resource_permissions".as[String]
      ))

      rows shouldBe empty
    }

    "withSystemContext sees all resource_permissions rows (BYPASSRLS)" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      grantRole(dashA, granteeUser, "viewer")
      val dashB = seedDashboard(ownerB)
      grantRole(dashB, granteeUser, "editor")

      val rows = await(ctx.withSystemContext(
        sql"SELECT resource_id FROM resource_permissions".as[String]
      ))

      rows.toSet should contain allOf (dashA, dashB)
    }

    "grant rows for ownerA's dashboard are not visible to ownerB" in {
      cleanDb()
      val dashA = seedDashboard(ownerA)
      grantRole(dashA, granteeUser, "viewer")
      // ownerB owns their own dashboard.
      seedDashboard(ownerB)

      val rows = await(ctx.withUserContext(ownerB.value)(
        sql"SELECT resource_id FROM resource_permissions".as[String]
      ))

      rows should not contain dashA
    }
  }
}
