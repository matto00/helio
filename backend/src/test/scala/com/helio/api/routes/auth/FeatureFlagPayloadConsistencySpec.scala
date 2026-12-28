package com.helio.api.routes.auth

import com.helio.api._
import com.helio.api.http.SessionCookies
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.FeatureFlagTestSupport
import org.apache.pekko.http.scaladsl.model.headers.Cookie
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives.mapRequest
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-2216 D2 "No default for the assembler": every user-returning auth response (register, login, MFA verify, beta redeem) answers the SAME
 *  `features` as `/me` for the same user. The route tree runs with a non-default resolver (Sheets on), so a default resolver at any one of
 *  those production construction sites answers `googleSheets: false` here and fails. */
class FeatureFlagPayloadConsistencySpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with LoginLockoutRoutesSupport {

  private lazy val routes: Route = buildRoutes(flags = FeatureFlagTestSupport.sheetsOn)

  private def cookied(token: String): Route =
    mapRequest(req => req.withHeaders(req.headers ++ Seq(Cookie(SessionCookies.Name -> token), csrfHeader)))(routes)

  private def featuresOf(user: JsValue): Map[String, Boolean] =
    user.asJsObject.fields("features").asJsObject.fields.map { case (k, v) => k -> v.asInstanceOf[JsBoolean].value }

  private def authUser(body: String): JsValue = body.parseJson.asJsObject.fields("user")

  private def meFeatures(token: String): Map[String, Boolean] =
    Get("/api/auth/me") ~> cookied(token) ~> check {
      status shouldBe StatusCodes.OK
      featuresOf(responseAs[String].parseJson)
    }

  private val Expected = Map(
    "googleSheets" -> true, "gcsSource" -> true, "bigquerySource" -> true, "s3Source" -> true, "webhookSource" -> true, "twitchSource" -> true,
    "snowflakeSource" -> true
  )

  "register" should {
    "answer the same features as /me" in {
      cleanDb()
      Post("/api/auth/register", RegisterRequest("consistent1@example.com", "password123", None)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val token = sessionCookieValue(response)
        featuresOf(authUser(responseAs[String])) shouldBe Expected
        meFeatures(token) shouldBe Expected
      }
    }
  }

  "login" should {
    "answer the same features as /me" in {
      cleanDb()
      Post("/api/auth/register", RegisterRequest("consistent2@example.com", "password123", None)) ~> routes ~> check { status shouldBe StatusCodes.Created }
      Post("/api/auth/login", LoginRequest("consistent2@example.com", "password123")) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val token = sessionCookieValue(response)
        featuresOf(authUser(responseAs[String])) shouldBe Expected
        meFeatures(token) shouldBe Expected
      }
    }
  }

  "MFA verify" should {
    "answer the same features as /me" in {
      cleanDb()
      val token  = registerAndLogin("consistent3@example.com")
      val secret = enableMfa(token)
      val challenge = Post("/api/auth/login", LoginRequest("consistent3@example.com", "password123")) ~> routes ~> check {
        responseAs[MfaRequiredResponse].challengeToken
      }
      Post("/api/auth/mfa/verify", MfaVerifyRequest(challenge, totpCodeFor(secret))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val session = sessionCookieValue(response)
        featuresOf(authUser(responseAs[String])) shouldBe Expected
        meFeatures(session) shouldBe Expected
      }
    }
  }

  "beta redeem" should {
    "answer the same features as /me" in {
      cleanDb()
      val token = registerAndLogin("consistent4@example.com")
      val userId = await(db.run(sql"SELECT id::text FROM users WHERE email = 'consistent4@example.com'".as[String].head))
      await(db.run(sqlu"UPDATE users SET email_verified_at = now() WHERE id = $userId::uuid"))
      await(db.run(
        sqlu"""INSERT INTO invite_codes (id, code_hash, user_id, created_at, redeemed_at)
               VALUES (${UUID.randomUUID().toString}::uuid, ${TokenHashing.sha256Hex("consistency-code")}, $userId::uuid, now(), NULL)"""
      ))
      Post("/api/beta-access/redeem", HttpEntity(ContentTypes.`application/json`, """{"code":"consistency-code"}""")) ~> cookied(token) ~> check {
        status shouldBe StatusCodes.OK
        featuresOf(responseAs[String].parseJson) shouldBe Expected
        meFeatures(token) shouldBe Expected
      }
    }
  }
}
