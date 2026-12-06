package com.helio.api.routes.dashboards

import com.helio.api.JsonProtocols
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.OutputInsightApiHarness
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{`Access-Control-Request-Headers`, `Access-Control-Request-Method`, Origin, RawHeader}
import org.apache.pekko.http.scaladsl.model.headers.HttpOrigin
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}
import scala.concurrent.ExecutionContext

/** HEL-1861: the share token may travel in the `X-Share-Token` header (name read from the shared seam fixture) on every
 *  public dashboard route; the header wins over `?token=`, an empty header is absent, the query stays a fallback, and
 *  the CORS preflight admits the header. Runs through `ApiRoutes`' own wiring. */
class ShareTokenHeaderRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll with OutputInsightApiHarness {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  override protected def apiSystem: ActorSystem[Nothing] = typedSystem
  override protected def harnessEc: ExecutionContext     = typedSystem.executionContext

  private val headerName: String =
    JsonParser(Files.readString(Paths.get("../shared-test-fixtures/share-token-header/header.json")))
      .asJsObject.fields("headerName").asInstanceOf[JsString].value

  private var owner: String = _

  override def beforeAll(): Unit = { super.beforeAll(); startInsightApi(); owner = seedUser() }
  override def afterAll(): Unit  = { stopHarness(); super.afterAll() }

  /** A PRIVATE dashboard (no public viewer grant) with a share token. */
  private def seedPrivateDashboard(): (String, String) = {
    val dashId = newId()
    awaitDb(db.run(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($dashId, 'Dash', $owner, now(), now(),
                     '{"background":"transparent","gridBackground":"transparent"}',
                     '{"lg":[],"md":[],"sm":[],"xs":[]}', ${owner}::uuid)"""
    ))
    val token = "hdr-share-" + newId()
    awaitDb(db.run(sqlu"""INSERT INTO share_tokens (dashboard_id, user_id, token_hash) VALUES ($dashId, ${owner}::uuid, ${TokenHashing.sha256Hex(token)})"""))
    (dashId, token)
  }

  private def get(uri: String, headers: (String, String)*): HttpRequest =
    headers.foldLeft(HttpRequest(HttpMethods.GET, uri))((r, h) => r.addHeader(RawHeader(h._1, h._2)))

  private def code(req: HttpRequest): Int = {
    var out = 0
    req ~> api ~> check { out = status.intValue }
    out
  }

  "The public dashboard routes" should {
    "authorize a valid share token sent in the header on a private dashboard" in {
      val (d, t) = seedPrivateDashboard()
      code(get(s"/api/dashboards/$d/panels", headerName -> t)) shouldBe 200
      code(get(s"/api/dashboards/$d/panels")) shouldBe 404
    }

    "let the header beat the query in both directions" in {
      val (d, t) = seedPrivateDashboard()
      code(get(s"/api/dashboards/$d/panels?token=wrong", headerName -> t)) shouldBe 200
      code(get(s"/api/dashboards/$d/panels?token=$t", headerName -> "wrong")) shouldBe 404
    }

    "treat an empty header as absent and fall back to the query" in {
      val (d, t) = seedPrivateDashboard()
      code(get(s"/api/dashboards/$d/panels?token=$t", headerName -> "")) shouldBe 200
      code(get(s"/api/dashboards/$d/panels", headerName -> "")) shouldBe 404
    }

    "keep accepting the query token alone" in {
      val (d, t) = seedPrivateDashboard()
      code(get(s"/api/dashboards/$d/panels?token=$t")) shouldBe 200
    }

    "read the header on every public sub-route (a valid token never 404s at the dashboard gate)" in {
      val (d, t) = seedPrivateDashboard()
      val p      = newId()
      // The panel does not exist, so a gate-passing request answers the resolver's 404 body, while a gate-failing one
      // answers "Dashboard not found": the body tells the two apart.
      Seq("rows", "filter-capabilities", "distinct-values?column=c", "output-meta", "history", "insight", "form-schema", "provenance").foreach { sub =>
        val uri = s"/api/dashboards/$d/panels/$p/$sub"
        var withHeader, without = ""
        get(uri, headerName -> t) ~> api ~> check { withHeader = responseAs[String] }
        get(uri) ~> api ~> check { without = responseAs[String] }
        withClue(s"[$sub] ")(without should include("Dashboard not found"))
        withClue(s"[$sub] ")(withHeader should not include "Dashboard not found")
      }
    }

    "admit the header in a CORS preflight from an allowed origin" in {
      val req = HttpRequest(HttpMethods.OPTIONS, "/api/dashboards/x/panels")
        .addHeader(Origin(HttpOrigin("http://localhost:5173")))
        .addHeader(`Access-Control-Request-Method`(HttpMethods.GET))
        .addHeader(`Access-Control-Request-Headers`(headerName.toLowerCase))
      req ~> api ~> check {
        status shouldBe StatusCodes.OK
        header("Access-Control-Allow-Headers").map(_.value.toLowerCase).getOrElse("") should include(headerName.toLowerCase)
      }
    }
  }
}
