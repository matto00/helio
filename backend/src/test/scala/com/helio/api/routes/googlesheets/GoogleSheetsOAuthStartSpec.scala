package com.helio.api.routes.googlesheets

import com.helio.domain.model.UserId
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.services.auth.{ApiTokenService, OAuthStateStore}
import com.helio.services.googlesheets.GoogleSheetsScopes
import com.helio.testsupport.JsonSchemaValidation
import org.apache.pekko.http.scaladsl.model.{StatusCodes, Uri}
import org.scalatest.BeforeAndAfterEach
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-492 tasks 5.1, 5.9 (PAT) and 5.7 (login unchanged): start, status, disconnect. */
class GoogleSheetsOAuthStartSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture with BeforeAndAfterEach {

  override def beforeEach(): Unit = cleanDb()

  private lazy val statusSchema = JsonSchemaValidation.compile("auth/google-sheets-grant-status-response.schema.json")

  "POST /api/google-sheets/oauth/start" should {

    "answer a consent URL for the read-only scope only, with offline access, consent and S256 PKCE" in {
      val q = startFlow()
      q("scope") shouldBe "https://www.googleapis.com/auth/spreadsheets.readonly"
      q("access_type") shouldBe "offline"
      // HEL-2293 D3a: the user chooses the account every time.
      q("prompt") shouldBe "select_account consent"
      q("response_type") shouldBe "code"
      q("code_challenge_method") shouldBe "S256"
      q("client_id") shouldBe "test-client"
      q("redirect_uri") shouldBe RedirectUri
      q("state").length shouldBe 32
      q("code_challenge").length shouldBe 43
      q.keySet should not contain "include_granted_scopes"
      q("scope") shouldBe GoogleSheetsScopes.Readonly
    }

    "store a user-bound state whose verifier matches the challenge" in {
      val q = startFlow()
      val rows = await(ctx.withSystemContext(
        sql"SELECT user_id::text, code_verifier FROM google_sheets_grant_states WHERE state = ${q("state")}".as[(String, String)]
      ))
      rows.map(_._1) shouldBe Seq(userIdA)
      OAuthStateStore.s256Challenge(rows.head._2) shouldBe q("code_challenge")
    }

    "answer 401 with no session and issue no state" in {
      Post("/api/google-sheets/oauth/start") ~> routes ~> check { status shouldBe StatusCodes.Unauthorized }
      statesCount() shouldBe 0
    }

    "answer 403 to a personal access token and issue no state" in {
      val raw = ApiTokenService.generateRawToken()
      val sha = TokenHashing.sha256Hex(raw)
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO api_tokens (id, user_id, token_hash, name, expires_at)
               VALUES (gen_random_uuid(), $userIdA::uuid, $sha, 'pat', now() + interval '30 days')"""
      ))
      Post("/api/google-sheets/oauth/start").addHeader(bearer(raw)) ~> routes ~> check {
        status shouldBe StatusCodes.Forbidden
      }
      statesCount() shouldBe 0
    }

    "answer 503 GOOGLE_SHEETS_UNAVAILABLE when the redirect URI is not configured" in {
      val r = buildRoutes(redirect = None)
      Post("/api/google-sheets/oauth/start").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> r ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        responseAs[String].parseJson.asJsObject.fields("code") shouldBe JsString("GOOGLE_SHEETS_UNAVAILABLE")
      }
      statesCount() shouldBe 0
    }

    "answer 503 GOOGLE_SHEETS_UNAVAILABLE when the app origin is not configured" in {
      val r = buildRoutes(origin = None)
      Post("/api/google-sheets/oauth/start").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> r ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        responseAs[String].parseJson.asJsObject.fields("code") shouldBe JsString("GOOGLE_SHEETS_UNAVAILABLE")
      }
    }

    "prune only the starting user's expired states" in {
      startFlow(sessionB)
      startFlow(sessionA)
      await(ctx.withSystemContext(sqlu"UPDATE google_sheets_grant_states SET expires_at = now() - interval '1 minute'"))
      statesCount() shouldBe 2
      startFlow(sessionA)
      // A's expired row is gone, B's expired row is untouched (RLS scopes the prune), plus A's new row.
      val owners = await(ctx.withSystemContext(sql"SELECT user_id::text FROM google_sheets_grant_states ORDER BY user_id".as[String]))
      owners shouldBe Seq(userIdA, userIdB)
    }
  }

  "GET and DELETE /api/google-sheets/oauth" should {

    "report not connected before any grant" in {
      Get("/api/google-sheets/oauth").addHeader(sessionCookie(sessionA)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        JsonSchemaValidation.validationErrors(statusSchema, responseAs[String]) shouldBe empty
        responseAs[String].parseJson shouldBe JsObject("connected" -> JsFalse)
      }
    }

    "report scopes and timestamps, never a token, once connected" in {
      await(grantRepo.storeGrant(UserId(userIdA), "r-token", "a-token", clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly))
      Get("/api/google-sheets/oauth").addHeader(sessionCookie(sessionA)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[String]
        val f    = body.parseJson.asJsObject.fields
        f("connected") shouldBe JsTrue
        f("scopes") shouldBe JsArray(JsString(GoogleSheetsScopes.Readonly))
        f.keySet should contain allOf ("grantedAt", "updatedAt")
        body should not include "r-token"
        body should not include "a-token"
        JsonSchemaValidation.validationErrors(statusSchema, body) shouldBe empty
      }
    }

    "answer 401 to status with a stale cookie" in {
      Get("/api/google-sheets/oauth").addHeader(sessionCookie(stale)) ~> routes ~> check { status shouldBe StatusCodes.Unauthorized }
    }

    "delete the grant and both credential rows on disconnect, and answer 204 again when nothing is connected" in {
      await(grantRepo.storeGrant(UserId(userIdA), "r-token", "a-token", clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly))
      credentialsCount() shouldBe 2
      Delete("/api/google-sheets/oauth").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.NoContent
      }
      grantsCount() shouldBe 0
      credentialsCount() shouldBe 0
      Delete("/api/google-sheets/oauth").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.NoContent
      }
    }
  }

  "Google sign-in (login)" should {
    "still request exactly openid email profile and nothing offline" in {
      Get("/api/auth/google") ~> routes ~> check {
        status shouldBe StatusCodes.Found
        val loc = header("Location").get.value()
        val q   = Uri(loc).query().toMap
        q("scope") shouldBe "openid email profile"
        q.keySet should not contain "access_type"
        loc should not include "spreadsheets"
      }
    }
  }
}
