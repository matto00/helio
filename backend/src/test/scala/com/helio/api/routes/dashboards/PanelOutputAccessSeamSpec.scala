package com.helio.api.routes.dashboards

import com.helio.testsupport.{Caller, PanelOutputStandingFixture}
import spray.json._

import java.nio.file.{Files, Paths}
import scala.collection.mutable

/** HEL-1863 seam: the REAL panel-list response for a dashboard with one removed Output panel and one live panel is
 *  committed at `shared-test-fixtures/panel-output-access/removed-panel-list.json`, and the web client parses that exact file
 *  through both list decoders. Ids are normalised to ordinals and times to a constant; no owner, grantee or user id appears.
 *  Regenerate with `HEL1863_WRITE_FIXTURE=1 sbt "testOnly *PanelOutputAccessSeamSpec"`. */
class PanelOutputAccessSeamSpec extends PanelOutputStandingFixture {

  private val fixturePath = Paths.get("../shared-test-fixtures/panel-output-access/removed-panel-list.json")
  private val Uuid        = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}".r
  private val Instant     = """"\d{4}-\d{2}-\d{2}T[0-9:.]+Z"""".r

  private def normalise(body: String): JsValue = {
    val ordinals = mutable.LinkedHashMap.empty[String, String]
    val ids      = Uuid.replaceAllIn(body, m => ordinals.getOrElseUpdate(m.matched, s"id-${ordinals.size + 1}"))
    Instant.replaceAllIn(ids, "\"2026-01-01T00:00:00Z\"").parseJson
  }

  "the panel-list response for a removed Output panel" should {
    "equal the committed seam fixture and carry no user, owner or grant id" in {
      reset()
      val dash = seedDashboard(userA, "Board")
      grant("dashboard", dash, userB, "editor")
      val bPipe = seedPipeline(userB, "src-b")
      val aPipe = seedPipeline(userA, "src-a")
      seedPanel(dash, userB, seedOutput(bPipe, userB, "table"), teamControl)
      seedPanel(dash, userA, seedOutput(aPipe, userA, "table"), "[]")
      revoke("dashboard", dash, userB)
      grant("dashboard", dash, userC, "viewer")
      // A viewer's list: the owner's view carries owner ids by existing design, a viewer's carries none.
      val (code, body) = fetch(Caller.User(userC), s"/api/dashboards/$dash/panels")
      code shouldBe 200
      Seq(userA, userB, userC).foreach(u => body should not include u)
      val actual = normalise(body)
      if (sys.env.contains("HEL1863_WRITE_FIXTURE")) {
        Files.createDirectories(fixturePath.getParent)
        Files.writeString(fixturePath, actual.prettyPrint + "\n")
      }
      Files.exists(fixturePath) shouldBe true
      actual shouldBe Files.readString(fixturePath).parseJson
      actual.asJsObject.fields("items").asInstanceOf[JsArray].elements.count(_.asJsObject.fields.get("outputAccess").contains(JsString("removed"))) shouldBe 1
    }
  }
}
