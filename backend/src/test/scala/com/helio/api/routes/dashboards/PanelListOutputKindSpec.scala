package com.helio.api.routes.dashboards

import com.helio.testsupport.{Caller, PanelOutputStandingFixture, StandingWorld}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-2048: `GET /api/dashboards/:id/panels` tells each live Output panel's kind (`outputKind`), for every audience
 *  the route admits, and adds nothing else. Real route tree over the NOBYPASSRLS app pool and the privileged pool.
 *
 *  The per-audience key sets below are LITERAL, written here by hand and never derived from the response under test:
 *  the owner of the dashboard and the panel's own creator also get `ownerId` and `meta.createdBy`; an anonymous,
 *  share-token or non-owner grantee does not. Every audience's set is its base set plus `outputKind` and nothing more
 *  (no Output name, pipeline id or owner id). */
class PanelListOutputKindSpec extends PanelOutputStandingFixture {

  private def list(caller: Caller, w: StandingWorld): (Int, String) = fetch(caller, s"/api/dashboards/${w.dashboard}/panels")

  private def items(caller: Caller, w: StandingWorld): Map[String, JsObject] = {
    val (code, body) = list(caller, w)
    withClue(body)(code shouldBe 200)
    json(body).fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject).map(o => o.fields("id").convertTo[String] -> o).toMap
  }

  private def addTextPanel(w: StandingWorld): String = {
    val id = UUID.randomUUID().toString
    await(superDb.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
             VALUES ($id, ${w.dashboard}, 'Notes', $userA, now(), now(),
                     '{"background":"transparent","color":"inherit","transparency":0.0}', 'text', $userA::uuid)"""
    ))
    id
  }

  private val Base        = Set("appearance", "config", "dashboardId", "dataAsOf", "id", "meta", "title", "type")
  private val BaseMeta    = Set("createdAt", "lastUpdated")
  private val OwnerExtra  = Set("ownerId")
  private val OwnerMeta   = Set("createdBy")

  "the panel list" should {
    "carry each live Output panel's kind and none on a text panel (owner)" in {
      val w    = seedStandingWorld()
      val text = addTextPanel(w)
      val got  = items(Caller.User(userA), w)
      got(w.tablePanel).fields("outputKind") shouldBe JsString("table")
      got(w.metricPanel).fields("outputKind") shouldBe JsString("metric")
      got(w.insightPanel).fields("outputKind") shouldBe JsString("insight")
      got(w.ownPanel).fields("outputKind") shouldBe JsString("table")
      got(text).fields.contains("outputKind") shouldBe false
    }

    "give every audience exactly its base key set plus outputKind (literal sets)" in {
      val w = seedStandingWorld(); grantPublicViewer(w.dashboard)
      val share = newShareLink(w.dashboard)
      // (audience, caller, the panel's keys, the panel's meta keys); tablePanel was created by B, ownPanel by A.
      val cases = Seq(
        ("owner A", Caller.User(userA), w.tablePanel, Base ++ OwnerExtra + "outputKind", BaseMeta ++ OwnerMeta),
        ("creator B", Caller.User(userB), w.tablePanel, Base ++ OwnerExtra + "outputKind", BaseMeta ++ OwnerMeta),
        ("viewer grantee C", Caller.User(userC), w.tablePanel, Base + "outputKind", BaseMeta),
        ("share token", share, w.tablePanel, Base + "outputKind", BaseMeta),
        ("anonymous public", Caller.Anonymous, w.tablePanel, Base + "outputKind", BaseMeta),
        ("creator B on A's own panel", Caller.User(userB), w.ownPanel, Base + "outputKind", BaseMeta),
        ("share token on A's own panel", share, w.ownPanel, Base + "outputKind", BaseMeta)
      )
      cases.foreach { case (who, caller, panel, keys, metaKeys) =>
        withClue(s"$who: ") {
          val item = items(caller, w)(panel)
          item.fields.keySet shouldBe keys
          item.fields("meta").asJsObject.fields.keySet shouldBe metaKeys
          item.fields("outputKind") shouldBe JsString("table")
        }
      }
    }

    "carry no outputKind on a removed Output panel, while a live panel keeps it" in {
      val w = seedStandingWorld(); revoke("dashboard", w.dashboard, userB)
      for (caller <- Seq(Caller.User(userA), Caller.User(userC))) {
        val got = items(caller, w)
        got(w.tablePanel).fields("outputAccess") shouldBe JsString("removed")
        got(w.tablePanel).fields.contains("outputKind") shouldBe false
        got(w.ownPanel).fields("outputKind") shouldBe JsString("table")
      }
    }

    "still answer a stranger 404" in {
      val w = seedStandingWorld()
      val private404 = seedDashboard(userA, "Private")
      fetch(Caller.User(userC), s"/api/dashboards/$private404/panels")._1 shouldBe 404
      withClue("the standing world's viewer still reads: ")(list(Caller.User(userC), w)._1 shouldBe 200)
    }

    "ignore outputKind on a panel update and keep reporting the Output's real kind" in {
      val w = seedStandingWorld()
      val patch = req(HttpMethods.PATCH, s"/api/panels/${w.tablePanel}", userA, Some("""{"title":"renamed","outputKind":"chart"}"""))
      patch ~> routes ~> check { response.status.isSuccess() shouldBe true }
      items(Caller.User(userA), w)(w.tablePanel).fields("outputKind") shouldBe JsString("table")
      panelRowsMentioning("outputKind") shouldBe 0
    }
  }
}
