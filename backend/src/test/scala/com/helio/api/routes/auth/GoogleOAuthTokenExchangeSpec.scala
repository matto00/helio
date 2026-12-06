package com.helio.api.routes.auth

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.server.Directives._
import com.helio.services.auth.AuthService
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** HEL-1857: the REAL token exchange sends the PKCE `code_verifier`. The other specs override the exchange, so this is the
 *  only place the form Google receives is observed: a local server stands in for the token endpoint. No Google call. */
class GoogleOAuthTokenExchangeSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  "the real authorization-code exchange" should {
    "post code, grant_type and the stored code_verifier, and return the access token" in {
      val received = new AtomicReference[Map[String, String]](Map.empty)
      val server = Await.result(
        Http()(system).newServerAt("127.0.0.1", 0).bind(
          path("token") {
            post {
              formFieldMap { fields =>
                received.set(fields)
                complete("""{"access_token":"fake-access-token"}""")
              }
            }
          }
        ),
        10.seconds
      )
      try {
        val port   = server.localAddress.getPort
        // The exchange never touches the AuthService, so none is built (a null stands in).
        val routes = new OAuthRoutes(null.asInstanceOf[AuthService], "fake-client-id", "fake-secret", "http://localhost/callback") {
          override protected def tokenEndpoint: String = s"http://127.0.0.1:$port/token"
          def exchange(code: String, verifier: String) = exchangeCodeForTokenImpl(code, verifier)
        }
        Await.result(routes.exchange("the-code", "the-verifier-0123456789012345678901234567890123"), 10.seconds) shouldBe "fake-access-token"
        received.get() should contain allOf (
          "code"          -> "the-code",
          "grant_type"    -> "authorization_code",
          "code_verifier" -> "the-verifier-0123456789012345678901234567890123"
        )
      } finally Await.result(server.unbind(), 10.seconds)
    }
  }
}
