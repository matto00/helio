package com.helio.api.routes.dashboards

import com.helio.testsupport.{Caller, PanelOutputStandingFixture, StandingWorld}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import spray.json._

/** HEL-1863: a panel's bound Output is served only while its CREATOR still holds edit standing on the dashboard AND on the
 *  Output's pipeline. Every panel read path, through the real route tree on the NOBYPASSRLS app pool and the
 *  `helio_privileged` pool (prod-shaped roles), for the owner, a viewer, a share-link holder and an anonymous public viewer.
 *
 *  Users: A owns the dashboard, B created the Outputs (a dashboard editor), C is a dashboard viewer. */
class PanelOutputStandingRoutesSpec extends PanelOutputStandingFixture {

  private val Removed = "outputAccess"

  private def d(w: StandingWorld) = s"/api/dashboards/${w.dashboard}/panels"

  /** (label, path, whether the live answer is the empty-page 200 degrade) for every per-panel route on B's panels. */
  private def perPanel(w: StandingWorld): Seq[(String, String)] = Seq(
    "rows"                -> s"${d(w)}/${w.tablePanel}/rows",
    "filter-capabilities" -> s"${d(w)}/${w.tablePanel}/filter-capabilities",
    "distinct-values"     -> s"${d(w)}/${w.tablePanel}/distinct-values?column=team",
    "output-meta"         -> s"${d(w)}/${w.tablePanel}/output-meta",
    "provenance"          -> s"${d(w)}/${w.tablePanel}/provenance",
    "history"             -> s"${d(w)}/${w.metricPanel}/history",
    "insight"             -> s"${d(w)}/${w.insightPanel}/insight"
  )

  private def rowCount(body: String): Int = json(body).fields("items").asInstanceOf[JsArray].elements.size

  private def panelItem(caller: Caller, w: StandingWorld, panelId: String): JsObject = {
    val (code, body) = fetch(caller, d(w))
    code shouldBe 200
    json(body).fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject).find(_.fields("id") == JsString(panelId)).get
  }

  /** Every route answers as a live panel: 200s with data. */
  private def assertLive(caller: Caller, w: StandingWorld, who: String): Unit = withClue(s"live as $who: ") {
    perPanel(w).foreach { case (label, path) =>
      val (code, body) = fetch(caller, path)
      withClue(s"$label $body")(code shouldBe 200)
      if (label == "rows") rowCount(body) shouldBe 2
    }
    val item = panelItem(caller, w, w.tablePanel)
    item.fields.contains(Removed) shouldBe false
    item.fields.contains("dataAsOf") shouldBe true
  }

  /** Every route withholds: rows is the empty page, the others the unresolvable-Output 404. */
  private def assertRemoved(caller: Caller, w: StandingWorld, who: String): Unit = withClue(s"removed as $who: ") {
    perPanel(w).foreach { case (label, path) =>
      val (code, body) = fetch(caller, path)
      if (label == "rows") {
        withClue(s"$label $body") { code shouldBe 200; rowCount(body) shouldBe 0; json(body).fields("total") shouldBe JsNumber(0) }
      } else withClue(s"$label $body") { code shouldBe 404; body should include("Output not found") }
    }
    val item = panelItem(caller, w, w.tablePanel)
    item.fields(Removed) shouldBe JsString("removed")
    item.fields.contains("dataAsOf") shouldBe false
    panelItem(caller, w, w.ownPanel).fields.contains(Removed) shouldBe false
  }

  private def callers(w: StandingWorld, publicToo: Boolean): Seq[(String, Caller)] = {
    val base = Seq("owner" -> Caller.User(userA), "viewer" -> Caller.User(userC), "share link" -> newShareLink(w.dashboard))
    if (publicToo) base :+ ("anonymous public" -> Caller.Anonymous) else base
  }

  "a panel whose creator holds standing" should {
    "serve every route to the owner, a viewer, a share-link holder and a public viewer" in {
      val w = seedStandingWorld(); grantPublicViewer(w.dashboard)
      callers(w, publicToo = true).foreach { case (who, c) => assertLive(c, w, who) }
    }
    "keep the owner's own Output live whatever grants exist" in {
      val w = seedStandingWorld(); revoke("dashboard", w.dashboard, userB)
      fetch(Caller.User(userA), s"${d(w)}/${w.ownPanel}/rows")._1 shouldBe 200
      panelItem(Caller.User(userA), w, w.ownPanel).fields.contains(Removed) shouldBe false
    }
  }

  "revoking the creator's dashboard grant" should {
    "withhold every route from the owner, a viewer and a share-link holder" in {
      val w = seedStandingWorld(); revoke("dashboard", w.dashboard, userB)
      callers(w, publicToo = false).foreach { case (who, c) => assertRemoved(c, w, who) }
    }
    "restore every route when the creator is granted editor again" in {
      val w = seedStandingWorld(); revoke("dashboard", w.dashboard, userB)
      assertRemoved(Caller.User(userA), w, "owner")
      grant("dashboard", w.dashboard, userB, "editor")
      callers(w, publicToo = false).foreach { case (who, c) => assertLive(c, w, who) }
    }
    "withhold from an anonymous public viewer on a public dashboard (a public grant never keeps it live)" in {
      val w = seedStandingWorld(); grantPublicViewer(w.dashboard); revoke("dashboard", w.dashboard, userB)
      callers(w, publicToo = true).foreach { case (who, c) => assertRemoved(c, w, who) }
    }
  }

  "downgrading the creator to viewer" should {
    "withhold every route (a viewer grant never counts)" in {
      val w = seedStandingWorld(); setRole("dashboard", w.dashboard, userB, "viewer")
      callers(w, publicToo = false).foreach { case (who, c) => assertRemoved(c, w, who) }
    }
  }

  "revoking the creator's pipeline grant" should {
    "withhold the Output on a dashboard the creator owns" in {
      reset()
      val dash  = seedDashboard(userB, "B board")
      val cPipe = seedPipeline(userC, "src-c")
      grant("pipeline", cPipe, userB, "editor")
      val out   = seedOutput(cPipe, userB, "table")
      seedRows(cPipe, Seq(("East", "a", 1)))
      val panel = seedPanel(dash, userB, out, teamControl)
      val (liveCode, liveBody) = fetch(Caller.User(userB), s"/api/dashboards/$dash/panels/$panel/rows")
      liveCode shouldBe 200; rowCount(liveBody) shouldBe 1
      revoke("pipeline", cPipe, userB)
      val (code, body) = fetch(Caller.User(userB), s"/api/dashboards/$dash/panels/$panel/rows")
      code shouldBe 200; rowCount(body) shouldBe 0
      fetch(Caller.User(userB), s"/api/dashboards/$dash/panels/$panel/output-meta")._1 shouldBe 404
      grant("pipeline", cPipe, userB, "editor")
      rowCount(fetch(Caller.User(userB), s"/api/dashboards/$dash/panels/$panel/rows")._2) shouldBe 1
    }
  }

  "panel-status and dashboard-changes" should {
    def statusPanels(user: String, w: StandingWorld): (Set[String], Vector[String]) = {
      val (code, body) = fetch(Caller.User(user), s"/api/dashboards/${w.dashboard}/panel-status")
      code shouldBe 200
      val o = json(body)
      (o.fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("panelId").convertTo[String]).toSet,
       o.fields("sources").asInstanceOf[JsArray].elements.map(_.convertTo[String]))
    }
    def changeOutputs(user: String, w: StandingWorld): Set[String] = {
      val (code, body) = fetch(Caller.User(user), s"/api/dashboard-changes?ids=${w.dashboard}")
      code shouldBe 200
      json(body).fields("items").asInstanceOf[JsArray].elements.head.asJsObject.fields("outputs").asInstanceOf[JsArray]
        .elements.map(_.asJsObject.fields("outputId").convertTo[String]).toSet
    }

    "report the creator's panel while live and omit it, its sources and its Output after the revoke" in {
      val w = seedStandingWorld()
      for (u <- Seq(userA, userC)) {
        val (items, sources) = statusPanels(u, w)
        items should contain(w.tablePanel); sources should contain(w.sourceName)
        changeOutputs(u, w) should contain(w.tableOutput)
      }
      revoke("dashboard", w.dashboard, userB)
      for (u <- Seq(userA, userC)) {
        val (items, sources) = statusPanels(u, w)
        items should not contain w.tablePanel
        items should contain(w.ownPanel)
        sources should not contain w.sourceName
        val outs = changeOutputs(u, w)
        outs should not contain w.tableOutput
      }
    }
  }

  "a panel write carrying outputAccess" should {
    "store nothing, and the next list reflects live standing only" in {
      val w = seedStandingWorld()
      val patch = req(HttpMethods.PATCH, s"/api/panels/${w.tablePanel}", userA, Some("""{"title":"renamed","outputAccess":"removed"}"""))
      patch ~> routes ~> check { response.status.isSuccess() shouldBe true }
      panelItem(Caller.User(userA), w, w.tablePanel).fields.contains(Removed) shouldBe false
      revoke("dashboard", w.dashboard, userB)
      panelItem(Caller.User(userA), w, w.tablePanel).fields(Removed) shouldBe JsString("removed")
      panelRowsMentioning("outputAccess") shouldBe 0
    }

    "store nothing from a create, and the new panel and the live panels list without a marker" in {
      val w = seedStandingWorld()
      val create = req(
        HttpMethods.POST, "/api/panels", userA,
        Some(s"""{"dashboardId":"${w.dashboard}","title":"made","type":"markdown","config":{"content":"x"},"outputAccess":"removed"}""")
      )
      create ~> routes ~> check { withClue(responseAs[String])(response.status.isSuccess() shouldBe true) }
      val items = json(fetch(Caller.User(userA), d(w))._2).fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject)
      items.exists(_.fields("title") == JsString("made")) shouldBe true
      items.exists(_.fields.contains(Removed)) shouldBe false
      panelRowsMentioning("outputAccess") shouldBe 0
    }

    "store nothing from a batch update, and the next list shows no marker while the creator is live" in {
      val w = seedStandingWorld()
      val batch = req(
        HttpMethods.POST, "/api/panels/updateBatch", userA,
        Some(s"""{"fields":["title"],"panels":[{"id":"${w.tablePanel}","title":"batched","outputAccess":"removed"}]}""")
      )
      batch ~> routes ~> check { withClue(responseAs[String])(response.status.isSuccess() shouldBe true) }
      val item = panelItem(Caller.User(userA), w, w.tablePanel)
      item.fields("title") shouldBe JsString("batched")
      item.fields.contains(Removed) shouldBe false
      panelRowsMentioning("outputAccess") shouldBe 0
    }
  }
}
