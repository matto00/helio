package com.helio.api.routes.auth

import com.helio.api._
import com.helio.api.http.SessionCookies
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.headers.Cookie
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1716: the public reset routes sit beside register/login in the tree, so the CSRF header check is inert for a visitor with no
 *  session cookie and applies (like every other mutating route) when the browser still holds one. */
class PasswordResetCsrfRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  "the public reset routes" should {
    "need no CSRF header without a session cookie, and demand it with one" in {
      resetCleanDb()
      val session = register("csrf-known@example.test"); settle()
      val body    = json("""{"email":"csrf-known@example.test"}""")
      Post("/api/auth/password-reset/request", body) ~> apiRoutes ~> check { status.intValue shouldBe 202 }
      Post("/api/auth/password-reset/request", body).withHeaders(Cookie(SessionCookies.Name -> session)) ~> apiRoutes ~> check {
        status.intValue shouldBe 403
      }
      Post("/api/auth/password-reset/request", body) ~> authed(session) ~> check { status.intValue shouldBe 202 }
      Post("/api/auth/password-reset/confirm", json("""{"token":"nope","password":"password123"}""")).withHeaders(Cookie(SessionCookies.Name -> session)) ~> apiRoutes ~> check {
        status.intValue shouldBe 403
      }
    }
  }
}
