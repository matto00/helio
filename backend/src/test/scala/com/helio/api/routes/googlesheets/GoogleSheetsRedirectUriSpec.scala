package com.helio.api.routes.googlesheets

import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Directives._
import org.scalatest.BeforeAndAfterEach
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.util.concurrent.ConcurrentLinkedQueue
import scala.jdk.CollectionConverters.CollectionHasAsScala

/** HEL-492 change request 2: the consent URL and the code exchange use ONE redirect URI. The env value may carry trailing
 *  whitespace (a pasted secret or CD variable); Google refuses the exchange unless both legs send identical values. The real
 *  production token client runs here, pointed at a local server that records the form it receives. */
class GoogleSheetsRedirectUriSpec extends AnyWordSpec with Matchers with ScalaFutures with GoogleSheetsGrantFixture with BeforeAndAfterEach {

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(10, Seconds))

  private val forms                       = new ConcurrentLinkedQueue[Map[String, String]]()
  private var binding: Http.ServerBinding = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    val route = path("token") {
      post {
        entity(as[String]) { body =>
          forms.add(Uri./.withQuery(Uri.Query(body)).query().toMap)
          complete(
            HttpResponse(
              StatusCodes.OK,
              entity = HttpEntity(
                ContentTypes.`application/json`,
                s"""{"access_token":"a","refresh_token":"r","expires_in":3600,"scope":"https://www.googleapis.com/auth/spreadsheets.readonly"}"""
              )
            )
          )
        }
      }
    }
    binding = Http(system).newServerAt("127.0.0.1", 0).bind(route).futureValue
  }

  override def afterAll(): Unit = {
    binding.unbind().futureValue
    super.afterAll()
  }

  override def beforeEach(): Unit = { cleanDb(); forms.clear() }

  "A redirect URI configured with trailing whitespace" should {
    "be sent trimmed and identical in the consent URL and in the code exchange" in {
      val r = buildRoutes(
        redirect = Some(RedirectUri + "\n"),
        realClientEndpoint = Some(s"http://127.0.0.1:${binding.localAddress.getPort}/token")
      )
      val state = Post("/api/google-sheets/oauth/start").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> r ~> check {
        status shouldBe StatusCodes.OK
        val url = Uri(responseAs[String].parseJson.asJsObject.fields("authorizationUrl").convertTo[String])
        url.query().get("redirect_uri") shouldBe Some(RedirectUri)
        url.query().toMap("state")
      }
      Get(callbackPath(state)).addHeader(sessionCookie(sessionA)) ~> r ~> check {
        header("Location").get.value() shouldBe "https://app.helio.test/home?googleSheets=connected"
      }
      forms.asScala.toSeq.map(_("redirect_uri")) shouldBe Seq(RedirectUri)
    }
  }
}
