package com.helio.api.routes.googlesheets

import com.helio.services.googlesheets.{GoogleTokenClient, GoogleTokenException, GoogleTokenGrant}
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Directives._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.time.{Seconds, Span}

import java.util.concurrent.ConcurrentLinkedQueue
import scala.jdk.CollectionConverters._

/** HEL-492 task 5.3 and C4: the real HTTP legs of [[GoogleTokenClient]] against a local stub token endpoint. */
class GoogleTokenClientSpec extends AnyWordSpec with Matchers with ScalaFutures with BeforeAndAfterAll {

  private implicit val classic: ActorSystem = ActorSystem("google-token-client-spec")
  private val typed                         = classic.toTyped
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(10, Seconds))

  private val forms                           = new ConcurrentLinkedQueue[Map[String, String]]()
  @volatile private var reply: HttpResponse = HttpResponse(StatusCodes.OK)
  private var binding: Http.ServerBinding     = _

  override def beforeAll(): Unit = {
    val route = path("token") {
      post {
        entity(as[String]) { body =>
          forms.add(Uri./.withQuery(Uri.Query(body)).query().toMap)
          complete(reply)
        }
      }
    }
    binding = Http().newServerAt("127.0.0.1", 0).bind(route).futureValue
  }

  override def afterAll(): Unit = {
    binding.unbind().futureValue
    classic.terminate()
  }

  private def client = new GoogleTokenClient("cid", "csecret", "https://api.helio.test/cb")(typed) {
    override protected def tokenEndpoint: String = s"http://127.0.0.1:${binding.localAddress.getPort}/token"
  }

  private def jsonReply(status: StatusCode, body: String) =
    HttpResponse(status, entity = HttpEntity(ContentTypes.`application/json`, body))

  "exchangeCode" should {
    "post the authorization-code form with PKCE and the client secret, and parse the grant" in {
      forms.clear()
      reply = jsonReply(StatusCodes.OK, """{"access_token":"at","refresh_token":"rt","expires_in":3599,"scope":"a b","token_type":"Bearer"}""")
      client.exchangeCode("the-code", "the-verifier").futureValue shouldBe GoogleTokenGrant("at", Some("rt"), 3599L, "a b")
      forms.asScala.toSeq shouldBe Seq(
        Map(
          "grant_type" -> "authorization_code", "code" -> "the-code", "code_verifier" -> "the-verifier",
          "client_id" -> "cid", "client_secret" -> "csecret", "redirect_uri" -> "https://api.helio.test/cb"
        )
      )
    }
  }

  "refresh" should {
    "post the refresh-token form and accept a response with no new refresh token" in {
      forms.clear()
      reply = jsonReply(StatusCodes.OK, """{"access_token":"at2","expires_in":3600,"scope":"a"}""")
      client.refresh("the-refresh").futureValue shouldBe GoogleTokenGrant("at2", None, 3600L, "a")
      val form = forms.asScala.toSeq.head
      form should contain allOf ("grant_type" -> "refresh_token", "refresh_token" -> "the-refresh", "client_id" -> "cid", "client_secret" -> "csecret")
      form.keySet should not contain "code_verifier"
      form.keySet should not contain "code"
    }
  }

  "a Google failure" should {
    "carry the status and Google's error code only, never the body or description" in {
      reply = jsonReply(StatusCodes.BadRequest, """{"error":"invalid_grant","error_description":"Token revoked SECRET-DESC-123"}""")
      val ex = client.refresh("r").failed.futureValue
      ex shouldBe a[GoogleTokenException]
      val g = ex.asInstanceOf[GoogleTokenException]
      g.status shouldBe 400
      g.errorCode shouldBe Some("invalid_grant")
      g.isInvalidGrant shouldBe true
      ex.getMessage should not include "SECRET-DESC-123"
      ex.toString should not include "SECRET-DESC-123"
    }

    "drop an error code that is not a plain token" in {
      reply = jsonReply(StatusCodes.BadRequest, """{"error":"bad <script> code SECRET-ERR"}""")
      val g = client.refresh("r").failed.futureValue.asInstanceOf[GoogleTokenException]
      g.errorCode shouldBe None
      g.getMessage should not include "SECRET-ERR"
    }

    "map an unparseable 200 body to a fixed error that holds none of the body and no cause" in {
      reply = HttpResponse(StatusCodes.OK, entity = HttpEntity(ContentTypes.`text/html(UTF-8)`, "<html>SECRET-BODY-777</html>"))
      val ex = client.exchangeCode("c", "v").failed.futureValue
      ex shouldBe a[GoogleTokenException]
      ex.getMessage should not include "SECRET-BODY-777"
      ex.getCause shouldBe null
    }

    "map a 200 body with no access_token to the same fixed error" in {
      reply = jsonReply(StatusCodes.OK, """{"refresh_token":"SECRET-RT-888"}""")
      val ex = client.exchangeCode("c", "v").failed.futureValue
      ex shouldBe a[GoogleTokenException]
      ex.getMessage should not include "SECRET-RT-888"
      ex.getCause shouldBe null
    }
  }

  "GoogleTokenGrant" should {
    "redact itself in toString" in {
      val s = GoogleTokenGrant("ACCESS-VALUE", Some("REFRESH-VALUE"), 1L, "s").toString
      s should not include "ACCESS-VALUE"
      s should not include "REFRESH-VALUE"
    }
  }
}
