package com.helio.api.routes.googlesheets

import com.helio.services.googlesheets.{GoogleTokenClient, GoogleTokenException, GoogleTokenGrant}
import com.helio.testsupport.RootLogCapture
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.time.{Seconds, Span}

import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Future, Promise}
import scala.jdk.CollectionConverters._

/** HEL-492 task 5.3 and C4: the real HTTP legs of [[GoogleTokenClient]] against a local stub token endpoint. */
class GoogleTokenClientSpec extends AnyWordSpec with Matchers with ScalaFutures with BeforeAndAfterAll {

  private implicit val classic: ActorSystem = ActorSystem("google-token-client-spec")
  private val typed                         = classic.toTyped
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(10, Seconds))

  private val forms                           = new ConcurrentLinkedQueue[Map[String, String]]()
  @volatile private var reply: HttpResponse = HttpResponse(StatusCodes.OK)
  private var binding: Http.ServerBinding     = _

  /** Each revoke request: the query of its address and its body. */
  private val revokes = new ConcurrentLinkedQueue[(String, String)]()
  @volatile private var revokeReply: () => Future[HttpResponse] = () => Future.successful(HttpResponse(StatusCodes.OK))

  override def beforeAll(): Unit = {
    val tokenRoute = path("token") {
      post {
        entity(as[String]) { body =>
          forms.add(Uri./.withQuery(Uri.Query(body)).query().toMap)
          complete(reply)
        }
      }
    }
    val revokeRoute = path("revoke") {
      post {
        extractUri { uri =>
          entity(as[String]) { body =>
            revokes.add((uri.rawQueryString.getOrElse(""), body))
            complete(revokeReply())
          }
        }
      }
    }
    val route = concat(tokenRoute, revokeRoute)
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

  /** The real revoke leg against the local server, with a short time limit. `path` is the last segment of the token address. */
  private def revoker(path: String = "token", port: Int = binding.localAddress.getPort) =
    new GoogleTokenClient("cid", "csecret", "https://api.helio.test/cb", 500.millis)(typed) {
      override protected def tokenEndpoint: String = s"http://127.0.0.1:$port/$path"
    }

  private def revokeAnswers(response: HttpResponse): Unit = { revokes.clear(); revokeReply = () => Future.successful(response) }

  "revoke" should {
    "send the token in the body, never in the address, and confirm a 200" in {
      revokeAnswers(HttpResponse(StatusCodes.OK))
      revoker().revoke("the-refresh").futureValue shouldBe true
      revokes.asScala.toSeq shouldBe Seq(("", "token=the-refresh"))
    }

    "confirm a token Google calls invalid already" in {
      revokeAnswers(jsonReply(StatusCodes.BadRequest, """{"error":"invalid_token"}"""))
      revoker().revoke("r").futureValue shouldBe true
      revokes.size shouldBe 1
    }

    "not confirm any other answer" in {
      Seq(
        jsonReply(StatusCodes.BadRequest, """{"error":"invalid_request"}"""),
        jsonReply(StatusCodes.BadRequest, "not json"),
        jsonReply(StatusCodes.InternalServerError, """{"error":"invalid_token"}""")
      ).foreach { response =>
        revokeAnswers(response)
        revoker().revoke("r").futureValue shouldBe false
        revokes.size shouldBe 1
      }
    }

    "not confirm when nothing listens" in {
      val gone = Http().newServerAt("127.0.0.1", 0).bind(complete(StatusCodes.OK)).futureValue
      gone.unbind().futureValue
      revoker(port = gone.localAddress.getPort).revoke("r").futureValue shouldBe false
    }

    "give up on a reply that never starts and on one that never ends, and still be served afterwards" in {
      val endless = HttpResponse(entity = HttpEntity.Chunked.fromData(
        ContentTypes.`application/json`, Source.single(ByteString("{\"error\":")).concat(Source.never[ByteString])))
      val hangs: Seq[() => Future[HttpResponse]] = Seq(() => Promise[HttpResponse]().future, () => Future.successful(endless))
      hangs.foreach { hang =>
        revokes.clear()
        revokeReply = hang
        // More than the pool's connections, so a reply that is left open would show.
        (1 to 6).foreach { _ =>
          val started = System.nanoTime()
          revoker().revoke("r").futureValue shouldBe false
          (System.nanoTime() - started) should be < 4.seconds.toNanos
        }
        revokes.size should be >= 1
      }
      revokeAnswers(HttpResponse(StatusCodes.OK))
      revoker().revoke("r").futureValue shouldBe true
    }

    "ask nothing when the token address does not end in /token" in {
      revokeAnswers(HttpResponse(StatusCodes.OK))
      revoker(path = "other").revoke("r").futureValue shouldBe false
      revokes.size shouldBe 0
    }

    "log a failure with neither the token nor the reply" in {
      revokeAnswers(jsonReply(StatusCodes.BadRequest, """{"error":"invalid_request","error_description":"SECRET-REPLY-555"}"""))
      val (confirmed, lines) = RootLogCapture.during(revoker().revoke("SECRET-TOKEN-444").futureValue)
      confirmed shouldBe false
      val all = lines.mkString("\n")
      all should include("Google Sheets access could not be ended at Google")
      all should not include "SECRET-TOKEN-444"
      all should not include "SECRET-REPLY-555"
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
