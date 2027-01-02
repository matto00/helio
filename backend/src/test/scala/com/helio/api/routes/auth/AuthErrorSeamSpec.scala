package com.helio.api.routes.auth

import com.helio.api._
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.JsonSchemaValidation
import org.apache.pekko.http.scaladsl.server.Directives
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-1856, the server half of the auth-error wire seam: each of the bodies the REAL routes write equals its committed
 *  the files under `shared-test-fixtures/auth-errors` (`{status, body}`) and validates against `auth/auth-error-response.schema.json`.
 *  The web client's OAuthCallbackPage / LoginPage / RegisterPage tests read the same files. */
class AuthErrorSeamSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with Directives
    with JsonProtocols
    with GoogleOAuthRoutesSupport {

  private val dir    = Paths.get("../shared-test-fixtures/auth-errors")
  private val schema = "auth/auth-error-response.schema.json"

  private def check(file: String, produced: (Int, String)): Unit = {
    val fx = Files.readString(dir.resolve(file)).parseJson.asJsObject
    withClue(s"$file status: ")(produced._1 shouldBe fx.fields("status").convertTo[Int])
    withClue(s"$file body differs from the committed fixture: ")(produced._2.parseJson shouldBe fx.fields("body"))
    val compiled = JsonSchemaValidation.compile(schema)
    withClue(s"$file raw body vs $schema: ")(JsonSchemaValidation.validationErrors(compiled, produced._2) shouldBe empty)
    withClue(s"$file fixture body vs $schema: ")(JsonSchemaValidation.validationErrors(compiled, fx.fields("body").compactPrint) shouldBe empty)
  }

  private def callback(profile: GoogleProfile): (Int, String) = {
    val (st, body, _) = googleCallback(profile)
    (st, body)
  }

  "the auth error wire (server half)" should {
    "write GOOGLE_EMAIL_UNVERIFIED as the committed fixture" in {
      cleanDb()
      check("google-email-unverified.json", callback(stubProfile("seam-unv", "seam-unv@example.test", Some(JsBoolean(false)))))
    }
    "write EMAIL_REGISTERED_WITH_PASSWORD as the committed fixture" in {
      cleanDb()
      await(db.run(sqlu"INSERT INTO users (id, email, password_hash) VALUES (gen_random_uuid(), 'seam-pw@example.test', 'x')"))
      check("email-registered-with-password.json", callback(stubProfile("seam-pw", "seam-pw@example.test", Some(JsBoolean(true)))))
    }
    "write EMAIL_REGISTERED_WITH_OTHER_GOOGLE as the committed fixture" in {
      cleanDb()
      await(db.run(sqlu"INSERT INTO users (id, email, google_id) VALUES (gen_random_uuid(), 'seam-og@example.test', 'seam-first')"))
      check("email-registered-with-other-google.json", callback(stubProfile("seam-second", "seam-og@example.test", Some(JsBoolean(true)))))
    }
    "write EMAIL_REGISTERED_WITH_GOOGLE as the committed fixture" in {
      cleanDb()
      await(db.run(sqlu"INSERT INTO users (id, email, google_id) VALUES (gen_random_uuid(), 'seam-g@example.test', 'seam-g-sub')"))
      check("email-registered-with-google.json", registerViaRoute(makeAuthService(), "seam-g@example.test"))
    }
    // HEL-562 D4: the sign-in finds the account, which asked to be deleted before a session could be made.
    "write SIGN_IN_INTERRUPTED as the committed fixture" in {
      cleanDb()
      await(db.run(sqlu"""INSERT INTO users (id, email, google_id, deletion_requested_at)
                          VALUES (gen_random_uuid(), 'seam-del@example.test', 'seam-del-sub', now())"""))
      check("sign-in-interrupted.json", callback(stubProfile("seam-del-sub", "seam-del@example.test", Some(JsBoolean(true)))))
    }
  }
}
