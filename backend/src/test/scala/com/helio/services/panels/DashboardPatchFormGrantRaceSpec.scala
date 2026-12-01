package com.helio.services.panels

import com.helio.infrastructure.persistence.dashboards.DashboardWriteSite
import com.helio.infrastructure.persistence.dashboards.DashboardWriteSite._
import com.helio.services.dashboards.DashboardAccessMessages
import com.helio.testsupport.{DashSeed, DashboardFormFixture, FormSeed, PatchFormPaths, WritePath}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCode}
import org.scalatest.BeforeAndAfterEach
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

/** HEL-1898: the editor's dashboard grant (or the dashboard itself) changes AFTER the route admitted the write and BEFORE
 *  the write's transaction re-checks it (the armed racer runs at the guard call, on a separate superuser connection).
 *  The write must be refused with the answer admission gives once the change has landed, change no row, store no object
 *  and record no audit event. Every test asserts the racer fired; every D9 test also asserts its NOWAIT probe met the
 *  dataset lock (SQLSTATE 55P03), proving the guard runs after the lock. */
class DashboardPatchFormGrantRaceSpec extends DashboardFormFixture with BeforeAndAfterEach {

  override protected def afterEach(): Unit = { raceGuard.disarm(); super.afterEach() }

  private val dashSites: Map[String, DashboardWriteSite] =
    Map("D7 PATCH dashboard" -> DashboardPatch, "D7 update alias" -> DashboardPatch, "D8 auto-layout" -> AutoLayout)

  private def dashRaced(p: WritePath, s: DashSeed, racer: => Future[Any]) = {
    raceGuard.arm(dashSites(p.name), p.probes(s))(racer)
    send(p.method, p.path(s), userB, p.body(s))
  }

  private def assertDashRefused(s: DashSeed, before: Vector[String], expectCode: Int, expectMessage: String, result: (StatusCode, String)): Unit = {
    val (code, body) = result
    raceGuard.fired shouldBe true
    withClue(body) { code.intValue shouldBe expectCode; messageOf(body) shouldBe expectMessage }
    stateOf(s) shouldBe before
    Thread.sleep(300)
    auditCount(s) shouldBe 0
  }

  PatchFormPaths.all.foreach { p =>
    s"${p.name} with the grant changing between admission and write" should {
      "refuse a revoked editor with the route's 404 and write nothing" in {
        val s = seedDash(); grantB(s, "editor")
        val before = stateOf(s)
        assertDashRefused(s, before, 404, p.notFound(s), dashRaced(p, s, revokeB(s)))
      }
      "refuse an editor downgraded to viewer with 403 view-only and write nothing" in {
        val s = seedDash(); grantB(s, "editor")
        val before = stateOf(s)
        assertDashRefused(s, before, 403, DashboardAccessMessages.ViewOnly, dashRaced(p, s, downgradeB(s)))
      }
      "refuse a revoked editor on a public dashboard with 404 Dashboard not found and write nothing" in {
        val s = seedDash(); grantB(s, "editor"); grantPublic(s)
        val before = stateOf(s)
        assertDashRefused(s, before, 404, "Dashboard not found", dashRaced(p, s, revokeB(s)))
      }
    }
  }

  // The racer must change `layout` itself: V127's trigger resets `layout_version` to OLD whenever the layout is unchanged.
  private def racerLayoutLg(s: DashSeed) =
    s"""[{"panelId":"${s.p1}","x":0,"y":0,"w":4,"h":3},{"panelId":"${s.p2}","x":4,"y":0,"w":4,"h":3}]"""
  private def moveLayout(s: DashSeed): Future[Any] =
    superDb.run(sqlu"UPDATE dashboards SET layout = jsonb_set(layout, '{lg}', ${racerLayoutLg(s)}::jsonb) WHERE id = ${s.dashboard}")
  private def lgOf(s: DashSeed): String =
    queryStrings(s"SELECT layout->'lg' FROM dashboards WHERE id='${s.dashboard}'").head

  Seq(
    ("D7", DashboardPatch, HttpMethods.PATCH, (s: DashSeed) => s"/api/dashboards/${s.dashboard}",
      (s: DashSeed) => s"""{"layout":{"lg":[{"panelId":"${s.p1}","x":0,"y":0,"w":6,"h":3},{"panelId":"${s.p2}","x":6,"y":0,"w":6,"h":3}]}}"""),
    ("D8", AutoLayout, HttpMethods.POST, (s: DashSeed) => s"/api/dashboards/${s.dashboard}/auto-layout",
      (s: DashSeed) => s"""{"items":[{"panelId":"${s.p1}","w":6,"h":4}],"breakpoint":"lg"}""")
  ).foreach { case (name, site, method, path, body) =>
    s"$name layout write whose first compare-and-set misses" should {
      "re-run the grant check on the retry attempt, refuse it and leave the racer's layout stored" in {
        val s = seedDash(); grantB(s, "editor")
        raceGuard.armSequence(site)(() => moveLayout(s), () => revokeB(s))
        val (code, resp) = send(method, path(s), userB, Some(body(s)))
        // Two firings prove attempt 2 ran: a "the write landed on attempt 1" outcome can never pass as the refusal.
        raceGuard.firedCount shouldBe 2
        withClue(resp) { code.intValue shouldBe 404; messageOf(resp) shouldBe "Dashboard not found" }
        lgOf(s).parseJsonOf shouldBe racerLayoutLg(s).parseJsonOf
        Thread.sleep(300)
        auditCount(s) shouldBe 0
      }
    }
  }

  private implicit class JsonText(val raw: String) {
    def parseJsonOf: JsValue = raw.parseJson
  }

  // ---- D9: form submit ----

  private def probeOf(f: FormSeed) = Seq(s"SELECT 1 FROM data_sources WHERE id='${f.source}' FOR UPDATE NOWAIT")

  private sealed trait SubmitKind { def name: String; def run(f: FormSeed, user: String): (StatusCode, String) }
  private object Json extends SubmitKind  { val name = "D9 JSON";  def run(f: FormSeed, user: String) = submitJson(f, user) }
  private object Keyed extends SubmitKind { val name = "D9 keyed"; def run(f: FormSeed, user: String) = submitJson(f, user, key = Some(UUID.randomUUID().toString)) }
  private object File extends SubmitKind  { val name = "D9 file";  def run(f: FormSeed, user: String) = submitFile(f, user) }
  private val kinds = Vector[SubmitKind](Json, Keyed, File)

  private def settled(f: FormSeed): Vector[String] = { Thread.sleep(300); formStateOf(f) }

  private def assertFormRefused(f: FormSeed, before: Vector[String], expectCode: Int, expectMessage: String, result: (StatusCode, String), fileWritten: Int = 0): Unit = {
    val (code, body) = result
    raceGuard.fired shouldBe true
    raceGuard.probeOutcomes shouldBe Vector("55P03")
    withClue(body) { code.intValue shouldBe expectCode; messageOf(body) shouldBe expectMessage }
    settled(f) shouldBe before
    if (fileWritten > 0) {
      recordingFs.written.size shouldBe fileWritten
      recordingFs.deleted.asScala.toSet should contain (recordingFs.written.asScala.last)
    }
  }

  private def formRaced(k: SubmitKind, f: FormSeed, user: String, racer: => Future[Any]) = {
    raceGuard.arm(FormSubmit, probeOf(f))(racer)
    k.run(f, user)
  }

  kinds.foreach { k =>
    s"${k.name} submit with the grant changing between admission and append" should {
      "refuse a revoked editor with 404 Panel not found and write nothing" in {
        val s = seedDash(); grantB(s, "editor"); val f = seedForm(s, userA)
        val before = formStateOf(f)
        val w = recordingFs.written.size
        assertFormRefused(f, before, 404, "Panel not found", formRaced(k, f, userB, revokeB(s)), if (k == File) w + 1 else 0)
      }
      "refuse an editor downgraded to viewer with 403 view-only and write nothing" in {
        val s = seedDash(); grantB(s, "editor"); val f = seedForm(s, userA)
        val before = formStateOf(f)
        val w = recordingFs.written.size
        assertFormRefused(f, before, 403, DashboardAccessMessages.ViewOnly, formRaced(k, f, userB, downgradeB(s)), if (k == File) w + 1 else 0)
      }
      "refuse a revoked editor on a public dashboard with 404 Dashboard not found and write nothing" in {
        val s = seedDash(); grantB(s, "editor"); grantPublic(s); val f = seedForm(s, userA)
        val before = formStateOf(f)
        val w = recordingFs.written.size
        assertFormRefused(f, before, 404, "Dashboard not found", formRaced(k, f, userB, revokeB(s)), if (k == File) w + 1 else 0)
      }
      "refuse a revoked second editor on an editor-owned form under row security" in {
        val s = seedDash(); grantB(s, "editor")
        exec(s"INSERT INTO resource_permissions (resource_type,resource_id,grantee_id,role) VALUES ('dashboard','${s.dashboard}','$userC','editor')")
        val f = seedForm(s, userB)
        val before = formStateOf(f)
        val w = recordingFs.written.size
        def revokeC = superDb.run(sqlu"DELETE FROM resource_permissions WHERE resource_type='dashboard' AND resource_id=${s.dashboard} AND grantee_id::text=$userC")
        assertFormRefused(f, before, 404, "Panel not found", formRaced(k, f, userC, revokeC), if (k == File) w + 1 else 0)
      }
    }

    Seq(("the dashboard owner", userA, false), ("an editor", userB, true)).foreach { case (who, user, editor) =>
      s"${k.name} submit by $who racing a dashboard delete" should {
        "answer 404 Panel not found and write nothing" in {
          val s = seedDash(); if (editor) grantB(s, "editor"); val f = seedForm(s, userA)
          val before = formStateOf(f)
          val w = recordingFs.written.size
          assertFormRefused(f, before, 404, "Panel not found", formRaced(k, f, user, deleteDashboard(s)), if (k == File) w + 1 else 0)
        }
      }
    }
  }

  "D9 keyed resend whose grant is revoked between admission and append" should {
    "be refused, not answered with the original row's replay, appending nothing" in {
      val s = seedDash(); grantB(s, "editor"); val f = seedForm(s, userA)
      val key = UUID.randomUUID().toString
      submitJson(f, userB, Some(key))._1.intValue shouldBe 201
      val before = settled(f)
      raceGuard.arm(FormSubmit, probeOf(f))(revokeB(s))
      val (code, body) = submitJson(f, userB, Some(key))
      raceGuard.fired shouldBe true
      raceGuard.probeOutcomes shouldBe Vector("55P03")
      withClue(body) { code.intValue shouldBe 404; messageOf(body) shouldBe "Panel not found" }
      settled(f) shouldBe before
      rowCount(f) shouldBe 1
    }
  }

  "a form submit that is not raced" should {
    "still store its object and leave it (so the object-removal assertions above can fail)" in {
      val s = seedDash(); val f = seedForm(s, userA)
      val w = recordingFs.written.size
      submitFile(f, userA)._1.intValue shouldBe 201
      recordingFs.written.size shouldBe w + 1
      recordingFs.deleted.asScala.toSet should not contain recordingFs.written.asScala.last
    }
  }

  // ---- patch-set inheritance: apply reaches D7 through DashboardService.update ----

  "a patch-set dashboard update by an editor" should {
    def apply(s: DashSeed) = send(HttpMethods.POST, "/api/patch-sets/apply", userB,
      Some(s"""{"edits":[{"target":{"kind":"dashboard","id":"${s.dashboard}"},"op":"update","patch":{"name":"viaPatchSet"}}]}"""))

    "land when the grant is unchanged (GUARD: so the refusal below can fail)" in {
      val s = seedDash(); grantB(s, "editor")
      val (code, body) = apply(s)
      withClue(body)(code.isSuccess shouldBe true)
      queryStrings(s"SELECT name FROM dashboards WHERE id='${s.dashboard}'").head shouldBe "viaPatchSet"
    }

    "be refused with nothing written when the grant is revoked at the guard, as a 200 carrying the failure" in {
      val s = seedDash(); grantB(s, "editor")
      val before = stateOf(s)
      raceGuard.arm(DashboardPatch)(revokeB(s))
      val (code, body) = apply(s)
      raceGuard.fired shouldBe true
      stateOf(s) shouldBe before
      // The patch-set route reports a refused edit in the body, not as an error status.
      withClue(body) { code.intValue shouldBe 200; body.parseJson.asJsObject.fields("failure") shouldBe JsString("Dashboard not found") }
    }
  }
}
