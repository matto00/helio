package com.helio.services.panels

import com.helio.infrastructure.persistence.dashboards.DashboardWriteSite
import com.helio.infrastructure.persistence.dashboards.DashboardWriteSite._
import com.helio.services.dashboards.DashboardAccessMessages
import com.helio.testsupport.{DashSeed, DashboardGrantFixture, WritePath, WritePaths}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCode}
import org.scalatest.BeforeAndAfterEach

import scala.concurrent.Future

/** HEL-1889: the editor's dashboard grant changes AFTER the route admitted the write and BEFORE the write's transaction
 *  re-checks it (the armed racer runs at the guard call, on a separate superuser connection). The write must be refused
 *  with the answer admission gives once the change has landed, change no row and record no audit event.
 *
 *  Each test asserts the racer fired and, for the paths that lock, that its NOWAIT probes met the write's lock
 *  (SQLSTATE 55P03): that proves the guard runs after the lock. A test cannot pass vacuously on a path that never asks. */
class DashboardWriteGrantRaceSpec extends DashboardGrantFixture with BeforeAndAfterEach {

  override protected def afterEach(): Unit = { raceGuard.disarm(); super.afterEach() }

  private val sites: Map[String, DashboardWriteSite] = Map(
    "D1 PATCH panel"       -> PanelPatch,
    "D2 DELETE panel"      -> PanelDelete,
    "D3 duplicate panel"   -> PanelDuplicate,
    "D4 updateBatch"       -> PanelBatchUpdate,
    "D5 batch create"      -> PanelBatchCreate,
    "D6 replace contents"  -> ContentsReplace
  )

  private def raced(p: WritePath, s: DashSeed, racer: => Future[Any]) = {
    raceGuard.arm(sites(p.name), p.probes(s))(racer)
    send(p.method, p.path(s), userB, p.body(s))
  }

  private def assertRefused(p: WritePath, s: DashSeed, before: Vector[String], expectCode: Int, expectMessage: String, result: (StatusCode, String)): Unit = {
    val (code, body) = result
    raceGuard.fired shouldBe true
    raceGuard.probeOutcomes shouldBe Vector.fill(p.probes(s).size)("55P03")
    withClue(body) { code.intValue shouldBe expectCode; messageOf(body) shouldBe expectMessage }
    stateOf(s) shouldBe before
    Thread.sleep(300)
    auditCount(s) shouldBe 0
  }

  WritePaths.all.foreach { p =>
    s"${p.name} with the grant changing between admission and write" should {
      "refuse a revoked editor with the route's 404 and write nothing" in {
        val s = seedDash(); grantB(s, "editor")
        val before = stateOf(s)
        assertRefused(p, s, before, 404, p.notFound(s), raced(p, s, revokeB(s)))
      }
      "refuse an editor downgraded to viewer with 403 view-only and write nothing" in {
        val s = seedDash(); grantB(s, "editor")
        val before = stateOf(s)
        assertRefused(p, s, before, 403, DashboardAccessMessages.ViewOnly, raced(p, s, downgradeB(s)))
      }
      if (p.publicRace) "refuse a revoked editor on a public dashboard with 404 Dashboard not found and write nothing" in {
        val s = seedDash(); grantB(s, "editor"); grantPublic(s)
        val before = stateOf(s)
        assertRefused(p, s, before, 404, "Dashboard not found", raced(p, s, revokeB(s)))
      }
    }
  }

  "PATCH /api/panels/:id carrying title, appearance and config" should {
    "store none of the three when the grant is revoked between admission and write" in {
      val s = seedDash(); grantB(s, "editor")
      val before = stateOf(s)
      raceGuard.arm(PanelPatch)(revokeB(s))
      val (code, body) = send(HttpMethods.PATCH, s"/api/panels/${s.p1}", userB,
        Some("""{"title":"new title","appearance":{"background":"#112233"},"config":{"content":"new content"}}"""))
      raceGuard.fired shouldBe true
      withClue(body)(code.intValue shouldBe 404)
      stateOf(s) shouldBe before
    }
  }

  "an editor write that is not raced" should {
    "still record its audit event (so the no-audit assertions above can fail)" in {
      val s = seedDash(); grantB(s, "editor")
      val (code, body) = send(HttpMethods.PATCH, s"/api/panels/${s.p1}", userB, Some("""{"title":"renamed"}"""))
      withClue(body)(code.intValue shouldBe 200)
      auditAppears(s) shouldBe true
    }
  }
}
