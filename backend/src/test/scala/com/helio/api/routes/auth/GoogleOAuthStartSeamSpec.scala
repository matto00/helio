package com.helio.api.routes.auth

import com.helio.api.JsonProtocols
import com.helio.api.http.AuthDirectives
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.OutputInsightApiHarness
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader, `Set-Cookie`}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-1857 task 1.0/1.1: `POST /api/auth/google/start` through the REAL composed `ApiRoutes` tree. At HEAD (before the route
 *  exists, i.e. on the pre-change tree 17e458bdb) a signed-out POST falls through to the `authenticate` branch, which is why the web client treats a `401` from it as
 *  "older server" (see design.md D0). */
class GoogleOAuthStartSeamSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with OutputInsightApiHarness {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  override protected def apiSystem: ActorSystem[Nothing] = typedSystem
  override protected def harnessEc: ExecutionContext     = typedSystem.executionContext

  override def beforeAll(): Unit = {
    super.beforeAll()
    startInsightApi()
  }

  override def afterAll(): Unit = {
    stopHarness()
    super.afterAll()
  }

  private def states(): Int = awaitDb(db.run(sql"SELECT count(*) FROM oauth_states".as[Int].head))

  private def csrf = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)

  "POST /api/auth/google/start through the full tree" should {
    "answer a signed-out caller with 200, the consent URL and a binding cookie" in {
      val before = states()
      HttpRequest(HttpMethods.POST, "/api/auth/google/start").addHeader(csrf) ~> api ~> check {
        info(s"status of a signed-out start with this change: ${response.status.intValue} (401 on the pre-change tree 17e458bdb, see evidence/red-1-assertion-red.txt)")
        response.status.intValue shouldBe 200
        responseAs[JsObject].fields("authorizationUrl").convertTo[String] should startWith("https://accounts.google.com/o/oauth2/v2/auth?")
        header[`Set-Cookie`].map(_.cookie.name) shouldBe Some("helio_oauth_binding")
      }
      states() shouldBe before + 1
    }

    "be refused with a session cookie but no CSRF header, and issue no state" in {
      val before = states()
      HttpRequest(HttpMethods.POST, "/api/auth/google/start").addHeader(Cookie("helio_session" -> "anything")) ~> api ~> check {
        response.status.intValue shouldBe 403
      }
      states() shouldBe before
    }
  }
}
