package com.helio.api.routes.googlesheets

import com.helio.domain.model.UserId
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.services.auth.{ApiTokenService, OAuthStateStore}
import com.helio.services.googlesheets.GoogleSheetsScopes
import com.helio.testsupport.{FeatureFlagTestSupport, JsonSchemaValidation}
import org.apache.pekko.http.scaladsl.model.{StatusCodes, Uri}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.BeforeAndAfterEach
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Promise
import scala.concurrent.duration.DurationInt

/** HEL-492 tasks 5.1, 5.9 (PAT) and 5.7 (login unchanged): start, status, disconnect. */
class GoogleSheetsOAuthStartSpec extends AnyWordSpec with Matchers with Eventually with GoogleSheetsGrantFixture with BeforeAndAfterEach {

  implicit override val patienceConfig: PatienceConfig = PatienceConfig(timeout = 10.seconds, interval = 20.millis)

  override def beforeEach(): Unit = cleanDb()

  private lazy val statusSchema    = JsonSchemaValidation.compile("auth/google-sheets-grant-status-response.schema.json")
  private lazy val disconnectSchema = JsonSchemaValidation.compile("auth/google-sheets-disconnect-response.schema.json")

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

  "DELETE /api/google-sheets/oauth" should {

    def seed(userId: String, refresh: String): Unit = {
      await(grantRepo.storeGrant(UserId(userId), refresh, "a-token", clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly))
      ()
    }
    def disconnect(through: Route = routes) =
      Delete("/api/google-sheets/oauth").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> through
    def unconfirmed(): Unit = {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson shouldBe JsObject("endedAtGoogle" -> JsFalse)
      JsonSchemaValidation.validationErrors(disconnectSchema, responseAs[String]) shouldBe empty
      ()
    }

    "ask Google to end the access with the refresh token of the grant it removed, and answer 204" in {
      seed(userIdA, "r-mine")
      disconnect() ~> check { status shouldBe StatusCodes.NoContent }
      stub.revokeCalls.toArray.toSeq shouldBe Seq("r-mine")
      credentialsCount() shouldBe 0
    }

    "remove Helio's copy before Google answers, and say that Google did not confirm" in {
      seed(userIdA, "r-mine")
      val google = Promise[Boolean]()
      stub.onRevoke = _ => google.future
      val answer = disconnect()
      eventually(stub.revokeCalls.size shouldBe 1)
      grantsCount() shouldBe 0
      credentialsCount() shouldBe 0
      google.success(false)
      answer ~> check(unconfirmed())
      // Nothing is stored any more, so the next call has nothing to ask.
      disconnect() ~> check { status shouldBe StatusCodes.NoContent }
      stub.revokeCalls.size shouldBe 1
    }

    "ask Google nothing without a grant" in {
      disconnect() ~> check { status shouldBe StatusCodes.NoContent }
      stub.revokeCalls.size shouldBe 0
    }

    "remove a grant whose token can't be read, and say that Google did not confirm" in {
      seed(userIdA, "r-mine")
      disconnect(buildRoutes(backend = noKeyBackend)) ~> check(unconfirmed())
      credentialsCount() shouldBe 0
      stub.revokeCalls.size shouldBe 0
    }

    "ask Google nothing when the grant can't be removed" in {
      seed(userIdA, "r-mine")
      await(bypassCtx.withSystemContext(sqlu"REVOKE DELETE ON google_sheets_grants FROM helio_app_test"))
      try disconnect() ~> check { status shouldBe StatusCodes.InternalServerError }
      finally { await(bypassCtx.withSystemContext(sqlu"GRANT DELETE ON google_sheets_grants TO helio_app_test")); () }
      grantsCount() shouldBe 1
      stub.revokeCalls.size shouldBe 0
    }

    "do the same with the flag off" in {
      seed(userIdA, "r-mine")
      disconnect(buildRoutes(flags = FeatureFlagTestSupport.sheetsOff)) ~> check { status shouldBe StatusCodes.NoContent }
      stub.revokeCalls.toArray.toSeq shouldBe Seq("r-mine")
    }

    "leave another user's grant alone" in {
      seed(userIdA, "r-mine")
      seed(userIdB, "r-theirs")
      disconnect() ~> check { status shouldBe StatusCodes.NoContent }
      stub.revokeCalls.toArray.toSeq shouldBe Seq("r-mine")
      grantsCount() shouldBe 1
      sheetsCredentialNames(userIdB).size shouldBe 2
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
