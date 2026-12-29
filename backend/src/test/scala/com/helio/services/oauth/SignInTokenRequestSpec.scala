package com.helio.services.oauth

import com.helio.domain.connectors.{AuthorizationCodeSettings, OAuthTokenMessages}
import com.helio.services.sources.ContentSourceSupport
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.FakeOAuthServers
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.headers.Location
import org.apache.pekko.http.scaladsl.model.{HttpResponse, Uri}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{Await, Future, Promise}
import scala.util.Success

/** HEL-2275 D5: the code exchange and the refresh on the wire, and what counts as each outcome. */
class SignInTokenRequestSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  import FakeOAuthServers._

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private lazy val fakes  = new FakeOAuthServers()
  private lazy val client = new OAuthTokenClient(Loopback, Unblocked, Set("http"), 2.seconds)

  override def afterAll(): Unit = { fakes.stop(); super.afterAll() }

  private def settings(url: String = fakes.tokenUrl) =
    AuthorizationCodeSettings("https://auth.example.test/a", url, "id", Some("read"), "body")

  private def refresh(c: OAuthTokenClient = client, url: String = fakes.tokenUrl): Either[SignInTokenFailure, SignInTokens] =
    Await.result(c.refresh("conn-1", settings(url), "secret", "old-refresh"), 20.seconds)

  private def reply(body: String, status: Int = 200): Unit = fakes.tokenReply.set((_, _) => Future.successful(json(body, status)))

  private def form: Map[String, String] = Uri.Query(fakes.tokenRequests.last.body).toMap

  private def failed(message: String) = Left(SignInTokenFailure.Failed(message))

  "the token request" should {

    "send the code with its verifier and redirect address, and a refresh with its token" in {
      fakes.reset()
      Await.result(client.exchange("conn-1", settings(), "secret", "the-code", "the-verifier", "https://api.test/cb"), 20.seconds)
      form shouldBe Map("grant_type" -> "authorization_code", "code" -> "the-code", "code_verifier" -> "the-verifier",
        "redirect_uri" -> "https://api.test/cb", "client_id" -> "id", "client_secret" -> "secret")
      refresh()
      form shouldBe Map("grant_type" -> "refresh_token", "refresh_token" -> "old-refresh", "client_id" -> "id", "client_secret" -> "secret")
    }

    "read the tokens, and name no lifetime unless the reply gives a positive one" in {
      fakes.reset()
      reply("""{"access_token":"a","refresh_token":"r","expires_in":"90"}""")
      refresh() shouldBe Right(SignInTokens("a", Some("r"), Some(90.seconds)))
      reply("""{"access_token":"a","expires_in":100000}""")
      refresh() shouldBe Right(SignInTokens("a", None, Some(100000.seconds)))
      reply("""{"access_token":"a","expires_in":1e999999}""")
      refresh() shouldBe Right(SignInTokens("a", None, Some(3650.days)))
      Seq("", ""","expires_in":0""", ""","expires_in":-1""", ""","expires_in":"soon"""").foreach { field =>
        reply(s"""{"access_token":"a"$field}""")
        refresh() shouldBe Right(SignInTokens("a", None, None))
      }
    }

    "call the sign-in gone only for invalid_grant and bad_refresh_token, in any reply" in {
      fakes.reset()
      for ((status, code) <- Seq(400 -> "invalid_grant", 401 -> "invalid_grant", 200 -> "bad_refresh_token")) {
        reply(s"""{"error":"$code"}""", status)
        refresh() shouldBe Left(SignInTokenFailure.Ended)
      }
      reply("""{"error":"something_else"}""", 400)
      refresh() shouldBe failed(OAuthTokenMessages.status(400))
      reply("""{"error":"x","error_description":"echoed secret"}""", 401)
      refresh() shouldBe failed(OAuthTokenMessages.Refused)
    }

    "refuse a malformed, oversized or mistyped reply" in {
      fakes.reset()
      Seq("not json", "[1]", """{"token_type":"Bearer"}""", """{"access_token":"a","token_type":"mac"}""",
        """{"access_token":"a b"}""", """{"access_token":"a","refresh_token":5}""",
        s"""{"access_token":"a","padding":"${"x" * 70000}"}""").foreach { body =>
        reply(body)
        refresh() shouldBe failed(OAuthTokenMessages.Unusable)
      }
    }

    "answer unavailable for a server error and for a reply that never comes" in {
      fakes.reset()
      reply("{}", 500)
      refresh() shouldBe failed(OAuthTokenMessages.Unavailable)
      fakes.tokenReply.set((_, _) => Promise[HttpResponse]().future)
      val started = System.nanoTime()
      refresh() shouldBe failed(OAuthTokenMessages.Unavailable)
      (System.nanoTime() - started).nanos should be < 8.seconds
    }

    "follow no redirect" in {
      fakes.reset()
      fakes.tokenReply.set((_, _) => Future.successful(
        HttpResponse(status = 302, headers = List(Location(s"${fakes.apiBase}/elsewhere")))))
      refresh() shouldBe failed(OAuthTokenMessages.status(302))
      fakes.apiRequests shouldBe empty
    }

    "send nothing to an internal address or another scheme" in {
      fakes.reset()
      val guarded = new OAuthTokenClient(_ => Success(Array(InetAddress.getByName("169.254.169.254"))),
        (_, address) => ContentSourceSupport.isBlockedAddress(address), Set("http"))
      refresh(guarded) shouldBe failed(OAuthTokenMessages.EgressRefused)
      refresh(new OAuthTokenClient(Loopback, Unblocked)) shouldBe failed(OAuthTokenMessages.EgressRefused)
      fakes.tokenRequests shouldBe empty
    }
  }
}
