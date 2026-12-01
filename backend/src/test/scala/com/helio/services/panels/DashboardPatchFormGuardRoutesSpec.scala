package com.helio.services.panels

import com.helio.services.dashboards.DashboardAccessMessages
import com.helio.testsupport.{DashSeed, DashboardFormFixture, FormSeed, PatchFormPaths, WritePath}
import org.apache.pekko.http.scaladsl.model.StatusCode

import java.util.UUID

/** HEL-1898 GUARDs: the non-race answers of dashboard PATCH, its `/update` alias, auto-layout and form submit (JSON,
 *  keyed, file-attached), through the real routes on a non-BYPASSRLS app pool. Green on main before any production change;
 *  they pin what the in-transaction re-check must keep answering (design.md D-5). */
class DashboardPatchFormGuardRoutesSpec extends DashboardFormFixture {

  private def call(p: WritePath, s: DashSeed, user: String) = send(p.method, p.path(s), user, p.body(s))

  PatchFormPaths.all.foreach { p =>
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

  private sealed trait SubmitKind { def name: String; def run(f: FormSeed, user: String): (StatusCode, String) }
  private object Json extends SubmitKind  { val name = "D9 JSON";  def run(f: FormSeed, user: String) = submitJson(f, user) }
  private object Keyed extends SubmitKind { val name = "D9 keyed"; def run(f: FormSeed, user: String) = submitJson(f, user, key = Some(UUID.randomUUID().toString)) }
  private object File extends SubmitKind  { val name = "D9 file";  def run(f: FormSeed, user: String) = submitFile(f, user) }

  private def settled(f: FormSeed): Vector[String] = { Thread.sleep(300); formStateOf(f) }

  Vector[SubmitKind](Json, Keyed, File).foreach { k =>
    s"GUARD ${k.name} submit" should {
      "let the dashboard owner submit a form they own" in {
        val s = seedDash(); val f = seedForm(s, userA)
        val before = formStateOf(f)
        val (code, body) = k.run(f, userA)
        withClue(body)(code.intValue shouldBe 201)
        rowCount(f) shouldBe 1
        settled(f) should not be before
      }
      "let an unchanged editor submit a form the owner owns" in {
        val s = seedDash(); grantB(s, "editor"); val f = seedForm(s, userA)
        val (code, body) = k.run(f, userB)
        withClue(body)(code.intValue shouldBe 201)
        rowCount(f) shouldBe 1
      }
      "let a second editor submit a form an editor owns (row security enforced)" in {
        val s = seedDash(); grantB(s, "editor")
        exec(s"INSERT INTO resource_permissions (resource_type,resource_id,grantee_id,role) VALUES ('dashboard','${s.dashboard}','$userC','editor')")
        val f = seedForm(s, userB)
        val (code, body) = k.run(f, userC)
        withClue(body)(code.intValue shouldBe 201)
        rowCount(f) shouldBe 1
      }
      "answer 404 Panel not found to an editor revoked first, writing nothing" in {
        val s = seedDash(); grantB(s, "editor"); val f = seedForm(s, userA)
        await(revokeB(s))
        val before = settled(f)
        val (code, body) = k.run(f, userB)
        withClue(body) { code.intValue shouldBe 404; messageOf(body) shouldBe "Panel not found" }
        settled(f) shouldBe before
      }
      "answer 403 view-only to an editor downgraded first, writing nothing" in {
        val s = seedDash(); grantB(s, "editor"); val f = seedForm(s, userA)
        await(downgradeB(s))
        val before = settled(f)
        val (code, body) = k.run(f, userB)
        withClue(body) { code.intValue shouldBe 403; messageOf(body) shouldBe DashboardAccessMessages.ViewOnly }
        settled(f) shouldBe before
      }
      "answer 404 Dashboard not found to an editor revoked first on a public dashboard, writing nothing" in {
        val s = seedDash(); grantB(s, "editor"); grantPublic(s); val f = seedForm(s, userA)
        await(revokeB(s))
        val before = settled(f)
        val (code, body) = k.run(f, userB)
        withClue(body) { code.intValue shouldBe 404; messageOf(body) shouldBe "Dashboard not found" }
        settled(f) shouldBe before
      }
    }
  }

  "GUARD D9 submit side effects" should {
    "arm the auto-run debounce row and audit the append on a landed submit (so the race specs' zero assertions can fail)" in {
      val s = seedDash(); val f = seedForm(s, userA)
      submitJson(f, userA)._1.intValue shouldBe 201
      val state = settled(f)
      state should contain ("debounce 1")
      state should contain ("audit 1")
    }
  }

  "GUARD D9 keyed resend" should {
    "answer the replay 200 to an unchanged editor" in {
      val s = seedDash(); grantB(s, "editor"); val f = seedForm(s, userA)
      val key = UUID.randomUUID().toString
      submitJson(f, userB, Some(key))._1.intValue shouldBe 201
      val (code, body) = submitJson(f, userB, Some(key))
      withClue(body)(code.intValue shouldBe 200)
      rowCount(f) shouldBe 1
    }
    "answer admission's 404 Panel not found to a resend after a COMMITTED revoke, appending nothing" in {
      val s = seedDash(); grantB(s, "editor"); val f = seedForm(s, userA)
      val key = UUID.randomUUID().toString
      submitJson(f, userB, Some(key))._1.intValue shouldBe 201
      await(revokeB(s))
      val (code, body) = submitJson(f, userB, Some(key))
      withClue(body) { code.intValue shouldBe 404; messageOf(body) shouldBe "Panel not found" }
      rowCount(f) shouldBe 1
    }
  }

  "GUARD D9 submit racing a dashboard delete, committed first" should {
    "answer 404 Panel not found (the panel is gone with its dashboard)" in {
      val s = seedDash(); val f = seedForm(s, userA)
      await(deleteDashboard(s))
      val (code, body) = submitJson(f, userA)
      withClue(body) { code.intValue shouldBe 404; messageOf(body) shouldBe "Panel not found" }
    }
  }
}
