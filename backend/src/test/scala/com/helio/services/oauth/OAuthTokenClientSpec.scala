package com.helio.services.oauth

import ch.qos.logback.classic.Level
import com.helio.domain.connectors.{ClientCredentialsSettings, OAuthTokenMessages}
import com.helio.services.sources.ContentSourceSupport
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{FakeOAuthServers, RootLogCapture}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.headers.Location
import org.apache.pekko.http.scaladsl.model.{HttpResponse, Uri}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.util.Base64
import scala.concurrent.duration._
import scala.concurrent.{Await, Future, Promise}
import scala.util.Success

/** HEL-595 D2: the one token request on the wire, what counts as a usable reply, and the fixed message of every failure. */
class OAuthTokenClientSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  import FakeOAuthServers._

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private lazy val fakes  = new FakeOAuthServers()
  private val Secret      = "p@ss word+:%"
  private val Both        = Set("http", "https")
  private lazy val client = new OAuthTokenClient(Loopback, Unblocked, Both)

  /** Open for the whole spec, for the last test: a line can be written after its call was answered. */
  private var wholeSpec: RootLogCapture.Capture = _
  private var lastGuardedCall                   = System.nanoTime()

  override def beforeAll(): Unit = { super.beforeAll(); wholeSpec = RootLogCapture.open(Level.INFO) }

  override def afterAll(): Unit = { wholeSpec.close(); fakes.stop(); super.afterAll() }

  private def settings(clientAuth: String = "basic", scope: Option[String] = None, url: String = fakes.tokenUrl) =
    ClientCredentialsSettings(url, "my id:x", scope, clientAuth)

  private def fetch(s: ClientCredentialsSettings = settings(), c: OAuthTokenClient = client, connectorId: String = "conn-1"): Either[String, FetchedToken] =
    try Await.result(c.fetch(connectorId, s, Secret), 20.seconds)
    finally lastGuardedCall = System.nanoTime()

  private def reply(body: String, status: Int = 200): Unit = fakes.tokenReply.set((_, _) => Future.successful(json(body, status)))

  private def form(body: String): Map[String, String] = Uri.Query(body).toMap

  "OAuthTokenClient" should {

    "send a form-encoded Basic header and no id or secret in the body" in {
      fakes.reset()
      fetch(settings(scope = Some("read write"))).isRight shouldBe true
      val seen = fakes.tokenRequests.head
      seen.method shouldBe "POST"
      seen.headers("content-type") should startWith("application/x-www-form-urlencoded")
      new String(Base64.getDecoder.decode(seen.authorization.get.stripPrefix("Basic ")), "UTF-8") shouldBe "my+id%3Ax:p%40ss+word%2B%3A%25"
      form(seen.body) shouldBe Map("grant_type" -> "client_credentials", "scope" -> "read write")
    }

    "send the id and secret as fields, without a header, when asked" in {
      fakes.reset()
      fetch(settings(clientAuth = "body")).isRight shouldBe true
      val seen = fakes.tokenRequests.head
      seen.authorization shouldBe None
      form(seen.body) shouldBe Map("grant_type" -> "client_credentials", "client_id" -> "my id:x", "client_secret" -> Secret)
    }

    val lifetimes: Seq[(String, FiniteDuration)] = Seq(
      ""                          -> 5.minutes,
      ""","expires_in":120"""     -> 120.seconds,
      ""","expires_in":"90""""    -> 90.seconds,
      ""","expires_in":0"""       -> 5.minutes,
      ""","expires_in":-3"""      -> 5.minutes,
      ""","expires_in":"soon"""" -> 5.minutes,
      ""","expires_in":1e999999"""  -> 24.hours,
      ""","expires_in":999999"""  -> 24.hours
    )

    lifetimes.foreach { case (field, expected) =>
      s"take a token$field to live $expected" in {
        fakes.reset()
        reply(s"""{"access_token":"abc"$field}""")
        fetch().map(_.lifetime) shouldBe Right(expected)
      }
    }

    val unusable = Seq(
      "not JSON"              -> "hello",
      "no access_token"       -> """{"token_type":"bearer"}""",
      "an empty token"        -> """{"access_token":""}""",
      "a token with a space"  -> """{"access_token":"a b"}""",
      "a token with a CRLF"   -> """{"access_token":"a\r\nX: y"}""",
      "an oversized token"    -> s"""{"access_token":"${"a" * 16385}"}""",
      "another token type"    -> """{"access_token":"abc","token_type":"mac"}""",
      "a reply over 64 KB"    -> s"""{"access_token":"abc","pad":"${"a" * 70000}"}"""
    )

    unusable.foreach { case (label, body) =>
      s"refuse $label" in {
        fakes.reset()
        reply(body)
        fetch() shouldBe Left(OAuthTokenMessages.Unusable)
      }
    }

    val failures: Seq[(Int, String, String)] = Seq(
      (400, """{"error":"invalid_client"}""", OAuthTokenMessages.Refused),
      (401, """whatever""", OAuthTokenMessages.Refused),
      (400, """{"error":"invalid_scope"}""", OAuthTokenMessages.ScopeRefused),
      (400, """{"error":"unauthorized_client"}""", OAuthTokenMessages.GrantNotAllowed),
      (400, """{"error":"unsupported_grant_type"}""", OAuthTokenMessages.GrantNotAllowed),
      (400, """{"error":"invalid_request"}""", OAuthTokenMessages.status(400)),
      (404, "", OAuthTokenMessages.status(404)),
      (429, "", OAuthTokenMessages.Unavailable),
      (500, """{"error":"invalid_client"}""", OAuthTokenMessages.Unavailable)
    )

    failures.foreach { case (status, body, message) =>
      s"answer HTTP $status $body with its fixed message, quoting nothing" in {
        fakes.reset()
        reply(body, status)
        fetch() shouldBe Left(message)
      }
    }

    "never follow a redirect" in {
      fakes.reset()
      fakes.tokenReply.set((_, _) => Future.successful(json("", 302, List(Location(Uri(fakes.apiBase + "/stolen"))))))
      fetch() shouldBe Left(OAuthTokenMessages.status(302))
      fakes.apiRequests shouldBe empty
    }

    "refuse a disallowed address and a scheme outside its seam without sending anything" in {
      fakes.reset()
      val guarded = new OAuthTokenClient(Loopback, (_, a: InetAddress) => ContentSourceSupport.isBlockedAddress(a), Both)
      fetch(c = guarded) shouldBe Left(OAuthTokenMessages.EgressRefused)
      fetch(c = new OAuthTokenClient(Loopback, Unblocked)) shouldBe Left(OAuthTokenMessages.EgressRefused)
      fakes.tokenRequests shouldBe empty
    }

    "answer unavailable at its limit when the endpoint never does" in {
      fakes.reset()
      fakes.tokenReply.set((_, _) => Promise[HttpResponse]().future)
      val quick   = new OAuthTokenClient(Loopback, Unblocked, Both, timeout = 300.millis)
      val started = System.nanoTime()
      fetch(c = quick) shouldBe Left(OAuthTokenMessages.Unavailable)
      (System.nanoTime() - started).nanos should be < 5.seconds
    }

    "log the connector, host and status, and nothing of the request or the reply" in {
      fakes.reset()
      reply(JsObject("error" -> JsString("invalid_client"), "error_description" -> JsString(s"ECHO $Secret")).compactPrint, 401)
      // Its own connector: the deadline test's line, written after that caller was answered, can still arrive inside this capture.
      val (result, lines) = RootLogCapture.during(fetch(connectorId = "conn-logged"), Level.INFO)
      result shouldBe Left(OAuthTokenMessages.Refused)
      val own = lines.filter(_.contains("conn-logged"))
      own should have size 1
      own.head should include("token.fake.test")
      own.head should include("401")
      lines.foreach(l => { l should not include Secret; l should not include "ECHO" })
    }

    "not show a token or secret from toString" in {
      FetchedToken("tok-xyz", 1.minute).toString should not include "tok-xyz"
      Success(FetchedToken("tok-xyz", 1.minute)).toString should not include "tok-xyz"
    }

    // Keep this test LAST in the file (ScalaTest runs them in order): it reads what every call above wrote, late lines included.
    "never have logged the secret or the echoed reply, however late the line" in {
      RootLogCapture.awaitLateLines(lastGuardedCall)
      val lines = wholeSpec.lines
      lines.filter(_.contains("OAuth token request failed")) should not be empty // the capture did see the client
      lines.filter(l => l.contains(Secret) || l.contains("ECHO")) shouldBe empty
    }
  }
}
