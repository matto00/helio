package com.helio.services.panels

import com.helio.services.dashboards.DashboardAccessMessages
import com.helio.testsupport.{DashSeed, DashboardGrantFixture, WritePath, WritePaths}

/** HEL-1889 GUARDs: the non-race answers of the six covered writes, through the real routes on a non-BYPASSRLS app pool.
 *  Green on main before any production change; they pin what the in-transaction re-check must keep answering. */
class DashboardWriteGuardRoutesSpec extends DashboardGrantFixture {

  private def call(p: WritePath, s: DashSeed, user: String) = send(p.method, p.path(s), user, p.body(s))

  WritePaths.all.foreach { p =>
    s"GUARD ${p.name}" should {
      "let the owner write" in {
        val s = seedDash()
        val before = stateOf(s)
        val (code, body) = call(p, s, userA)
        withClue(body)(code.isSuccess shouldBe true)
        stateOf(s) should not be before
      }
      "let an unchanged editor write" in {
        val s = seedDash(); grantB(s, "editor")
        val before = stateOf(s)
        val (code, body) = call(p, s, userB)
        withClue(body)(code.isSuccess shouldBe true)
        stateOf(s) should not be before
      }
      "answer the route's 404 to an editor revoked first, writing nothing" in {
        val s = seedDash(); grantB(s, "editor")
        await(revokeB(s))
        val before = stateOf(s)
        val (code, body) = call(p, s, userB)
        withClue(body) { code.intValue shouldBe 404; messageOf(body) shouldBe p.notFound(s) }
        stateOf(s) shouldBe before
      }
      "answer 403 view-only to an editor downgraded first, writing nothing" in {
        val s = seedDash(); grantB(s, "editor")
        await(downgradeB(s))
        val before = stateOf(s)
        val (code, body) = call(p, s, userB)
        withClue(body) { code.intValue shouldBe 403; messageOf(body) shouldBe DashboardAccessMessages.ViewOnly }
        stateOf(s) shouldBe before
      }
      "answer 404 Dashboard not found to an editor revoked first on a public dashboard, writing nothing" in {
        val s = seedDash(); grantB(s, "editor"); grantPublic(s)
        await(revokeB(s))
        val before = stateOf(s)
        val (code, body) = call(p, s, userB)
        withClue(body) { code.intValue shouldBe 404; messageOf(body) shouldBe "Dashboard not found" }
        stateOf(s) shouldBe before
      }
    }
  }
}
