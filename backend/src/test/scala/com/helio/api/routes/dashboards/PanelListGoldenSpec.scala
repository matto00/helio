package com.helio.api.routes.dashboards

import com.helio.testsupport.{Caller, PanelListGoldenWorld}
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2081: the panel list serves BYTE-IDENTICAL bodies to every caller however its Output and pipeline reads are
 *  batched. Goldens were captured from the resolver BEFORE the batching change (committed first) and are compared as exact
 *  strings with their status; nothing is normalised. Real route tree over the NOBYPASSRLS `helio_app_test` app pool and the
 *  `helio_privileged` pool (`TwoUserRlsApiFixture`), so the access rules run under row-level security.
 *
 *  Callers: owner A, creator and `editor` grantee B, `viewer` grantee C, share token, anonymous, and a stranger (C with no
 *  grant). Worlds: private with grants, public, B's grant revoked (HEL-1863: B's Outputs are `removed`), and the stranger
 *  cases. The seed makes the batched path visible in the bodies (non-null `dataAsOf`, non-empty `orphanedControlIds`, a
 *  live Output with no run, `removed` panels, the HEL-2048 `outputKind` and the HEL-2029 `dashboardBackground.canvas`), and a
 *  shape test fails if any of that goes missing, so a golden cannot pass vacuously. */
class PanelListGoldenSpec extends PanelListGoldenWorld {

  private val Path = s"/api/dashboards/$Dash/panels?limit=500"

  private def check(world: String, who: String, caller: Caller): (Int, String) = {
    val (code, body) = fetch(caller, Path)
    assertGolden(s"$world-$who", code, body)
    (code, body)
  }

  private def items(body: String): Vector[JsObject] =
    json(body).fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject)

  /** Each control's id -> `orphaned`, as the body reports it under `config.controls` (the resolver's orphan set). */
  private def orphanedFlags(item: JsObject): Map[String, Boolean] =
    item.fields("config").asJsObject.fields("controls").asInstanceOf[JsArray].elements.map(_.asJsObject).map { c =>
      c.fields("id").convertTo[String] -> c.fields("orphaned").convertTo[Boolean]
    }.toMap

  "the harness" should {
    "run the app pool as a NOBYPASSRLS, non-superuser role (and the privileged pool as BYPASSRLS)" in {
      val rows = await(superDb.run(
        sql"""SELECT rolname, rolbypassrls, rolsuper FROM pg_roles WHERE rolname IN ('helio_app_test', 'helio_privileged')
              ORDER BY rolname""".as[(String, Boolean, Boolean)]
      ))
      rows shouldBe Vector(("helio_app_test", false, false), ("helio_privileged", true, false))
    }
  }

  "the private world with grants" should {
    "serve every caller its golden body" in {
      seedGoldenWorld(public = false, bGrant = true, cGrant = true)
      val owner = check("w1-grants", "owner", Caller.User(userA))
      check("w1-grants", "creator-editor", Caller.User(userB))
      check("w1-grants", "viewer", Caller.User(userC))
      check("w1-grants", "share", shareCaller)
      check("w1-grants", "anonymous", Caller.Anonymous)._1 shouldBe 404

      // The goldens are not vacuous: each branch the batched read feeds is visible in the owner's body.
      val byId = items(owner._2).map(o => o.fields("id").convertTo[String] -> o).toMap
      byId(PnTableB).fields("dataAsOf") shouldBe JsString("2026-02-03T04:05:06Z")
      orphanedFlags(byId(PnTableB)) shouldBe Map("team-ctl" -> false, "ghost-ctl" -> true)
      byId(PnOwnA).fields("dataAsOf") shouldBe JsString("2026-01-02T03:04:05Z")
      byId(PnNoRunA).fields.get("dataAsOf") shouldBe None
      byId(PnText).fields.get("outputKind") shouldBe None
      byId(PnTableB).fields("outputKind") shouldBe JsString("table")
      byId(PnNoRunA).fields("outputKind") shouldBe JsString("chart")
      items(owner._2).flatMap(_.fields.get("outputAccess")) shouldBe empty
      json(owner._2).fields("dashboardBackground").asJsObject.fields.contains("canvas") shouldBe true
    }
  }

  "the public world" should {
    "serve an anonymous visitor and a share-token holder their golden bodies" in {
      seedGoldenWorld(public = true, bGrant = true, cGrant = true)
      check("w2-public", "anonymous", Caller.Anonymous)._1 shouldBe 200
      check("w2-public", "share", shareCaller)._1 shouldBe 200
    }
  }

  "the revoked-creator world (HEL-1863)" should {
    "serve every caller its golden body, with B's Outputs removed for all of them" in {
      seedGoldenWorld(public = false, bGrant = false, cGrant = true)
      val owner = check("w3-revoked", "owner", Caller.User(userA))
      check("w3-revoked", "revoked-creator", Caller.User(userB))._1 shouldBe 404
      val viewer = check("w3-revoked", "viewer", Caller.User(userC))
      val share  = check("w3-revoked", "share", shareCaller)
      check("w3-revoked", "anonymous", Caller.Anonymous)._1 shouldBe 404

      for ((who, (code, body)) <- Seq("owner" -> owner, "viewer" -> viewer, "share" -> share)) withClue(s"$who: ") {
        code shouldBe 200
        val byId = items(body).map(o => o.fields("id").convertTo[String] -> o).toMap
        Seq(PnTableB, PnMetricB, PnInsightB).foreach { id =>
          byId(id).fields("outputAccess") shouldBe JsString("removed")
          byId(id).fields.get("dataAsOf") shouldBe None
          byId(id).fields.get("outputKind") shouldBe None
        }
        byId(PnOwnA).fields.get("outputAccess") shouldBe None
        byId(PnOwnA).fields("dataAsOf") shouldBe JsString("2026-01-02T03:04:05Z")
      }
    }

    "read nothing about a removed panel's Output or pipeline, and does read the live ones (batch id-set)" in {
      seedGoldenWorld(public = false, bGrant = false, cGrant = true)
      stmtLog.clear()
      fetch(Caller.User(userA), Path)._1 shouldBe 200
      val texts = stmtLog.snapshot().map(_.sql)
      texts should not be empty
      (RemovedWhenBRevoked :+ PipeB).foreach { id =>
        withClue(s"removed id $id appears in a statement: ") { texts.exists(_.contains(id)) shouldBe false }
      }
      Seq(OutOwnA, OutNoRunA, PipeA, PipeNoRun).foreach { id =>
        withClue(s"live id $id is never read: ") { texts.exists(_.contains(id)) shouldBe true }
      }
    }
  }

  "the stranger cases" should {
    "answer a signed-in non-grantee 404 on a private dashboard" in {
      seedGoldenWorld(public = false, bGrant = true, cGrant = false)
      check("w4-stranger", "stranger", Caller.User(userC))._1 shouldBe 404
    }

    "answer a signed-in non-grantee 404 on a public dashboard, and serve an anonymous visitor the golden body" in {
      seedGoldenWorld(public = true, bGrant = false, cGrant = false)
      check("w5-public-stranger", "stranger", Caller.User(userC))._1 shouldBe 404
      check("w5-public-stranger", "anonymous", Caller.Anonymous)._1 shouldBe 200
    }
  }

  "the golden files" should {
    "all have existed before this run (a missing golden is written and fails here)" in {
      generated.toArray.toVector shouldBe Vector.empty
    }
  }
}
