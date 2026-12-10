package com.helio.services.ask

import com.helio.api.JsonProtocols
import com.helio.api.protocols.ask.AskQuestionResponse
import com.helio.domain.model._
import com.helio.infrastructure.ai.{ClaudeApiContentBlock, ClaudeApiToolRequest, ClaudeModelCatalog}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.AskScript._
import com.helio.testsupport.{AskApiHarness, ScriptedTransport}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpMethods, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.ExecutionContext

/** HEL-2031: the panel-scoped ask (`POST /api/dashboards/:id/panels/:panelId/ask`). Access is the dashboard ask's, the tool
 *  scope is exactly ONE Output through ONE panel, re-resolved on every tool call; every refusal is the dashboard's one 404. */
class AskPanelScopeSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll with AskApiHarness {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  override protected def harnessEc: ExecutionContext     = typedSystem.executionContext
  override protected def apiSystem: ActorSystem[Nothing] = typedSystem

  private var owner, viewerOnly, editorOnly, pipeEditor, stranger, publicStranger: String = _
  private var pid, pid2: String                                                          = _
  private var rev, other, gone: Output                                                   = _
  private var board, otherBoard, publicDash: String                                      = _
  private var panelRev, panelOther, panelText, panelGone, panelElsewhere, panelPublic: String = _
  private var haikuApi, sonnetApi: Route                                                 = _

  override def beforeAll(): Unit = {
    super.beforeAll(); startHarness()
    owner = seedUser("owner"); viewerOnly = seedUser("beta"); editorOnly = seedUser("beta"); pipeEditor = seedUser("beta")
    stranger = seedUser("beta"); publicStranger = seedUser("beta")
    pid = seedPipelineWithOutput(owner, "table")._1
    pid2 = seedPipelineWithOutput(owner, "table")._1
    rev = addOutput(pid, owner, "Revenue", OutputKind.Table, regionSchema)
    gone = addOutput(pid, owner, "Gone", OutputKind.Table, regionSchema)
    other = addOutput(pid2, owner, "Other", OutputKind.Table, regionSchema)
    seedRows(pid, Seq(regionRow("east", 10), regionRow("east", 20), regionRow("west", 30)))
    seedRows(pid2, Seq(regionRow("north", 5)))
    board = seedBoard(owner)
    panelRev = seedBoardPanel(board, owner, rev.id.value, "Revenue panel")
    panelOther = seedBoardPanel(board, owner, other.id.value, "Other panel")
    panelText = seedTextPanel(board, owner)
    // Deleting an Output cascades its panels (V94), so a removed Output's panel is simply an unknown panel id.
    panelGone = seedBoardPanel(board, owner, gone.id.value, "Gone panel")
    awaitDb(db.run(sqlu"DELETE FROM outputs WHERE id = ${gone.id.value}"))
    otherBoard = seedBoard(owner)
    panelElsewhere = seedBoardPanel(otherBoard, owner, rev.id.value, "Elsewhere")
    publicDash = seedBoard(owner); panelPublic = seedBoardPanel(publicDash, owner, rev.id.value, "Public panel"); publicBoard(publicDash)
    grantBoard(board, viewerOnly, "viewer"); grantBoard(board, editorOnly, "editor"); grantBoard(board, pipeEditor, "viewer")
    grantPipeline(pid, pipeEditor, "editor")
    haikuApi = buildAskApi(ClaudeModelCatalog.HaikuId); sonnetApi = buildAskApi(ClaudeModelCatalog.SonnetId)
  }

  override def afterAll(): Unit = { stopHarness(); super.afterAll() }

  private def seedTextPanel(dashId: String, ownerId: String): String = {
    val panelId = UUID.randomUUID().toString
    awaitDb(db.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
               VALUES ($panelId, $dashId, 'Text panel', $ownerId, now(), now(),
                       '{"background":"transparent","color":"inherit","transparency":0.0}', 'text', ${ownerId}::uuid)"""
    ))
    panelId
  }

  private def script(steps: Step*): ScriptedTransport = { val t = new ScriptedTransport(steps.toVector); switch.current = t; t }
  private val plain: Step                              = _ => Seq(text("There is nothing to report."))
  private def panelPath(dash: String, panel: String)   = s"/api/dashboards/$dash/panels/$panel/ask"
  private def idArg(id: String): JsObject              = obj("outputId" -> JsString(id))
  private def notAvailable(id: String)                 = s"Output $id is not available to this question"

  private def post(api: Route, path: String, user: Option[String], body: String = """{"question":"What is the amount?"}""")(assertions: => Unit): Unit = {
    val req = HttpRequest(HttpMethods.POST, path, entity = HttpEntity(ContentTypes.`application/json`, body))
    user.fold(req)(askAuthed(req, _)) ~> api ~> check(assertions)
  }

  private def bodyOf(api: Route, path: String, user: String): (Int, String) = {
    var out: (Int, String) = null
    post(api, path, Some(user)) { out = (status.intValue, responseAs[String]) }
    out
  }

  private def askPanel(user: String, panel: String, steps: Vector[Step], dash: String = null): (Either[AskError, AskQuestionResponse], ScriptedTransport) = {
    val t = new ScriptedTransport(steps)
    (awaitDb(askService(t).ask(AskScope.PanelScope(Option(dash).getOrElse(board), panel), "How is revenue?", authUser(user))), t)
  }

  private def capture(ref: AtomicReference[Vector[(String, String, Boolean)]]): Step = r => { ref.set(lastResults(r)); Seq(text("Nothing found.")) }

  "probe (D1): why the Output route cannot serve the panel menu" should {
    "give a dashboard-only viewer 404 from the Output route and 200 from the panel route" in {
      script(plain)
      post(haikuApi, s"/api/outputs/${rev.id.value}/ask", Some(viewerOnly))(status shouldBe StatusCodes.NotFound)
      script(plain)
      post(haikuApi, panelPath(board, panelRev), Some(viewerOnly))(status shouldBe StatusCodes.OK)
    }
  }

  "the panel route access" should {
    "admit the owner, an editor and a viewer (dashboard-only) with 200" in {
      Seq(owner, editorOnly, viewerOnly).foreach { u =>
        script(plain)
        post(haikuApi, panelPath(board, panelRev), Some(u))(status shouldBe StatusCodes.OK)
      }
    }

    "give every refusal shape the one 404 body an unknown dashboard gets, with no model call and no charge" in {
      val t = script(plain)
      val unknown = bodyOf(haikuApi, panelPath(UUID.randomUUID().toString, panelRev), stranger)
      unknown._1 shouldBe 404
      val shapes = Seq(
        "stranger"                  -> (board, panelRev, stranger),
        "public-grant stranger"     -> (publicDash, panelPublic, publicStranger),
        "non-Output panel"          -> (board, panelText, owner),
        "removed Output's panel"    -> (board, panelGone, owner),
        "panel of another board"    -> (board, panelElsewhere, owner),
        "unknown panel"             -> (board, UUID.randomUUID().toString, owner),
        "non-Output panel (viewer)" -> (board, panelText, viewerOnly)
      )
      shapes.foreach { case (name, (d, p, u)) =>
        withClue(s"$name: ") { bodyOf(haikuApi, panelPath(d, p), u) shouldBe unknown }
      }
      t.hopCount shouldBe 0
      usageToday(stranger) shouldBe 0
    }

    "refuse a free-tier grantee with 403 TIER_FORBIDDEN and no model call" in {
      val free = seedUser("free"); grantBoard(board, free, "viewer")
      val t    = script(plain)
      post(haikuApi, panelPath(board, panelRev), Some(free)) {
        status shouldBe StatusCodes.Forbidden
        responseAs[JsObject].fields("code") shouldBe JsString("TIER_FORBIDDEN")
      }
      t.hopCount shouldBe 0
    }

    "charge a beta grantee the server default weight once, retry included" in {
      val u = seedUser("beta"); grantBoard(board, u, "viewer")
      val t = script(_ => Seq(text("It fell 99 percent.")), plain)
      post(sonnetApi, panelPath(board, panelRev), Some(u))(status shouldBe StatusCodes.OK)
      t.hopCount shouldBe 2
      usageToday(u) shouldBe 4
    }
  }

  "the panel tool scope" should {
    "list only the asked panel's Output and refuse another panel's Output id with no rows" in {
      val seen = new AtomicReference[Vector[(String, String, Boolean)]](Vector.empty)
      val (res, _) = askPanel(owner, panelRev, Vector(
        _ => Seq(toolUse("l", "list_board_outputs", obj()), toolUse("r", "get_output_rows", idArg(other.id.value)), toolUse("m", "get_output_rows", idArg(rev.id.value))),
        capture(seen)
      ))
      res.isRight shouldBe true
      val byId = seen.get.map(r => r._1 -> r).toMap
      byId("l")._2 should include(rev.id.value)
      byId("l")._2 should not include other.id.value
      byId("r")._3 shouldBe true
      byId("r")._2 shouldBe notAvailable(other.id.value)
      byId("m")._3 shouldBe false
    }

    "gate a filter to the asked panel's own controls, not a second panel's binding the same Output" in {
      val d      = seedBoard(owner)
      val plainP = seedBoardPanel(d, owner, rev.id.value, "plain")
      val filtP  = seedBoardPanel(d, owner, rev.id.value, "filtered", Some("""[{"id":"c1","kind":"dropdown","column":"region","label":"Region"}]"""))
      val filter = obj("outputId" -> JsString(rev.id.value), "filter" -> obj("column" -> JsString("region"), "value" -> JsString("east")))
      val seenPlain = new AtomicReference[Vector[(String, String, Boolean)]](Vector.empty)
      val seenFilt  = new AtomicReference[Vector[(String, String, Boolean)]](Vector.empty)
      askPanel(owner, plainP, Vector(_ => Seq(toolUse("f", "get_output_rows", filter)), capture(seenPlain)), dash = d)
      askPanel(owner, filtP, Vector(_ => Seq(toolUse("f", "get_output_rows", filter)), capture(seenFilt)), dash = d)
      seenPlain.get.head._3 shouldBe true
      seenFilt.get.head._3 shouldBe false
    }

    "turn hop 2 into an error once the panel is removed between hops" in {
      val d     = seedBoard(owner)
      val panel = seedBoardPanel(d, owner, rev.id.value)
      val seen  = new AtomicReference[Vector[(String, String, Boolean)]](Vector.empty)
      askPanel(owner, panel, Vector(
        _ => Seq(toolUse("a", "get_output_rows", idArg(rev.id.value))),
        r => { lastResults(r).head._3 shouldBe false; deletePanel(panel); Seq(toolUse("b", "get_output_rows", idArg(rev.id.value))) },
        capture(seen)
      ), dash = d)
      seen.get.head._3 shouldBe true
      seen.get.head._2 shouldBe notAvailable(rev.id.value)
    }

    "pin only for an owner or an editor of the pipeline" in {
      def cited(r: ClaudeApiToolRequest): Seq[ClaudeApiContentBlock] = {
        val c = citations(lastResults(r).head._2).find(_.fields("field") == JsString("amount")).get
        Seq(text(s"An amount is ${c.fields("value")} [${c.fields("id").convertTo[String]}]."))
      }
      val steps: Vector[Step] = Vector(_ => Seq(toolUse("r", "get_output_rows", idArg(rev.id.value))), cited)
      askPanel(owner, panelRev, steps)._1.toOption.get.pin should not be None
      askPanel(pipeEditor, panelRev, steps)._1.toOption.get.pin should not be None
      askPanel(viewerOnly, panelRev, steps)._1.toOption.get.pin shouldBe None
      askPanel(editorOnly, panelRev, steps)._1.toOption.get.pin shouldBe None
    }
  }
}
