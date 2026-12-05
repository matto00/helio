package com.helio.api.routes.auth

import com.helio.api._
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.server.Directives
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-1856: password sign-up for an email a Google account holds answers 409 EMAIL_REGISTERED_WITH_GOOGLE; a password-vs-password
 *  duplicate keeps today's plain body. */
class RegisterGoogleHintRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with Directives
    with JsonProtocols
    with GoogleOAuthRoutesSupport {

  "POST /api/auth/register" should {

    "answer 409 EMAIL_REGISTERED_WITH_GOOGLE for a case-variant email a Google account holds, writing nothing" in {
      cleanDb()
      await(db.run(sqlu"INSERT INTO users (id, email, google_id) VALUES (gen_random_uuid(), 'gu@example.test', 'sub-gu')"))
      val (st, body) = registerViaRoute(makeAuthService(), "GU@Example.TEST")
      st shouldBe 409
      body.parseJson.asJsObject.fields("code") shouldBe JsString("EMAIL_REGISTERED_WITH_GOOGLE")
      sqlCount(sql"SELECT count(*) FROM users") shouldBe 1
      sqlCount(sql"SELECT count(*) FROM users WHERE google_id = 'sub-gu' AND password_hash IS NULL") shouldBe 1
      sqlCount(sql"SELECT count(*) FROM user_sessions") shouldBe 0
    }

    "keep the plain 409 body (no code) for a password-vs-password duplicate" in {
      cleanDb()
      val service = makeAuthService()
      registerViaRoute(service, "pw@example.test")._1 shouldBe 201
      val (st, body) = registerViaRoute(service, "PW@example.test")
      st shouldBe 409
      body.parseJson shouldBe JsObject("message" -> JsString("email already registered"))
      sqlCount(sql"SELECT count(*) FROM users") shouldBe 1
    }
  }
}
