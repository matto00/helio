package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.ConnectionTest
import com.typesafe.config.ConfigFactory
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, BasicHttpCredentials, OAuth2BearerToken, RawHeader}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.ConnectException
import java.util.Base64
import javax.net.ssl.SSLHandshakeException
import scala.concurrent.duration._

/** HEL-1025: the pure message builder, its redaction and the service-layer guard. Every branch is pinned with a literal expectation. */
class ConnectionTestFailureSpec extends AnyWordSpec with Matchers {

  private val plain = HttpRequest(uri = "https://api.example.com/v1/items")

  private def status(code: Int, contentType: String = "text/html", body: String = "", location: Option[String] = None, request: HttpRequest = plain): String =
    ConnectionTestFailure.forStatus(code, contentType, body, location, request)

  "forStatus" should {
    "name a redirect target taken from Location and say to check the base URL" in {
      status(301, location = Some("https://api.example.com/v2")) shouldBe
        "The server answered HTTP 301 (Moved Permanently). It redirects to https://api.example.com: check the base URL."
    }
    "fall back to 'another address' for an absent, relative or unparseable Location" in {
      val fallback = "The server answered HTTP 302 (Found). It redirects to another address: check the base URL."
      status(302) shouldBe fallback
      status(302, location = Some("/v2")) shouldBe fallback
      status(302, location = Some("http://[::bad")) shouldBe fallback
    }
    "never use a Location host that decodes to markup (percent-encoded <b>)" in {
      val message = status(301, location = Some("https://%3Cb%3Ex.example/"))
      message should not include "<"
      message should include("another address")
    }
    "refuse a non-http scheme and an over-long host in Location" in {
      status(301, location = Some("javascript://x.example/")) should include("another address")
      status(301, location = Some("https://" + ("a" * 101) + ".example/")) should include("another address")
    }
    "redact a Location host that equals a request secret" in {
      val request = HttpRequest(uri = "https://api.example.com/", headers = List(RawHeader("X-Key", "leak.example")))
      status(301, location = Some("https://leak.example/"), request = request) should include("[redacted]")
    }
    "give each class of status its hint" in {
      status(404) shouldBe "The server answered HTTP 404 (Not Found). Check the base URL and path."
      status(401) shouldBe "The server answered HTTP 401 (Unauthorized). Check the connector's credential."
      status(403) shouldBe "The server answered HTTP 403 (Forbidden). Check the connector's credential."
      status(429) shouldBe "The server answered HTTP 429 (Too Many Requests). It is limiting requests: try again later."
      status(503) shouldBe "The server answered HTTP 503 (Service Unavailable). The server had an error: try again later."
      status(418) shouldBe "The server answered HTTP 418 (I'm a teapot)."
    }
    "use no reason phrase for an unregistered code, and never put body markup in the message" in {
      // 599 is registered in Pekko ("Network connect timeout error"), so the unregistered probe code is 477.
      status(477, body = "<b>x</b>") shouldBe "The server answered HTTP 477."
      status(599) shouldBe "The server answered HTTP 599 (Network connect timeout error). The server had an error: try again later."
    }
    "keep a JSON message from each supported path, in the documented order" in {
      def said(body: String) = status(401, "application/json", body)
      said("""{"message":"top"}""") should endWith("""It said: "top".""")
      said("""{"error":"as string"}""") should endWith("""It said: "as string".""")
      said("""{"detail":"d"}""") should endWith("""It said: "d".""")
      said("""{"error":{"message":"nested"}}""") should endWith("""It said: "nested".""")
      said("""{"errors":[{"message":"first"},{"message":"second"}]}""") should endWith("""It said: "first".""")
      said("""{"detail":"d","message":"m","error":{"message":"n"}}""") should endWith("""It said: "m".""")
      said("""{"error":{"message":"n"},"detail":"d"}""") should endWith("""It said: "d".""")
    }
    "read a JSON object body even when the content type is not JSON" in {
      status(500, "text/plain", """{"message":"boom"}""") should endWith("""It said: "boom".""")
    }
    "ignore a non-JSON body, a JSON array, a non-string field and an unparseable body" in {
      val base = "The server answered HTTP 500 (Internal Server Error). The server had an error: try again later."
      status(500, "text/html", "<html>oops</html>") shouldBe base
      status(500, "application/json", """["message"]""") shouldBe base
      status(500, "application/json", """{"message":42}""") shouldBe base
      status(500, "application/json", """{"message":"cut off""") shouldBe base
    }
    "drop a JSON message that contains < or > entirely, never partially strip it" in {
      status(500, "application/json", """{"message":"<b>bad</b>"}""") should not include "It said"
      status(500, "application/json", """{"message":"a > b"}""") should not include "It said"
    }
    "collapse whitespace to one line and cap a long message at 160 code points plus an ellipsis" in {
      status(400, "application/json", "{\"message\":\"a\\n\\n  b\\tc\"}") should endWith("""It said: "a b c".""")
      val long = status(400, "application/json", s"""{"message":"${"x" * 400}"}""")
      long should endWith(s"""It said: "${"x" * 160}…".""")
    }
    "keep the longest composition (100-code-point host, 160-code-point message) under the 500-code-point guard" in {
      val host    = ("a" * 95) + ".com"
      val message = status(301, "application/json", s"""{"message":"${"y" * 400}"}""", Some(s"https://$host/"))
      message should include(host)
      message.codePointCount(0, message.length) should be < RemoteErrorText.MaxCodePoints
      ConnectionTest.restUserFacing(message) shouldBe message
    }
  }

  "redact" should {
    val bearer = HttpRequest(uri = "https://api.example.com/?api_key=a%20b%26c&plain=value1", headers = List(Authorization(OAuth2BearerToken("tok-123456"))))

    "remove the bare bearer token, the whole header value, and query values decoded and raw" in {
      val text = ConnectionTestFailure.redact("Bearer tok-123456 tok-123456 a b&c a%20b%26c value1", bearer)
      text shouldBe "[redacted] [redacted] [redacted] [redacted] [redacted]"
    }
    "remove a Basic header's blob, its decoded user:password and the password alone" in {
      val basic = HttpRequest(uri = "https://api.example.com/", headers = List(Authorization(BasicHttpCredentials("alice", "s3cret-pw"))))
      val blob  = Base64.getEncoder.encodeToString("alice:s3cret-pw".getBytes("UTF-8"))
      ConnectionTestFailure.redact(s"$blob alice:s3cret-pw s3cret-pw", basic) shouldBe "[redacted] [redacted] [redacted]"
    }
    "remove URI user-info and its password" in {
      val withUser = HttpRequest(uri = "https://bob:hunter22@api.example.com/")
      ConnectionTestFailure.redact("bob:hunter22 hunter22", withUser) shouldBe "[redacted] [redacted]"
    }
    "leave values shorter than 4 characters alone" in {
      val short = HttpRequest(uri = "https://api.example.com/?a=xyz", headers = List(RawHeader("X-Key", "abc")))
      ConnectionTestFailure.redact("xyz abc", short) shouldBe "xyz abc"
    }
  }

  "excerpt" should {
    "strip markup, collapse whitespace, redact and cap at 200 code points" in {
      val request = HttpRequest(uri = "https://api.example.com/", headers = List(RawHeader("X-Key", "secret-key")))
      ConnectionTestFailure.excerpt("<p>hello\n  <b>secret-key</b></p>", cut = false, request) shouldBe "hello [redacted]"
      ConnectionTestFailure.excerpt("z" * 500, cut = false, plain) shouldBe ("z" * 200) + "…"
    }
    "drop the last token of a prefix that was cut, so a half-included secret cannot reach the log" in {
      val request = HttpRequest(uri = "https://api.example.com/", headers = List(RawHeader("X-Key", "secret-key")))
      ConnectionTestFailure.excerpt("token is secret-k", cut = true, request) shouldBe "token is"
    }
  }

  "forException" should {
    "name TLS, refused, connect timeout, other connect failure and the fallback from the cause chain" in {
      ConnectionTestFailure.forException(new RuntimeException("x", new SSLHandshakeException("bad cert"))) shouldBe
        "The TLS handshake with the server failed, or its certificate could not be verified."
      ConnectionTestFailure.forException(new RuntimeException("Tcp command [Connect(...)] failed because of java.net.ConnectException: Connection refused", new ConnectException("Connection refused (connect failed)"))) shouldBe
        "The server refused the connection."
      // Guard: the exception pekko-actor builds on a connect timeout (TcpOutgoingConnection.connectTimeoutExpired): a ConnectException "Connect timeout of Some(10 seconds) expired".
      ConnectionTestFailure.forException(new ConnectException("Connect timeout of Some(10 seconds) expired")) shouldBe
        "The server did not accept the connection in time."
      ConnectionTestFailure.forException(new ConnectException("Network is unreachable")) shouldBe "Could not connect to the server."
      ConnectionTestFailure.forException(new IllegalStateException("anything else")) shouldBe "The request could not be completed."
    }
    "stop walking after 10 causes" in {
      val deep = (1 to 12).foldLeft[Throwable](new SSLHandshakeException("deep")) { (cause, _) => new RuntimeException("wrap", cause) }
      ConnectionTestFailure.forException(deep) shouldBe "The request could not be completed."
    }
  }

  "the test deadline" should {
    "be below the server's configured request-timeout (so a hung server answers 200 with a message, not 503)" in {
      val requestTimeout = ConfigFactory.load().getDuration("pekko.http.server.request-timeout").toMillis.millis
      ConnectionTestFailure.TestDeadline should be < requestTimeout
      ConnectionTestFailure.timeoutMessage(ConnectionTestFailure.TestDeadline) shouldBe "The server did not respond within 15 seconds."
    }
  }

  "ConnectionTest.restUserFacing" should {
    val curated = Seq(
      "Could not resolve host 'api.example.invalid'",
      "Could not resolve host 'api.example.invalid': no addresses returned",
      SourceReadLimits.bodyTooLargeMessage(8388608),
      SourceReadLimits.TooManyValuesMessage,
      "Request failed",
      "The request could not be completed.",
      ConnectionTestFailure.timeoutMessage(ConnectionTestFailure.TestDeadline),
      ConnectionTestFailure.GenericMessage
    )
    "pass every curated and every builder message through unchanged" in {
      val built = Seq(status(301, location = Some("https://api.example.com/")), status(404), status(500, "application/json", """{"message":"x"}"""), status(599))
      (curated ++ built).foreach(m => ConnectionTest.restUserFacing(m) shouldBe m)
    }
    "replace a message with markup, or over 500 code points, by the generic line" in {
      ConnectionTest.restUserFacing("HTTP 500: <html><body>oops</body></html>") shouldBe ConnectionTestFailure.GenericMessage
      ConnectionTest.restUserFacing("HTTP 500: <!DOCTYPE html>") shouldBe ConnectionTestFailure.GenericMessage
      ConnectionTest.restUserFacing("HTTP 500: " + ("x" * 600)) shouldBe ConnectionTestFailure.GenericMessage
    }
    "leave a bare '<' that does not open markup alone" in {
      ConnectionTest.restUserFacing("1 < 2") shouldBe "1 < 2"
    }
  }
}
